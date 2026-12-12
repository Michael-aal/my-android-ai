package com.michael.myandroidai

import android.content.Context
import java.util.Locale

/**
 * Explicit, local-only group assistant approval.
 *
 * It stores group labels and mode flags only. It never reads WhatsApp messages,
 * observes notifications, or sends content. Message text is processed only after
 * the owner explicitly shares it with this app.
 */
object WhatsAppGroupAssistantPreferences {
    private const val PREFS = "whatsapp_group_assistant"
    private const val APPROVED = "approved_groups"
    private const val REPLY_ENABLED = "reply_enabled_groups"
    private const val ANNOUNCEMENTS_ENABLED = "announcements_enabled_groups"

    internal fun normalizeGroupKey(name: String): String? {
        val clean = name.trim().replace(Regex("\\s+"), " ")
        if (clean.length !in 2..80) return null
        return clean.lowercase(Locale.ROOT)
    }

    private fun values(context: Context, field: String): MutableSet<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(field, emptySet()).orEmpty().toMutableSet()

    private fun update(context: Context, field: String, name: String, enabled: Boolean): Boolean {
        val normalized = normalizeGroupKey(name) ?: return false
        val set = values(context, field)
        if (enabled) set.add(normalized) else set.remove(normalized)
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putStringSet(field, set).commit()
    }

    fun isApproved(context: Context, groupName: String): Boolean =
        normalizeGroupKey(groupName)?.let { it in values(context, APPROVED) } == true

    fun repliesEnabled(context: Context, groupName: String): Boolean =
        isApproved(context, groupName) &&
            (normalizeGroupKey(groupName)?.let { it in values(context, REPLY_ENABLED) } == true)

    fun announcementsEnabled(context: Context, groupName: String): Boolean =
        isApproved(context, groupName) &&
            (normalizeGroupKey(groupName)?.let { it in values(context, ANNOUNCEMENTS_ENABLED) } == true)

    @Synchronized
    fun setApproval(
        context: Context,
        groupName: String,
        approved: Boolean,
        replies: Boolean = false,
        announcements: Boolean = false
    ): Boolean {
        val normalized = normalizeGroupKey(groupName) ?: return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val approvedSet = values(context, APPROVED)
        val replySet = values(context, REPLY_ENABLED)
        val announcementSet = values(context, ANNOUNCEMENTS_ENABLED)
        if (approved) {
            approvedSet.add(normalized)
            if (replies) replySet.add(normalized) else replySet.remove(normalized)
            if (announcements) announcementSet.add(normalized) else announcementSet.remove(normalized)
        } else {
            approvedSet.remove(normalized)
            replySet.remove(normalized)
            announcementSet.remove(normalized)
        }
        return prefs.edit()
            .putStringSet(APPROVED, approvedSet)
            .putStringSet(REPLY_ENABLED, replySet)
            .putStringSet(ANNOUNCEMENTS_ENABLED, announcementSet)
            .commit()
    }

    fun revoke(context: Context, groupName: String): Boolean =
        setApproval(context, groupName, approved = false)
}
