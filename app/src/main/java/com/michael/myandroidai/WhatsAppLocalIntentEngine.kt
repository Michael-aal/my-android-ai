package com.michael.myandroidai

/**
 * Conservative offline intent fallback. Unknown or personal questions are escalated
 * instead of guessed; every automatic reply clearly identifies the assistant.
 */
object WhatsAppLocalIntentEngine {
    fun reply(message: String): String? {
        val clean = message.trim().lowercase()
        if (clean.isBlank()) return null
        val greeting = Regex("^(hi|hello|hey|good morning|good afternoon|good evening|howdy)[!.?, ]*$")
        val thanks = Regex("^(thanks|thank you|thx|ty)[!.?, ]*$")
        return when {
            greeting.matches(clean) ->
                "Hi! I'm Michael's AI assistant. I can pass your message to him, and he'll reply personally when needed."
            thanks.matches(clean) ->
                "You're welcome! I'm Michael's AI assistant, helping manage messages."
            clean.contains("are you a bot") || clean.contains("are you ai") ->
                "Yes. I'm Michael's AI assistant. I can help with simple messages, and Michael handles personal decisions."
            else -> null
        }
    }
}
