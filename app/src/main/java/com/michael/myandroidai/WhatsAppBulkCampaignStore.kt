package com.michael.myandroidai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

/**
 * Consent-based, user-mediated WhatsApp campaign drafts.
 *
 * This store never opens WhatsApp, sends messages, schedules outreach, or automates taps.
 * The UI must show the exact recipients and message, require an explicit confirmation,
 * and let the owner cancel before handing each draft to WhatsApp for manual sending.
 */
object WhatsAppBulkCampaignStore {
    enum class CampaignStatus { DRAFT, CONFIRMED, CANCELLED }
    enum class RecipientStatus { PENDING, OWNER_MARKED_SENT, SKIPPED }

    data class Recipient(
        val key: String,
        val displayName: String,
        val kind: String,
        val status: RecipientStatus = RecipientStatus.PENDING
    )

    data class Campaign(
        val id: String,
        val message: String,
        val recipients: List<Recipient>,
        val status: CampaignStatus,
        val createdAt: Long,
        val confirmedAt: Long = 0L
    )

    private const val PREFS = "whatsapp_bulk_campaigns"
    private const val CAMPAIGNS = "campaigns"
    private const val OPT_INS = "recipient_opt_ins"
    const val MAX_RECIPIENTS = 20
    const val MAX_MESSAGE_LENGTH = 2000
    private const val DUPLICATE_WINDOW_MS = 24 * 60 * 60 * 1000L
    private const val MAX_CAMPAIGNS = 30

    fun recipientKey(kind: String, name: String): String? {
        val cleanKind = kind.trim().lowercase(Locale.ROOT)
        val cleanName = name.trim().replace(Regex("\\s+"), " ")
        if (cleanKind !in setOf("contact", "group") || cleanName.length !in 2..80) return null
        return "$cleanKind:${cleanName.lowercase(Locale.ROOT)}"
    }

    fun normalizeMessage(value: String): String? =
        value.trim().takeIf { it.isNotEmpty() && it.length <= MAX_MESSAGE_LENGTH }

    fun normalizeRecipients(targets: List<WhatsAppTargetStore.Target>): List<Recipient> {
        val unique = LinkedHashMap<String, Recipient>()
        targets.forEach { target ->
            val key = recipientKey(target.kind, target.name) ?: return@forEach
            unique.putIfAbsent(key, Recipient(key, target.name.trim(), target.kind))
        }
        return unique.values.toList()
    }

    @Synchronized
    fun setRecipientOptIn(context: Context, kind: String, name: String, optedIn: Boolean): Boolean {
        val key = recipientKey(kind, name) ?: return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val values = prefs.getStringSet(OPT_INS, emptySet()).orEmpty().toMutableSet()
        if (optedIn) values.add(key) else values.remove(key)
        return prefs.edit().putStringSet(OPT_INS, values).commit()
    }

    fun optedInRecipients(context: Context): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(OPT_INS, emptySet()).orEmpty().toSet()

    @Synchronized
    fun createDraft(
        context: Context,
        targets: List<WhatsAppTargetStore.Target>,
        message: String,
        now: Long = System.currentTimeMillis()
    ): Campaign? {
        val cleanMessage = normalizeMessage(message) ?: return null
        val recipients = normalizeRecipients(targets)
        if (recipients.isEmpty() || recipients.size > MAX_RECIPIENTS) return null

        val allowed = optedInRecipients(context)
        if (recipients.any { it.key !in allowed }) return null

        val existing = readCampaigns(context)
        if (existing.size >= MAX_CAMPAIGNS) return null
        val digest = messageDigest(cleanMessage)
        val recentlyUsed = existing.asSequence()
            .filter { now - it.createdAt in 0..DUPLICATE_WINDOW_MS && it.status != CampaignStatus.CANCELLED }
            .flatMap { campaign -> campaign.recipients.asSequence().map { it.key to messageDigest(campaign.message) } }
            .toSet()
        if (recipients.any { (it.key to digest) in recentlyUsed }) return null

        val campaign = Campaign(
            id = UUID.randomUUID().toString(),
            message = cleanMessage,
            recipients = recipients,
            status = CampaignStatus.DRAFT,
            createdAt = now
        )
        return if (writeCampaigns(context, existing + campaign)) campaign else null
    }

    @Synchronized
    fun confirm(context: Context, campaignId: String, now: Long = System.currentTimeMillis()): Boolean =
        updateCampaign(context, campaignId) { campaign ->
            if (campaign.status != CampaignStatus.DRAFT) null
            else campaign.copy(status = CampaignStatus.CONFIRMED, confirmedAt = now)
        }

    @Synchronized
    fun cancel(context: Context, campaignId: String): Boolean =
        updateCampaign(context, campaignId) { campaign ->
            if (campaign.status == CampaignStatus.CANCELLED) null
            else campaign.copy(status = CampaignStatus.CANCELLED)
        }

    @Synchronized
    fun markOwnerSent(context: Context, campaignId: String, recipientKey: String): Boolean =
        updateCampaign(context, campaignId) { campaign ->
            if (campaign.status != CampaignStatus.CONFIRMED) null
            else {
                val index = campaign.recipients.indexOfFirst { it.key == recipientKey && it.status == RecipientStatus.PENDING }
                if (index < 0) null else campaign.copy(recipients = campaign.recipients.toMutableList().also {
                    it[index] = it[index].copy(status = RecipientStatus.OWNER_MARKED_SENT)
                })
            }
        }

    @Synchronized
    fun skipRecipient(context: Context, campaignId: String, recipientKey: String): Boolean =
        updateCampaign(context, campaignId) { campaign ->
            if (campaign.status != CampaignStatus.CONFIRMED) null
            else {
                val index = campaign.recipients.indexOfFirst { it.key == recipientKey && it.status == RecipientStatus.PENDING }
                if (index < 0) null else campaign.copy(recipients = campaign.recipients.toMutableList().also {
                    it[index] = it[index].copy(status = RecipientStatus.SKIPPED)
                })
            }
        }

    fun list(context: Context): List<Campaign> = readCampaigns(context).sortedByDescending { it.createdAt }

    private fun updateCampaign(context: Context, id: String, transform: (Campaign) -> Campaign?): Boolean {
        val campaigns = readCampaigns(context).toMutableList()
        val index = campaigns.indexOfFirst { it.id == id }
        if (index < 0) return false
        val updated = transform(campaigns[index]) ?: return false
        campaigns[index] = updated
        return writeCampaigns(context, campaigns)
    }

    private fun messageDigest(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.trim().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun readCampaigns(context: Context): List<Campaign> = try {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(CAMPAIGNS, "[]") ?: "[]"
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { i ->
            val item = array.optJSONObject(i) ?: return@mapNotNull null
            val status = runCatching { CampaignStatus.valueOf(item.optString("status")) }.getOrNull()
                ?: return@mapNotNull null
            val list = item.optJSONArray("recipients") ?: JSONArray()
            val recipients = (0 until list.length()).mapNotNull { j ->
                val row = list.optJSONObject(j) ?: return@mapNotNull null
                val kind = row.optString("kind")
                val name = row.optString("displayName")
                val key = recipientKey(kind, name) ?: return@mapNotNull null
                val recipientStatus = runCatching { RecipientStatus.valueOf(row.optString("status")) }.getOrNull()
                    ?: return@mapNotNull null
                Recipient(key, name, kind, recipientStatus)
            }
            Campaign(item.optString("id"), item.optString("message"), recipients, status,
                item.optLong("createdAt"), item.optLong("confirmedAt"))
        }
    } catch (_: Exception) { emptyList() }

    private fun writeCampaigns(context: Context, campaigns: List<Campaign>): Boolean {
        val array = JSONArray()
        campaigns.takeLast(MAX_CAMPAIGNS).forEach { campaign ->
            val recipients = JSONArray()
            campaign.recipients.forEach { recipient ->
                recipients.put(JSONObject()
                    .put("displayName", recipient.displayName)
                    .put("kind", recipient.kind)
                    .put("status", recipient.status.name))
            }
            array.put(JSONObject()
                .put("id", campaign.id)
                .put("message", campaign.message)
                .put("recipients", recipients)
                .put("status", campaign.status.name)
                .put("createdAt", campaign.createdAt)
                .put("confirmedAt", campaign.confirmedAt))
        }
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(CAMPAIGNS, array.toString()).commit()
    }
}
