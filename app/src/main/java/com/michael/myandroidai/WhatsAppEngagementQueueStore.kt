package com.michael.myandroidai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.Locale

/**
 * Owner-directed multi-chat work queue. It tracks review work only; it never sends
 * messages, schedules background outreach, or reads chat content.
 */
object WhatsAppEngagementQueueStore {
    data class Task(
        val id: String,
        val targetName: String,
        val kind: String,
        val objective: String,
        val status: String,
        val createdAt: Long
    )

    private const val PREFS = "whatsapp_engagement_queue"
    private const val TASKS = "tasks"
    private const val PAUSED = "paused"
    private const val MAX_TASKS = 50

    fun normalizeObjective(value: String): String? =
        value.trim().replace(Regex("\\s+"), " ").takeIf { it.length in 4..240 }

    internal fun hasCapacity(currentCount: Int, requestedCount: Int): Boolean =
        currentCount in 0..MAX_TASKS && requestedCount > 0 && requestedCount <= MAX_TASKS - currentCount

    @Synchronized
    fun createBatch(context: Context, targets: List<WhatsAppTargetStore.Target>, objective: String): Boolean {
        val cleanObjective = normalizeObjective(objective) ?: return false
        val validTargets = targets.asSequence()
            .filter { it.name.trim().length in 2..80 && it.kind in setOf("contact", "group") }
            .distinctBy { "${it.kind}:${it.name.trim().lowercase(Locale.ROOT)}" }
            .take(MAX_TASKS)
            .toList()
        if (validTargets.isEmpty()) return false
        val current = readTasks(context).toMutableList()
        if (!hasCapacity(current.size, validTargets.size)) return false
        validTargets.forEach { target ->
            current.add(Task(
                UUID.randomUUID().toString(),
                target.name.trim(),
                target.kind,
                cleanObjective,
                "needs_review",
                System.currentTimeMillis()
            ))
        }
        return writeTasks(context, current)
    }

    @Synchronized
    fun list(context: Context): List<Task> = readTasks(context)

    @Synchronized
    fun updateStatus(context: Context, id: String, status: String): Boolean {
        if (status !in setOf("reviewed", "skipped")) return false
        val tasks = readTasks(context).toMutableList()
        val index = tasks.indexOfFirst { it.id == id && it.status == "needs_review" }
        if (index < 0) return false
        tasks[index] = tasks[index].copy(status = status)
        return writeTasks(context, tasks)
    }

    fun isPaused(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(PAUSED, false)

    fun setPaused(context: Context, paused: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(PAUSED, paused).apply()
    }

    @Synchronized
    fun clearFinished(context: Context): Boolean {
        val remaining = readTasks(context).filter { it.status == "needs_review" }
        return writeTasks(context, remaining)
    }

    private fun readTasks(context: Context): List<Task> = try {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(TASKS, "[]") ?: "[]"
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val status = item.optString("status")
            val kind = item.optString("kind")
            val name = item.optString("targetName").trim()
            if (name.isBlank() || kind !in setOf("contact", "group") ||
                status !in setOf("needs_review", "reviewed", "skipped")) return@mapNotNull null
            Task(
                item.optString("id"),
                name,
                kind,
                item.optString("objective"),
                status,
                item.optLong("createdAt")
            )
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun writeTasks(context: Context, tasks: List<Task>): Boolean {
        val array = JSONArray()
        tasks.takeLast(MAX_TASKS).forEach { task ->
            array.put(JSONObject()
                .put("id", task.id)
                .put("targetName", task.targetName)
                .put("kind", task.kind)
                .put("objective", task.objective)
                .put("status", task.status)
                .put("createdAt", task.createdAt))
        }
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(TASKS, array.toString()).commit()
    }
}
