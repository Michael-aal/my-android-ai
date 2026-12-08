package com.michael.myandroidai

import android.app.Notification
import android.app.Notification.Action
import android.service.notification.NotificationListenerService
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.StatusBarNotification

/**
 * Explicitly user-enabled notification bridge. It only handles WhatsApp notifications
 * for chat names that the owner has individually allowlisted, and replies only through
 * WhatsApp's own exposed notification RemoteInput action.
 */
class WhatsAppNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != "com.whatsapp" && sbn.packageName != "com.whatsapp.w4b") return
        if (!WhatsAppAutonomyPreferences.isAutonomyEnabled(this)) return
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val extras = sbn.notification.extras ?: return
        val conversationTitle = extras.getCharSequence("android.conversationTitle")
            ?.toString()?.trim().orEmpty()
        // Some Android/WhatsApp builds include the conversationTitle key with a null
        // value for direct chats. Treat it as a group only when the flag is set or
        // an actual non-empty conversation title is supplied.
        val isGroup = extras.getBoolean("android.isGroupConversation", false) ||
            conversationTitle.isNotBlank()
        val title = (if (isGroup) conversationTitle else null)
            ?.takeIf { it.isNotBlank() }
            ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val message = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()
        if (title.isBlank() || message.isBlank()) return
        if (Regex("(?i)^\\d+ new messages?$").matches(message)) return
        if (!isApprovedChat(title, isGroup)) return

        // Validate that WhatsApp exposes a real reply action before consuming cooldown.
        val action = findReplyAction(sbn.notification.actions) ?: return
        val apiMode = WhatsAppAutonomyPreferences.isApiEnabled(this) && AiProviderClient.hasKey(this)
        // In offline mode, ignore unsupported messages before dedupe/cooldown so a later
        // supported greeting is not suppressed by an earlier unrelated notification.
        val localReply = if (apiMode) null else WhatsAppLocalIntentEngine.reply(message) ?: return
        if (!withinChatCooldown(title)) return
        val signature = "${sbn.key}|${message.hashCode()}"
        if (!markIfNew(signature)) return

        if (WhatsAppAutonomyPreferences.isLearningEnabled(this)) {
            WhatsAppLearningStore.append(this, title, "incoming", message)
        }

        val learned = if (WhatsAppAutonomyPreferences.isLearningEnabled(this)) {
            WhatsAppLearningStore.recall(this, title)
        } else ""

        if (apiMode) {
            val prompt = WhatsAppReplyPromptPolicy.buildPrompt(message, learned)
            AiProviderClient.ask(this, prompt, includeMemories = false) { result ->
                val reply = result.getOrNull()?.let(::safeReply)
                if (reply != null && canStillReply(title, isGroup)) sendReply(action, reply, title)
            }
        } else {
            if (localReply != null && canStillReply(title, isGroup)) sendReply(action, localReply, title)
        }
    }

    private fun findReplyAction(actions: Array<Action>?): Action? =
        actions?.firstOrNull { action ->
            val hasRemoteInput = !action.remoteInputs.isNullOrEmpty()
            val label = action.title?.toString()?.lowercase().orEmpty()
            hasRemoteInput && (label.contains("reply") || label.contains("respond") || action.remoteInputs.any {
                it.label?.toString()?.contains("reply", ignoreCase = true) == true
            })
        }

    private fun safeReply(raw: String): String? {
        val clean = raw.trim().removePrefix("```").removeSuffix("```").trim()
        if (clean.isBlank() || clean.contains("NEEDS_OWNER_REVIEW", ignoreCase = true)) return null
        if (clean.length > 900) return null
        val unsafeTopics = listOf("password", "one-time password", "verification code", "OTP", "send money", "bank transfer")
        if (unsafeTopics.any { clean.contains(it, ignoreCase = true) }) return null
        return if (clean.contains("AI assistant for Michael", ignoreCase = true)) clean
        else "AI assistant for Michael: $clean"
    }

    private fun isApprovedChat(title: String, isGroup: Boolean): Boolean =
        if (isGroup) WhatsAppAutonomyPreferences.isTargetAllowed(this, title, true)
        else WhatsAppAutonomyPreferences.isTargetAllowed(this, title, false) ||
            WhatsAppAutonomyPreferences.isTargetAllowed(this, title, true)

    private fun canStillReply(title: String, isGroup: Boolean): Boolean = isApprovedChat(title, isGroup)

    private fun sendReply(action: Action, text: String, chat: String) {
        val remoteInputs = action.remoteInputs ?: return
        val fillIn = Intent()
        val results = Bundle()
        remoteInputs.firstOrNull()?.let { results.putCharSequence(it.resultKey, text) } ?: return
        RemoteInput.addResultsToIntent(remoteInputs, fillIn, results)
        try {
            action.actionIntent.send(this, 0, fillIn)
            if (WhatsAppAutonomyPreferences.isLearningEnabled(this)) {
                WhatsAppLearningStore.append(this, chat, "assistant", text)
            }
        } catch (_: Exception) {
            // WhatsApp removed the action; do not attempt UI automation as a fallback.
        }
    }

    private fun withinChatCooldown(chat: String): Boolean {
        val prefs = getSharedPreferences("whatsapp_notification_cooldowns", MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val key = chat.trim().lowercase()
        val last = prefs.getLong(key, 0L)
        if (now - last < 12_000L) return false
        prefs.edit().putLong(key, now).apply()
        return true
    }

    private fun markIfNew(signature: String): Boolean {
        val prefs = getSharedPreferences("whatsapp_notification_dedupe", MODE_PRIVATE)
        val seen = prefs.getStringSet("seen", emptySet())?.toMutableSet() ?: mutableSetOf()
        if (!seen.add(signature)) return false
        while (seen.size > 80) seen.remove(seen.first())
        prefs.edit().putStringSet("seen", seen).apply()
        return true
    }
}
