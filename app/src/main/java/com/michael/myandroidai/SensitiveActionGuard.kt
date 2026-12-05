package com.michael.myandroidai

/** Local guard for visible UI labels that may trigger consequential actions. */
object SensitiveActionGuard {
    private val sensitiveWords = Regex(
        "(?i)\\b(send|pay|payment|transfer|delete|remove|purchase|buy|checkout|order|submit|confirm|install|uninstall|subscribe)\\b"
    )

    fun requiresConfirmation(label: String): Boolean = sensitiveWords.containsMatchIn(label.trim())
}
