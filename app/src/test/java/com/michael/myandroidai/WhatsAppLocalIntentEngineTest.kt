package com.michael.myandroidai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppLocalIntentEngineTest {
    @Test
    fun greetingUsesTransparentAssistantIdentity() {
        val reply = WhatsAppLocalIntentEngine.reply("Hello")
        assertTrue(reply.orEmpty().contains("AI assistant"))
    }

    @Test
    fun thankYouHasSimpleOfflineReply() {
        assertTrue(WhatsAppLocalIntentEngine.reply("Thank you").orEmpty().contains("AI assistant"))
    }

    @Test
    fun unknownPersonalQuestionIsNotGuessed() {
        assertNull(WhatsAppLocalIntentEngine.reply("Can you lend me money tomorrow?"))
    }

    @Test
    fun aiPromptRequiresTextOnlyAndOwnerReviewForUnclearMessages() {
        val prompt = WhatsAppReplyPromptPolicy.buildPrompt("Are you available?")
        assertTrue(prompt.contains("Never reveal private reasoning"))
        assertTrue(prompt.contains("plain-text final reply"))
        assertTrue(prompt.contains("NEEDS_OWNER_REVIEW"))
        assertTrue(prompt.contains("Never pretend to be Michael"))
    }
}
