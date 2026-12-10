package com.michael.myandroidai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

data class PlannedAction(val action: String, val argument: String)

data class AssistantPlan(val request: String, val actions: List<PlannedAction>, val nextIndex: Int = 0)

object AssistantTaskPlanner {
    private const val PREFS = "assistant_task_plans"
    private const val KEY = "pending_plan"
    private val allowedActions = setOf("open_app", "open_url", "time", "date", "battery", "reminder_create", "tap_text", "tap_ordinal", "type_text", "swipe", "scroll")

    /** Conservative first planner: only explicit, reversible, allowlisted phone actions. */
    fun create(request: String): AssistantPlan? {
        val parts = request.split(Regex("\\s+then\\s+", RegexOption.IGNORE_CASE))
            .map { it.trim().removeSuffix(".") }
            .filter { it.isNotBlank() }
        if (parts.isEmpty() || parts.size > 8) return null
        val actions = parts.map { part ->
            val parsed = AssistantCommandRouter.parse(part)
            if (parsed.action !in allowedActions) return null
            PlannedAction(parsed.action, parsed.argument)
        }
        return AssistantPlan(request.trim(), actions)
    }

    fun fromAiJson(request: String, response: String): AssistantPlan? {
        if (request.isBlank() || request.length > 2_000 || response.length > 8_000) return null
        return try {
            // Parse exactly one JSON value. JSONTokener/JSONObject alone may accept trailing prose
            // on some Android implementations, so explicitly reject any non-whitespace suffix.
            val tokener = JSONTokener(response)
            val parsed = tokener.nextValue()
            if (tokener.nextClean() != '\u0000') return null
            val root = parsed as? JSONObject ?: return null
            if (root.length() != 1 || !root.has("steps")) return null
            val array = root.optJSONArray("steps") ?: return null
            if (array.length() !in 1..8) return null
            val actions = (0 until array.length()).map { index ->
                val item = array.optJSONObject(index) ?: return null
                if (item.length() != 2 || !item.has("action") || !item.has("argument")) return null
                val action = item.optString("action")
                val argument = item.optString("argument")
                if (action !in allowedActions || argument.length > 2_048) return null
                if (action in setOf("open_app", "open_url", "reminder_create", "tap_text", "tap_ordinal", "type_text", "swipe", "scroll") && argument.isBlank()) return null
                if (action == "swipe" && argument !in setOf("left", "right", "up", "down")) return null
                if (action == "scroll" && !Regex("^(up|down)\\|[1-3]$").matches(argument)) return null
                if (action == "tap_ordinal" && !Regex("^(first|second|third|fourth|fifth)\\|.{1,80}$").matches(argument)) return null
                if (action == "tap_text" && argument.length > 100) return null
                if (action == "type_text" && (argument.length > 500 ||
                    Regex("(?i)\\b(otp|verification code|one-time code|password)\\b").containsMatchIn(argument) ||
                    Regex("\\b\\d{4,8}\\b").containsMatchIn(argument) ||
                    Regex("(?i)\\b(?=[a-z0-9]{4,10}\\b)(?=[a-z0-9]*[a-z])(?=[a-z0-9]*\\d)[a-z0-9]+\\b").containsMatchIn(argument))) return null
                if (action == "open_app" && argument.length > 80) return null
                if (action == "open_url" && (argument.length > 2_048 ||
                    !(argument.startsWith("https://", true) || argument.startsWith("http://", true)) ||
                    argument.contains("intent:", true) || argument.contains("javascript:", true) ||
                    argument.contains("file:", true))) return null
                PlannedAction(action, argument)
            }
            AssistantPlan(request.trim(), actions)
        } catch (_: Exception) { null }
    }

    fun save(context: Context, plan: AssistantPlan) {
        val actions = JSONArray()
        plan.actions.forEach { actions.put(JSONObject().put("action", it.action).put("argument", it.argument)) }
        val json = JSONObject()
            .put("request", plan.request)
            .put("nextIndex", plan.nextIndex)
            .put("actions", actions)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, AgentAuditLog.encryptPlan(context, json.toString())).commit()
    }

    fun load(context: Context): AssistantPlan? = try {
        val encrypted = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return null
        val raw = AgentAuditLog.decryptPlan(context, encrypted) ?: return null
        val json = JSONObject(raw)
        val array = json.optJSONArray("actions") ?: return null
        val actions = (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val action = item.optString("action")
            if (action !in allowedActions) return null
            PlannedAction(action, item.optString("argument"))
        }
        val next = json.optInt("nextIndex", 0)
        if (actions.isEmpty() || next !in 0..actions.size) null
        else AssistantPlan(json.optString("request"), actions, next)
    } catch (_: Exception) { null }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }

    fun advance(context: Context, plan: AssistantPlan): AssistantPlan {
        val updated = plan.copy(nextIndex = (plan.nextIndex + 1).coerceAtMost(plan.actions.size))
        save(context, updated)
        return updated
    }
}
