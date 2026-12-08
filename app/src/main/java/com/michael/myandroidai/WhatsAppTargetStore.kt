package com.michael.myandroidai

import android.content.Context
import java.util.Locale

/**
 * Small on-device directory of conversation names the owner explicitly chooses.
 * It stores labels only: no phone numbers, message contents, or WhatsApp account data.
 */
object WhatsAppTargetStore {
    data class Target(val name: String, val kind: String)

    private const val PREFS = "whatsapp_target_directory"
    private const val KEY_TARGETS = "targets"

    @Synchronized
    fun save(context: Context, name: String, kind: String): Boolean {
        val cleanName = name.trim().replace("\\t", " ").replace("\\n", " ")
        val cleanKind = kind.trim().lowercase(Locale.ROOT)
        if (cleanName.length !in 2..80 || cleanKind !in setOf("contact", "group")) return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val entries = prefs.getStringSet(KEY_TARGETS, emptySet()).orEmpty().toMutableSet()
        entries.removeAll { decode(it)?.name?.equals(cleanName, ignoreCase = true) == true }
        entries.add("$cleanKind\\t$cleanName")
        return prefs.edit().putStringSet(KEY_TARGETS, entries).commit()
    }

    @Synchronized
    fun list(context: Context): List<Target> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_TARGETS, emptySet()).orEmpty()
            .mapNotNull(::decode)
            .sortedWith(compareBy<Target> { it.kind }.thenBy { it.name.lowercase(Locale.ROOT) })

    fun find(context: Context, name: String): Target? =
        list(context).firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

    @Synchronized
    fun remove(context: Context, name: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val entries = prefs.getStringSet(KEY_TARGETS, emptySet()).orEmpty().toMutableSet()
        val removed = entries.removeAll { decode(it)?.name?.equals(name.trim(), ignoreCase = true) == true }
        if (!removed) return false
        return prefs.edit().putStringSet(KEY_TARGETS, entries).commit()
    }

    private fun decode(value: String): Target? {
        val split = value.split('\\t', limit = 2)
        if (split.size != 2 || split[1].isBlank()) return null
        if (split[0] !in setOf("contact", "group")) return null
        return Target(split[1], split[0])
    }
}
