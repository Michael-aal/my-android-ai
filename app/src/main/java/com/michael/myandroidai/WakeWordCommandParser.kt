package com.michael.myandroidai

import android.content.Context

object WakeWordPreferences {
    private const val PREFS = "wake_word_settings"
    private const val KEY_PHRASE = "wake_phrase"
    const val DEFAULT_PHRASE = "Jarvis"

    fun normalize(value: String): String = value.trim().replace(Regex("\\s+"), " ")

    fun validate(value: String): String? {
        val phrase = normalize(value)
        if (phrase.length !in 2..32) return "Use a wake phrase between 2 and 32 characters."
        if (!phrase.matches(Regex("[\\p{L}\\p{N}]+(?:[ '\\-][\\p{L}\\p{N}]+)*"))) {
            return "Use letters, numbers, spaces, apostrophes or hyphens only."
        }
        return null
    }

    fun get(context: Context): String =
        normalize(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_PHRASE, DEFAULT_PHRASE) ?: DEFAULT_PHRASE)
            .ifBlank { DEFAULT_PHRASE }

    fun save(context: Context, value: String): Boolean {
        if (validate(value) != null) return false
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_PHRASE, normalize(value)).commit()
    }
}

data class WakeWordMatch(val activated: Boolean, val command: String?)

object WakeWordCommandParser {
    fun parse(transcript: String, wakePhrase: String = WakeWordPreferences.DEFAULT_PHRASE, armed: Boolean = false): WakeWordMatch {
        val clean = transcript.trim().replace(Regex("\\s+"), " ").take(500)
        if (clean.isBlank()) return WakeWordMatch(false, null)
        val phrase = WakeWordPreferences.normalize(wakePhrase)
        if (WakeWordPreferences.validate(phrase) != null) return WakeWordMatch(false, null)
        val prefix = Regex("^(?:(?:hey|okay|ok)\\s+)?${Regex.escape(phrase)}\\b[\\s,.:!?-]*(.*)$", RegexOption.IGNORE_CASE)
        val match = prefix.matchEntire(clean)
        if (match != null) {
            val command = match.groupValues.getOrNull(1)?.trim().orEmpty()
            return WakeWordMatch(true, command.ifBlank { null })
        }
        return if (armed) WakeWordMatch(true, clean) else WakeWordMatch(false, null)
    }
}
