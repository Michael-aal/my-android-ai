package com.michael.myandroidai

internal class WhatsAppNotificationGate {
    /**
     * Deduplicate only the same posted notification. A chat-level cooldown is
     * deliberately avoided: it silently drops legitimate consecutive messages.
     */
    fun canClaim(chat: String, signature: String, seen: Set<String>): Boolean =
        chat.isNotBlank() && signature.isNotBlank() && signature !in seen
}

internal data class WhatsAppQueuedReply<T>(val signature: String, val payload: T)

internal class WhatsAppConversationQueue<T>(private val maxPendingPerChat: Int = 6) {
    enum class EnqueueResult { START_NOW, QUEUED, FULL }

    private val queues = mutableMapOf<String, java.util.ArrayDeque<WhatsAppQueuedReply<T>>>()

    @Synchronized
    fun enqueue(chatKey: String, item: WhatsAppQueuedReply<T>): EnqueueResult {
        if (chatKey.isBlank() || item.signature.isBlank()) return EnqueueResult.FULL
        val queue = queues.getOrPut(chatKey) { java.util.ArrayDeque() }
        if (queue.size >= maxPendingPerChat) return EnqueueResult.FULL
        queue.addLast(item)
        return if (queue.size == 1) EnqueueResult.START_NOW else EnqueueResult.QUEUED
    }

    @Synchronized
    fun current(chatKey: String): WhatsAppQueuedReply<T>? = queues[chatKey]?.peekFirst()

    @Synchronized
    fun isCurrent(chatKey: String, signature: String): Boolean =
        queues[chatKey]?.peekFirst()?.signature == signature

    /** Completes only the matching in-flight item and returns the next queued item. */
    @Synchronized
    fun complete(chatKey: String, signature: String): WhatsAppQueuedReply<T>? {
        val queue = queues[chatKey] ?: return null
        if (queue.peekFirst()?.signature != signature) return null
        queue.removeFirst()
        if (queue.isEmpty()) {
            queues.remove(chatKey)
            return null
        }
        return queue.peekFirst()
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

    /**
     * Older WhatsApp notifications may omit the group flag. In that case infer
     * the target type only when exactly one allowlist matches; ambiguous names
     * fail closed rather than authorizing the wrong conversation.
     */
    fun resolveGroupTarget(
        identifier: String,
        allowedContacts: Set<String>,
        allowedGroups: Set<String>
    ): Boolean? {
        val contactMatch = isApprovedTarget(identifier, false, allowedContacts, allowedGroups)
        val groupMatch = isApprovedTarget(identifier, true, allowedContacts, allowedGroups)
        return when {
            contactMatch && !groupMatch -> false
            groupMatch && !contactMatch -> true
            else -> null
        }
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
