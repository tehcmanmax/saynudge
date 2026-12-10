package dev.tehcmanmax.saynudge.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AutoStopSilenceTest {

    @Test
    fun offByDefaultWithParakeetypeLikeTwoSecondPause() {
        val settings = AppSettings()
        assertFalse(settings.autoStopOnSilence)
        assertEquals(2_000L, settings.autoStopSilenceMs)
    }

    @Test
    fun sanitizeSnapsToAnOfferedOption() {
        assertEquals(AutoStopSilence.DEFAULT_MS, AutoStopSilence.sanitize(null))
        assertEquals(1_500L, AutoStopSilence.sanitize(0L))
        assertEquals(1_500L, AutoStopSilence.sanitize(-5L))
        assertEquals(3_000L, AutoStopSilence.sanitize(3_000L))
        assertEquals(5_000L, AutoStopSilence.sanitize(60_000L))
    }

    @Test
    fun labels() {
        assertEquals(listOf("1.5 s", "2 s", "3 s", "5 s"), AutoStopSilence.OPTIONS_MS.map(AutoStopSilence::label))
    }
}
