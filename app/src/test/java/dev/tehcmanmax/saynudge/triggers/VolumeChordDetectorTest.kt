package dev.tehcmanmax.saynudge.triggers

import android.view.KeyEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class VolumeChordDetectorTest {

    @Before
    fun setUp() {
        HardwareTriggerBus.resetForTest()
    }

    @After
    fun tearDown() {
        HardwareTriggerBus.resetForTest()
    }

    @Test
    fun triggersWhenVolumeUpAndDownPressedWithinWindow() {
        val detector = VolumeChordDetector(chordWindowMs = 400L, cooldownMs = 750L)

        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 0, 1000L))
        assertTrue(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0, 1180L))
    }

    @Test
    fun triggersInReverseOrderDownThenUp() {
        val detector = VolumeChordDetector(chordWindowMs = 400L, cooldownMs = 750L)

        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0, 2000L))
        assertTrue(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 0, 2250L))
    }

    @Test
    fun ignoresSingleKeyClicksSpacedApartOrRepeats() {
        val detector = VolumeChordDetector(chordWindowMs = 400L, cooldownMs = 750L)

        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 0, 1000L))
        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 1, 1100L))
        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0, 1600L))
    }

    @Test
    fun enforcesCooldownBetweenSuccessiveChords() {
        val detector = VolumeChordDetector(chordWindowMs = 400L, cooldownMs = 750L)

        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 0, 1000L))
        assertTrue(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0, 1050L))

        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 0, 1300L))
        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0, 1350L))

        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 0, 2000L))
        assertTrue(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0, 2080L))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun hardwareTriggerBusTargetsOnlySingleResumedHostAndNeverFiresInBackground() = runTest {
        val received = mutableListOf<HardwareToggleEvent>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            HardwareTriggerBus.toggleEvents.collect { received.add(it) }
        }

        // No foreground host -> must never emit toggle event
        assertFalse(HardwareTriggerBus.isCaptureForeground())
        assertFalse(HardwareTriggerBus.tryEmitToggle(1_000L))
        assertTrue(received.isEmpty())

        // MainActivity resumes, then LockScreenCaptureActivity takes focus before MainActivity pauses
        HardwareTriggerBus.onHostResumed("main_1")
        HardwareTriggerBus.onHostResumed("lockscreen_2")
        HardwareTriggerBus.onHostPaused("main_1")

        // Stale pause from MainActivity must not clear LockScreenCaptureActivity
        assertEquals("lockscreen_2", HardwareTriggerBus.currentForegroundHost())
        assertTrue(HardwareTriggerBus.tryEmitToggle(2_000L))
        assertEquals(1, received.size)
        assertEquals("lockscreen_2", received.single().targetHostToken)

        // Debounce blocks rapid duplicate event
        assertFalse(HardwareTriggerBus.tryEmitToggle(2_400L))
        assertEquals(1, received.size)

        // Once LockScreenCaptureActivity pauses, no foreground host remains and no toggle fires
        HardwareTriggerBus.onHostPaused("lockscreen_2")
        assertNull(HardwareTriggerBus.currentForegroundHost())
        assertFalse(HardwareTriggerBus.isCaptureForeground())
        assertFalse(HardwareTriggerBus.tryEmitToggle(4_000L))
        assertEquals(1, received.size)

        collectJob.cancel()
    }
}
