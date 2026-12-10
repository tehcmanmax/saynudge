package dev.tehcmanmax.saynudge.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CaptureSaveHoldPolicyTest {

    @Test
    fun minimumBackgroundHoldIsAtLeastTenSeconds() {
        assertEquals(true, CaptureSaveHoldPolicy.MIN_BACKGROUND_HOLD_MS >= 10_000L)
    }

    @Test
    fun neverStopsWhileASaveIsStillRunning() {
        assertNull(CaptureSaveHoldPolicy.stopDelayMs(activeSaves = 1, holdUntilElapsedMs = 0L, nowElapsedMs = 60_000L))
    }

    @Test
    fun waitsOutTheRemainingHoldAfterAQuickSave() {
        // Save started at t=1000 and finished at t=4000 → keep alive until t=11000.
        assertEquals(7_000L, CaptureSaveHoldPolicy.stopDelayMs(activeSaves = 0, holdUntilElapsedMs = 11_000L, nowElapsedMs = 4_000L))
    }

    @Test
    fun stopsImmediatelyOnceHoldElapsedAndSavesDone() {
        assertEquals(0L, CaptureSaveHoldPolicy.stopDelayMs(activeSaves = 0, holdUntilElapsedMs = 11_000L, nowElapsedMs = 11_000L))
    }
}
