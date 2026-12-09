package com.michael.myandroidai

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.SystemClock
import android.app.KeyguardManager
import android.os.PowerManager
import androidx.compose.runtime.mutableStateOf

/**
 * Fail-closed local policy for the Full Control agent.
 * Autonomy is OFF after install and must be explicitly enabled by the device owner.
 */
object AgentSafetyController {
    private const val PREFS = "agent_safety"
    private const val KEY_AUTONOMY = "autonomy_enabled"
    private const val KEY_GAME_OBSERVER = "game_observer_only"
    private const val KEY_PROTECTED_PACKAGES = "protected_packages"
    private const val MAX_STEPS = 8
    private const val MAX_TASK_MS = 30_000L
    private const val MAX_NO_PROGRESS_MS = 15_000L

    val autonomyEnabledState = mutableStateOf(false)
    val gameObserverState = mutableStateOf(true)

    @Volatile private var taskStartedAt = 0L
    @Volatile private var lastProgressAt = 0L
    @Volatile private var executedSteps = 0

    private val securePackages = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    private val protectedPackageHints = setOf(
        "bank", "banking", "wallet", "opay", "palmpay", "moniepoint",
        "kuda", "gtbank", "zenith", "accessbank", "firstbank", "uba",
        "fcmb", "fidelity", "sterling", "unionbank", "stanbic", "permissioncontroller", "packageinstaller", "installer", "settings", "systemui",
        "piggyvest", "cowrywise", "flutterwave", "paystack"
    )

    fun initialize(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Never resume autonomy after a service/process restart.
        prefs.edit().putBoolean(KEY_AUTONOMY, false).commit()
        autonomyEnabledState.value = false
        gameObserverState.value = true
        cancelTask()
    }

    fun isAutonomyEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_AUTONOMY, false)

    fun setAutonomyEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_AUTONOMY, enabled).apply()
        autonomyEnabledState.value = enabled
        if (!enabled) {
            cancelTask()
            runCatching { AgentAuditLog.append(context, "master_switch_off", "", "Autonomy disabled") }
        } else {
            runCatching { AgentAuditLog.append(context, "master_switch_on", "", "Autonomy enabled by user") }
        }
    }

    fun setGameObserverOnly(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_GAME_OBSERVER, enabled).apply()
        gameObserverState.value = enabled
    }

    fun beginTask(context: Context): Boolean {
        if (!isAutonomyEnabled(context)) return false
        taskStartedAt = SystemClock.elapsedRealtime()
        lastProgressAt = taskStartedAt
        executedSteps = 0
        return true
    }

    fun noteProgress() {
        lastProgressAt = SystemClock.elapsedRealtime()
    }

    fun canExecute(context: Context, action: String, packageName: String?): Boolean {
        // Re-read persistent state for every action; UI state alone is not authoritative.
        if (!isAutonomyEnabled(context)) return false
        if (action.length > 64) return false
        if (packageName.isNullOrBlank() || packageName == context.packageName) return false
        if (isProtectedApp(context, packageName) || securePackages.contains(packageName)) return false
        if (isGamePackage(context, packageName)) return false
        val now = SystemClock.elapsedRealtime()
        if (taskStartedAt != 0L) {
            if (now - taskStartedAt > MAX_TASK_MS) return false
            if (now - lastProgressAt > MAX_NO_PROGRESS_MS) return false
            if (executedSteps >= MAX_STEPS) return false
        }
        executedSteps++
        runCatching { AgentAuditLog.append(context, action, packageName, "Dispatched") }
        return true
    }

    fun isActionStillAllowed(context: Context, packageName: String?): Boolean {
        if (!isAutonomyEnabled(context) || packageName.isNullOrBlank()) return false
        val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (keyguard.isKeyguardLocked || !power.isInteractive) return false
        if (isProtectedApp(context, packageName) || isGamePackage(context, packageName) || securePackages.contains(packageName)) return false
        val now = SystemClock.elapsedRealtime()
        if (taskStartedAt != 0L &&
            (now - taskStartedAt > MAX_TASK_MS || now - lastProgressAt > MAX_NO_PROGRESS_MS || executedSteps > MAX_STEPS)
        ) return false
        return true
    }

    fun addProtectedPackage(context: Context, packageName: String): Boolean {
        val normalized = packageName.trim().lowercase()
        if (!Regex("^[a-z0-9_]+(\\.[a-z0-9_]+)+$").matches(normalized) || normalized.length > 180) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val items = prefs.getStringSet(KEY_PROTECTED_PACKAGES, emptySet())?.toMutableSet() ?: mutableSetOf()
        items.add(normalized)
        prefs.edit().putStringSet(KEY_PROTECTED_PACKAGES, items).commit()
        return true
    }

    fun protectedPackages(context: Context): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(KEY_PROTECTED_PACKAGES, emptySet())?.toSet() ?: emptySet()

    fun isProtectedApp(context: Context, packageName: String): Boolean {
        if (isProtectedPackage(packageName) || securePackages.contains(packageName) || protectedPackages(context).contains(packageName.lowercase())) return true
        return try {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            val label = context.packageManager.getApplicationLabel(info).toString().lowercase()
            protectedPackageHints.any { label.contains(it) }
        } catch (_: Exception) { true }
    }

    fun markSecurePackage(packageName: String) { if (packageName.isNotBlank()) securePackages.add(packageName) }

    fun isProtectedPackage(packageName: String): Boolean {
        val normalized = packageName.lowercase()
        return protectedPackageHints.any { hint -> normalized.contains(hint) }
    }

    fun isGamePackage(context: Context, packageName: String): Boolean {
        return try {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            info.category == ApplicationInfo.CATEGORY_GAME
        } catch (_: Exception) {
            true
        }
    }

    fun cancelTask() {
        taskStartedAt = 0L
        lastProgressAt = 0L
        executedSteps = 0
    }

    fun maxSteps(): Int = MAX_STEPS
}
