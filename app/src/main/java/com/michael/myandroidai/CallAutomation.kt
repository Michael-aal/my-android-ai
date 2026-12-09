package com.michael.myandroidai

import android.content.Context
import java.util.Calendar

/**
 * User-controlled policy for proactive call requests.
 *
 * This class never places a call. A verified telephony provider and a secure
 * backend are required before a request can become a real cellular call.
 */
object CallAutomationPreferences {
    private const val PREFS = "call_automation"
    private const val ENABLED = "enabled"
    private const val PHONE = "phone"
    private const val REMINDER_CALLS = "reminder_calls"
    private const val EVENT_CALLS = "event_calls"
    private const val CHECK_INS = "check_ins"
    private const val FALLBACK = "notification_fallback"
    private const val QUIET_START = "quiet_start"
    private const val QUIET_END = "quiet_end"
    private const val MAX_DAILY = "max_daily"

    fun isEnabled(context: Context) = prefs(context).getBoolean(ENABLED, false)
    fun setEnabled(context: Context, enabled: Boolean) =
        prefs(context).edit().putBoolean(ENABLED, enabled).apply()

    fun phoneNumber(context: Context) = prefs(context).getString(PHONE, "").orEmpty()
    fun setPhoneNumber(context: Context, value: String): Boolean {
        val normalized = value.trim()
        if (normalized.isNotEmpty() && !normalized.matches(Regex("^\\+[1-9][0-9]{7,14}$"))) return false
        prefs(context).edit().putString(PHONE, normalized).apply()
        return true
    }

    fun reminderCalls(context: Context) = prefs(context).getBoolean(REMINDER_CALLS, false)
    fun setReminderCalls(context: Context, value: Boolean) = prefs(context).edit().putBoolean(REMINDER_CALLS, value).apply()
    fun eventCalls(context: Context) = prefs(context).getBoolean(EVENT_CALLS, false)
    fun setEventCalls(context: Context, value: Boolean) = prefs(context).edit().putBoolean(EVENT_CALLS, value).apply()
    fun checkIns(context: Context) = prefs(context).getBoolean(CHECK_INS, false)
    fun setCheckIns(context: Context, value: Boolean) = prefs(context).edit().putBoolean(CHECK_INS, value).apply()
    fun notificationFallback(context: Context) = prefs(context).getBoolean(FALLBACK, true)
    fun setNotificationFallback(context: Context, value: Boolean) = prefs(context).edit().putBoolean(FALLBACK, value).apply()

    fun quietStartHour(context: Context) = prefs(context).getInt(QUIET_START, 22).coerceIn(0, 23)
    fun quietEndHour(context: Context) = prefs(context).getInt(QUIET_END, 7).coerceIn(0, 23)
    fun setQuietHours(context: Context, start: Int, end: Int) {
        require(start in 0..23 && end in 0..23)
        prefs(context).edit().putInt(QUIET_START, start).putInt(QUIET_END, end).apply()
    }

    fun maxCallsPerDay(context: Context) = prefs(context).getInt(MAX_DAILY, 2).coerceIn(1, 5)
    fun setMaxCallsPerDay(context: Context, value: Int) {
        require(value in 1..5)
        prefs(context).edit().putInt(MAX_DAILY, value).apply()
    }

    fun isQuietTime(context: Context, calendar: Calendar = Calendar.getInstance()): Boolean {
        val start = quietStartHour(context)
        val end = quietEndHour(context)
        if (start == end) return false
        val hour = calendar.get(Calendar.HOUR_OF_DAY)
        return if (start < end) hour >= start && hour < end else hour >= start || hour < end
    }

    fun canRequestCall(context: Context, category: CallCategory, calendar: Calendar = Calendar.getInstance()): CallDecision {
        if (!isEnabled(context)) return CallDecision.Blocked("Call automation is disabled.")
        if (phoneNumber(context).isBlank()) return CallDecision.Blocked("Add and verify your phone number first.")
        if (isQuietTime(context, calendar)) return CallDecision.Blocked("Quiet hours are active.")
        val optedIn = when (category) {
            CallCategory.REMINDER -> reminderCalls(context)
            CallCategory.EVENT -> eventCalls(context)
            CallCategory.CHECK_IN -> checkIns(context)
        }
        if (!optedIn) return CallDecision.Blocked("Calls for this event type are not enabled.")
        return CallDecision.ProviderRequired
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

enum class CallCategory { REMINDER, EVENT, CHECK_IN }

sealed class CallDecision {
    data class Blocked(val reason: String) : CallDecision()
    object ProviderRequired : CallDecision()
}

/**
 * Provider boundary. Implementations must run on a trusted backend; provider
 * secrets must never be placed in the Android app or committed to source.
 */
interface OutboundCallGateway {
    suspend fun requestCall(
        verifiedDestinationE164: String,
        category: CallCategory,
        eventId: String,
        spokenSummary: String
    ): CallRequestResult
}

sealed class CallRequestResult {
    data class Accepted(val providerCallId: String) : CallRequestResult()
    data class Rejected(val reason: String) : CallRequestResult()
}
