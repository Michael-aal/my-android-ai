package com.michael.myandroidai

import android.content.Context
import android.content.Intent
import android.net.Uri

/** Safe communication intents: they open a user-facing draft or dialer, never send/place a call. */
object UserMediatedIntents {
    fun draftSms(context: Context, phoneNumber: String, body: String): Boolean {
        val number = phoneNumber.trim()
        if (number.length !in 5..24 || body.length > 2_000) return false
        return launch(context, Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(number)}"))
            .putExtra("sms_body", body))
    }

    fun draftEmail(context: Context, address: String, subject: String, body: String): Boolean {
        val email = address.trim()
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches() ||
            subject.length > 160 || body.length > 4_000) return false
        return launch(context, Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${Uri.encode(email)}"))
            .putExtra(Intent.EXTRA_SUBJECT, subject)
            .putExtra(Intent.EXTRA_TEXT, body))
    }

    fun openDialer(context: Context, phoneNumber: String): Boolean {
        val number = phoneNumber.trim()
        if (number.length !in 5..24 || !number.matches(Regex("^[+0-9 ()-]+$"))) return false
        return launch(context, Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(number)}")))
    }

    private fun launch(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: Exception) { false }
}
