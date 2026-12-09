package com.michael.myandroidai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Optional local learning. Disabled by default; disabling destroys its Keystore key. */
object AgentLearningStore {
    private const val PREFS = "agent_learning_encrypted"
    private const val ENABLED = "enabled"
    private const val DATA = "records"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ENABLED, false)

    @Synchronized
    fun setEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!enabled) {
            AgentAuditLog.cryptoShredLearning(context)
            prefs.edit().putBoolean(ENABLED, false).remove(DATA).commit()
        } else {
            prefs.edit().putBoolean(ENABLED, true).commit()
        }
    }

    @Synchronized
    fun append(context: Context, category: String, value: String) {
        if (!isEnabled(context) || category.length > 40 || value.length > 500) return
        val records = read(context).toMutableList()
        records.add(0, JSONObject().put("category", category).put("value", value).put("at", System.currentTimeMillis()))
        val json = JSONArray()
        records.take(100).forEach { json.put(it) }
        val encrypted = AgentAuditLog.encryptLearning(context, json.toString())
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(DATA, encrypted).commit()
    }

    @Synchronized
    fun read(context: Context): List<JSONObject> {
        if (!isEnabled(context)) return emptyList()
        val encrypted = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(DATA, null) ?: return emptyList()
        val plaintext = AgentAuditLog.decryptLearning(context, encrypted) ?: return emptyList()
        return try {
            val json = JSONArray(plaintext)
            (0 until json.length()).mapNotNull { json.optJSONObject(it) }
        } catch (_: Exception) { emptyList() }
    }

    fun clear(context: Context) {
        AgentAuditLog.cryptoShredLearning(context)
    }
}
