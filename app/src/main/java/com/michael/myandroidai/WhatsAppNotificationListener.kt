package com.michael.myandroidai

import android.app.PendingIntent
import android.app.Notification
import android.app.RemoteInput
import android.os.Bundle
import java.security.MessageDigest
import java.util.Collections
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.compose.runtime.mutableStateListOf

data class AgentNotificationMetadata(
    val key: String,
    val packageName: String,
    val postedAt: Long
)

/**
 * User-enabled notification manager. Notification message text is transiently read only
 * for explicitly allowlisted WhatsApp contacts; replies use WhatsApp's own RemoteInput action.
 * No chat history is accessed and message bodies are never persisted or logged.
 */
class WhatsAppNotificationListener : NotificationListenerService() {
    private val contentIntents = LinkedHashMap<String, PendingIntent>()
    private val processedSignatures = Collections.synchronizedSet(LinkedHashSet<String>())
    private val replyQueues = WhatsAppConversationQueue<PendingAutoReply>(maxPendingPerChat = 4)
    private val maxDailyReplies = 12

    private data class PendingAutoReply(
        val notificationKey: String,
        val targetName: String,
        val pendingIntent: PendingIntent,
        val remoteInputs: Array<RemoteInput>,
        val replyInput: RemoteInput,
        val message: String,
        val signature: String
    )

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeInstance = this
    }

    override fun onListenerDisconnected() {
        if (activeInstance === this) activeInstance = null
        synchronized(WhatsAppNotificationListener.activeNotifications) { WhatsAppNotificationListener.activeNotifications.clear() }
        contentIntents.clear()
        replyQueues.clearAll()
        processedSignatures.clear()
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val item = AgentNotificationMetadata(
            key = sbn.key.take(512),
            packageName = sbn.packageName.take(180),
            postedAt = sbn.postTime
        )
        synchronized(WhatsAppNotificationListener.activeNotifications) {
            WhatsAppNotificationListener.activeNotifications.removeAll { it.key == item.key }
            WhatsAppNotificationListener.activeNotifications.add(0, item)
            while (WhatsAppNotificationListener.activeNotifications.size > 40) WhatsAppNotificationListener.activeNotifications.removeAt(WhatsAppNotificationListener.activeNotifications.lastIndex)
        }
        sbn.notification.contentIntent?.let { contentIntents[item.key] = it }
        maybeAutoReply(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        synchronized(WhatsAppNotificationListener.activeNotifications) { WhatsAppNotificationListener.activeNotifications.removeAll { it.key == sbn.key } }
        contentIntents.remove(sbn.key)
    }


    /**
     * Replies only through WhatsApp's own notification RemoteInput action, and only
     * for an individually allowlisted contact. Message text is transient in memory.
     */
    private fun maybeAutoReply(sbn: StatusBarNotification) {
        if (!BuildConfig.ACCESSIBILITY_ASSISTANCE_ENABLED) return
        if (sbn.packageName !in setOf("com.whatsapp", "com.whatsapp.w4b")) return
        if (!WhatsAppAutonomyPreferences.isAutonomyEnabled(this)) return
        val extras = sbn.notification.extras ?: return
        if (android.os.Build.VERSION.SDK_INT >= 28 &&
            extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        ) return
        val contactName = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val message = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim().orEmpty()
        if (contactName.isBlank() || message.isBlank() || message.length > 1_500 || message.contains('\n')) return
        val normalizedMessage = message.lowercase()
        if (normalizedMessage in setOf("photo", "video", "voice message", "audio", "sticker", "gif", "missed call") ||
            Regex("""^\d+ (?:new )?messages?$""").matches(normalizedMessage)
        ) return
        if (!hasDailyReplyCapacity()) return
        val target = WhatsAppTargetStore.find(this, contactName) ?: return
        if (target.kind != "contact" ||
            !WhatsAppAutonomyPreferences.isTargetAllowed(this, target.name, isGroup = false) ||
            WhatsAppNotificationPolicy.requiresOwnerReview(message)
        ) return

        val action = sbn.notification.actions?.firstOrNull { candidate ->
            candidate.actionIntent != null && candidate.remoteInputs?.any { !it.isDataOnly } == true
        } ?: return
        val remoteInputs = action.remoteInputs ?: return
        val replyInput = remoteInputs.firstOrNull { !it.isDataOnly } ?: return
        val targetKey = target.name.lowercase()
        val signature = sha256(sbn.key + "|" + sbn.postTime + "|" + contactName + "|" + message)
        synchronized(processedSignatures) {
            if (!processedSignatures.add(signature)) return
            while (processedSignatures.size > 200) processedSignatures.remove(processedSignatures.first())
        }

        val work = PendingAutoReply(
            notificationKey = sbn.key,
            targetName = target.name,
            pendingIntent = action.actionIntent,
            remoteInputs = remoteInputs,
            replyInput = replyInput,
            message = message,
            signature = signature
        )
        when (replyQueues.enqueue(targetKey, WhatsAppQueuedReply(signature, work))) {
            WhatsAppConversationQueue.EnqueueResult.START_NOW -> processNextReply(targetKey, work)
            WhatsAppConversationQueue.EnqueueResult.QUEUED -> Unit
            WhatsAppConversationQueue.EnqueueResult.FULL -> synchronized(processedSignatures) {
                processedSignatures.remove(signature)
            }
        }
    }

    private fun processNextReply(targetKey: String, work: PendingAutoReply) {
        if (!WhatsAppAutonomyPreferences.isAutonomyEnabled(this) ||
            !WhatsAppAutonomyPreferences.isTargetAllowed(this, work.targetName, isGroup = false) ||
            !hasDailyReplyCapacity()
        ) {
            completeReplyAndContinue(targetKey, work.signature)
            return
        }
        val stillPosted = synchronized(WhatsAppNotificationListener.activeNotifications) {
            WhatsAppNotificationListener.activeNotifications.any { it.key == work.notificationKey }
        }
        if (!stillPosted) {
            completeReplyAndContinue(targetKey, work.signature)
            return
        }

        val localReply = WhatsAppLocalIntentEngine.reply(work.message)
        val useAi = WhatsAppAutonomyPreferences.isApiEnabled(this) && AiProviderClient.hasKey(this)
        if (!useAi) {
            val safeReply = localReply?.let(WhatsAppNotificationPolicy::validatedAiReply)
            if (safeReply != null) {
                sendApprovedReply(targetKey, work, safeReply, requireAiEnabled = false)
            } else {
                completeReplyAndContinue(targetKey, work.signature)
            }
            return
        }

        val prompt = WhatsAppReplyPromptPolicy.buildPrompt(work.message)
        AiProviderClient.ask(this, prompt, includeMemories = false, includeKnowledge = false) { result ->
            val safeReply = result.getOrNull()?.let(WhatsAppNotificationPolicy::validatedAiReply)
            if (safeReply == null) {
                completeReplyAndContinue(targetKey, work.signature)
            } else {
                sendApprovedReply(targetKey, work, safeReply, requireAiEnabled = true)
            }
        }
    }

    @Synchronized
    private fun sendApprovedReply(
        targetKey: String,
        work: PendingAutoReply,
        replyText: String,
        requireAiEnabled: Boolean
    ) {
        try {
            if (!WhatsAppAutonomyPreferences.isAutonomyEnabled(this) ||
                !WhatsAppAutonomyPreferences.isTargetAllowed(this, work.targetName, isGroup = false) ||
                WhatsAppTargetStore.find(this, work.targetName)?.kind != "contact" ||
                (requireAiEnabled && (!WhatsAppAutonomyPreferences.isApiEnabled(this) || !AiProviderClient.hasKey(this))) ||
                !hasDailyReplyCapacity()
            ) return
            val stillPosted = synchronized(WhatsAppNotificationListener.activeNotifications) {
                WhatsAppNotificationListener.activeNotifications.any { it.key == work.notificationKey }
            }
            if (!stillPosted) return
            val fillInIntent = Intent()
            val results = Bundle().apply { putCharSequence(work.replyInput.resultKey, replyText) }
            RemoteInput.addResultsToIntent(work.remoteInputs, fillInIntent, results)
            work.pendingIntent.send(this, 0, fillInIntent)
            recordDailyReply()
            runCatching { AgentAuditLog.append(this, "whatsapp_auto_reply", "com.whatsapp", "Sent to approved contact") }
        } catch (_: Exception) {
            // A missing/expired/immutable RemoteInput action fails closed; never tap the UI as a fallback.
        } finally {
            completeReplyAndContinue(targetKey, work.signature)
        }
    }

    private fun completeReplyAndContinue(targetKey: String, signature: String) {
        val next = replyQueues.complete(targetKey, signature)
        if (next != null) processNextReply(targetKey, next.payload)
    }

    private fun hasDailyReplyCapacity(): Boolean {
        val prefs = getSharedPreferences("whatsapp_auto_reply_budget", MODE_PRIVATE)
        val day = System.currentTimeMillis() / 86_400_000L
        val savedDay = prefs.getLong("day", -1L)
        val count = if (savedDay == day) prefs.getInt("count", 0) else 0
        return count < maxDailyReplies
    }

    private fun recordDailyReply() {
        val prefs = getSharedPreferences("whatsapp_auto_reply_budget", MODE_PRIVATE)
        val day = System.currentTimeMillis() / 86_400_000L
        val count = if (prefs.getLong("day", -1L) == day) prefs.getInt("count", 0) else 0
        prefs.edit().putLong("day", day).putInt("count", count + 1).apply()
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun dismissByKey(key: String): Boolean {
        if (WhatsAppNotificationListener.activeNotifications.none { it.key == key }) return false
        return try {
            cancelNotification(key)
            synchronized(WhatsAppNotificationListener.activeNotifications) { WhatsAppNotificationListener.activeNotifications.removeAll { it.key == key } }
            contentIntents.remove(key)
            true
        } catch (_: Exception) { false }
    }

    fun snoozeByKey(key: String, durationMs: Long): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 26 || durationMs !in 60_000L..86_400_000L) return false
        if (WhatsAppNotificationListener.activeNotifications.none { it.key == key }) return false
        return try {
            snoozeNotification(key, durationMs)
            synchronized(WhatsAppNotificationListener.activeNotifications) { WhatsAppNotificationListener.activeNotifications.removeAll { it.key == key } }
            contentIntents.remove(key)
            true
        } catch (_: Exception) { false }
    }

    fun openByKey(key: String): Boolean {
        if (WhatsAppNotificationListener.activeNotifications.none { it.key == key }) return false
        return try {
            contentIntents[key]?.send()
                ?: return false
            true
        } catch (_: Exception) { false }
    }

    companion object {
        @Volatile var activeInstance: WhatsAppNotificationListener? = null
            private set
        val activeNotifications = mutableStateListOf<AgentNotificationMetadata>()
    }
}

/** Compatibility surface retained for older UI; message bodies are no longer stored. */
internal object WhatsAppAssistantEventStore {
    data class Event(val timestamp: Long, val chat: String, val message: String)
    fun append(context: android.content.Context, chat: String, message: String) = Unit
    fun recent(context: android.content.Context, limit: Int = 5): List<Event> = emptyList()
}
