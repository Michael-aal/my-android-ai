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

    @Test fun recognizesCustomWakePhraseAndCommand() {
        val result = WakeWordCommandParser.parse("Hey Computer, open Settings", wakePhrase = "Computer")
        assertTrue(result.activated)
        assertEquals("open Settings", result.command)
        assertFalse(WakeWordCommandParser.parse("Hey Jarvis, open Settings", wakePhrase = "Computer").activated)
    }

    @Test fun rejectsInvalidCustomWakePhrases() {
        assertFalse(WakeWordCommandParser.parse("Hello Assistant", wakePhrase = "").activated)
        assertFalse(WakeWordCommandParser.parse("Hello Assistant", wakePhrase = "A").activated)
    }

    @Test fun ignoresSpeechWithoutWakeWordUnlessArmed() {
        assertFalse(WakeWordCommandParser.parse("open WhatsApp").activated)
        assertEquals("open WhatsApp", WakeWordCommandParser.parse("open WhatsApp", armed = true).command)
    }
}
