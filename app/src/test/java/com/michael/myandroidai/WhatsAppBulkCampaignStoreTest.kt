package com.michael.myandroidai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppBulkCampaignStoreTest {
    @Test
    fun recipientKeyNormalizesCaseAndWhitespace() {
        assertEquals("contact:ada lovelace", WhatsAppBulkCampaignStore.recipientKey("CONTACT", "  Ada   Lovelace "))
    }

    @Test
    fun recipientKeyRejectsInvalidKindsAndNames() {
        assertNull(WhatsAppBulkCampaignStore.recipientKey("broadcast", "Everyone"))
        assertNull(WhatsAppBulkCampaignStore.recipientKey("contact", "A"))
    }

    @Test
    fun normalizeRecipientsRemovesDuplicatesAcrossCaseAndWhitespace() {
        val result = WhatsAppBulkCampaignStore.normalizeRecipients(listOf(
            WhatsAppTargetStore.Target("Ada Lovelace", "contact"),
            WhatsAppTargetStore.Target(" ada   lovelace ", "contact"),
            WhatsAppTargetStore.Target("Study Group", "group")
        ))
        assertEquals(2, result.size)
        assertTrue(result.any { it.key == "contact:ada lovelace" })
        assertTrue(result.any { it.key == "group:study group" })
    }

    @Test
    fun normalizeMessageEnforcesLengthAndNonBlankContent() {
        assertEquals("Hello", WhatsAppBulkCampaignStore.normalizeMessage("  Hello  "))
        assertNull(WhatsAppBulkCampaignStore.normalizeMessage("   "))
        assertNull(WhatsAppBulkCampaignStore.normalizeMessage("x".repeat(WhatsAppBulkCampaignStore.MAX_MESSAGE_LENGTH + 1)))
    }
}
