package com.michael.myandroidai

import android.app.Notification
import android.app.Notification.Action
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.security.MessageDigest

/** User-enabled bridge: allowlisted WhatsApp notifications only; replies use WhatsApp RemoteInput. */
class WhatsAppNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != "com.whatsapp" && sbn.packageName != "com.whatsapp.w4b") return
        if (!WhatsAppAutonomyPreferences.isAutonomyEnabled(this)) return
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val extras = sbn.notification.extras ?: return
        val conversationTitle = extras.getCharSequence("android.conversationTitle")?.toString()?.trim().orEmpty()
        val isGroup = extras.getBoolean("android.isGroupConversation", false) || conversationTitle.isNotBlank()
        // Do not fall back to a sender title for a group whose group title is missing.
        val title = if (isGroup) conversationTitle else {
            extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        }
        val message = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()
        if (title.isBlank() || message.isBlank()) return
        if (Regex("(?i)^\\d+ new messages?$").matches(message)) return
        if (!isApprovedChat(title, isGroup)) return

        // Claim once per notification before producing either a reply or an owner alert.
        val signature = "${sbn.key}:${sha256(message)}"
        if (!claimNotificationSlot(title, isGroup, signature)) return

        if (WhatsAppNotificationPolicy.requiresOwnerReview(message)) {
            notifyOwner(title, "This message needs your review. The assistant did not reply.")
            return
        }

        val action = findReplyAction(sbn.notification.actions)
        if (action == null) {
            notifyOwner(title, "WhatsApp did not provide a supported quick-reply action. No reply was sent.")
            return
        }
        val apiMode = WhatsAppAutonomyPreferences.isApiEnabled(this) && AiProviderClient.hasKey(this)
        val localReply = if (apiMode) null else WhatsAppLocalIntentEngine.reply(message)
        if (!apiMode && localReply == null) {
            notifyOwner(title, "This message needs AI. Enable the AI API option and configure a provider key; no reply was sent.")
            return
        }

        val learningEnabled = WhatsAppAutonomyPreferences.isLearningEnabled(this)
        if (learningEnabled) WhatsAppLearningStore.append(this, title, "incoming", message)
        val learned = if (learningEnabled) WhatsAppLearningStore.recall(this, title) else ""

        if (apiMode) {
            val prompt = WhatsAppReplyPromptPolicy.buildPrompt(message, learned)
            AiProviderClient.ask(this, prompt, includeMemories = false) { result ->
                val reply = result.getOrNull()?.let(WhatsAppNotificationPolicy::validatedAiReply)
                if (reply != null &&
                    WhatsAppAutonomyPreferences.isApiEnabled(this) &&
                    AiProviderClient.hasKey(this) &&
                    canStillReply(title, isGroup)
                ) {
                    sendReply(action, reply, title, isGroup)
                } else if (canStillReply(title, isGroup)) {
                    notifyOwner(title, "AI could not produce a safe reply. Please review the chat.")
                }
            }
        } else if (localReply != null && canStillReply(title, isGroup)) {
            sendReply(action, localReply, title, isGroup)
        }
    }

    private fun findReplyAction(actions: Array<Action>?): Action? =
        actions?.firstOrNull { action ->
            val inputs = action.remoteInputs ?: return@firstOrNull false
            if (inputs.none { it.resultKey.isNotBlank() }) return@firstOrNull false
            val label = action.title?.toString()?.lowercase().orEmpty()
            label.contains("reply") ||
                label.contains("respond") ||
                inputs.any { it.label?.toString()?.contains("reply", ignoreCase = true) == true }
        }

    private fun isApprovedChat(title: String, isGroup: Boolean): Boolean =
        WhatsAppAutonomyPreferences.isAutonomyEnabled(this) &&
            WhatsAppNotificationPolicy.isApprovedTarget(
                title, isGroup,
                WhatsAppAutonomyPreferences.allowedContacts(this),
                WhatsAppAutonomyPreferences.allowedGroups(this)
            )

    private fun canStillReply(title: String, isGroup: Boolean): Boolean = isApprovedChat(title, isGroup)

    private fun sendReply(action: Action, text: String, chat: String, isGroup: Boolean) {
        if (!canStillReply(chat, isGroup)) return
        val remoteInputs = action.remoteInputs ?: return
        val selectedInput = remoteInputs.firstOrNull {
            it.resultKey.isNotBlank() && it.label?.toString()?.contains("reply", ignoreCase = true) == true
        } ?: remoteInputs.firstOrNull { it.resultKey.isNotBlank() } ?: return
        val fillIn = Intent()
        val results = Bundle().apply { putCharSequence(selectedInput.resultKey, text) }
        RemoteInput.addResultsToIntent(remoteInputs, fillIn, results)
        try {
            action.actionIntent.send(this, 0, fillIn)
            if (WhatsAppAutonomyPreferences.isLearningEnabled(this)) {
                WhatsAppLearningStore.append(this, chat, "assistant", text)
            }
        } catch (_: Exception) {
            // Notification actions can expire. Never fall back to screen automation.
            notifyOwner(chat, "WhatsApp's quick-reply action expired. Please open the chat and review it.")
        }
    }

    private fun notifyOwner(chat: String, message: String) {
        val manager = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return

        val channelId = "whatsapp_owner_review"
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            val channel = android.app.NotificationChannel(
                channelId,
                "WhatsApp assistant review",
                android.app.NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Alerts when a selected WhatsApp chat needs your attention."
            }
            manager.createNotificationChannel(channel)
        }
        val notification = if (android.os.Build.VERSION.SDK_INT >= 26) {
            android.app.Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            android.app.Notification.Builder(this)
        }.setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("WhatsApp • ${chat}")
            .setContentText(message)
            .setStyle(android.app.Notification.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .build()
        manager.notify((chat + message).hashCode(), notification)
    }

    private fun claimNotificationSlot(chat: String, isGroup: Boolean, signature: String): Boolean =
        synchronized(notificationGateLock) {
            val prefs = getSharedPreferences("whatsapp_notification_gate", MODE_PRIVATE)
            val seen = prefs.getStringSet("seen", emptySet())?.toMutableSet() ?: mutableSetOf()
            val now = System.currentTimeMillis()
            val chatKey = (if (isGroup) "group:" else "contact:") + chat.trim().lowercase()
            val storedLast = prefs.getLong("last:$chatKey", 0L)
            val last = storedLast.takeIf { it > 0L }
            if (!notificationGate.canClaim(chatKey, signature, now, last, seen)) return@synchronized false
            seen.add(signature)
            while (seen.size > MAX_SEEN_NOTIFICATIONS) seen.remove(seen.first())
            prefs.edit().putStringSet("seen", seen).putLong("last:$chatKey", now).apply()
            true
        }

    private fun sha256(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val CHAT_COOLDOWN_MS = 12_000L
        private const val MAX_SEEN_NOTIFICATIONS = 80
        private val notificationGateLock = Any()
        private val notificationGate = WhatsAppNotificationGate(CHAT_COOLDOWN_MS)
    }
}
