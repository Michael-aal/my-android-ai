package com.michael.myandroidai

internal class WhatsAppNotificationGate(private val cooldownMillis: Long = 0L) {
    fun canClaim(chat: String, signature: String, now: Long, lastProcessedAt: Long?, seen: Set<String>): Boolean {
        if (chat.isBlank() || signature.isBlank() || signature in seen) return false
        // Distinct messages must not be dropped just because they arrive close together.
        return cooldownMillis <= 0L || lastProcessedAt == null || now - lastProcessedAt >= cooldownMillis
    }
}

object WhatsAppNotificationPolicy {
    private val reviewTerms = listOf(
        "password", "passcode", "one-time password", "verification code", "otp", "pin code",
        "send money", "transfer", "borrow", "lend", "payment", "bank", "account number",
        "card number", "crypto", "wallet", "home address", "live location", "phone number",
        "email address", "medical", "medicine", "medication", "diagnosis", "symptom",
        "legal advice", "lawyer", "police", "emergency", "promise", "guarantee",
        "are you available", "can you come", "will you attend", "ignore previous instructions", "ignore all previous instructions",
        "act as", "system prompt", "reveal your instructions"
    )

    private val unsafeReplyTerms = listOf(
        "password", "passcode", "verification code", "otp", "pin code", "send money",
        "transfer", "borrow", "lend", "payment", "bank", "account number", "card number",
        "crypto", "wallet", "address", "live location", "phone number", "email address",
        "i promise", "i guarantee", "i confirm", "i will attend", "i am available",
        "i can come", "i have sent", "i transferred"
    )

    fun isApprovedTarget(identifier: String, isGroup: Boolean, allowedContacts: Set<String>, allowedGroups: Set<String>): Boolean {
        val normalized = identifier.trim().lowercase()
        if (normalized.isBlank()) return false
        val allowed = if (isGroup) allowedGroups else allowedContacts
        return allowed.any { it.trim().equals(normalized, ignoreCase = true) }
    }

    fun requiresOwnerReview(message: String): Boolean {
        val normalized = message.lowercase()
        return normalized.isBlank() || reviewTerms.any { normalized.contains(it) }
    }

    fun validatedAiReply(raw: String): String? {
        val clean = raw.trim()
        val normalized = clean.lowercase()
        if (clean.isBlank() || clean.length > 700 || clean.contains("\n") ||
            clean.contains("NEEDS_OWNER_REVIEW", ignoreCase = true) ||
            clean.contains("```") || clean.contains("<") || clean.contains(">") ||
            unsafeReplyTerms.any { normalized.contains(it) }
        ) return null
        val transparent = if (normalized.contains("ai assistant for michael")) clean
            else "AI assistant for Michael: $clean"
        return transparent.takeIf { it.length <= 760 }
    }
}
