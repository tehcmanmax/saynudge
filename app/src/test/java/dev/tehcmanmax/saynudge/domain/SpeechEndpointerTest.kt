package dev.tehcmanmax.saynudge.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechEndpointerTest {

    /** Feeds [count] frames of [p]; returns the 1-based frame index that ended speech, or null. */
    private fun SpeechEndpointer.feed(count: Int, p: Float): Int? {
        for (i in 1..count) if (onFrame(p)) return i
        return null
    }

    @Test
    fun neverStopsBeforeAnySpeech() {
        val e = SpeechEndpointer(silenceMs = 2_000L)
        assertEquals(null, e.feed(1_000, 0f)) // 32 s of silence
        assertFalse(e.heardSpeech)
    }

    @Test
    fun stopsAfterTheChosenPauseFollowingSustainedSpeech() {
        val e = SpeechEndpointer(silenceMs = 2_000L)
        assertEquals(null, e.feed(30, 0.9f))
        assertTrue(e.heardSpeech)
        assertEquals(30 * 32L, e.lastSpeechEndMs)
        // 2 000 ms / 32 ms = 62.5 → the 63rd silent frame ends it.
        assertEquals(63, e.feed(100, 0.1f))
    }

    @Test
    fun breathsAndTapsBelowTheSustainedRunDoNotCountAsSpeech() {
        val e = SpeechEndpointer(silenceMs = 2_000L)
        repeat(20) { e.feed(SpeechEndpointer.SUSTAINED_SPEECH_FRAMES - 1, 0.9f); e.feed(3, 0f) }
        assertFalse("short blips are not speech", e.heardSpeech)

        e.feed(12, 0.9f)
        val speechEnd = e.lastSpeechEndMs
        // A breath (7 frames) in the pause neither resets the silence nor moves the speech end.
        assertEquals(null, e.feed(30, 0f))
        assertEquals(null, e.feed(7, 0.9f))
        assertEquals(speechEnd, e.lastSpeechEndMs)
        assertEquals(33, e.feed(100, 0f)) // 30 + 33 = 63 silent frames since speech
    }

    @Test
    fun resumedSpeechRestartsThePause() {
        val e = SpeechEndpointer(silenceMs = 1_500L)
        e.feed(10, 0.9f)
        assertEquals(null, e.feed(40, 0f)) // 1 280 ms: not yet
        e.feed(10, 0.9f)
        assertEquals(47, e.feed(100, 0f)) // 1 500 / 32 = 46.9 → 47 frames
    }

    @Test
    fun theFirstWordsOfResumedSpeechNeverEndTheRecording() {
        val e = SpeechEndpointer(silenceMs = 1_500L)
        e.feed(10, 0.9f)
        assertEquals(null, e.feed(46, 0f)) // one frame short of the pause
        // Speech resumes: its first frames (before the run is sustained) must not end it.
        assertEquals(null, e.feed(SpeechEndpointer.SUSTAINED_SPEECH_FRAMES, 0.9f))
        assertEquals(47, e.feed(100, 0f))
    }

    @Test
    fun reportsTheEndOnlyOnce() {
        val e = SpeechEndpointer(silenceMs = 320L)
        e.feed(10, 0.9f)
        assertEquals(10, e.feed(10, 0f))
        assertEquals(null, e.feed(100, 0f))
        assertEquals(null, e.feed(100, 0.9f))
    }
}
