package dev.tehcmanmax.saynudge.domain

import dev.tehcmanmax.saynudge.domain.NudgeStopDecider.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NudgeStopDeciderTest {

    private val silence = 0.002f
    private val speech = 0.08f
    private val frameMs = 32L

    /** Feeds frames every 32 ms up to and including [untilMs]; returns all STOP timestamps. */
    private fun NudgeStopDecider.feed(fromMs: Long, untilMs: Long, rms: (Long) -> Float): List<Long> {
        val stops = mutableListOf<Long>()
        var t = fromMs
        while (t <= untilMs) {
            if (onFrame(t, rms(t)) == Decision.STOP) stops += t
            t += frameMs
        }
        return stops
    }

    @Test
    fun constantsMatchSpec() {
        assertEquals(800L, NudgeStopDecider.IGNORE_INITIAL_MS)
        assertEquals(700L, NudgeStopDecider.CONFIRM_WINDOW_MS)
        assertEquals(250L, NudgeStopDecider.SPEECH_RESUME_MS)
    }

    @Test
    fun hitWithinFirst800msIsIgnored() {
        val decider = NudgeStopDecider()
        decider.feed(32, 640) { speech }
        assertEquals(Decision.NONE, decider.onKeywordHit(640))
        val stops = decider.feed(672, 3_000) { silence }
        assertTrue(stops.isEmpty())
        assertFalse(decider.hasStopped)
    }

    @Test
    fun hitFollowedBySilenceStopsExactlyOnceWhenWindowEnds() {
        val decider = NudgeStopDecider()
        decider.feed(32, 2_016) { speech }
        assertEquals(Decision.NONE, decider.onKeywordHit(2_016))
        val stops = decider.feed(2_048, 4_000) { silence }
        assertEquals(listOf(2_720L), stops) // first frame at/after 2016 + 700
        assertTrue(decider.hasStopped)
    }

    @Test
    fun sustainedSpeechInsideWindowDiscardsHit() {
        val decider = NudgeStopDecider()
        decider.feed(32, 1_120) { speech }
        decider.onKeywordHit(1_120) // "nudge me tomorrow at 9…"
        val stops = decider.feed(1_152, 4_000) { t -> if (t < 2_500) speech else silence }
        assertTrue(stops.isEmpty())
        assertFalse(decider.hasStopped)
    }

    @Test
    fun shortBlipBelow250msDoesNotCancelStop() {
        val decider = NudgeStopDecider()
        decider.feed(32, 2_000) { speech }
        decider.onKeywordHit(2_000)
        // 6 frames * 32 ms = 192 ms of "speech" (e.g. a cough) inside the window
        val stops = decider.feed(2_016, 3_500) { t -> if (t in 2_100..2_300) speech else silence }
        assertEquals(1, stops.size)
    }

    @Test
    fun discardedHitReArmsForLaterHit() {
        val decider = NudgeStopDecider()
        decider.feed(32, 1_200) { speech }
        decider.onKeywordHit(1_200)
        decider.feed(1_232, 3_000) { speech } // discarded: talking continues
        assertFalse(decider.hasStopped)
        decider.onKeywordHit(3_000)
        val stops = decider.feed(3_032, 4_500) { silence }
        assertEquals(1, stops.size)
    }

    @Test
    fun noFurtherEventsAfterStop() {
        val decider = NudgeStopDecider()
        decider.feed(32, 1_500) { speech }
        decider.onKeywordHit(1_500)
        assertEquals(1, decider.feed(1_532, 2_500) { silence }.size)
        assertEquals(Decision.NONE, decider.onKeywordHit(3_000))
        assertTrue(decider.feed(2_532, 6_000) { silence }.isEmpty())
    }

    @Test
    fun lateHitCountsFramesAlreadySeenAfterItsTimestamp() {
        val decider = NudgeStopDecider()
        decider.feed(32, 2_000) { speech }
        decider.feed(2_032, 2_400) { speech } // speech after the keyword already observed
        assertEquals(Decision.NONE, decider.onKeywordHit(2_000)) // detector reported late
        assertTrue(decider.feed(2_432, 4_000) { silence }.isEmpty())
    }

    @Test
    fun lateHitWhoseWindowIsAlreadyCoveredBySilenceStopsImmediately() {
        val decider = NudgeStopDecider()
        decider.feed(32, 2_000) { speech }
        decider.feed(2_032, 2_800) { silence }
        assertEquals(Decision.STOP, decider.onKeywordHit(2_000))
        assertEquals(Decision.NONE, decider.onFrame(2_832, silence))
    }
}
