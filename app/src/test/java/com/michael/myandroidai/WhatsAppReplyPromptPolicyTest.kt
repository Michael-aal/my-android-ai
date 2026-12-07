package com.michael.myandroidai

import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppReplyPromptPolicyTest {
    @Test
    fun promptRequiresPrivateThinkingAndTextOnlyFinalReply() {
        val prompt = WhatsAppReplyPromptPolicy.buildPrompt("Are you available tomorrow?")
        assertTrue(prompt.contains("privately"))
        assertTrue(prompt.contains("Never reveal private reasoning"))
        assertTrue(prompt.contains("plain-text final reply"))
        assertTrue(prompt.contains("Do not generate audio"))
        assertTrue(prompt.contains("NEEDS_OWNER_REVIEW"))
    }
}
