package dev.tehcmanmax.saynudge.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CaptureSaveHoldPolicyTest {

    @Test
    fun graceAfterSaveIsShortToSaveBattery() {
        assertEquals(true, CaptureSaveHoldPolicy.POST_SAVE_GRACE_MS in 1L..2_000L)
    }

    @Test
    fun neverStopsWhileASaveIsStillRunning() {
        assertNull(CaptureSaveHoldPolicy.stopDelayMs(activeSaves = 1, holdUntilElapsedMs = 0L, nowElapsedMs = 60_000L))
    }

    @Test
    fun waitsOutTheShortGraceAfterTheSave() {
        // Save finished at t=4000 with a 1 s grace → keep alive until t=5000.
        assertEquals(1_000L, CaptureSaveHoldPolicy.stopDelayMs(activeSaves = 0, holdUntilElapsedMs = 5_000L, nowElapsedMs = 4_000L))
    }

    @Test
    fun stopsImmediatelyOnceHoldElapsedAndSavesDone() {
        assertEquals(0L, CaptureSaveHoldPolicy.stopDelayMs(activeSaves = 0, holdUntilElapsedMs = 11_000L, nowElapsedMs = 11_000L))
    }
}
