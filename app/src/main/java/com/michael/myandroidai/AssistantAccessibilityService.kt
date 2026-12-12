package com.michael.myandroidai

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.os.Build
import android.net.Uri
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.MotionEvent
import android.graphics.Path
import android.graphics.Bitmap
import android.view.Display
import android.graphics.Rect
import android.accessibilityservice.GestureDescription
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.runtime.mutableStateOf
import android.graphics.Color
import android.graphics.PixelFormat
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executor

/**
 * Opt-in, user-controlled app assistance.
 *
 * This service only starts after the device owner manually enables it in Android
 * Accessibility settings. Commands are initiated through the visible overlay.
 * It does not record accessibility events or upload/store screen contents.
 */
object AccessibilityRuntimeState {
    val connectedState = mutableStateOf(false)
    val foregroundPackageState = mutableStateOf("Unknown")

    fun setForegroundPackage(packageName: String) {
        foregroundPackageState.value = packageName.take(180)
    }
}

class AssistantAccessibilityService : AccessibilityService() {
    companion object {
        private const val SAFETY_NOTIFICATION_ID = 7421
        @Volatile
        var activeService: AssistantAccessibilityService? = null
            private set
    }

    private var windowManager: WindowManager? = null
    private var overlay: LinearLayout? = null
    private var commandField: EditText? = null
    private var responseLabel: TextView? = null
    private var robotFace: RobotFaceView? = null
    private var expanded = true
    private var textToSpeech: TextToSpeech? = null
    private var pendingSensitiveTap: String? = null
    private var pendingSensitivePackage: String? = null
    private var pendingSensitiveFingerprint: String? = null
    private var pendingSensitiveNodeFingerprint: String? = null
    private var pendingSensitiveExpiresAt: Long = 0L
    @Volatile private var lastAgentDispatchAt: Long = 0L
    private var pendingWhatsAppMessage: String? = null
    private var pendingWhatsAppScreenFingerprint: String? = null
    private var lastAppUiChangeAt = 0L
    private var taskPlanRunning = false
    private var planAwaitingConfirmation = false
    private var taskPlanRunId = 0
    @Volatile private var lastForegroundPackage: String? = null
    private val movementHandler = Handler(Looper.getMainLooper())
    private var movementDirection = 1
    private var movementPhase = 0
    private data class OrdinalCandidate(
        val node: AccessibilityNodeInfo,
        val label: String,
        val top: Int,
        val left: Int
    )
    private val movementRunnable = object : Runnable {
        override fun run() {
            val panel = overlay
            val params = panel?.layoutParams as? WindowManager.LayoutParams
            if (RobotPreferences.autoMove(this@AssistantAccessibilityService) && !expanded && params != null) {
                val maxX = (resources.displayMetrics.widthPixels - dp(60)).coerceAtLeast(0)
                params.x = (params.x + movementDirection * dp(2)).coerceIn(0, maxX)
                if (params.x == 0 || params.x == maxX) movementDirection *= -1
                movementPhase = (movementPhase + 1) % 80
                if (movementPhase % 8 == 0) {
                    val maxY = (resources.displayMetrics.heightPixels - dp(80)).coerceAtLeast(dp(70))
                    params.y = (params.y + if (movementPhase < 40) dp(1) else -dp(1)).coerceIn(dp(70), maxY)
                }
                try { windowManager?.updateViewLayout(panel, params) } catch (_: Exception) { }
                movementHandler.postDelayed(this, 250L)
            }
        }
    }

    private val appPackages = mapOf(
        "whatsapp" to "com.whatsapp",
        "telegram" to "org.telegram.messenger",
        "youtube" to "com.google.android.youtube",
        "chrome" to "com.android.chrome",
        "gmail" to "com.google.android.gm",
        "maps" to "com.google.android.apps.maps",
        "google maps" to "com.google.android.apps.maps",
        "instagram" to "com.instagram.android",
        "facebook" to "com.facebook.katana",
        "spotify" to "com.spotify.music",
        "settings" to "com.android.settings",
        "messages" to "com.google.android.apps.messaging",
        "play store" to "com.android.vending"
    )

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeService = this
        AgentSafetyController.initialize(this)
        AssistantTaskPlanner.clear(this)
        AccessibilityRuntimeState.connectedState.value = true
        foregroundPackageName()?.let(AccessibilityRuntimeState::setForegroundPackage)
        textToSpeech = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) textToSpeech?.language = Locale.getDefault()
        }
        showAssistantOverlay()
        publishSafetyNotification()
        refreshRobotMovement()
    }

    override fun onDestroy() {
        stopAllTasks()
        taskPlanRunId++
        movementHandler.removeCallbacks(movementRunnable)
        if (activeService === this) activeService = null
        AccessibilityRuntimeState.connectedState.value = false
        AccessibilityRuntimeState.setForegroundPackage("Unknown")
        removeOverlay()
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).cancel(SAFETY_NOTIFICATION_ID)
        textToSpeech?.stop()
        textToSpeech?.shutdown()
        textToSpeech = null
        super.onDestroy()
    }

    private fun isWhatsAppForeground(): Boolean {
        val packageName = foregroundAppRoot()?.packageName?.toString().orEmpty()
        return packageName == "com.whatsapp" || packageName == "com.whatsapp.w4b"
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Track only that the foreground app UI changed; never retain event text or content.
        val sourcePackage = event?.packageName?.toString().orEmpty()
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            sourcePackage.isNotBlank() && sourcePackage != packageName
        ) {
            lastForegroundPackage = sourcePackage
            AccessibilityRuntimeState.setForegroundPackage(sourcePackage)
        }
        if (event != null && sourcePackage.isNotBlank() && sourcePackage != packageName &&
            event.eventType in setOf(
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
                AccessibilityEvent.TYPE_VIEW_SCROLLED,
                AccessibilityEvent.TYPE_VIEW_CLICKED,
                AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
            )
        ) {
            lastAppUiChangeAt = SystemClock.elapsedRealtime()
            // Accessibility does not expose every raw touch. Observable clicks/scrolls
            // outside our dispatch window cancel the task rather than competing with the owner.
            if (taskPlanRunning && event.eventType in setOf(
                    AccessibilityEvent.TYPE_VIEW_CLICKED,
                    AccessibilityEvent.TYPE_VIEW_SCROLLED,
                    AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
                    AccessibilityEvent.TYPE_VIEW_FOCUSED
                ) && SystemClock.elapsedRealtime() - lastAgentDispatchAt > 250L
            ) {
                stopAllTasks()
                responseLabel?.post { responseLabel?.text = "Paused because you interacted with the phone." }
            }
        }
    }

    override fun onInterrupt() = Unit

    private fun canAct(action: String, targetPackage: String? = foregroundPackageName()): Boolean =
        AgentSafetyController.canExecute(this, action, targetPackage)

    fun goBack(): Boolean {
        val pkg = foregroundPackageName()
        if (!AgentSafetyController.isAutonomyEnabled(this) || pkg.isNullOrBlank() || AgentSafetyController.isGamePackage(this, pkg)) return false
        if (!AgentSafetyController.isProtectedApp(this, pkg) && !canAct("back", pkg)) return false
        if (!AgentSafetyController.isProtectedApp(this, pkg) && !AgentSafetyController.isActionStillAllowed(this, pkg)) return false
        if (!AgentSafetyController.isAutonomyEnabled(this)) return false
        lastAgentDispatchAt = SystemClock.elapsedRealtime()
        return performGlobalAction(GLOBAL_ACTION_BACK)
    }
    fun goHome(): Boolean {
        val pkg = foregroundPackageName()
        if (!AgentSafetyController.isAutonomyEnabled(this) || pkg.isNullOrBlank() || AgentSafetyController.isGamePackage(this, pkg)) return false
        if (!AgentSafetyController.isProtectedApp(this, pkg) && !canAct("home", pkg)) return false
        if (!AgentSafetyController.isProtectedApp(this, pkg) && !AgentSafetyController.isActionStillAllowed(this, pkg)) return false
        if (!AgentSafetyController.isAutonomyEnabled(this)) return false
        lastAgentDispatchAt = SystemClock.elapsedRealtime()
        return performGlobalAction(GLOBAL_ACTION_HOME)
    }
    fun goRecents(): Boolean = if (canAct("recents") && AgentSafetyController.isActionStillAllowed(this, foregroundPackageName())) performGlobalAction(GLOBAL_ACTION_RECENTS) else false
    fun openNotifications(): Boolean = if (canAct("open_notifications") && AgentSafetyController.isActionStillAllowed(this, foregroundPackageName())) performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) else false
    fun openQuickSettings(): Boolean = if (canAct("open_quick_settings") && AgentSafetyController.isActionStillAllowed(this, foregroundPackageName())) performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS) else false

    fun showPowerDialog(): Boolean =
        canAct("power_dialog") && AgentSafetyController.isActionStillAllowed(this, foregroundPackageName()) &&
            performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)

    fun lockScreen(): Boolean =
        Build.VERSION.SDK_INT >= 28 && canAct("lock_screen") &&
            AgentSafetyController.isActionStillAllowed(this, foregroundPackageName()) &&
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)

    fun toggleSplitScreen(): Boolean =
        Build.VERSION.SDK_INT >= 24 && canAct("split_screen") &&
            AgentSafetyController.isActionStillAllowed(this, foregroundPackageName()) &&
            performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)

    fun takeSystemScreenshot(): Boolean =
        Build.VERSION.SDK_INT >= 28 && canAct("system_screenshot") &&
            AgentSafetyController.isActionStillAllowed(this, foregroundPackageName()) &&
            performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)

    /** Returns the last app package reported by a window-state event, with a live-window fallback. */
    fun foregroundPackageName(): String? {
        val root = foregroundAppRoot()
        val livePackage = try {
            root?.packageName?.toString()?.takeIf { it.isNotBlank() && it != packageName }
        } finally {
            root?.recycle()
        }
        return livePackage ?: lastForegroundPackage
    }

    /** Dispatch one deliberate swipe after an explicit user command. */
    fun swipeScreen(direction: String): Boolean {
        if (!canAct("swipe")) return false
        if (direction !in setOf("left", "right", "up", "down")) return false
        val width = resources.displayMetrics.widthPixels.toFloat()
        val height = resources.displayMetrics.heightPixels.toFloat()
        val startX: Float
        val startY: Float
        val endX: Float
        val endY: Float
        when (direction) {
            "left" -> { startX = width * 0.82f; endX = width * 0.18f; startY = height * 0.52f; endY = startY }
            "right" -> { startX = width * 0.18f; endX = width * 0.82f; startY = height * 0.52f; endY = startY }
            "up" -> { startX = width * 0.50f; endX = startX; startY = height * 0.82f; endY = height * 0.28f }
            else -> { startX = width * 0.50f; endX = startX; startY = height * 0.28f; endY = height * 0.82f }
        }
        val path = Path().apply { moveTo(startX, startY); lineTo(endX, endY) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 320L))
            .build()
        if (!AgentSafetyController.isActionStillAllowed(this, foregroundPackageName())) return false
        lastAgentDispatchAt = SystemClock.elapsedRealtime()
        return dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                responseLabel?.post { responseLabel?.text = "Swipe " + direction + " completed." }
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                responseLabel?.post { responseLabel?.text = "Swipe " + direction + " was cancelled." }
            }
        }, movementHandler)
    }

    private fun dispatchSafeGesture(action: String, paths: List<Path>, durationMs: Long): Boolean {
        if (paths.isEmpty() || paths.size > 3 || durationMs !in 40L..1_500L) return false
        if (!canAct(action)) return false
        val builder = GestureDescription.Builder()
        paths.forEach { path ->
            builder.addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
        }
        // The master switch and foreground-app policy are re-read immediately before dispatch.
        if (!AgentSafetyController.isActionStillAllowed(this, foregroundPackageName())) return false
        lastAgentDispatchAt = SystemClock.elapsedRealtime()
        return dispatchGesture(builder.build(), object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                runCatching { AgentAuditLog.append(this@AssistantAccessibilityService, action, foregroundPackageName().orEmpty(), "Gesture completed") }
            }
            override fun onCancelled(gestureDescription: GestureDescription?) {
                runCatching { AgentAuditLog.append(this@AssistantAccessibilityService, action, foregroundPackageName().orEmpty(), "Gesture cancelled") }
            }
        }, movementHandler)
    }

    private fun isOnScreen(x: Float, y: Float): Boolean =
        x >= 0f && y >= 0f && x < resources.displayMetrics.widthPixels && y < resources.displayMetrics.heightPixels

    fun tapAt(x: Float, y: Float): Boolean {
        if (!isOnScreen(x, y)) return false
        val path = Path().apply { moveTo(x, y); lineTo(x + 0.5f, y + 0.5f) }
        return dispatchSafeGesture("tap", listOf(path), 70L)
    }

    fun doubleTapAt(x: Float, y: Float): Boolean {
        if (!isOnScreen(x, y)) return false
        val first = Path().apply { moveTo(x, y); lineTo(x + 0.5f, y + 0.5f) }
        val second = Path().apply { moveTo(x, y); lineTo(x + 0.5f, y + 0.5f) }
        if (!canAct("double_tap") || !AgentSafetyController.isActionStillAllowed(this, foregroundPackageName())) return false
        val builder = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(first, 0L, 65L))
            .addStroke(GestureDescription.StrokeDescription(second, 140L, 65L))
        lastAgentDispatchAt = SystemClock.elapsedRealtime()
        return dispatchGesture(builder.build(), null, movementHandler)
    }

    fun longPressAt(x: Float, y: Float, durationMs: Long = 650L): Boolean {
        if (!isOnScreen(x, y) || durationMs !in 400L..1_500L) return false
        val path = Path().apply { moveTo(x, y); lineTo(x, y) }
        return dispatchSafeGesture("long_press", listOf(path), durationMs)
    }

    fun dragBetween(startX: Float, startY: Float, endX: Float, endY: Float, durationMs: Long = 450L): Boolean {
        if (!isOnScreen(startX, startY) || !isOnScreen(endX, endY)) return false
        val path = Path().apply { moveTo(startX, startY); lineTo(endX, endY) }
        return dispatchSafeGesture("drag", listOf(path), durationMs)
    }

    fun multiFingerSwipe(starts: List<Pair<Float, Float>>, ends: List<Pair<Float, Float>>, durationMs: Long = 450L): Boolean {
        if (starts.size !in 2..3 || starts.size != ends.size || durationMs !in 150L..1_200L) return false
        if (starts.any { !isOnScreen(it.first, it.second) } || ends.any { !isOnScreen(it.first, it.second) }) return false
        val paths = starts.zip(ends).map { (start, end) ->
            Path().apply { moveTo(start.first, start.second); lineTo(end.first, end.second) }
        }
        return dispatchSafeGesture("multi_finger", paths, durationMs)
    }

    fun pinchZoom(centerX: Float, centerY: Float, startSpan: Float, endSpan: Float, durationMs: Long = 450L): Boolean {
        if (startSpan <= 0f || endSpan <= 0f || !isOnScreen(centerX - startSpan, centerY) ||
            !isOnScreen(centerX + startSpan, centerY) || !isOnScreen(centerX - endSpan, centerY) ||
            !isOnScreen(centerX + endSpan, centerY)) return false
        val left = Path().apply { moveTo(centerX - startSpan, centerY); lineTo(centerX - endSpan, centerY) }
        val right = Path().apply { moveTo(centerX + startSpan, centerY); lineTo(centerX + endSpan, centerY) }
        return dispatchSafeGesture("pinch_zoom", listOf(left, right), durationMs)
    }

    fun edgeSwipe(direction: String): Boolean {
        val width = resources.displayMetrics.widthPixels.toFloat()
        val height = resources.displayMetrics.heightPixels.toFloat()
        val edge = dp(12).toFloat()
        val centerY = height * 0.5f
        val path = when (direction) {
            "left" -> Path().apply { moveTo(width - edge, centerY); lineTo(width * 0.35f, centerY) }
            "right" -> Path().apply { moveTo(edge, centerY); lineTo(width * 0.65f, centerY) }
            "up" -> Path().apply { moveTo(width * 0.5f, height - edge); lineTo(width * 0.5f, height * 0.35f) }
            "down" -> Path().apply { moveTo(width * 0.5f, edge); lineTo(width * 0.5f, height * 0.65f) }
            else -> return false
        }
        return dispatchSafeGesture("edge_swipe", listOf(path), 350L)
    }

    /** Prefer the app's accessibility scroll container; fall back to a screen swipe. */
    fun scrollScreen(direction: String, count: Int = 1): Boolean {
        if (!canAct("scroll")) return false
        if (direction !in setOf("up", "down") || count !in 1..5) return false
        val action = if (direction == "down") AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        val root = foregroundAppRoot()
        if (root != null) {
            var performed = false
            repeat(count) {
                if (findScrollableAndScroll(root, action)) performed = true
            }
            root.recycle()
            if (performed) return true
        }
        val swipeDirection = if (direction == "down") "up" else "down"
        val accepted = swipeScreen(swipeDirection)
        if (accepted && count > 1) {
            for (index in 1 until count) {
                movementHandler.postDelayed({ swipeScreen(swipeDirection) }, 420L * index)
            }
        }
        return accepted
    }

    private fun findScrollableAndScroll(node: AccessibilityNodeInfo, action: Int): Boolean {
        if (node.isScrollable && AgentSafetyController.isActionStillAllowed(this, foregroundPackageName()) && node.performAction(action)) { lastAgentDispatchAt = SystemClock.elapsedRealtime(); return true }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val done = findScrollableAndScroll(child, action)
            child.recycle()
            if (done) return true
        }
        return false
    }

    fun clickVisibleOrdinal(query: String, ordinal: Int): Boolean {
        if (!canAct("tap_ordinal")) return false
        if (query.isBlank() || ordinal !in 1..5) return false
        val root = foregroundAppRoot() ?: return false
        val counter = intArrayOf(0)
        val normalizedQuery = query.trim().lowercase(Locale.ROOT)
        val genericContentQuery = normalizedQuery in setOf(
            "video", "videos", "reel", "reels", "result", "results", "item", "items", "post", "posts"
        )
        val clicked = try {
            if (genericContentQuery) {
                val contentItem = clickNthContentItem(root, ordinal)
                if (contentItem || pendingSensitiveTap != null) contentItem
                else clickNthMatch(root, normalizedQuery, ordinal, counter)
            } else {
                clickNthMatch(root, normalizedQuery, ordinal, counter)
            }
        } finally {
            root.recycle()
        }
        return clicked
    }

    private fun clickNthContentItem(root: AccessibilityNodeInfo, ordinal: Int): Boolean {
        val candidates = mutableListOf<OrdinalCandidate>()
        collectOrdinalCandidates(root, candidates, mutableSetOf())
        val ordered = candidates.sortedWith(compareBy<OrdinalCandidate> { it.top }.thenBy { it.left })
        val target = ordered.getOrNull(ordinal - 1)
        val clicked = if (target == null) false else if (SensitiveActionGuard.requiresConfirmation(target.label)) {
            stageSensitiveTap(target.label, target.node)
            planAwaitingConfirmation = taskPlanRunning
            false
        } else {
            AgentSafetyController.isActionStillAllowed(this, foregroundPackageName()) && target.node.performAction(AccessibilityNodeInfo.ACTION_CLICK).also { if (it) lastAgentDispatchAt = SystemClock.elapsedRealtime() }
        }
        candidates.forEach { it.node.recycle() }
        return clicked
    }

    private fun collectOrdinalCandidates(
        node: AccessibilityNodeInfo,
        result: MutableList<OrdinalCandidate>,
        seen: MutableSet<String>
    ) {
        val label = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
            .joinToString(" ").trim()
        if (!AgentScreenReader.isPasswordOrCodeField(node) && node.isVisibleToUser && node.isClickable && label.length >= 8) {
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            val key = bounds.flattenToString() + "|" + label.lowercase(Locale.ROOT)
            if (bounds.width() >= dp(100) && bounds.height() >= dp(44) && seen.add(key)) {
                result.add(OrdinalCandidate(AccessibilityNodeInfo.obtain(node), label, bounds.top, bounds.left))
                return
            }
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            collectOrdinalCandidates(child, result, seen)
            child.recycle()
        }
    }

    private fun clickNthMatch(node: AccessibilityNodeInfo, query: String, ordinal: Int, counter: IntArray): Boolean {
        val label = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
            .joinToString(" ").trim().lowercase(Locale.ROOT)
        if (!AgentScreenReader.isPasswordOrCodeField(node) && node.isVisibleToUser && node.isClickable && label.contains(query)) {
            counter[0]++
            if (counter[0] == ordinal) {
                if (SensitiveActionGuard.requiresConfirmation(label)) {
                    stageSensitiveTap(label, node)
                    planAwaitingConfirmation = taskPlanRunning
                    return false
                }
                if (!AgentSafetyController.isActionStillAllowed(this@AssistantAccessibilityService, foregroundPackageName())) return false
                val performed = node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                if (performed) lastAgentDispatchAt = SystemClock.elapsedRealtime()
                return performed
            }
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val clicked = clickNthMatch(child, query, ordinal, counter)
            child.recycle()
            if (clicked) return true
        }
        return false
    }

    private fun foregroundAppRoot(): AccessibilityNodeInfo? {
        // Ignore both our overlay and the soft keyboard. The application window is
        // the source of truth for foreground package checks and WhatsApp composer actions.
        val appWindow = windows.firstOrNull {
            it.isActive && it.type == AccessibilityWindowInfo.TYPE_APPLICATION
        } ?: windows.firstOrNull {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION
        }
        return appWindow?.root ?: rootInActiveWindow
    }

    /**
     * Explicit, local-only screenshot capture. Android 9 cannot use the
     * Accessibility screenshot API; API 30+ devices can.
     */
    fun captureScreenForUser(onResult: (Bitmap?, String) -> Unit) {
        if (Build.VERSION.SDK_INT < 30) {
            onResult(null, "Screen screenshots through Accessibility require Android 11+. This Android 9 device supports text/tree perception only.")
            return
        }
        val currentPackage = foregroundPackageName()
        if (currentPackage.isNullOrBlank() || AgentSafetyController.isProtectedApp(this, currentPackage)) {
            onResult(null, "Screenshot blocked for an unknown, protected, or game screen.")
            return
        }
        val executor = Executor { command -> movementHandler.post(command) }
        val callback = object : TakeScreenshotCallback {
            override fun onSuccess(screenshot: ScreenshotResult) {
                try {
                    val hardwareBuffer = screenshot.hardwareBuffer
                    val hardwareBitmap = Bitmap.wrapHardwareBuffer(hardwareBuffer, screenshot.colorSpace)
                    val copy = hardwareBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                    hardwareBitmap?.recycle()
                    hardwareBuffer.close()
                    onResult(copy, if (copy == null) "Screenshot conversion failed." else "Screenshot captured locally. It was not uploaded or saved.")
                } catch (_: Exception) {
                    onResult(null, "Screenshot unavailable. Secure or unsupported windows are not bypassed.")
                }
            }

            override fun onFailure(errorCode: Int) {
                if (Build.VERSION.SDK_INT >= 34 &&
                    errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW
                ) AgentSafetyController.markSecurePackage(currentPackage)
                onResult(null, "Android refused the screenshot (error $errorCode). Secure-window restrictions are respected.")
            }
        }
        if (Build.VERSION.SDK_INT >= 34) {
            val appWindow = windows.firstOrNull {
                it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive
            }
            if (appWindow != null) takeScreenshotOfWindow(appWindow.id, executor, callback)
            else takeScreenshot(Display.DEFAULT_DISPLAY, executor, callback)
        } else {
            takeScreenshot(Display.DEFAULT_DISPLAY, executor, callback)
        }
    }

    fun safeForegroundRoot(): AccessibilityNodeInfo? = foregroundAppRoot()

    fun visibleTextSnapshot(): List<String> = AgentScreenReader.read(this).visibleText

    fun clickVisibleText(label: String): Boolean {
        if (!canAct("tap_text")) return false
        if (SensitiveActionGuard.requiresConfirmation(label)) {
            stageSensitiveTap(label)
            return false
        }
        return clickVisibleTextInternal(label, confirmed = false)
    }

    private fun clickVisibleTextInternal(label: String, confirmed: Boolean): Boolean {
        val root = foregroundAppRoot() ?: return false
        return try {
            findAndAct(root, label.trim().lowercase(Locale.ROOT), AccessibilityNodeInfo.ACTION_CLICK, confirmed)
        } finally {
            root.recycle()
        }
    }

    private fun stageSensitiveTap(label: String, targetNode: AccessibilityNodeInfo? = null) {
        val screen = AgentScreenReader.read(this)
        val root = foregroundAppRoot()
        val signature = try {
            targetNode?.let(::nodeFingerprint) ?: root?.let { findNodeFingerprint(it, label) }
        } finally {
            root?.recycle()
        }
        pendingSensitiveTap = label.take(100)
        pendingSensitivePackage = screen.packageName
        pendingSensitiveFingerprint = screen.fingerprint
        pendingSensitiveNodeFingerprint = signature
        pendingSensitiveExpiresAt = SystemClock.elapsedRealtime() + 15_000L
    }

    private fun nodeFingerprint(node: AccessibilityNodeInfo): String {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val label = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
            .joinToString(" ").trim().lowercase(Locale.ROOT)
        return listOf(
            node.viewIdResourceName.orEmpty(), node.className?.toString().orEmpty(),
            bounds.flattenToString(), label
        ).joinToString("|")
    }

    private fun findNodeFingerprint(root: AccessibilityNodeInfo, label: String): String? {
        if (AgentScreenReader.isPasswordOrCodeField(root)) return null
        val target = label.trim().lowercase(Locale.ROOT)
        val current = (root.text?.toString() ?: root.contentDescription?.toString())
            ?.trim()?.lowercase(Locale.ROOT)
        if (root.isVisibleToUser && root.isClickable && current != null &&
            (current == target || current.contains(target))) return nodeFingerprint(root)
        for (index in 0 until root.childCount) {
            val child = root.getChild(index) ?: continue
            val found = findNodeFingerprint(child, label)
            child.recycle()
            if (found != null) return found
        }
        return null
    }

    private fun clickConfirmedNode(root: AccessibilityNodeInfo, fingerprint: String): Boolean {
        if (AgentScreenReader.isPasswordOrCodeField(root)) return false
        if (nodeFingerprint(root) == fingerprint && root.isVisibleToUser && root.isClickable) {
            if (!AgentSafetyController.isActionStillAllowed(this, foregroundPackageName())) return false
            val success = root.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            if (success) lastAgentDispatchAt = SystemClock.elapsedRealtime()
            return success
        }
        for (index in 0 until root.childCount) {
            val child = root.getChild(index) ?: continue
            val success = clickConfirmedNode(child, fingerprint)
            child.recycle()
            if (success) return true
        }
        return false
    }

    private fun requestVisibleTap(label: String): String {
        val clean = label.trim()
        if (clean.isBlank()) return "Tell me which visible button to tap."
        val sensitive = SensitiveActionGuard.requiresConfirmation(clean)
        if (sensitive) {
            stageSensitiveTap(clean)
            planAwaitingConfirmation = taskPlanRunning
            return "This may submit or change something important. I will not tap “$clean” yet. Review the screen, then say “confirm action” to proceed or “cancel action” to stop."
        }
        return if (clickVisibleText(clean)) "Tapped “$clean”." else "Couldn't find a clickable visible label: $clean"
    }

    private fun confirmPendingVisibleTap(): String {
        val label = pendingSensitiveTap ?: return "There is no pending sensitive screen action."
        val expectedPackage = pendingSensitivePackage
        val expectedFingerprint = pendingSensitiveFingerprint
        val expectedNodeFingerprint = pendingSensitiveNodeFingerprint
        val expiry = pendingSensitiveExpiresAt
        pendingSensitiveTap = null
        pendingSensitivePackage = null
        pendingSensitiveFingerprint = null
        pendingSensitiveNodeFingerprint = null
        pendingSensitiveExpiresAt = 0L
        if (SystemClock.elapsedRealtime() > expiry) return "Confirmation expired. Nothing was tapped."
        if (SensitiveActionGuard.mustBePerformedByOwner(label)) return "This action must be completed by you. Jarvis will not tap Send, Pay, Delete, Install, or permission/security controls."
        val current = AgentScreenReader.read(this)
        if (current.packageName != expectedPackage || current.fingerprint != expectedFingerprint) {
            return "The screen changed after confirmation was requested. Nothing was tapped."
        }
        if (expectedPackage.isNullOrBlank() || AgentSafetyController.isProtectedApp(this, expectedPackage) ||
            AgentSafetyController.isGamePackage(this, expectedPackage)) {
            return "This app is protected. Nothing was tapped."
        }
        val root = foregroundAppRoot() ?: return "The target screen is unavailable. Nothing was tapped."
        val clicked = try {
            expectedNodeFingerprint != null && clickConfirmedNode(root, expectedNodeFingerprint)
        } finally {
            root.recycle()
        }
        return if (clicked) {
            runCatching { AgentAuditLog.append(this, "confirmed_tap", expectedPackage, "Exact package, screen and node fingerprint revalidated") }
            "Confirmed. Tapped “$label”."
        } else "The exact confirmed control could not be re-verified. Nothing was tapped."
    }

    fun setFocusedText(value: String): Boolean {
        if (!canAct("type_text") || value.length > 1000 || Regex("(?i)\\b(otp|verification code|one-time code)\\b").containsMatchIn(value)) return false
        val root = foregroundAppRoot() ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        return try {
            val target = focused ?: return false
            if (AgentScreenReader.isPasswordOrCodeField(target)) return false
            val args = android.os.Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
            }
            if (!AgentSafetyController.isActionStillAllowed(this, foregroundPackageName())) return false
            val changed = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (changed) lastAgentDispatchAt = SystemClock.elapsedRealtime()
            changed
        } finally {
            focused?.recycle()
            root.recycle()
        }
    }

    fun stopAllTasks() {
        taskPlanRunning = false
        publishSafetyNotification()
        planAwaitingConfirmation = false
        pendingSensitiveTap = null
        pendingSensitivePackage = null
        pendingSensitiveFingerprint = null
        pendingSensitiveNodeFingerprint = null
        pendingSensitiveExpiresAt = 0L
        taskPlanRunId++
        AssistantTaskPlanner.clear(this)
        AgentSafetyController.cancelTask()
        movementHandler.removeCallbacksAndMessages(null)
        movementHandler.post { responseLabel?.text = "Emergency stop: all queued phone actions cancelled." }
        runCatching { AgentAuditLog.append(this, "kill_switch", foregroundPackageName().orEmpty(), "All tasks cancelled") }
    }

    fun refreshSafetyNotification() = publishSafetyNotification()

    private fun publishSafetyNotification() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val channelId = "agent_control_status"
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(
                channelId, "Phone agent status", NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Visible status and emergency stop for phone control." })
        }
        val stopIntent = Intent(this, AgentKillSwitchReceiver::class.java)
        val stopPending = PendingIntent.getBroadcast(
            this, 901, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, channelId)
            else Notification.Builder(this)
        val notification = builder
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("J.A.R.V.I.S. app assistance")
            .setContentText(when { taskPlanRunning -> "Acting • tap Stop to cancel"; AgentSafetyController.isAutonomyEnabled(this) -> "Autonomy enabled • tap Stop to cancel"; else -> "Observing only • autonomy is OFF" })
            .setOngoing(true)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_pause, "STOP", stopPending).build())
            .build()
        manager.notify(SAFETY_NOTIFICATION_ID, notification)
    }

    private fun showAssistantOverlay() {
        if (overlay != null) return
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 0)
            setBackgroundColor(Color.rgb(7, 20, 38))
        }
        overlay = panel
        renderCollapsedPanel()
        val params = WindowManager.LayoutParams(
            dp(60),
            dp(60),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(120)
        }
        try {
            windowManager?.addView(panel, params)
        } catch (_: Exception) {
            overlay = null
        }
    }

    private fun renderExpandedPanel() {
        val panel = overlay ?: return
        expanded = true
        movementHandler.removeCallbacks(movementRunnable)
        panel.removeAllViews()
        panel.setPadding(dp(12), dp(10), dp(12), dp(10))
        (panel.layoutParams as? WindowManager.LayoutParams)?.let { params ->
            params.width = dp(320)
            params.height = WindowManager.LayoutParams.WRAP_CONTENT
            try { windowManager?.updateViewLayout(panel, params) } catch (_: Exception) { }
        }
        panel.addView(TextView(this).apply {
            text = "${RobotPreferences.name(this@AssistantAccessibilityService)}   •   Type a command"
            textSize = 14f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setTextColor(Color.rgb(96, 165, 250))
        })
        commandField = EditText(this).apply {
            hint = "e.g. plan with AI organize my day"
            textSize = 14f
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            setSingleLine(true)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        panel.addView(commandField)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(Button(this).apply {
            text = "Run"
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(59, 130, 246))
            setTextColor(Color.WHITE)
            setOnClickListener {
                val raw = commandField?.text?.toString().orEmpty().trim()
                runCommandFromOverlay(raw)
            }
        }, LinearLayout.LayoutParams(0, dp(44), 1f))
        actions.addView(Button(this).apply {
            text = "Speak"
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(19, 42, 72))
            setTextColor(Color.WHITE)
            setOnClickListener {
                try {
                    startActivity(Intent(this@AssistantAccessibilityService, VoiceCommandActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) {
                    responseLabel?.text = "Couldn't start voice input. Try using the assistant app screen."
                }
            }
        }, LinearLayout.LayoutParams(0, dp(44), 1f))
        actions.addView(Button(this).apply {
            text = "STOP"
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(185, 28, 28))
            setTextColor(Color.WHITE)
            setOnClickListener {
                AgentSafetyController.setAutonomyEnabled(this@AssistantAccessibilityService, false)
                stopAllTasks()
                refreshSafetyNotification()
            }
        }, LinearLayout.LayoutParams(0, dp(44), 1f))
        actions.addView(Button(this).apply {
            text = "Minimize"
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(19, 42, 72))
            setTextColor(Color.WHITE)
            setOnClickListener { renderCollapsedPanel() }
        }, LinearLayout.LayoutParams(0, dp(44), 1f))
        actions.addView(Button(this).apply {
            text = "Robot"
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(19, 42, 72))
            setTextColor(Color.WHITE)
            setOnClickListener { openRobotSettings() }
        }, LinearLayout.LayoutParams(0, dp(44), 1f))
        panel.addView(actions)
        responseLabel = TextView(this).apply {
            text = "Commands run only when you press Run. Sensitive actions need your confirmation."
            textSize = 12f
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
            setTextColor(Color.WHITE)
            setPadding(0, dp(4), 0, 0)
        }
        panel.addView(responseLabel)
        updateOverlayFlags(focusable = true)
    }

    private fun renderCollapsedPanel() {
        val panel = overlay ?: return
        expanded = false
        movementHandler.removeCallbacks(movementRunnable)
        panel.removeAllViews()
        panel.setPadding(0, 0, 0, 0)
        (panel.layoutParams as? WindowManager.LayoutParams)?.let { params ->
            params.width = dp(60)
            params.height = dp(60)
            try { windowManager?.updateViewLayout(panel, params) } catch (_: Exception) { }
        }
        robotFace = RobotFaceView(this).apply {
            setOnClickListener { renderExpandedPanel() }
            setOnTouchListener(object : android.view.View.OnTouchListener {
                private var downRawX = 0f
                private var downRawY = 0f
                private var startX = 0
                private var startY = 0
                private var moved = false

                override fun onTouch(view: android.view.View, event: MotionEvent): Boolean {
                    val params = panel.layoutParams as? WindowManager.LayoutParams ?: return false
                    when (event.action) {
                        MotionEvent.ACTION_DOWN -> {
                            downRawX = event.rawX
                            downRawY = event.rawY
                            startX = params.x
                            startY = params.y
                            moved = false
                            return true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = (event.rawX - downRawX).toInt()
                            val dy = (event.rawY - downRawY).toInt()
                            if (kotlin.math.abs(dx) > dp(6) || kotlin.math.abs(dy) > dp(6)) moved = true
                            if (moved) {
                                val maxX = (resources.displayMetrics.widthPixels - dp(60)).coerceAtLeast(0)
                                val maxY = (resources.displayMetrics.heightPixels - dp(60)).coerceAtLeast(0)
                                params.x = (startX + dx).coerceIn(0, maxX)
                                params.y = (startY + dy).coerceIn(0, maxY)
                                try { windowManager?.updateViewLayout(panel, params) } catch (_: Exception) { }
                            }
                            return true
                        }
                        MotionEvent.ACTION_UP -> {
                            if (!moved) view.performClick()
                            return true
                        }
                        MotionEvent.ACTION_CANCEL -> return true
                    }
                    return false
                }
            })
        }
        panel.addView(robotFace, LinearLayout.LayoutParams(dp(60), dp(60)))
        updateOverlayFlags(focusable = false)
        refreshRobotMovement()
    }

    private fun updateOverlayFlags(focusable: Boolean) {
        val panel = overlay ?: return
        val params = panel.layoutParams as? WindowManager.LayoutParams ?: return
        params.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            (if (focusable) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        try { windowManager?.updateViewLayout(panel, params) } catch (_: Exception) { }
    }

    fun runCommandFromOverlay(raw: String): String {
        val reply = runOverlayCommand(raw)
        robotFace?.setState(when {
            reply == "Thinking…" -> RobotFaceView.State.THINKING
            reply.startsWith("Step ") && reply.contains("failed", ignoreCase = true) || reply.startsWith("Couldn't") -> RobotFaceView.State.ERROR
            reply.contains("complete", ignoreCase = true) || reply.startsWith("Tapped") -> RobotFaceView.State.SUCCESS
            else -> RobotFaceView.State.IDLE
        })
        responseLabel?.text = reply
        if (!isWhatsAppForeground()) textToSpeech?.speak(reply, TextToSpeech.QUEUE_FLUSH, null, "assistant-reply")
        return reply
    }

    private fun runOverlayCommand(raw: String): String {
        val cmd = AssistantCommandRouter.parse(raw)
        if (cmd.action == "empty") return "Type a command first."
        return when (cmd.action) {
            "help" -> "Try parallel: task one || task two, AI task plans, WhatsApp drafts, reminders, memory, opening apps, and visible screen actions."
            "open_app" -> launchApp(cmd.argument)
            "open_url" -> openUrl(cmd.argument)
            "back" -> if (goBack()) "Back action sent." else "Back action failed."
            "home" -> if (goHome()) "Home action sent." else "Home action failed."
            "search" -> {
                if (cmd.argument.isBlank()) "What would you like me to search for?"
                else {
                    SearchPreferences.search(this, cmd.argument) { query ->
                        val intent = Intent(this, MainActivity::class.java)
                            .setAction("com.michael.myandroidai.ACTION_SEARCH")
                            .putExtra("search_query", query)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        startActivity(intent)
                    }
                    "Searching for: ${cmd.argument}"
                }
            }
            "settings" -> openSettings(false)
            "robot_settings" -> { openRobotSettings(); "Opening robot settings." }
            "robot_stay" -> {
                RobotPreferences.setAutoMove(this, false)
                refreshRobotMovement()
                "I'll stay right here."
            }
            "robot_move" -> {
                RobotPreferences.setAutoMove(this, true)
                refreshRobotMovement()
                "I'll move gently around the screen. Say stay to stop."
            }
            "robot_name" -> "My name is ${RobotPreferences.name(this)}."
            "parallel_tasks" -> {
                val tasks = AssistantCommandRouter.splitParallelTasks(cmd.argument, maxTasks = 20)
                if (tasks.isEmpty()) {
                    "Use: parallel: task one || task two || task three"
                } else if (!AiEngineRouter.canHandle(this)) {
                    "No API key configured. Open My Android AI and tap Configure AI first."
                } else {
                    ParallelTaskRunner.run(this, tasks) { update, finished ->
                        responseLabel?.post {
                            responseLabel?.text = update
                            if (finished) if (!isWhatsAppForeground()) textToSpeech?.speak("Your parallel tasks have finished. Check the results in the assistant panel.", TextToSpeech.QUEUE_ADD, null, "parallel-tasks-finished")
                        }
                    }
                    "Starting ${tasks.size.coerceAtMost(ParallelTaskRunner.MAX_CONCURRENT_TASKS)} parallel AI tasks…"
                }
            }
            "accessibility_settings" -> openSettings(true)
            "tap_text" -> requestVisibleTap(cmd.argument)
            "tap_ordinal" -> {
                val parts = cmd.argument.split("|", limit = 2)
                val ordinal = when (parts.firstOrNull()) { "first" -> 1; "second" -> 2; "third" -> 3; "fourth" -> 4; "fifth" -> 5; else -> 0 }
                val label = parts.getOrNull(1).orEmpty()
                if (SensitiveActionGuard.requiresConfirmation(label)) {
                    stageSensitiveTap(label)
                    planAwaitingConfirmation = taskPlanRunning
                    "That selection may submit or change something important. Review the screen and say confirm action, or cancel action."
                } else if (clickVisibleOrdinal(label, ordinal)) "Selected the " + ordinal + " matching " + label + " result."
                else if (pendingSensitiveTap != null) "That result may perform a sensitive action. Review it and say confirm action, or cancel action."
                else "Couldn't find the requested matching result on this screen."
            }
            "swipe" -> if (swipeScreen(cmd.argument)) "Swiping " + cmd.argument + "." else "Couldn't dispatch that swipe. Check Accessibility control."
            "scroll" -> {
                val parts = cmd.argument.split("|")
                val direction = parts.getOrNull(0).orEmpty()
                val count = parts.getOrNull(1)?.toIntOrNull() ?: 1
                if (scrollScreen(direction, count)) "Scrolling " + direction + " " + count + " time(s)." else "Couldn't scroll this screen."
            }
            "confirm_action" -> {
                val confirmation = confirmPendingVisibleTap()
                if (confirmation.startsWith("Confirmed.") && planAwaitingConfirmation) {
                    planAwaitingConfirmation = false
                    val plan = AssistantTaskPlanner.load(this)
                    if (plan != null) {
                        AgentSafetyController.noteProgress()
                        val updated = AssistantTaskPlanner.advance(this, plan)
                        if (updated.nextIndex >= updated.actions.size) {
                            taskPlanRunning = false
                            AssistantTaskPlanner.clear(this)
                            movementHandler.postDelayed({ updatePlanStatus("All ${updated.actions.size} steps completed.") }, 500L)
                        } else {
                            movementHandler.postDelayed({ startOverlayTaskPlan() }, 800L)
                        }
                    }
                }
                confirmation
            }
            "cancel_action" -> {
                pendingSensitiveTap = null
                planAwaitingConfirmation = false
                "Cancelled the pending screen action. The task plan remains paused."
            }
            "type_text" -> if (setFocusedText(cmd.argument)) "Typed into the focused field." else "Couldn't find a focused text field. Tap the destination field first."
            "read_screen" -> visibleTextSnapshot().take(25).joinToString("\n").ifBlank { "No visible text found." }
            "time" -> "Time: " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
            "date" -> "Date: " + DateFormat.getDateInstance(DateFormat.FULL).format(Date())
            "battery" -> {
                val bm = getSystemService(BATTERY_SERVICE) as BatteryManager
                val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                if (level in 0..100) "Battery: $level%" else "Battery level unavailable."
            }
            "greeting_enable" -> {
                DailyGreetingPreferences.setEnabled(this, true)
                "Daily greeting enabled. Allow My Android AI notifications in Android Settings if they are currently blocked."
            }
            "greeting_disable" -> {
                DailyGreetingPreferences.setEnabled(this, false)
                "Daily greeting disabled."
            }
            "greeting_status" -> if (DailyGreetingPreferences.isEnabled(this)) {
                "Daily greeting is enabled."
            } else {
                "Daily greeting is disabled. Say “enable daily greeting” to turn it on."
            }
            "whatsapp_save_contact" -> saveWhatsAppTarget(cmd.argument, "contact")
            "whatsapp_save_group" -> saveWhatsAppTarget(cmd.argument, "group")
            "whatsapp_list_targets" -> listWhatsAppTargets()
            "whatsapp_forget_target" -> forgetWhatsAppTarget(cmd.argument)
            "whatsapp_open_saved_target" -> openSavedWhatsAppTarget(cmd.argument)
            "whatsapp_open_chat" -> openWhatsAppChat(cmd.argument)
            "whatsapp_read_chat" -> readWhatsAppChat()
            "whatsapp_suggest_reply" -> suggestWhatsAppReply()
            "whatsapp_prepare_reply" -> prepareWhatsAppReply(cmd.argument)
            "whatsapp_confirm_send" -> "For safety, Jarvis cannot send messages. Review the draft and tap Send yourself."
            "whatsapp_cancel_send" -> { clearPendingWhatsAppSend(); "Discarded the prepared WhatsApp reply." }
            "whatsapp_draft" -> draftWhatsAppMessage(cmd.argument)
            "plan_ai" -> if (!AiEngineRouter.canHandle(this)) {
                "No AI provider is configured. Configure your active provider first."
            } else {
                requestOverlayAiPlan(cmd.argument)
                "Building a safe AI plan. Review it before confirming."
            }
            "phone_task" -> if (!AiEngineRouter.canHandle(this)) {
                "No AI provider is configured. Configure your active provider first."
            } else {
                requestOverlayAiPlan(cmd.argument, autoExecute = true)
                "Understanding your phone task. I'll start the safe steps automatically."
            }
            "plan_create" -> createOverlayTaskPlan(cmd.argument)
            "plan_show" -> showOverlayTaskPlan()
            "plan_confirm", "plan_next" -> startOverlayTaskPlan()
            "plan_cancel" -> {
                taskPlanRunning = false
                planAwaitingConfirmation = false
                pendingSensitiveTap = null
                taskPlanRunId++
                AssistantTaskPlanner.clear(this)
                "Cancelled the pending plan."
            }
            "remember" -> if (AssistantMemoryStore.remember(this, cmd.argument)) "Saved locally: ${cmd.argument}" else "Couldn't save an empty memory."
            "memory_list" -> AssistantMemoryStore.recall(this).ifEmpty { listOf("No saved memories.") }.joinToString("\n")
            "memory_search" -> AssistantMemoryStore.recall(this, cmd.argument).ifEmpty { listOf("No matching memories.") }.joinToString("\n")
            "memory_forget" -> "Removed ${AssistantMemoryStore.forget(this, cmd.argument)} matching memory item(s)."
            "memory_clear" -> { AssistantMemoryStore.clear(this); "Saved memory cleared from this device." }
            "reminder_create" -> createOverlayReminder(cmd.argument)
            "reminder_daily_create" -> createOverlayReminder(cmd.argument, 24L * 60L * 60L * 1000L)
            "reminder_weekly_create" -> createOverlayReminder(cmd.argument, 7L * 24L * 60L * 60L * 1000L)
            "reminder_list" -> ReminderScheduler.pending(this).ifEmpty { emptyList() }.joinToString("\n") {
                (if (it.triggerAt <= System.currentTimeMillis()) "OVERDUE • " else "") +
                    "${it.title} — " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it.triggerAt)) +
                    (if (it.repeatIntervalMillis == 24L * 60L * 60L * 1000L) " (daily)" else if (it.repeatIntervalMillis == 7L * 24L * 60L * 60L * 1000L) " (weekly)" else "")
            }.ifBlank { "No pending reminders." }
            "reminder_cancel" -> {
                val match = ReminderScheduler.pending(this).firstOrNull {
                    it.id.startsWith(cmd.argument, true) || it.title.contains(cmd.argument, true)
                }
                if (match != null && ReminderScheduler.cancel(this, match.id)) "Cancelled ${match.title}."
                else "No matching pending reminder found."
            }
            "reminder_snooze" -> {
                val match = Regex("^(.+?) for (\\d+) minutes?$", RegexOption.IGNORE_CASE).matchEntire(cmd.argument.trim())
                if (match == null) "Use: snooze reminder <name or ID> for 10 minutes."
                else {
                    val query = match.groupValues[1].trim()
                    val minutes = match.groupValues[2].toLongOrNull() ?: 0L
                    val item = ReminderScheduler.pending(this).firstOrNull {
                        it.id.startsWith(query, true) || it.title.contains(query, true)
                    }
                    if (minutes !in 1..60L * 24L * 30L) "Choose a snooze from 1 minute up to 30 days."
                    else if (item == null) "No matching pending reminder found."
                    else ReminderScheduler.snooze(this, item.id, minutes)?.let { "Snoozed ${it.title} for $minutes minutes." }
                        ?: "Couldn't snooze that reminder."
                }
            }
            "stop" -> { renderCollapsedPanel(); "Assistant minimized." }
            else -> {
                if (!AiEngineRouter.canHandle(this)) {
                    "No AI key configured. Open My Android AI and tap Configure AI first."
                } else {
                    AiEngineRouter.ask(this, cmd.argument) { result ->
                        val answer = result.getOrElse { "AI request failed: ${it.message ?: "unknown error"}" }
                        responseLabel?.post {
                            responseLabel?.text = answer
                            robotFace?.setState(if (result.isSuccess) RobotFaceView.State.SPEAKING else RobotFaceView.State.ERROR)
                            if (!isWhatsAppForeground()) textToSpeech?.speak(answer, TextToSpeech.QUEUE_FLUSH, null, "assistant-ai-reply")
                        }
                    }
                    "Thinking…"
                }
            }
        }
    }

    private fun saveWhatsAppTarget(rawName: String, kind: String): String {
        val name = rawName.trim()
        if (name.length !in 2..80) return "Provide a valid contact or group name."
        val saved = WhatsAppTargetStore.save(this, name, kind)
        return if (saved) "Saved $kind “$name” on this device. Say “list saved WhatsApp chats” to view your list."
        else "I couldn't save that conversation label. Check the name and available device storage."
    }

    private fun listWhatsAppTargets(): String {
        val targets = WhatsAppTargetStore.list(this)
        if (targets.isEmpty()) return "Your saved WhatsApp list is empty. Say “save WhatsApp contact Daniel” or “save WhatsApp group Study Group”."
        return "Saved WhatsApp conversations:\n" + targets.joinToString("\n") { "• ${it.kind}: ${it.name}" }
    }

    private fun forgetWhatsAppTarget(rawName: String): String {
        val name = rawName.trim()
        if (name.isBlank()) return "Tell me the saved contact or group name to remove."
        return if (WhatsAppTargetStore.remove(this, name)) "Removed “$name” from your saved WhatsApp list."
        else "I couldn't find “$name” in your saved WhatsApp list."
    }

    private fun openSavedWhatsAppTarget(rawName: String): String {
        val name = rawName.trim()
        val target = WhatsAppTargetStore.find(this, name)
            ?: return "“$name” isn't saved. Say “list saved WhatsApp chats” to see saved names."
        return openWhatsAppChat(target.name)
    }

    /**
     * User-initiated WhatsApp UI workflow. This reads only the currently visible
     * accessibility tree; it does not subscribe to message events or inspect app storage.
     */
    fun openWhatsAppConversationFromUi(target: String): String = openWhatsAppChat(target)

    private fun openWhatsAppChat(target: String): String {
        val cleanTarget = target.trim()
        if (cleanTarget.length !in 2..80) return "Give me the exact WhatsApp contact or group name."
        // A staged reply must never survive a navigation attempt to another conversation.
        clearPendingWhatsAppSend()
        val launchResult = launchApp("WhatsApp")
        if (!launchResult.startsWith("Opening")) return launchResult

        responseLabel?.text = "Opening WhatsApp and locating $cleanTarget…"
        movementHandler.postDelayed({
            if (!isWhatsAppForeground()) {
                responseLabel?.post { responseLabel?.text = "WhatsApp did not become active. Nothing was selected." }
                return@postDelayed
            }
            val searchOpened = clickVisibleText("Search")
            if (!searchOpened) {
                responseLabel?.post { responseLabel?.text = "I couldn't locate WhatsApp's Search control. Open the chat list and try again." }
                return@postDelayed
            }
            movementHandler.postDelayed({
                if (!isWhatsAppForeground() || !setFocusedText(cleanTarget)) {
                    responseLabel?.post { responseLabel?.text = "Search opened, but I couldn't safely enter the chat name. Tap WhatsApp's search field and retry." }
                    return@postDelayed
                }
                movementHandler.postDelayed({
                    val opened = clickExactVisibleText(cleanTarget)
                    responseLabel?.post {
                        responseLabel?.text = if (opened) {
                            clearPendingWhatsAppSend()
                            "Opened the exact matching conversation: $cleanTarget. Say “read current WhatsApp chat” to inspect the visible messages."
                        } else {
                            "I couldn't find one exact result named $cleanTarget. Nothing was opened; check the search results manually."
                        }
                    }
                }, 900L)
            }, 450L)
        }, 1400L)
        return "WhatsApp is opening. I'll search for the exact conversation name."
    }

    private fun readWhatsAppChat(): String {
        if (!isWhatsAppForeground()) return "Open the intended WhatsApp conversation first."
        val lines = visibleTextSnapshot().filter { it.isNotBlank() }.takeLast(45)
        if (lines.isEmpty()) return "WhatsApp is open, but Android exposes no readable message text on this screen."
        return "Visible WhatsApp screen (not chat history):\n" + lines.joinToString("\n")
    }

    private fun suggestWhatsAppReply(): String {
        if (!isWhatsAppForeground()) return "Open the intended WhatsApp conversation first."
        val approvalProblem = currentWhatsAppApprovalProblem()
        if (approvalProblem != null) return approvalProblem
        if (!AiEngineRouter.canUseRemote(this)) return "Configure a remote AI engine and enable the AI API option before sending visible chat text for a reply suggestion."
        val visible = visibleTextSnapshot().takeLast(45).joinToString("\n").take(6000)
        if (visible.isBlank()) return "I can't read message text from the current WhatsApp screen."
        val prompt = WhatsAppReplyPromptPolicy.buildPrompt(
            "Visible current WhatsApp conversation (latest screen only):\n$visible"
        )
        AiEngineRouter.ask(this, prompt) { result ->
            val answer = result.getOrElse { "Reply suggestion failed: ${it.message ?: "unknown error"}" }
            responseLabel?.post {
                responseLabel?.text = if (answer.trim() == "NEEDS_OWNER_REVIEW") {
                    "This conversation needs your judgment. I won't draft or send a reply automatically."
                } else {
                    "Suggested reply (review before use):\n$answer\n\nTo place it in the chat, say: prepare WhatsApp reply <text>"
                }
            }
        }
        return "Reading the approved conversation's visible messages and preparing a reply suggestion…"
    }

    /**
     * AI reply generation is limited to a uniquely identifiable, owner-approved target.
     * Group permission is separate from campaign opt-in; contacts use the existing
     * contact allowlist. The visible title must exactly match a saved directory label.
     */
    private fun currentWhatsAppApprovalProblem(): String? {
        if (!WhatsAppAutonomyPreferences.isAutonomyEnabled(this)) {
            return "WhatsApp AI assistance is disabled. Enable its master switch before requesting a reply."
        }
        val visibleHeader = visibleTextSnapshot().take(25)
            .map { it.trim() }
            .filter { it.isNotBlank() }
        val targets = WhatsAppTargetStore.list(this)
        val groups = targets.filter { target ->
            target.kind == "group" && visibleHeader.any { it.equals(target.name, ignoreCase = true) }
        }
        if (groups.size > 1) return "I couldn't uniquely identify the active group. No conversation text was sent to AI."
        if (groups.size == 1) {
            val group = groups.single()
            return if (WhatsAppGroupAssistantPreferences.repliesEnabled(this, group.name)) null
            else "Group reply assistance is not approved for \"${group.name}\". Approve its reply mode first."
        }
        val contacts = targets.filter { target ->
            target.kind == "contact" && visibleHeader.any { it.equals(target.name, ignoreCase = true) }
        }
        if (contacts.size != 1) {
            return "I couldn't verify one exact saved contact or approved group from the visible chat title. No conversation text was sent to AI."
        }
        val contact = contacts.single()
        return if (WhatsAppAutonomyPreferences.isTargetAllowed(this, contact.name, isGroup = false)) null
        else "AI assistance is not approved for \"${contact.name}\". Approve this contact first."
    }

    private fun prepareWhatsAppReply(message: String): String {
        val clean = message.trim()
        if (!isWhatsAppForeground()) return "Open the intended WhatsApp chat before preparing a reply."
        val approvalProblem = currentWhatsAppApprovalProblem()
        if (approvalProblem != null) return approvalProblem
        if (clean.isBlank() || clean.length > 2000) return "Provide a reply between 1 and 2,000 characters."
        if (!setWhatsAppComposerText(clean)) return "Tap WhatsApp's message composer first. I only type when the focused field is identified as the message composer."
        val fingerprint = currentWhatsAppScreenFingerprint(clean)
        if (fingerprint == null) {
            clearPendingWhatsAppSend()
            return "The reply is drafted, but I couldn't verify the active conversation screen. Nothing was sent; review and send manually."
        }
        pendingWhatsAppMessage = clean
        pendingWhatsAppScreenFingerprint = fingerprint
        return "Reply placed in the focused WhatsApp composer. Review the recipient and message. Nothing has been sent. Review the recipient and tap Send yourself when ready."
    }

    private fun confirmWhatsAppSend(): String {
        clearPendingWhatsAppSend()
        return "Sending is disabled. Review the WhatsApp draft and tap Send yourself."
    }

    private fun clearPendingWhatsAppSend() {
        pendingWhatsAppMessage = null
        pendingWhatsAppScreenFingerprint = null
    }

    private fun currentWhatsAppScreenFingerprint(excludingMessage: String): String? {
        if (!isWhatsAppForeground()) return null
        val visible = visibleTextSnapshot()
            .map { it.trim() }
            .filter { it.isNotBlank() && it != excludingMessage && !it.equals("send", ignoreCase = true) }
        if (visible.isEmpty()) return null
        val screenText = visible.joinToString("\u001F")
        return java.security.MessageDigest.getInstance("SHA-256")
            .digest(screenText.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte) }
    }

    private fun isWhatsAppComposer(node: AccessibilityNodeInfo): Boolean {
        val hints = listOfNotNull(
            node.hintText?.toString(),
            node.contentDescription?.toString(),
            node.viewIdResourceName
        ).joinToString(" ").lowercase(Locale.ROOT)
        return hints.contains("message") || hints.contains("entry")
    }

    private fun isPreparedMessageStillInComposer(message: String): Boolean {
        val root = foregroundAppRoot() ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: run {
            root.recycle()
            return false
        }
        return try {
            isWhatsAppComposer(focused) && focused.text?.toString() == message
        } finally {
            focused.recycle()
            root.recycle()
        }
    }

    private fun setWhatsAppComposerText(value: String): Boolean {
        if (!canAct("type_text") || value.length > 500 ||
            Regex("(?i)\\b(otp|verification code|one-time code|password)\\b|\\b\\d{4,8}\\b").containsMatchIn(value)
        ) return false
        val root = foregroundAppRoot() ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: run {
            root.recycle()
            return false
        }
        return try {
            if (!isWhatsAppComposer(focused) || AgentScreenReader.isPasswordOrCodeField(focused)) return false
            if (!AgentSafetyController.isActionStillAllowed(this, foregroundPackageName())) return false
            val args = android.os.Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
            }
            val changed = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (changed) lastAgentDispatchAt = SystemClock.elapsedRealtime()
            changed
        } finally {
            focused.recycle()
            root.recycle()
        }
    }

    private fun clickExactVisibleText(label: String): Boolean {
        val clean = label.trim().lowercase(Locale.ROOT)
        if (!canAct("tap_text") || SensitiveActionGuard.mustBePerformedByOwner(clean)) return false
        if (SensitiveActionGuard.requiresConfirmation(clean)) {
            stageSensitiveTap(clean)
            return false
        }
        val root = foregroundAppRoot() ?: return false
        return try {
            val candidates = mutableSetOf<String>()
            collectExactClickableCandidateKeys(root, clean, candidates)
            if (candidates.size != 1) return false
            findExactAndClick(root, clean)
        } finally {
            root.recycle()
        }
    }

    private fun collectExactClickableCandidateKeys(
        node: AccessibilityNodeInfo,
        target: String,
        keys: MutableSet<String>
    ) {
        val labels = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
            .map { it.trim().lowercase(Locale.ROOT) }
        if (!AgentScreenReader.isPasswordOrCodeField(node) && target in labels) {
            val candidate = if (node.isClickable) node else node.parent
            if (candidate != null) {
                try {
                    if (candidate.isClickable && !AgentScreenReader.isPasswordOrCodeField(candidate)) {
                        val bounds = android.graphics.Rect()
                        candidate.getBoundsInScreen(bounds)
                        keys.add("${bounds.flattenToString()}|${candidate.viewIdResourceName.orEmpty()}|${candidate.className}")
                    }
                } finally {
                    if (candidate !== node) candidate.recycle()
                }
            }
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            try {
                collectExactClickableCandidateKeys(child, target, keys)
            } finally {
                child.recycle()
            }
        }
    }

    private fun findExactAndClick(node: AccessibilityNodeInfo, target: String): Boolean {
        val labels = listOfNotNull(node.text?.toString(), node.contentDescription?.toString())
            .map { it.trim().lowercase(Locale.ROOT) }
        if (!AgentScreenReader.isPasswordOrCodeField(node) && target in labels) {
            if (node.isClickable && !SensitiveActionGuard.mustBePerformedByOwner(target) &&
                AgentSafetyController.isActionStillAllowed(this, foregroundPackageName()) &&
                node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            ) {
                lastAgentDispatchAt = SystemClock.elapsedRealtime()
                return true
            }
            val parent = node.parent
            if (parent != null) {
                val clicked = parent.isClickable && !SensitiveActionGuard.mustBePerformedByOwner(target) &&
                    AgentSafetyController.isActionStillAllowed(this, foregroundPackageName()) &&
                    parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                parent.recycle()
                if (clicked) { lastAgentDispatchAt = SystemClock.elapsedRealtime(); return true }
            }
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val clicked = findExactAndClick(child, target)
            child.recycle()
            if (clicked) return true
        }
        return false
    }

    private fun draftWhatsAppMessage(message: String): String {
        if (message.isBlank()) return "Tell me what message to draft."
        if (!canAct("open_app", "com.whatsapp")) return "WhatsApp draft blocked by autonomy or protected-app policy."
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, message)
            setPackage("com.whatsapp")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            if (intent.resolveActivity(packageManager) == null) "WhatsApp isn't installed or can't receive a message draft."
            else {
                if (!AgentSafetyController.isActionStillAllowed(this, "com.whatsapp")) return "WhatsApp draft blocked by the current safety state."
                startActivity(intent)
                "WhatsApp opened with your message drafted. Choose the recipient and tap Send yourself after reviewing it."
            }
        } catch (_: Exception) { "I couldn't open WhatsApp to draft that message." }
    }

    private fun describeOverlayPlanAction(step: PlannedAction): String = when (step.action) {
        "open_app" -> "Open app: ${step.argument}"
        "open_url" -> "Open website: ${step.argument}"
        "time" -> "Tell the current time"
        "date" -> "Tell today's date"
        "battery" -> "Check battery level"
        "reminder_create" -> "Create reminder: ${step.argument}"
        "tap_text" -> "Tap visible control: ${step.argument}"
        "tap_ordinal" -> "Select visible result: ${step.argument}"
        "type_text" -> "Enter text in the focused field"
        "swipe" -> "Swipe ${step.argument}"
        "scroll" -> "Scroll ${step.argument}"
        else -> "Unsupported action"
    }

    private fun createOverlayTaskPlan(request: String): String {
        val plan = AssistantTaskPlanner.create(request)
            ?: return "I couldn't create that safe plan. Join simple allowed steps with “then”."
        taskPlanRunning = false
        AgentSafetyController.cancelTask()
        publishSafetyNotification()
        planAwaitingConfirmation = false
        pendingSensitiveTap = null
        pendingSensitivePackage = null
        pendingSensitiveFingerprint = null
        pendingSensitiveNodeFingerprint = null
        pendingSensitiveExpiresAt = 0L
        taskPlanRunId++
        AssistantTaskPlanner.save(this, plan)
        return "Plan preview:\n" + plan.actions.mapIndexed { index, step ->
            "${index + 1}. " + describeOverlayPlanAction(step)
        }.joinToString("\n") + "\nNothing has run. Say “confirm plan” to start."
    }

    private fun showOverlayTaskPlan(): String {
        val plan = AssistantTaskPlanner.load(this) ?: return "There is no pending plan."
        if (plan.nextIndex >= plan.actions.size) return "That plan is complete."
        return "Pending plan:\n" + plan.actions.mapIndexed { index, step ->
            (if (index == plan.nextIndex) "→ " else "  ") + "${index + 1}. " + describeOverlayPlanAction(step)
        }.joinToString("\n")
    }

    private fun requestOverlayAiPlan(request: String, autoExecute: Boolean = false) {
        taskPlanRunning = false
        AgentSafetyController.cancelTask()
        planAwaitingConfirmation = false
        pendingSensitiveTap = null
        taskPlanRunId++
        val planningRequestId = taskPlanRunId
        if (!AiEngineRouter.canHandle(this)) {
            responseLabel?.text = "Configure an AI provider in My Android AI first."
            return
        }
        val prompt = """
            Convert the user's request into JSON only: {"steps":[{"action":"open_app","argument":"WhatsApp"}]}.
            Allowed actions: open_app, open_url, time, date, battery, reminder_create, tap_text, tap_ordinal, type_text, swipe, scroll.
            Use empty argument for time/date/battery. Swipe argument must be left/right/up/down. Scroll argument format: down|2 or up|1.
            Tap actions must refer to visible screen labels; ordinal format: second|video. Type only into the currently focused field.
            For app tasks, create ordered steps such as open_app YouTube, tap_text Search, type_text <query>, tap_ordinal second|video.
            Never plan payments, purchases, deletion, or sending/submitting messages. Sensitive visible controls must still ask for confirmation.
            Do not invent buttons or assume an app's layout. If the next screen is unpredictable, stop at the last verified step.
            If ambiguous or unsupported, return {"steps":[]}. Maximum 8 steps.
            Request: $request
        """.trimIndent()
        AiEngineRouter.ask(this, prompt) { result ->
            val plan = result.getOrNull()?.let { AssistantTaskPlanner.fromAiJson(request, it) }
            responseLabel?.post {
                if (planningRequestId != taskPlanRunId) return@post
                val reply = if (plan == null) {
                    "I couldn't create a valid safe plan. Make the request more specific."
                } else {
                    taskPlanRunning = false
                    taskPlanRunId++
                    AssistantTaskPlanner.save(this, plan)
                    if (autoExecute) {
                        movementHandler.postDelayed({ startOverlayTaskPlan() }, 350L)
                        "I understood the task. Starting the safe steps now. Say “cancel plan” to stop."
                    } else {
                        "AI plan preview:\n" + plan.actions.mapIndexed { index, step ->
                            "${index + 1}. " + describeOverlayPlanAction(step)
                        }.joinToString("\n") + "\nNothing has run. Say “confirm plan” to start."
                    }
                }
                responseLabel?.text = reply
                if (!isWhatsAppForeground()) textToSpeech?.speak(reply, TextToSpeech.QUEUE_FLUSH, null, "assistant-plan-preview")
            }
        }
    }

    private fun startOverlayTaskPlan(): String {
        val plan = AssistantTaskPlanner.load(this) ?: return "There is no pending plan."
        if (plan.nextIndex >= plan.actions.size) {
            AssistantTaskPlanner.clear(this)
            return "That plan is already complete."
        }
        if (taskPlanRunning) return "Jarvis is already executing this plan."
        if (!AgentSafetyController.beginTask(this)) return "Autonomy is OFF. Enable it in Phone Control Center before starting a task."
        taskPlanRunning = true
        publishSafetyNotification()
        val runId = ++taskPlanRunId
        movementHandler.postDelayed({ executeNextOverlayPlanStep(runId) }, 180L)
        return "Starting your plan. I'll perform each step and check the screen before continuing."
    }

    private fun executeNextOverlayPlanStep(runId: Int) {
        if (!taskPlanRunning || runId != taskPlanRunId) return
        if (!AgentSafetyController.isAutonomyEnabled(this)) { stopAllTasks(); updatePlanStatus("Stopped: autonomy is disabled."); return }
        val plan = AssistantTaskPlanner.load(this)
        if (plan == null || plan.nextIndex >= plan.actions.size) {
            taskPlanRunning = false
            publishSafetyNotification()
            AssistantTaskPlanner.clear(this)
            updatePlanStatus("Your task is complete.")
            return
        }

        val step = plan.actions[plan.nextIndex]
        val beforeText = visibleTextSnapshot()
        val beforePackage = foregroundAppRoot()?.packageName?.toString()
        val beforeUiChangeAt = lastAppUiChangeAt
        val result = when (step.action) {
            "open_app" -> launchApp(step.argument)
            "open_url" -> openUrl(step.argument)
            "time" -> "Time: " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date())
            "date" -> "Date: " + DateFormat.getDateInstance(DateFormat.FULL).format(Date())
            "battery" -> {
                val manager = getSystemService(BATTERY_SERVICE) as BatteryManager
                val level = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                if (level in 0..100) "Battery: $level%" else "Battery level unavailable."
            }
            "reminder_create" -> createOverlayReminder(step.argument)
            "tap_text" -> requestVisibleTap(step.argument)
            "tap_ordinal" -> {
                val parts = step.argument.split("|", limit = 2)
                val ordinal = when (parts.firstOrNull()) { "first" -> 1; "second" -> 2; "third" -> 3; "fourth" -> 4; "fifth" -> 5; else -> 0 }
                val label = parts.getOrNull(1).orEmpty()
                if (SensitiveActionGuard.requiresConfirmation(label)) {
                    stageSensitiveTap(label)
                    planAwaitingConfirmation = taskPlanRunning
                    "This selection needs confirmation."
                } else if (clickVisibleOrdinal(label, ordinal)) "Selected the requested result."
                else if (pendingSensitiveTap != null) "This result needs confirmation."
                else "Couldn't find the requested visible result."
            }
            "type_text" -> if (setFocusedText(step.argument)) "Entered text in the focused field." else "Couldn't find a focused text field."
            "swipe" -> if (swipeScreen(step.argument)) "Swipe dispatched." else "Swipe failed."
            "scroll" -> {
                val parts = step.argument.split("|")
                if (scrollScreen(parts[0], parts.getOrNull(1)?.toIntOrNull() ?: 1)) "Scroll dispatched." else "Scroll failed."
            }
            else -> "Unsupported action."
        }

        if (pendingSensitiveTap != null || result.contains("needs confirmation", true) || result.contains("review it and say confirm", true)) {
            pauseTaskPlan("Step ${plan.nextIndex + 1} needs your confirmation. Review the screen and say “confirm action” or “cancel action”.")
            return
        }

        val failed = result.startsWith("Couldn't", true) || result.contains("failed", true) ||
            result.startsWith("Use:", true) || result.startsWith("Invalid", true) ||
            result.startsWith("Choose", true) || result.startsWith("Unsupported", true)
        if (failed) {
            pauseTaskPlan("Step ${plan.nextIndex + 1} stopped: $result Fix the issue, then say “next step” to retry.")
            return
        }

        val waitMs = when (step.action) {
            "open_app", "open_url" -> 1_600L
            "scroll" -> {
                val count = step.argument.substringAfter("|", "1").toIntOrNull()?.coerceIn(1, 5) ?: 1
                700L + count * 450L
            }
            "tap_text", "tap_ordinal", "type_text", "swipe" -> 950L
            else -> 180L
        }
        movementHandler.postDelayed({
            if (!taskPlanRunning || runId != taskPlanRunId) return@postDelayed
            val afterText = visibleTextSnapshot()
            val afterPackage = foregroundAppRoot()?.packageName?.toString()
            val uiChanged = lastAppUiChangeAt > beforeUiChangeAt
            val packageChanged = beforePackage != afterPackage
            val verified = when (step.action) {
                "open_app" -> {
                    val expectedPackage = resolveAppPackage(step.argument)
                    expectedPackage != null && afterPackage == expectedPackage
                }
                "open_url" -> afterPackage != null && (packageChanged || uiChanged || beforeText != afterText)
                "tap_text", "tap_ordinal", "type_text", "swipe", "scroll" ->
                    uiChanged || packageChanged || beforeText != afterText
                else -> true
            }
            if (!verified) {
                pauseTaskPlan("I performed step ${plan.nextIndex + 1} ($result), but couldn't verify a screen change. I've paused rather than guessing. Check the phone, then say “next step” to continue.")
                return@postDelayed
            }

            val updated = AssistantTaskPlanner.advance(this, plan)
            if (updated.nextIndex >= updated.actions.size) {
                taskPlanRunning = false
                publishSafetyNotification()
                AgentSafetyController.cancelTask()
                AssistantTaskPlanner.clear(this)
                updatePlanStatus("All ${updated.actions.size} steps completed and verified.")
            } else {
                val next = updated.actions[updated.nextIndex]
                updatePlanStatus("Step ${updated.nextIndex}/${updated.actions.size} verified. Next: ${describeOverlayPlanAction(next)}")
                movementHandler.postDelayed({ executeNextOverlayPlanStep(runId) }, 550L)
            }
        }, waitMs)
    }

    private fun pauseTaskPlan(message: String) {
        taskPlanRunning = false
        publishSafetyNotification()
        if (pendingSensitiveTap == null) AgentSafetyController.cancelTask()
        planAwaitingConfirmation = pendingSensitiveTap != null
        taskPlanRunId++
        updatePlanStatus(message)
    }

    private fun updatePlanStatus(message: String) {
        responseLabel?.post {
            responseLabel?.text = message
            robotFace?.setState(if (message.contains("complete", true) || message.contains("verified", true)) {
                RobotFaceView.State.SUCCESS
            } else {
                RobotFaceView.State.IDLE
            })
            if (!isWhatsAppForeground()) textToSpeech?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "assistant-plan-status")
        }
    }

    private fun createOverlayReminder(raw: String, repeatIntervalMillis: Long = 0L): String {
        val parsed = ReminderTimeParser.parse(raw)
            ?: return "Use: remind me to <task> in 30 minutes, at 7pm, tomorrow at 7:30pm, or on 2026-12-06 at 19:00."
        val triggerAt = parsed.triggerAtMillis
        val item = ReminderScheduler.create(this, parsed.title, triggerAt, repeatIntervalMillis)
            ?: return "Couldn't create that reminder."
        ReminderScheduler.ensureChannel(this)
        val repeatText = when (repeatIntervalMillis) {
            24L * 60L * 60L * 1000L -> " Repeats daily until cancelled."
            7L * 24L * 60L * 60L * 1000L -> " Repeats weekly until cancelled."
            else -> ""
        }
        return "Reminder saved: ${item.title}.$repeatText Enable notifications for My Android AI if you haven't already."
    }

    fun refreshRobotMovement() {
        movementHandler.removeCallbacks(movementRunnable)
        if (RobotPreferences.autoMove(this) && !expanded && overlay?.isAttachedToWindow == true) {
            movementHandler.postDelayed(movementRunnable, 250L)
        }
    }

    private fun openRobotSettings() {
        val intent = Intent(this, MainActivity::class.java)
            .setAction("com.michael.myandroidai.ACTION_ROBOT_SETTINGS")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        startActivity(intent)
    }

    private fun resolveAppPackage(rawName: String): String? {
        val name = rawName.trim()
        val mapped = appPackages[name.lowercase(Locale.ROOT)]
        if (mapped != null && packageManager.getLaunchIntentForPackage(mapped) != null) return mapped
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = packageManager.queryIntentActivities(query, 0)
        val match = activities.firstOrNull {
            it.loadLabel(packageManager).toString().equals(name, true)
        } ?: activities.firstOrNull {
            it.loadLabel(packageManager).toString().contains(name, true)
        }
        return match?.activityInfo?.packageName
    }

    private fun launchApp(rawName: String): String {
        val name = rawName.trim()
        val pkg = resolveAppPackage(name) ?: return "Couldn't find an installed app named “$name”."
        if (!canAct("open_app", pkg)) return "Blocked by the autonomy, protected-app, or game safety policy."
        val launch = packageManager.getLaunchIntentForPackage(pkg)
            ?: return "Couldn't launch the installed app “$name”."
        return try {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (!AgentSafetyController.isActionStillAllowed(this, pkg)) return "Couldn't execute: safety policy changed before launch."
            startActivity(launch)
            "Opening $name."
        } catch (_: Exception) {
            "Couldn't open $name."
        }
    }

    private fun openUrl(raw: String): String {
        if (!canAct("open_url")) return "Couldn't execute: autonomy is off or this app is protected."
        val url = if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) raw else "https://$raw"
        return try {
            if (!AgentSafetyController.isActionStillAllowed(this, foregroundPackageName())) return "Couldn't execute: safety policy changed before opening the link."
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "Opening $url."
        } catch (_: Exception) { "Couldn't open $url." }
    }

    private fun openSettings(accessibility: Boolean): String {
        val action = if (accessibility) android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS else android.provider.Settings.ACTION_SETTINGS
        if (!canAct("open_settings")) return "Blocked: Settings navigation is not permitted."
        if (!AgentSafetyController.isActionStillAllowed(this, foregroundPackageName())) return "Blocked: safety state changed."
        startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return if (accessibility) "Opening Accessibility settings." else "Opening Android Settings."
    }

    private fun collectVisibleText(node: AccessibilityNodeInfo, result: MutableList<String>) {
        node.text?.toString()?.takeIf { it.isNotBlank() }?.let(result::add)
        node.contentDescription?.toString()?.takeIf { it.isNotBlank() }?.let(result::add)
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            collectVisibleText(child, result)
            child.recycle()
        }
    }

    private fun findAndAct(node: AccessibilityNodeInfo, target: String, action: Int, confirmed: Boolean = false): Boolean {
        val label = (node.text?.toString() ?: node.contentDescription?.toString())
            ?.trim()?.lowercase(Locale.ROOT)
        if (!AgentScreenReader.isPasswordOrCodeField(node) && label != null && (label == target || label.contains(target))) {
            if (!confirmed && SensitiveActionGuard.requiresConfirmation(label)) return false
            if (node.isClickable && AgentSafetyController.isActionStillAllowed(this, foregroundPackageName()) && node.performAction(action)) { lastAgentDispatchAt = SystemClock.elapsedRealtime(); return true }
            val parent = node.parent
            if (parent != null) {
                val parentLabel = (parent.text?.toString() ?: parent.contentDescription?.toString()).orEmpty()
                val succeeded = (confirmed || !SensitiveActionGuard.requiresConfirmation(parentLabel)) && parent.isClickable && AgentSafetyController.isActionStillAllowed(this, foregroundPackageName()) && parent.performAction(action)
                parent.recycle()
                if (succeeded) return true
            }
        }
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            val succeeded = findAndAct(child, target, action, confirmed)
            child.recycle()
            if (succeeded) return true
        }
        return false
    }

    private fun removeOverlay() {
        val current = overlay ?: return
        try { windowManager?.removeView(current) } catch (_: Exception) { }
        overlay = null
        commandField = null
        responseLabel = null
        robotFace = null
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
