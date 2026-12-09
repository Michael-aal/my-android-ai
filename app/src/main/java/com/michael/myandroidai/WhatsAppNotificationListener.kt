package com.michael.myandroidai

import android.app.PendingIntent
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
 * User-enabled notification manager. It deliberately never reads notification extras,
 * titles, text, RemoteInput, OTPs, or message bodies.
 */
class WhatsAppNotificationListener : NotificationListenerService() {
    private val contentIntents = LinkedHashMap<String, PendingIntent>()

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeInstance = this
    }

    override fun onListenerDisconnected() {
        if (activeInstance === this) activeInstance = null
        synchronized(WhatsAppNotificationListener.activeNotifications) { WhatsAppNotificationListener.activeNotifications.clear() }
        contentIntents.clear()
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
        // Store only a user-actionable content PendingIntent in memory. No notification
        // text or extras are copied, serialized, logged, or passed to an AI provider.
        sbn.notification.contentIntent?.let { contentIntents[item.key] = it }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        synchronized(WhatsAppNotificationListener.activeNotifications) { WhatsAppNotificationListener.activeNotifications.removeAll { it.key == sbn.key } }
        contentIntents.remove(sbn.key)
    }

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
