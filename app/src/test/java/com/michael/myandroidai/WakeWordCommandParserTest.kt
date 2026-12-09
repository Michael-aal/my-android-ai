package com.michael.myandroidai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeWordCommandParserTest {
    @Test fun recognizesWakeWordAndCommand() {
        val result = WakeWordCommandParser.parse("Hey Jarvis, open WhatsApp")
        assertTrue(result.activated)
        assertEquals("open WhatsApp", result.command)
    }

    @Test fun recognizesBareWakeWord() {
        val result = WakeWordCommandParser.parse("Jarvis")
        assertTrue(result.activated)
        assertEquals(null, result.command)
    }

    @Test fun ignoresSpeechWithoutWakeWordUnlessArmed() {
        assertFalse(WakeWordCommandParser.parse("open WhatsApp").activated)
        assertEquals("open WhatsApp", WakeWordCommandParser.parse("open WhatsApp", armed = true).command)
    }
}
