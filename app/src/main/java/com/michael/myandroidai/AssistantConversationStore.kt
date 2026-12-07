package com.michael.myandroidai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class AssistantConversationTurn(val role: String, val content: String)

/** Bounded, app-private conversation history. Provider sharing is a separate opt-in. */
object AssistantConversationStore {
    private const val PREFS = "assistant_conversation"
    private const val HISTORY = "history"
    private const val AI_CONTEXT_ENABLED = "ai_context_enabled"
    const val MAX_MESSAGES = 12
    const val MAX_STORED_CHARS = 6_000

    fun isAiContextEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(AI_CONTEXT_ENABLED, false)

    fun setAiContextEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(AI_CONTEXT_ENABLED, enabled).apply()
    }

    @Synchronized
    fun append(context: Context, role: String, content: String): Boolean {
        if (role !in setOf("user", "assistant")) return false
        val clean = content.trim().take(MAX_STORED_CHARS)
        if (clean.isBlank()) return false

        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val items = read(prefs.getString(HISTORY, null))
        items.put(JSONObject().put("role", role).put("content", clean))
        while (items.length() > MAX_MESSAGES || totalChars(items) > MAX_STORED_CHARS) {
            if (items.length() == 0) break
            items.remove(0)
        }
        return prefs.edit().putString(HISTORY, items.toString()).commit()
    }

    @Synchronized
    fun recall(context: Context): List<AssistantConversationTurn> {
        val items = read(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(HISTORY, null))
        return (0 until items.length()).mapNotNull { index ->
            val item = items.optJSONObject(index) ?: return@mapNotNull null
            val role = item.optString("role")
            val content = item.optString("content").trim()
            if (role in setOf("user", "assistant") && content.isNotBlank()) {
                AssistantConversationTurn(role, content)
            } else null
        }
    }

    @Synchronized
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(HISTORY).apply()
    }

    private fun totalChars(items: JSONArray): Int =
        (0 until items.length()).sumOf { items.optJSONObject(it)?.optString("content")?.length ?: 0 }

    private fun read(raw: String?): JSONArray = try {
        JSONArray(raw ?: "[]")
    } catch (_: Exception) {
        JSONArray()
    }
}
