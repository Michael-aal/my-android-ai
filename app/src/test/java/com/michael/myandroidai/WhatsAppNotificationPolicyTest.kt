package com.michael.myandroidai

import org.junit.Assert.*
import org.junit.Test

class WhatsAppNotificationPolicyTest {
    @Test fun directChatCannotBeAuthorizedByGroupAllowlist() {
        assertFalse(WhatsAppNotificationPolicy.isApprovedTarget("Study Group", false, emptySet(), setOf("study group")))
    }
    @Test fun groupCannotBeAuthorizedByContactAllowlist() {
        assertFalse(WhatsAppNotificationPolicy.isApprovedTarget("Michael", true, setOf("michael"), emptySet()))
    }
    @Test fun matchingTargetIsCaseAndWhitespaceInsensitive() {
        assertTrue(WhatsAppNotificationPolicy.isApprovedTarget(" Study Group ", true, emptySet(), setOf("study group")))
    }
    @Test fun sensitiveAndCommitmentRequestsRequireOwnerReview() {
        assertTrue(WhatsAppNotificationPolicy.requiresOwnerReview("Please send the bank transfer"))
        assertTrue(WhatsAppNotificationPolicy.requiresOwnerReview("Are you available tomorrow?"))
        assertFalse(WhatsAppNotificationPolicy.requiresOwnerReview("Hello there"))
    }
    @Test fun aiReplyRejectsSensitiveDetailsAndCommitments() {
        assertNull(WhatsAppNotificationPolicy.validatedAiReply("My password is 1234"))
        assertNull(WhatsAppNotificationPolicy.validatedAiReply("I promise I will attend"))
    }
    @Test fun aiReplyMustBePlainTextAndIdentifyAssistant() {
        assertEquals("AI assistant for Michael: Hello there.", WhatsAppNotificationPolicy.validatedAiReply("Hello there."))
        assertNull(WhatsAppNotificationPolicy.validatedAiReply("Hello\nthere"))
        assertNull(WhatsAppNotificationPolicy.validatedAiReply("NEEDS_OWNER_REVIEW"))
    }
}
