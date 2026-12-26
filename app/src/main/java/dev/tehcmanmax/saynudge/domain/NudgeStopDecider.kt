package dev.tehcmanmax.saynudge.domain

import kotlin.math.log10

/**
 * Pure false-trigger guard for the spoken "nudge" stop keyword (spec 008, REQ-05).
 *
 * Inputs share one time base: milliseconds of recorded audio since the recording started,
 * measured at the END of each frame / detector chunk. Keyword hits may arrive late (the
 * detector runs on its own thread), so recent frames are kept and frames already seen after a
 * hit's timestamp are counted towards its confirmation window.
 *
 * Rules:
 * 1. Hits earlier than [ignoreInitialMs] are ignored.
 * 2. A hit opens a [confirmWindowMs] window. If speech frames add up to at least
 *    [speechResumeMs] inside that window, the hit is discarded ("nudge me at 9…").
 * 3. Otherwise exactly one [Decision.STOP] is emitted once audio past the window end is seen.
 * 4. Later hits are evaluated fresh; after STOP nothing else is ever emitted.
 * 5. On STOP, [stopCutMs] is where the spoken keyword starts: the recording is cut there so the
 *    word "nudge" never reaches speech-to-text or the saved audio.
 *
 * Speech vs. background: a fixed level cannot work everywhere. Car, street or café noise alone
 * often sits above -36 dBFS, and a quiet or far microphone can keep real speech below it. So each
 * frame is classified once, when it arrives, against an adaptive threshold: the background noise
 * floor (a low percentile of frame levels over the last [FLOOR_WINDOW_MS]) plus [speechMarginDb],
 * clamped to [minSpeechRms]..[maxSpeechRms]. Until [FLOOR_MIN_MS] of audio exists the floor is
 * unknown and [speechRmsThreshold] is used. The confirmation window and the keyword-start
 * walk-back both read the stored decision, so they always agree.
 *
 * Not thread-safe: callers serialise access.
 */
class NudgeStopDecider(
    private val ignoreInitialMs: Long = IGNORE_INITIAL_MS,
    private val confirmWindowMs: Long = CONFIRM_WINDOW_MS,
    private val speechResumeMs: Long = SPEECH_RESUME_MS,
    /** Speech threshold used until the noise floor can be estimated. */
    private val speechRmsThreshold: Float = SPEECH_RMS_THRESHOLD,
    private val speechMarginDb: Float = SPEECH_MARGIN_DB,
    private val minSpeechRms: Float = MIN_SPEECH_RMS,
    private val maxSpeechRms: Float = MAX_SPEECH_RMS
) {
    enum class Decision { NONE, STOP }

    companion object {
        const val IGNORE_INITIAL_MS = 800L
        const val CONFIRM_WINDOW_MS = 700L
        const val SPEECH_RESUME_MS = 250L

        /**
         * Normalised frame RMS (0..1 of full scale) counted as speech: ~-36.5 dBFS. A quiet room
         * sits around -60..-50 dBFS, close speech around -30..-15 dBFS.
         */
        const val SPEECH_RMS_THRESHOLD = 0.015f

        /** A frame counts as speech when it is at least this far above the noise floor. */
        const val SPEECH_MARGIN_DB = 10f

        /**
         * Lowest adaptive threshold, ~-50 dBFS. Over digital silence or a very quiet mic the floor
         * can drop to -90 dBFS; without this bound a breath or a click would count as speech.
         */
        const val MIN_SPEECH_RMS = 0.00316f

        /**
         * Highest adaptive threshold, ~-24.4 dBFS. Above the fixed -36.5 dBFS so steady car or
         * street noise around -30 dBFS is not speech, yet low enough that close speech (-30..-15
         * dBFS) still counts when the floor estimate is pushed up by talking with few pauses.
         */
        const val MAX_SPEECH_RMS = 0.06f

        /** Audio span the noise floor is estimated over. */
        const val FLOOR_WINDOW_MS = 3_000L

        /** Audio needed before the floor estimate replaces [SPEECH_RMS_THRESHOLD]. */
        const val FLOOR_MIN_MS = 1_000L

        /**
         * Share of the quietest frames that defines the floor. Speech has short gaps between
         * words; the 10th percentile lands in those gaps, while a single dropout frame (e.g. the
         * zeros AudioRecord can deliver at start) does not drag the floor down like a minimum.
         */
        const val FLOOR_PERCENTILE = 0.10f

        /** Level used for frames with zero energy, so log10 stays finite. */
        private const val SILENCE_DB = -120f

        private const val HISTORY_MS = 5_000L

        /** A pause at least this long separates the keyword from the words before it. */
        const val KEYWORD_GAP_MS = 120L

        /**
         * Longest unbroken speech that can still be the keyword alone ("nudge" ≈ 400–550 ms).
         * Anything longer means earlier words run straight into it, e.g. "…tomorrow nudge".
         */
        const val MAX_KEYWORD_SPEECH_MS = 750L

        /** Keyword length cut from the end of speech when no pause precedes it. */
        const val FALLBACK_KEYWORD_MS = 500L
    }

    private class Frame(val endMs: Long, val durationMs: Long, val levelDb: Float, val speech: Boolean)

    private val history = ArrayDeque<Frame>()
    private var floorScratch = FloatArray(128)
    private var lastFrameEndMs = 0L
    private var pendingHitMs: Long? = null
    private var stopped = false

    val hasStopped: Boolean get() = stopped

    /** Recorded-audio time (ms) where the keyword starts; set once [Decision.STOP] was emitted. */
    var stopCutMs: Long? = null
        private set

    fun onFrame(timestampMs: Long, rmsEnergy: Float): Decision {
        if (stopped) return Decision.NONE
        val duration = (timestampMs - lastFrameEndMs).coerceAtLeast(0L)
        lastFrameEndMs = maxOf(lastFrameEndMs, timestampMs)
        val levelDb = toDb(rmsEnergy)
        val speech = levelDb >= speechThresholdDb()
        history.addLast(Frame(timestampMs, duration, levelDb, speech))
        while (history.isNotEmpty() && history.first().endMs < lastFrameEndMs - HISTORY_MS) {
            history.removeFirst()
        }
        return evaluatePending()
    }

    fun onKeywordHit(timestampMs: Long): Decision {
        if (stopped || timestampMs < ignoreInitialMs) return Decision.NONE
        pendingHitMs = timestampMs
        return evaluatePending()
    }

    /**
     * Current speech threshold in dBFS, from the frames already in [history] (the new frame is
     * classified against the background before it, so a sudden loud word cannot raise its own bar).
     */
    private fun speechThresholdDb(): Float {
        val windowStart = lastFrameEndMs - FLOOR_WINDOW_MS
        var count = 0
        var coveredMs = 0L
        for (frame in history) {
            if (frame.endMs <= windowStart) continue
            if (count == floorScratch.size) floorScratch = floorScratch.copyOf(count * 2)
            floorScratch[count++] = frame.levelDb
            coveredMs += frame.durationMs
        }
        if (coveredMs < FLOOR_MIN_MS) return toDb(speechRmsThreshold)
        floorScratch.sort(0, count)
        val floorDb = floorScratch[((count - 1) * FLOOR_PERCENTILE).toInt()]
        return (floorDb + speechMarginDb).coerceIn(toDb(minSpeechRms), toDb(maxSpeechRms))
    }

    private fun toDb(rms: Float): Float =
        if (rms <= 0f) SILENCE_DB else (20.0 * log10(rms.toDouble())).toFloat().coerceAtLeast(SILENCE_DB)

    private fun evaluatePending(): Decision {
        val hit = pendingHitMs ?: return Decision.NONE
        val windowEnd = hit + confirmWindowMs
        val speechMs = history
            .filter { it.endMs > hit && it.endMs <= windowEnd && it.speech }
            .sumOf { it.durationMs }
        if (speechMs >= speechResumeMs) {
            pendingHitMs = null
            return Decision.NONE
        }
        if (lastFrameEndMs >= windowEnd) {
            pendingHitMs = null
            stopped = true
            stopCutMs = keywordStartMs(hit)
            return Decision.STOP
        }
        return Decision.NONE
    }

    /**
     * Walks back from the hit through the last burst of speech (the keyword) to the pause that
     * precedes it. If that burst is longer than [MAX_KEYWORD_SPEECH_MS] (no pause before the
     * keyword), only a fixed [FALLBACK_KEYWORD_MS] is cut from the end of speech so the words
     * said right before "nudge" are kept.
     */
    private fun keywordStartMs(hitMs: Long): Long {
        val frames = history.filter { it.endMs <= hitMs }
        val lastSpeech = frames.indexOfLast { it.speech }
        if (lastSpeech < 0) return (hitMs - FALLBACK_KEYWORD_MS).coerceAtLeast(0L)
        val speechEnd = frames[lastSpeech].endMs
        val fallback = (speechEnd - FALLBACK_KEYWORD_MS).coerceAtLeast(0L)
        var start = frames[lastSpeech].endMs - frames[lastSpeech].durationMs
        var silenceMs = 0L
        for (i in lastSpeech - 1 downTo 0) {
            val frame = frames[i]
            if (frame.speech) {
                silenceMs = 0L
                start = frame.endMs - frame.durationMs
            } else {
                silenceMs += frame.durationMs
                if (silenceMs >= KEYWORD_GAP_MS) break
            }
            if (speechEnd - start > MAX_KEYWORD_SPEECH_MS) return fallback
        }
        // No pause before the keyword: it was said right at the start of the recording.
        return start.coerceAtLeast(0L)
    }
}
