package com.michael.myandroidai

import android.view.accessibility.AccessibilityNodeInfo
import android.app.KeyguardManager
import android.os.PowerManager
import android.text.InputType
import android.view.accessibility.AccessibilityWindowInfo
import java.security.MessageDigest
import java.util.Locale

data class AgentScreenContext(
    val packageName: String?,
    val visibleText: List<String>,
    val hasInputMethodWindow: Boolean,
    val fingerprint: String
)

/** Bounded accessibility-tree reader. Sensitive app/text content is deliberately omitted. */
object AgentScreenReader {
    private val otpLike = Regex("(?i)\\b(?:otp|verification code|one[- ]time code|security code|passcode|pin|two[- ]factor|authentication code)\\b|\\b\\d{4,8}\\b|\\b(?=[a-z0-9]{4,10}\\b)(?=[a-z0-9]*[a-z])(?=[a-z0-9]*\\d)[a-z0-9]+\\b")
    private val sensitiveFieldLabel = Regex("(?i)\\b(otp|verification|one[- ]time|security code|passcode|pin|authentication code)\\b")
    private const val MAX_NODES = 80
    private const val MAX_TEXT_LENGTH = 180

    fun read(service: AssistantAccessibilityService): AgentScreenContext {
        val keyguard = service.getSystemService(android.content.Context.KEYGUARD_SERVICE) as KeyguardManager
        val power = service.getSystemService(android.content.Context.POWER_SERVICE) as PowerManager
        if (keyguard.isKeyguardLocked || !power.isInteractive) return AgentScreenContext(null, emptyList(), false, "")
        val root = service.safeForegroundRoot() ?: return AgentScreenContext(null, emptyList(), false, "")
        return try {
            val packageName = root.packageName?.toString()
            if (packageName.isNullOrBlank() || AgentSafetyController.isProtectedApp(service, packageName)) {
                return AgentScreenContext(packageName, emptyList(), hasIme(service), fingerprint(packageName.orEmpty(), emptyList()))
            }
            val values = mutableListOf<String>()
            collect(root, values, 0)
            val filtered = values.filterNot { otpLike.containsMatchIn(it) }.take(MAX_NODES)
            AgentScreenContext(packageName, filtered, hasIme(service), fingerprint(packageName, filtered))
        } finally {
            root.recycle()
        }
    }

    fun isPasswordOrCodeField(node: AccessibilityNodeInfo): Boolean {
        val variation = node.inputType and InputType.TYPE_MASK_VARIATION
        val passwordVariation = variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
            variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        val label = listOfNotNull(node.text?.toString(), node.hintText?.toString(), node.contentDescription?.toString()).joinToString(" ")
        return node.isPassword || passwordVariation || sensitiveFieldLabel.containsMatchIn(label)
    }

    private fun collect(node: AccessibilityNodeInfo, output: MutableList<String>, depth: Int) {
        if (depth > 20 || output.size >= MAX_NODES) return
        if (isPasswordOrCodeField(node)) return
        if (node.isVisibleToUser) {
            node.text?.toString()?.trim()?.takeIf { it.isNotBlank() }?.let { output.add(it.take(MAX_TEXT_LENGTH)) }
            node.contentDescription?.toString()?.trim()?.takeIf { it.isNotBlank() }?.let { output.add(it.take(MAX_TEXT_LENGTH)) }
        }
        for (index in 0 until node.childCount) {
            if (output.size >= MAX_NODES) break
            val child = node.getChild(index) ?: continue
            collect(child, output, depth + 1)
            child.recycle()
        }
    }

    private fun hasIme(service: AssistantAccessibilityService): Boolean =
        try { service.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } }
        catch (_: Exception) { false }

    private fun fingerprint(packageName: String, text: List<String>): String {
        val input = (packageName + "\u0000" + text.joinToString("\u0000")).toByteArray(Charsets.UTF_8)
        return MessageDigest.getInstance("SHA-256").digest(input)
            .take(12).joinToString("") { "%02x".format(it) }
    }
}
