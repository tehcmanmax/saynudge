package dev.tehcmanmax.saynudge.domain

import dev.tehcmanmax.saynudge.domain.NudgeStopDecider.Decision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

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

    @Test
    fun cutsAtThePauseBeforeTheKeyword() {
        // "buy milk" 0.3-1.5 s, pause, "nudge" 2.0-2.5 s, detector fires at 2.6 s.
        val decider = NudgeStopDecider()
        val rms = { t: Long -> if (t in 320..1_504 || t in 2_016..2_496) speech else silence }
        decider.feed(32, 2_592, rms)
        assertEquals(Decision.NONE, decider.onKeywordHit(2_592))
        val stops = decider.feed(2_624, 3_400) { silence }
        assertEquals(1, stops.size)
        assertEquals(1_984L, decider.stopCutMs) // start of the first "nudge" frame
    }

    @Test
    fun shortDipsInsideTheKeywordDoNotEndTheWalkBack() {
        val decider = NudgeStopDecider()
        // Keyword 2.0-2.5 s with one 32 ms dip at 2.2 s; earlier speech ends at 1.5 s.
        val rms = { t: Long ->
            if (t in 320..1_504 || (t in 2_016..2_496 && t != 2_208L)) speech else silence
        }
        decider.feed(32, 2_592, rms)
        decider.onKeywordHit(2_592)
        decider.feed(2_624, 3_400) { silence }
        assertEquals(1_984L, decider.stopCutMs)
    }

    @Test
    fun noPauseBeforeKeywordFallsBackToFixedKeywordLength() {
        // "call mom nudge" in one breath: speech never pauses before the hit.
        val decider = NudgeStopDecider()
        decider.feed(32, 3_008) { speech }
        decider.onKeywordHit(3_008)
        decider.feed(3_040, 4_000) { silence }
        assertEquals(3_008L - NudgeStopDecider.FALLBACK_KEYWORD_MS, decider.stopCutMs)
    }

    @Test
    fun shortWordRunIntoKeywordIsKept() {
        // "call mom" 0.3-1.5 s, 150 ms pause, "tomorrow nudge" 1.66-2.56 s with no gap.
        val decider = NudgeStopDecider()
        val rms = { t: Long -> if (t in 320..1_504 || t in 1_664..2_560) speech else silence }
        decider.feed(32, 2_656, rms)
        decider.onKeywordHit(2_656)
        decider.feed(2_688, 3_500) { silence }
        // Only the keyword length is cut from the end of speech; "tomorrow" survives.
        assertEquals(2_560L - NudgeStopDecider.FALLBACK_KEYWORD_MS, decider.stopCutMs)
    }

    @Test
    fun noCutBeforeStop() {
        val decider = NudgeStopDecider()
        decider.feed(32, 2_016) { speech }
        decider.onKeywordHit(2_016)
        assertEquals(null, decider.stopCutMs)
    }

    // Adaptive noise floor. Levels are in dBFS; 32 ms frames as fed by NudgeKeywordSession.

    private fun db(level: Double): Float = 10.0.pow(level / 20.0).toFloat()

    /** Steady background noise around [level] dBFS with ±2 dB of deterministic jitter. */
    private fun noise(t: Long, level: Double): Float =
        db(level + doubleArrayOf(-1.0, 1.0, 0.0, -2.0, 2.0)[((t / frameMs) % 5).toInt()])

    @Test
    fun continuousModerateSpeechFromStartStillCancelsMidSentenceHit() {
        // Continuous -28 dBFS speech with no quiet lead-in must not poison the noise floor.
        val decider = NudgeStopDecider()
        decider.feed(32, 2_016) { db(-28.0) }
        decider.onKeywordHit(2_016)
        val stops = decider.feed(2_048, 4_000) { t -> if (t < 2_700) db(-28.0) else noise(t, -55.0) }
        assertTrue(stops.isEmpty())
        assertFalse(decider.hasStopped)
    }

    @Test
    fun continuousModerateSpeechAfterQuietLeadInStillCancelsAndCutsCleanly() {
        // 1 s quiet lead-in, then 3.2 s of unbroken -28 dBFS speech (fills the 3 s floor window).
        val decider = NudgeStopDecider()
        decider.feed(32, 4_224) { t -> if (t < 1_024) noise(t, -55.0) else db(-28.0) }
        decider.onKeywordHit(4_224)
        // Resumed speech cancels the mid-sentence hit.
        assertTrue(decider.feed(4_256, 5_024) { db(-28.0) }.isEmpty())
        assertFalse(decider.hasStopped)

        // Genuine stop at 5.024 s followed by silence stops and trims only the keyword.
        decider.onKeywordHit(5_024)
        val stops = decider.feed(5_056, 6_000) { t -> noise(t, -55.0) }
        assertEquals(1, stops.size)
        assertEquals(5_024L - NudgeStopDecider.FALLBACK_KEYWORD_MS, decider.stopCutMs)
    }

    @Test
    fun whisperQuietKeywordAfterLoudSpeechDoesNotTruncateEarlierWords() {
        // Loud speech ends at 2.496 s, then a whisper-quiet keyword (-52 dBFS, below MIN_SPEECH_RMS)
        // fires at 3.616 s. Walk-back must not jump back to 2.496 s and cut preceding speech.
        val decider = NudgeStopDecider()
        val rms = { t: Long ->
            when {
                t in 1_024..2_496 -> db(-20.0)
                t in 3_008..3_488 -> db(-52.0)
                else -> noise(t, -55.0)
            }
        }
        decider.feed(32, 3_616, rms)
        decider.onKeywordHit(3_616)
        val stops = decider.feed(3_648, 4_600) { t -> noise(t, -55.0) }
        assertEquals(1, stops.size)
        assertEquals(3_616L - NudgeStopDecider.FALLBACK_KEYWORD_MS, decider.stopCutMs)
    }

    @Test
    fun leadingZeroFramesDoNotDragNoiseFloorDown() {
        // 320 ms of digital zeros at startup followed by -42 dBFS room noise and -20 dBFS speech.
        val decider = NudgeStopDecider()
        val rms = { t: Long ->
            when {
                t <= 320 -> 0f
                t in 1_216..1_696 -> db(-20.0)
                else -> noise(t, -42.0)
            }
        }
        decider.feed(32, 1_728, rms)
        decider.onKeywordHit(1_728)
        val stops = decider.feed(1_760, 2_700) { t -> noise(t, -42.0) }
        assertEquals(1, stops.size)
    }

    @Test
    fun lateAttachedListenerStillWaitsForFullFloorWarmup() {
        // Listener attaches at 1.5 s with loud -20 dBFS frames: first frame must count as 32 ms,
        // not 1.5 s. Because keywordCap is -28 dBFS, only the warmup fallback (-36.5 dBFS) lets
        // -35 dBFS resumed speech cancel the hit.
        val decider = NudgeStopDecider()
        decider.onFrame(1_500, db(-20.0))
        decider.onFrame(1_532, db(-20.0))
        decider.onKeywordHit(1_532)
        val stops = decider.feed(1_564, 2_500) { t -> if (t < 2_000) db(-35.0) else noise(t, -55.0) }
        assertTrue(stops.isEmpty())
        assertFalse(decider.hasStopped)
    }

    @Test
    fun delayedKeywordHitInSteadyNoiseStillStopsAndCutsAtKeyword() {
        // Realistic KWS detector lag (~650 ms after the word ends) in -30 dBFS steady car noise:
        // "buy milk" 1.0-2.5 s, pause, "nudge" 3.0-3.5 s, hit arrives at 4.160 s (+672 ms lag).
        val decider = NudgeStopDecider()
        val rms = { t: Long ->
            if (t in 1_024..2_496 || t in 3_008..3_488) db(-15.0) else noise(t, -30.0)
        }
        decider.feed(32, 4_160, rms)
        assertEquals(Decision.NONE, decider.onKeywordHit(4_160))
        val stops = decider.feed(4_192, 5_500) { t -> noise(t, -30.0) }
        assertEquals(listOf(4_864L), stops)
        assertEquals(2_976L, decider.stopCutMs)
    }

    @Test
    fun delayedKeywordHitInModerateRoomNoiseStillStops() {
        // Realistic KWS lag (+640 ms) in -42 dBFS steady room noise with -22 dBFS speech.
        val decider = NudgeStopDecider()
        val rms = { t: Long ->
            if (t in 1_024..2_496 || t in 3_008..3_488) db(-22.0) else noise(t, -42.0)
        }
        decider.feed(32, 4_128, rms)
        decider.onKeywordHit(4_128)
        val stops = decider.feed(4_160, 5_500) { t -> noise(t, -42.0) }
        assertEquals(1, stops.size)
        assertEquals(2_976L, decider.stopCutMs)
    }

    @Test
    fun loudSteadyNoiseStillStopsAndCutsAtTheKeyword() {
        // Car at ~-30 dBFS: "buy milk" 1.0-2.5 s, pause, "nudge" 3.0-3.5 s, hit at 3.616 s.
        // The old fixed -36.5 dBFS threshold heard the noise as speech and discarded every hit.
        val decider = NudgeStopDecider()
        val rms = { t: Long ->
            if (t in 1_024..2_496 || t in 3_008..3_488) db(-15.0) else noise(t, -30.0)
        }
        decider.feed(32, 3_616, rms)
        assertEquals(Decision.NONE, decider.onKeywordHit(3_616))
        val stops = decider.feed(3_648, 5_000) { t -> noise(t, -30.0) }
        assertEquals(listOf(4_320L), stops)
        assertEquals(2_976L, decider.stopCutMs) // start of the first "nudge" frame
    }

    @Test
    fun quietMicResumedSpeechCancelsTheHit() {
        // Far or quiet mic: floor -65 dBFS, speech -42 dBFS, below the old fixed -36.5 dBFS
        // threshold, which would have stopped here and cut "at nine" off the reminder.
        val decider = NudgeStopDecider()
        decider.feed(32, 2_496) { t -> if (t in 1_024..2_496) db(-42.0) else noise(t, -65.0) }
        decider.onKeywordHit(2_496)
        val stops = decider.feed(2_528, 5_000) { t ->
            if (t < 3_100) db(-42.0) else noise(t, -65.0)
        }
        assertTrue(stops.isEmpty())
        assertFalse(decider.hasStopped)
    }

    @Test
    fun quietMicStopCutsAtTheKeyword() {
        val decider = NudgeStopDecider()
        val rms = { t: Long ->
            if (t in 1_024..2_496 || t in 3_008..3_488) db(-42.0) else noise(t, -65.0)
        }
        decider.feed(32, 3_616, rms)
        decider.onKeywordHit(3_616)
        assertEquals(1, decider.feed(3_648, 5_000) { t -> noise(t, -65.0) }.size)
        assertEquals(2_976L, decider.stopCutMs)
    }

    @Test
    fun noiseFloorRisingMidRecordingIsTracked() {
        // Quiet room with a few words, then a fan or engine starts at 3 s (~-30 dBFS).
        val decider = NudgeStopDecider()
        val rms = { t: Long ->
            when {
                t in 1_024..1_984 -> db(-25.0)
                t < 3_000 -> noise(t, -55.0)
                t in 7_008..8_480 || t in 9_024..9_504 -> db(-15.0)
                else -> noise(t, -30.0)
            }
        }
        decider.feed(32, 9_600, rms)
        decider.onKeywordHit(9_600)
        val stops = decider.feed(9_632, 11_000) { t -> noise(t, -30.0) }
        assertEquals(listOf(10_304L), stops)
        assertEquals(8_992L, decider.stopCutMs)
    }

    @Test
    fun tinySoundsOverUltraQuietFloorDoNotCancelTheHit() {
        // Ultra-quiet non-zero room (-75 dBFS): floor + 10 dB (-65 dBFS) clamps up to the
        // -50 dBFS MIN_SPEECH_RMS bound, so a breath at -56 dBFS must not cancel the stop.
        val decider = NudgeStopDecider()
        decider.feed(32, 2_016) { t -> if (t in 1_024..2_016) db(-20.0) else noise(t, -75.0) }
        decider.onKeywordHit(2_016)
        val stops = decider.feed(2_048, 4_000) { t -> if (t < 2_600) db(-56.0) else noise(t, -75.0) }
        assertEquals(1, stops.size)
    }
}
