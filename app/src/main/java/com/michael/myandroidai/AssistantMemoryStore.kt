package com.michael.myandroidai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Explicit, local-only memory. Nothing is saved unless the user asks. */
object AssistantMemoryStore {
    private const val PREFS = "assistant_memory"
    private const val ITEMS = "items"
    private const val AI_CONTEXT_ENABLED = "ai_context_enabled"
    private const val MAX_ITEMS = 100

    fun isAiContextEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(AI_CONTEXT_ENABLED, false)

    fun setAiContextEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(AI_CONTEXT_ENABLED, enabled).apply()
    }

    @Synchronized
    fun remember(context: Context, value: String): Boolean {
        val clean = value.trim().take(500)
        if (clean.isBlank()) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val items = read(prefs.getString(ITEMS, null))
        if ((0 until items.length()).any { items.optJSONObject(it)?.optString("text")?.equals(clean, true) == true }) return true
        items.put(JSONObject().put("text", clean).put("createdAt", System.currentTimeMillis()))
        while (items.length() > MAX_ITEMS) items.remove(0)
        return prefs.edit().putString(ITEMS, items.toString()).commit()
    }

    @Synchronized
    fun recall(context: Context, query: String = ""): List<String> {
        val items = read(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(ITEMS, null))
        val needle = query.trim()
        return (0 until items.length()).mapNotNull { items.optJSONObject(it)?.optString("text") }
            .filter { needle.isBlank() || it.contains(needle, true) }
            .takeLast(20)
    }

    @Synchronized
    fun forget(context: Context, query: String): Int {
        val needle = query.trim()
        if (needle.isBlank()) return 0
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val old = read(prefs.getString(ITEMS, null))
        val kept = JSONArray()
        var removed = 0
        for (i in 0 until old.length()) {
            val item = old.optJSONObject(i) ?: continue
            if (item.optString("text").contains(needle, true)) removed++ else kept.put(item)
        }
        prefs.edit().putString(ITEMS, kept.toString()).apply()
        return removed
    }

    @Synchronized
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(ITEMS).apply()
    }

    private fun read(raw: String?): JSONArray = try { JSONArray(raw ?: "[]") } catch (_: Exception) { JSONArray() }
}
