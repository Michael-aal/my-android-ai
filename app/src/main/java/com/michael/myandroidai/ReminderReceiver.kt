package com.michael.myandroidai

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val id = intent?.getStringExtra("id") ?: return
        val reminder = ReminderScheduler.find(context, id) ?: return
        if (reminder.fired) return
        ReminderScheduler.ensureChannel(context)
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, ReminderScheduler.CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }.setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("My Android AI reminder")
            .setContentText(reminder.title)
            .setAutoCancel(true)
            .build()
        val snoozeIntent = Intent(context, ReminderSnoozeReceiver::class.java)
            .setAction("com.michael.myandroidai.REMINDER_SNOOZE")
            .putExtra("id", id)
        val snoozePendingIntent = PendingIntent.getBroadcast(
            context,
            id.hashCode() + 1,
            snoozeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val actionableNotification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, ReminderScheduler.CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }.setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("My Android AI reminder")
            .setContentText(reminder.title)
            .setAutoCancel(true)
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_lock_idle_alarm,
                    "Snooze 10 min",
                    snoozePendingIntent
                ).build()
            )
            .build()
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(id.hashCode(), actionableNotification)
        ReminderScheduler.markFired(context, id)
    }
}
