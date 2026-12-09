package com.michael.myandroidai

import android.app.Notification
import android.app.Notification.Action
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.security.MessageDigest

/**
 * User-enabled WhatsApp bridge. It processes only explicitly selected chats,
 * uses WhatsApp's own notification Reply action, and serializes replies per chat.
 */
class WhatsAppNotificationListener : NotificationListenerService() {
    private data class PendingReply(
        val title: String,
        val isGroup: Boolean,
        val message: String,
        val action: Action
    )

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeInstance = this
    }

    override fun onListenerDisconnected() {
        if (activeInstance === this) activeInstance = null
        replyQueue.clearAll()
        super.onListenerDisconnected()
        // Android may rebind this user-enabled listener after transient process loss.
        try {
            NotificationListenerService.requestRebind(android.content.ComponentName(this, WhatsAppNotificationListener::class.java))
        } catch (_: Exception) {
            // The user may have disabled notification access; never bypass that choice.
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != "com.whatsapp" && sbn.packageName != "com.whatsapp.w4b") return
        if (!WhatsAppAutonomyPreferences.isAutonomyEnabled(this)) return
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val extras = sbn.notification.extras ?: return
        val conversationTitle = extras.getCharSequence("android.conversationTitle")?.toString()?.trim().orEmpty()
        val hasGroupFlag = extras.containsKey("android.isGroupConversation")
        val declaredGroup = if (hasGroupFlag) extras.getBoolean("android.isGroupConversation") else null

        // A conversation title is a group identifier when older Android/WhatsApp
        // versions omit the explicit group flag. Never match that title against
        // the direct-contact allowlist.
        val isGroup = declaredGroup ?: conversationTitle.isNotBlank()
        val title = if (isGroup) conversationTitle else {
            extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        }
        if (title.isBlank()) return
        if (!isApprovedChat(title, isGroup)) return

        val message = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()
        if (message.isBlank()) {
            notifyOwner(title, "WhatsApp hid this message preview. Open the chat to review it.")
            return
        }
        if (Regex("(?i)^\\d+ new messages?$").matches(message)) {
            notifyOwner(title, "WhatsApp grouped several messages into a summary. Open the chat to review them.")
            return
        }

        // postTime differentiates a repeated identical message from a duplicate
        // callback for the same notification object.
        val signature = "${sbn.key}:${sbn.postTime}:${sha256(message)}"
        val chatKey = (if (isGroup) "group:" else "contact:") + title.trim().lowercase()
        if (!claimNotificationSlot(chatKey, signature)) return

        if (WhatsAppNotificationPolicy.requiresOwnerReview(message)) {
            notifyOwner(title, "This message needs your review. The assistant did not reply.")
            return
        }

        val action = findReplyAction(sbn.notification.actions)
        if (action == null) {
            notifyOwner(title, "WhatsApp did not provide a supported quick-reply action. No reply was sent.")
            return
        }

        if (!WhatsAppAutonomyPreferences.isApiEnabled(this) || !AiEngineRouter.canUseRemote(this)) {
            if (WhatsAppLocalIntentEngine.reply(message) == null) {
                notifyOwner(title, "This message needs AI. Enable the AI API option and configure a provider key; no reply was sent.")
                return
            }
        }

        val pending = WhatsAppQueuedReply(
            signature = signature,
            payload = PendingReply(title, isGroup, message, action)
        )
        when (replyQueue.enqueue(chatKey, pending)) {
            WhatsAppConversationQueue.EnqueueResult.START_NOW -> processNext(chatKey)
            WhatsAppConversationQueue.EnqueueResult.QUEUED -> Unit
            WhatsAppConversationQueue.EnqueueResult.FULL ->
                notifyOwner(title, "The assistant is busy with earlier messages in this chat. Please review this message manually.")
        }
    }

    private fun processNext(chatKey: String) {
        val queued = replyQueue.current(chatKey) ?: return
        val pending = queued.payload
        if (!canStillReply(pending.title, pending.isGroup)) {
            completeQueued(chatKey, queued.signature)
            return
        }

        val learningEnabled = WhatsAppAutonomyPreferences.isLearningEnabled(this)
        if (learningEnabled) WhatsAppLearningStore.append(this, pending.title, "incoming", pending.message, pending.isGroup)
        val learned = if (learningEnabled) WhatsAppLearningStore.recall(this, pending.title, pending.isGroup) else ""
        val apiMode = WhatsAppAutonomyPreferences.isApiEnabled(this) && AiEngineRouter.canUseRemote(this)

        if (apiMode) {
            val prompt = WhatsAppReplyPromptPolicy.buildPrompt(pending.message, learned)
            AiEngineRouter.ask(this, prompt, includeMemories = false) { result ->
                if (replyQueue.isCurrent(chatKey, queued.signature) &&
                    canStillReply(pending.title, pending.isGroup)
                ) {
                    val reply = result.getOrNull()?.let(WhatsAppNotificationPolicy::validatedAiReply)
                    if (reply != null) {
                        sendReply(
                            pending.action, reply, pending.title, pending.isGroup,
                            requireApiConsent = true
                        )
                    } else {
                        notifyOwner(pending.title, "AI could not produce a safe reply. Please review the chat.")
                    }
                }
                completeQueued(chatKey, queued.signature)
            }
        } else {
            val reply = WhatsAppLocalIntentEngine.reply(pending.message)
            if (reply != null && replyQueue.isCurrent(chatKey, queued.signature) &&
                canStillReply(pending.title, pending.isGroup)
            ) {
                sendReply(pending.action, reply, pending.title, pending.isGroup)
            } else if (reply == null) {
                notifyOwner(pending.title, "This message needs your attention. No reply was generated.")
            }
            completeQueued(chatKey, queued.signature)
        }
    }

    private fun completeQueued(chatKey: String, signature: String) {
        val next = replyQueue.complete(chatKey, signature)
        if (next != null) processNext(chatKey)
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
        WhatsAppAutonomyPreferences.isTargetAllowed(this, title, isGroup)

    private fun canStillReply(title: String, isGroup: Boolean): Boolean =
        activeInstance === this && isApprovedChat(title, isGroup) &&
            WhatsAppAutonomyPreferences.isAutonomyEnabled(this)

    private fun sendReply(
        action: Action,
        text: String,
        chat: String,
        isGroup: Boolean,
        requireApiConsent: Boolean = false
    ) {
        if (!canStillReply(chat, isGroup)) return
        try {
            val remoteInputs = action.remoteInputs
                ?: throw IllegalStateException("WhatsApp's reply action no longer has an input.")
            val selectedInput = remoteInputs.firstOrNull {
                it.resultKey.isNotBlank() && it.label?.toString()?.contains("reply", ignoreCase = true) == true
            } ?: remoteInputs.firstOrNull { it.resultKey.isNotBlank() }
                ?: throw IllegalStateException("WhatsApp's reply action has no usable input.")
            val fillIn = Intent()
            val results = Bundle().apply { putCharSequence(selectedInput.resultKey, text) }
            RemoteInput.addResultsToIntent(remoteInputs, fillIn, results)
            // Re-check both opt-ins immediately before the irreversible WhatsApp action.
            if (!canStillReply(chat, isGroup)) return
            if (requireApiConsent &&
                (!WhatsAppAutonomyPreferences.isApiEnabled(this) || !AiEngineRouter.canUseRemote(this))
            ) return
            action.actionIntent.send(this, 0, fillIn)
            WhatsAppAssistantEventStore.append(this, chat, "Reply submitted to WhatsApp; delivery is not confirmed.")
            if (WhatsAppAutonomyPreferences.isLearningEnabled(this)) {
                WhatsAppLearningStore.append(this, chat, "assistant", text, isGroup)
            }
        } catch (_: Exception) {
            notifyOwner(chat, "WhatsApp's quick-reply action expired or failed. Please open the chat and review it.")
        }
    }

    private fun notifyOwner(chat: String, message: String) {
        WhatsAppAssistantEventStore.append(this, chat, message)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return

        val manager = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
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
            .setContentTitle("WhatsApp • $chat")
            .setContentText(message)
            .setStyle(android.app.Notification.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .build()
        manager.notify((chat + message).hashCode(), notification)
    }

    private fun claimNotificationSlot(chatKey: String, signature: String): Boolean =
        synchronized(notificationGateLock) {
            val prefs = getSharedPreferences("whatsapp_notification_gate", MODE_PRIVATE)
            val seen = prefs.getStringSet("seen", emptySet())?.toMutableSet() ?: mutableSetOf()
            if (!notificationGate.canClaim(chatKey, signature, seen)) return@synchronized false
            seen.add(signature)
            while (seen.size > MAX_SEEN_NOTIFICATIONS) seen.remove(seen.first())
            prefs.edit().putStringSet("seen", seen).apply()
            true
        }

    private fun sha256(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        @Volatile private var activeInstance: WhatsAppNotificationListener? = null
        private const val MAX_SEEN_NOTIFICATIONS = 200
        private val notificationGateLock = Any()
        private val notificationGate = WhatsAppNotificationGate()
        private val replyQueue = WhatsAppConversationQueue<PendingReply>(maxPendingPerChat = 6)
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        super.onDestroy()
    }
}

internal object WhatsAppAssistantEventStore {
    private const val PREFS = "whatsapp_assistant_events"
    private const val EVENTS = "recent_events"
    private const val MAX_EVENTS = 20

    data class Event(val timestamp: Long, val chat: String, val message: String)

    @Synchronized
    fun append(context: android.content.Context, chat: String, message: String) {
        val prefs = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        val existing = readEvents(prefs.getString(EVENTS, null)).toMutableList()
        existing.add(0, Event(System.currentTimeMillis(), chat.take(80), message.take(180)))
        val json = org.json.JSONArray()
        existing.take(MAX_EVENTS).forEach { event ->
            json.put(org.json.JSONObject()
                .put("timestamp", event.timestamp)
                .put("chat", event.chat)
                .put("message", event.message))
        }
        prefs.edit().putString(EVENTS, json.toString()).apply()
    }

    @Synchronized
    fun recent(context: android.content.Context, limit: Int = 5): List<Event> {
        val prefs = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        return readEvents(prefs.getString(EVENTS, null)).take(limit.coerceIn(0, MAX_EVENTS))
    }

    private fun readEvents(raw: String?): List<Event> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val json = org.json.JSONArray(raw)
            (0 until json.length()).mapNotNull { index ->
                val item = json.optJSONObject(index) ?: return@mapNotNull null
                Event(item.optLong("timestamp"), item.optString("chat"), item.optString("message"))
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
