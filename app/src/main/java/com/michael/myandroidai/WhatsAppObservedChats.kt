package com.michael.myandroidai

import android.content.Context

/** Stores only group titles surfaced by WhatsApp notifications or entered by the owner. */
object WhatsAppObservedChats {
    private const val PREFS = "whatsapp_observed_chats"
    private const val GROUPS = "observed_group_titles"

    fun addGroup(context: Context, title: String) {
        val clean = title.trim()
        if (clean.isBlank()) return
        val values = groups(context).toMutableSet()
        values.add(clean)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putStringSet(GROUPS, values).apply()
    }

    fun groups(context: Context): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(GROUPS, emptySet())?.toSet() ?: emptySet()
}
