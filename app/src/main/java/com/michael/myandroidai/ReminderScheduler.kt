package com.michael.myandroidai

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class AssistantReminder(
    val id: String,
    val title: String,
    val triggerAt: Long,
    val fired: Boolean,
    val repeatIntervalMillis: Long = 0L
)

object ReminderScheduler {
    private const val PREFS = "assistant_reminders"
    private const val ITEMS = "items"
    const val CHANNEL_ID = "assistant_reminders"

    @Synchronized
    fun create(context: Context, title: String, triggerAt: Long, repeatIntervalMillis: Long = 0L): AssistantReminder? {
        val clean = title.trim().take(180)
        if (clean.isBlank() || triggerAt <= System.currentTimeMillis()) return null
        if (repeatIntervalMillis < 0L) return null
        val reminder = AssistantReminder(UUID.randomUUID().toString(), clean, triggerAt, false, repeatIntervalMillis)
        val all = read(context)
        all.put(toJson(reminder))
        save(context, all)
        schedule(context, reminder)
        return reminder
    }

    @Synchronized
    fun pending(context: Context): List<AssistantReminder> =
        (0 until read(context).length()).mapNotNull { fromJson(read(context).optJSONObject(it)) }
            .filter { !it.fired }
            .sortedBy { it.triggerAt }

    @Synchronized
    fun find(context: Context, id: String): AssistantReminder? =
        (0 until read(context).length()).mapNotNull { fromJson(read(context).optJSONObject(it)) }.firstOrNull { it.id == id }

    @Synchronized
    fun markFired(context: Context, id: String) {
        val old = read(context)
        val updated = JSONArray()
        var nextRepeat: AssistantReminder? = null
        val now = System.currentTimeMillis()
        for (i in 0 until old.length()) {
            val item = fromJson(old.optJSONObject(i)) ?: continue
            if (item.id != id) {
                updated.put(toJson(item))
                continue
            }
            if (item.repeatIntervalMillis > 0L) {
                var nextAt = item.triggerAt + item.repeatIntervalMillis
                while (nextAt <= now && nextAt > 0L) nextAt += item.repeatIntervalMillis
                if (nextAt > now) {
                    nextRepeat = item.copy(triggerAt = nextAt, fired = false)
                    updated.put(toJson(nextRepeat!!))
                } else {
                    updated.put(toJson(item.copy(fired = true)))
                }
            } else {
                updated.put(toJson(item.copy(fired = true)))
            }
        }
        save(context, updated)
        nextRepeat?.let { schedule(context, it) }
    }

    @Synchronized
    fun cancel(context: Context, id: String): Boolean {
        val old = read(context)
        val updated = JSONArray()
        var removed = false
        for (i in 0 until old.length()) {
            val item = fromJson(old.optJSONObject(i)) ?: continue
            if (item.id == id) removed = true else updated.put(toJson(item))
        }
        if (removed) {
            save(context, updated)
            val intent = Intent(context, ReminderReceiver::class.java).setAction("com.michael.myandroidai.REMINDER").putExtra("id", id)
            val pending = PendingIntent.getBroadcast(context, id.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pending)
        }
        return removed
    }

    @Synchronized
    fun snooze(context: Context, id: String, minutes: Long): AssistantReminder? {
        if (minutes !in 1..60L * 24L * 30L) return null
        val old = read(context)
        val updated = JSONArray()
        var snoozed: AssistantReminder? = null
        val newTrigger = System.currentTimeMillis() + minutes * 60L * 1000L
        for (i in 0 until old.length()) {
            val item = fromJson(old.optJSONObject(i)) ?: continue
            if (item.id == id && !item.fired) {
                snoozed = item.copy(triggerAt = newTrigger, fired = false)
                updated.put(toJson(snoozed!!))
            } else {
                updated.put(toJson(item))
            }
        }
        if (snoozed != null) {
            save(context, updated)
            schedule(context, snoozed!!)
        }
        return snoozed
    }

    fun rescheduleAll(context: Context) {
        pending(context).forEach { schedule(context, it) }
    }

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Assistant reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Reminders you create with My Android AI"
            }
            (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    private fun schedule(context: Context, reminder: AssistantReminder) {
        val intent = Intent(context, ReminderReceiver::class.java)
            .setAction("com.michael.myandroidai.REMINDER")
            .putExtra("id", reminder.id)
        val pending = PendingIntent.getBroadcast(
            context, reminder.id.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        // Inexact scheduling avoids requiring special exact-alarm access from the user.
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, reminder.triggerAt, pending)
    }

    private fun read(context: Context): JSONArray = try {
        JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(ITEMS, "[]") ?: "[]")
    } catch (_: Exception) { JSONArray() }

    private fun save(context: Context, items: JSONArray) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(ITEMS, items.toString()).apply()
    }

    private fun toJson(item: AssistantReminder) = JSONObject()
        .put("id", item.id).put("title", item.title).put("triggerAt", item.triggerAt)
        .put("fired", item.fired).put("repeatIntervalMillis", item.repeatIntervalMillis)

    private fun fromJson(item: JSONObject?): AssistantReminder? {
        item ?: return null
        val id = item.optString("id")
        val title = item.optString("title")
        val trigger = item.optLong("triggerAt")
        if (id.isBlank() || title.isBlank() || trigger <= 0L) return null
        val repeatInterval = item.optLong("repeatIntervalMillis", 0L)
        if (repeatInterval < 0L) return null
        return AssistantReminder(id, title, trigger, item.optBoolean("fired"), repeatInterval)
    }
}
