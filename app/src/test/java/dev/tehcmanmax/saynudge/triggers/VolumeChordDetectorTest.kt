package dev.tehcmanmax.saynudge.triggers

import android.view.KeyEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeChordDetectorTest {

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
        // Repeated held key must not trigger
        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 1, 1100L))
        // Too late (> 400ms later)
        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0, 1600L))
    }

    @Test
    fun enforcesCooldownBetweenSuccessiveChords() {
        val detector = VolumeChordDetector(chordWindowMs = 400L, cooldownMs = 750L)

        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 0, 1000L))
        assertTrue(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0, 1050L))

        // Immediately pressing again within cooldown must be ignored
        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 0, 1300L))
        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0, 1350L))

        // After cooldown elapses, second chord fires cleanly (to stop recording)
        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 0, 2000L))
        assertTrue(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0, 2080L))
    }
}
