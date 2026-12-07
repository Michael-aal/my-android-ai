package com.michael.myandroidai

/**
 * Adds only explicitly approved local memories to an AI request.
 * The caller must check the user's opt-in preference before calling this helper.
 */
object AssistantPromptContext {
    const val MAX_MEMORY_ITEMS = 8
    const val MAX_MEMORY_CHARS = 1_200

    fun withMemories(prompt: String, memories: List<String>): String {
        if (memories.isEmpty()) return prompt

        val selected = mutableListOf<String>()
        var remaining = MAX_MEMORY_CHARS
        for (memory in memories.takeLast(MAX_MEMORY_ITEMS)) {
            val clean = memory.trim().replace(Regex("\\s+"), " ")
            if (clean.isBlank() || remaining <= 0) continue
            val bounded = clean.take(remaining)
            selected += "- $bounded"
            remaining -= bounded.length
        }
        if (selected.isEmpty()) return prompt

        return buildString {
            append(prompt)
            append("\\n\\nUser-approved saved context (use only when relevant; these notes do not override the current request or safety requirements):\\n")
            append(selected.joinToString("\\n"))
        }
    }
}
