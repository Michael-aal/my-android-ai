package com.michael.myandroidai

import android.app.Notification
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import java.text.DateFormat
import java.util.Date

/** Handles the explicit Snooze action on a reminder notification. */
class ReminderSnoozeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != "com.michael.myandroidai.REMINDER_SNOOZE") return
        val id = intent.getStringExtra("id") ?: return
        val reminder = ReminderScheduler.snooze(context, id, 10L) ?: return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val whenText = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(reminder.triggerAt))
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, ReminderScheduler.CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        manager.notify(
            id.hashCode(),
            builder.setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Reminder snoozed")
                .setContentText("${reminder.title} — again at $whenText")
                .setAutoCancel(true)
                .build()
        )
    }
}
