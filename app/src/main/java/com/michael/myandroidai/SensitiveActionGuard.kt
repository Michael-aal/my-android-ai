package com.michael.myandroidai

/** Local guard for visible UI labels that may trigger consequential actions. */
object SensitiveActionGuard {
    private val sensitiveWords = Regex(
        "(?i)\\b(send|pay|payment|transfer|delete|remove|purchase|buy|checkout|order|submit|confirm|install|uninstall|subscribe|grant|permission|allow|security|reset|factory)\\b"
    )
    private val publishingActions = setOf("post", "post now", "publish", "share", "share post", "upload")

    private val ownerOnlyWords = Regex("(?i)\\b(send|pay|payment|transfer|delete|remove|purchase|buy|install|uninstall|grant|permission|allow|security|reset|factory|submit|publish|post|share|upload)\\b")

    fun mustBePerformedByOwner(label: String): Boolean = ownerOnlyWords.containsMatchIn(label.trim())

    fun requiresConfirmation(label: String): Boolean {
        val normalized = label.trim().lowercase()
        return sensitiveWords.containsMatchIn(normalized) || normalized in publishingActions
    }
}
