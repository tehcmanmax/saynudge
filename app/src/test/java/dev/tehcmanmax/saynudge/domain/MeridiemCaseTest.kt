package dev.tehcmanmax.saynudge.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class MeridiemCaseTest {

    @Test
    fun capitalPmAfterATimeBecomesLowercase() {
        assertEquals("Call mom at 8 p.m.", normalizeMeridiemCase("Call mom at 8 P.M."))
        assertEquals("Call mom at 8 p.m. tomorrow", normalizeMeridiemCase("Call mom at 8 PM tomorrow"))
        assertEquals("Gym 7:30 a.m.", normalizeMeridiemCase("Gym 7:30 AM"))
        assertEquals("Gym 7 a.m.", normalizeMeridiemCase("Gym 7am"))
        assertEquals("at eight p.m. call", normalizeMeridiemCase("at eight P.M. call"))
        assertEquals("at 8 o'clock p.m.", normalizeMeridiemCase("at 8 o'clock PM"))
    }

    @Test
    fun alreadyLowercaseIsKept() {
        assertEquals("Call mom at 8 p.m.", normalizeMeridiemCase("Call mom at 8 p.m."))
    }

    @Test
    fun wordsThatAreNotTimesAreLeftAlone() {
        assertEquals("I AM here", normalizeMeridiemCase("I AM here"))
        assertEquals("Email the PM about it", normalizeMeridiemCase("Email the PM about it"))
        assertEquals("Buy 5 amps", normalizeMeridiemCase("Buy 5 amps"))
    }

    @Test
    fun transcriptionResultGetsBothTextsNormalised() {
        val result = TranscriptionResult(
            rawTranscript = "8 P.M. call mom",
            reminderTitle = "Call mom at 8 P.M.",
            scheduledDate = null,
            scheduledTime = null,
            hasExplicitDate = false,
            engineLabel = "test",
            usedNetwork = false
        )
        val tidy = result.withLowercaseMeridiem()
        assertEquals("8 p.m. call mom", tidy.rawTranscript)
        assertEquals("Call mom at 8 p.m.", tidy.reminderTitle)
        val clean = tidy.copy()
        assertSame(clean, clean.withLowercaseMeridiem())
    }
}
