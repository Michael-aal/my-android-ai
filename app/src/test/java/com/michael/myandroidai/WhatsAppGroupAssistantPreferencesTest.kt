package com.michael.myandroidai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WhatsAppGroupAssistantPreferencesTest {
    @Test
    fun groupKeyNormalizesCaseAndWhitespace() {
        assertEquals("ss2 study group", WhatsAppGroupAssistantPreferences.normalizeGroupKey("  SS2   Study Group "))
    }

    @Test
    fun groupKeyRejectsBlankOrOverlongNames() {
        assertNull(WhatsAppGroupAssistantPreferences.normalizeGroupKey(" "))
        assertNull(WhatsAppGroupAssistantPreferences.normalizeGroupKey("x".repeat(81)))
    }
}
