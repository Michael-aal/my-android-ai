package com.michael.myandroidai

/** Pure parser for explicit wake-word activation; it never executes a command itself. */
data class WakeWordMatch(val activated: Boolean, val command: String?)

object WakeWordCommandParser {
    private val wakePrefix = Regex("^(?:(?:hey|okay|ok)\\s+)?jarvis\\b[\\s,.:!?-]*(.*)$", RegexOption.IGNORE_CASE)

    fun parse(transcript: String, armed: Boolean = false): WakeWordMatch {
        val clean = transcript.trim().replace(Regex("\\s+"), " ").take(500)
        if (clean.isBlank()) return WakeWordMatch(false, null)
        val match = wakePrefix.matchEntire(clean)
        if (match != null) {
            val command = match.groupValues.getOrNull(1)?.trim().orEmpty()
            return WakeWordMatch(true, command.ifBlank { null })
        }
        return if (armed) WakeWordMatch(true, clean) else WakeWordMatch(false, null)
    }
}
