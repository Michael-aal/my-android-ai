package com.michael.myandroidai

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Notification kill switch: disables autonomy and cancels every queued task. */
class AgentKillSwitchReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        AgentSafetyController.setAutonomyEnabled(context, false)
        AssistantAccessibilityService.activeService?.stopAllTasks()
    }
}
