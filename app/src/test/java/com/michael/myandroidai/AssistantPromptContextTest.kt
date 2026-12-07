package com.michael.myandroidai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantPromptContextTest {
    @Test
    fun leavesPromptUnchangedWhenNoMemoriesAreProvided() {
        assertEquals("Explain Kotlin coroutines.", AssistantPromptContext.withMemories(
            "Explain Kotlin coroutines.", emptyList()
        ))
    }

    @Test
    fun appendsOnlyTheMostRecentEightMemories() {
        val memories = (1..10).map { "memory-$it" }
        val result = AssistantPromptContext.withMemories("Help me plan.", memories)
        assertFalse(result.contains("memory-1"))
        assertFalse(result.contains("memory-2"))
        assertTrue(result.contains("memory-3"))
        assertTrue(result.contains("memory-10"))
    }

    @Test
    fun boundsTheTotalMemoryContext() {
        val result = AssistantPromptContext.withMemories("Prompt", listOf("x".repeat(2_000)))
        val appended = result.substringAfter("User-approved saved context")
        assertTrue(appended.length <= AssistantPromptContext.MAX_MEMORY_CHARS + 120)
    }

    @Test
    fun ignoresBlankMemoryItems() {
        assertEquals("Prompt", AssistantPromptContext.withMemories("Prompt", listOf(" ", "\n")))
    }
}
