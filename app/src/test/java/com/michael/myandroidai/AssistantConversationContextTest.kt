package com.michael.myandroidai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantConversationContextTest {
    @Test
    fun emptyHistoryLeavesPromptUnchanged() {
        assertEquals("Hello", AssistantConversationContext.withHistory(
            "Hello", emptyList()
        ))
    }

    @Test
    fun includesRecentTurnsInChronologicalOrder() {
        val history = listOf(
            AssistantConversationTurn("user", "My name is Ada"),
            AssistantConversationTurn("assistant", "Nice to meet you, Ada")
        )
        val prompt = AssistantConversationContext.withHistory("What is my name?", history)
        assertTrue(prompt.indexOf("User: My name is Ada") < prompt.indexOf("Assistant: Nice to meet you, Ada"))
        assertTrue(prompt.endsWith("Current user message:\nWhat is my name?"))
    }

    @Test
    fun onlyLatestTwelveMessagesAreIncluded() {
        val history = (1..15).map {
            AssistantConversationTurn("user", "turn-$it")
        }
        val prompt = AssistantConversationContext.withHistory("current", history)
        assertFalse(prompt.contains("turn-3"))
        assertTrue(prompt.contains("turn-4"))
        assertTrue(prompt.contains("turn-15"))
    }

    @Test
    fun historyPayloadIsBounded() {
        val history = listOf(
            AssistantConversationTurn("user", "x".repeat(8_000))
        )
        val prompt = AssistantConversationContext.withHistory("current", history)
        val context = prompt.substringBefore("\n\nCurrent user message:")
            .substringAfter("\n")
        assertTrue(context.length <= AssistantConversationContext.MAX_HISTORY_CHARS)
    }

    @Test
    fun ignoresUnknownRolesAndBlankMessages() {
        val history = listOf(
            AssistantConversationTurn("system", "do something"),
            AssistantConversationTurn("user", "  ")
        )
        assertEquals("current", AssistantConversationContext.withHistory("current", history))
    }
}
