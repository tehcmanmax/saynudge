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
 * often sits above -36 dBFS, and a quiet or far microphone can keep real speech below it. So the
 * threshold adapts to the room's background floor (the [FLOOR_PERCENTILE] of non-zero frames
 * over [FLOOR_WINDOW_MS] before the hit, plus [speechMarginDb], clamped to
 * [minSpeechRms]..[maxSpeechRms]). Continuous speech without pauses could otherwise pull that
 * percentile up towards the speaker's own voice, so each hit also caps its threshold at
 * [KEYWORD_SPEECH_MARGIN_DB] below the spoken keyword's level (known speech). Both the
 * confirmation window and the keyword-start walk-back evaluate against that same per-hit
 * threshold, and the walk-back never reaches further back than [MAX_KEYWORD_LAG_MS] before the
 * hit.
 *
 * Trade-off in very quiet rooms: the adaptive floor can lower the threshold to [MIN_SPEECH_RMS]
 * (~-50 dBFS), so sustained quiet noise around -49..-37 dBFS after "nudge" can cancel a stop.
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
         * Cap relative to the spoken keyword's own level. Because the keyword itself is known
         * speech, capping the hit's threshold [KEYWORD_SPEECH_MARGIN_DB] below it stops
         * continuous speech from raising the bar above the speaker's voice while still keeping
         * steady noise at >= 10 dB SNR below the bar.
         */
        const val KEYWORD_SPEECH_MARGIN_DB = 8f

        /**
         * Window before a hit used to estimate the spoken keyword's level. The bundled KWS model
         * typically fires 200–760 ms after the word ends, so 1.2 s captures the spoken "nudge"
         * even at p90+ detector lag.
         */
        const val KEYWORD_LEVEL_WINDOW_MS = 1_200L

        /**
         * Rank from the loudest frame in [KEYWORD_LEVEL_WINDOW_MS] used as the keyword's level.
         * Taking the 5th loudest 32 ms frame (~160 ms of speech energy) ignores single-frame pops
         * and stays inside the spoken word even when most of the 1.2 s window is trailing noise.
         */
        const val KEYWORD_LEVEL_TOP_RANK = 5

        /**
         * Lowest adaptive threshold, ~-50 dBFS. Over digital silence or a very quiet mic the floor
         * can drop to -90 dBFS; without this bound a breath or a click would count as speech.
         */
        const val MIN_SPEECH_RMS = 0.00316f

        /**
         * Highest adaptive threshold, ~-24.4 dBFS. Above the fixed -36.5 dBFS so steady car or
         * street noise around -30 dBFS is not counted as resumed speech.
         */
        const val MAX_SPEECH_RMS = 0.06f

        /** Audio span the noise floor is estimated over. */
        const val FLOOR_WINDOW_MS = 3_000L

        /** Audio needed before the floor estimate replaces [SPEECH_RMS_THRESHOLD]. */
        const val FLOOR_MIN_MS = 1_000L

        /**
         * Share of the quietest non-zero frames that defines the floor. Speech has short gaps
         * between words; the 10th percentile lands in those gaps without letting a single quiet
         * dropout drag the floor down.
         */
        const val FLOOR_PERCENTILE = 0.10f

        /** Default frame duration assumed for the first frame when a listener attaches late. */
        private const val FIRST_FRAME_MAX_DURATION_MS = 32L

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

        /**
         * Latest speech frame allowed to anchor the keyword walk-back. Covers the bundled KWS
         * model's real-world lag (up to ~760 ms after the word ends); if no speech was seen
         * within this lag before the hit, fall back to [FALLBACK_KEYWORD_MS] before the hit
         * rather than cutting into an earlier word.
         */
        const val MAX_KEYWORD_LAG_MS = 900L

        /** Keyword length cut from the end of speech when no pause precedes it. */
        const val FALLBACK_KEYWORD_MS = 500L
    }

    private class Frame(val endMs: Long, val durationMs: Long, val levelDb: Float)

    private val defaultThresholdDb: Float
    private val minSpeechDb: Float
    private val maxSpeechDb: Float

    init {
        require(minSpeechRms <= maxSpeechRms) {
            "minSpeechRms ($minSpeechRms) must be <= maxSpeechRms ($maxSpeechRms)"
        }
        defaultThresholdDb = toDb(speechRmsThreshold)
        minSpeechDb = toDb(minSpeechRms)
        maxSpeechDb = toDb(maxSpeechRms)
    }

    private val history = ArrayDeque<Frame>()
    private var scratch = FloatArray(128)
    private var hasSeenFrame = false
    private var lastFrameEndMs = 0L
    private var pendingHitMs: Long? = null
    private var pendingThresholdDb: Float? = null
    private var stopped = false

    val hasStopped: Boolean get() = stopped

    /** Recorded-audio time (ms) where the keyword starts; set once [Decision.STOP] was emitted. */
    var stopCutMs: Long? = null
        private set

    fun onFrame(timestampMs: Long, rmsEnergy: Float): Decision {
        if (stopped) return Decision.NONE
        val duration = if (hasSeenFrame) {
            (timestampMs - lastFrameEndMs).coerceAtLeast(0L)
        } else {
            timestampMs.coerceIn(0L, FIRST_FRAME_MAX_DURATION_MS)
        }
        hasSeenFrame = true
        lastFrameEndMs = maxOf(lastFrameEndMs, timestampMs)
        val levelDb = toDb(rmsEnergy)
        history.addLast(Frame(timestampMs, duration, levelDb))
        while (history.isNotEmpty() && history.first().endMs < lastFrameEndMs - HISTORY_MS) {
            history.removeFirst()
        }
        return evaluatePending()
    }

    fun onKeywordHit(timestampMs: Long): Decision {
        if (stopped || timestampMs < ignoreInitialMs) return Decision.NONE
        pendingHitMs = timestampMs
        pendingThresholdDb = thresholdForHitDb(timestampMs)
        return evaluatePending()
    }

    /**
     * Speech threshold in dBFS for a hit at [hitMs]. Combines the room noise floor before [hitMs]
     * with a cap derived from the keyword's own level so continuous speech can never raise the
     * threshold above the speaker's voice.
     */
    private fun thresholdForHitDb(hitMs: Long): Float {
        val floorThreshold = floorThresholdDb(hitMs)
        val keywordLevel = keywordLevelDb(hitMs) ?: return floorThreshold
        val keywordCap = (keywordLevel - KEYWORD_SPEECH_MARGIN_DB).coerceIn(minSpeechDb, maxSpeechDb)
        return minOf(floorThreshold, keywordCap)
    }

    private fun floorThresholdDb(referenceMs: Long): Float {
        val windowStart = referenceMs - FLOOR_WINDOW_MS
        var count = 0
        var coveredMs = 0L
        for (frame in history) {
            if (frame.endMs <= windowStart || frame.endMs > referenceMs) continue
            if (frame.levelDb <= SILENCE_DB) continue
            if (count == scratch.size) scratch = scratch.copyOf(count * 2)
            scratch[count++] = frame.levelDb
            coveredMs += frame.durationMs
        }
        if (count == 0 || coveredMs < FLOOR_MIN_MS) return defaultThresholdDb
        scratch.sort(0, count)
        val floorDb = scratch[((count - 1) * FLOOR_PERCENTILE).toInt()]
        return (floorDb + speechMarginDb).coerceIn(minSpeechDb, maxSpeechDb)
    }

    private fun keywordLevelDb(hitMs: Long): Float? {
        val windowStart = hitMs - KEYWORD_LEVEL_WINDOW_MS
        var count = 0
        for (frame in history) {
            if (frame.endMs <= windowStart || frame.endMs > hitMs) continue
            if (frame.levelDb <= SILENCE_DB) continue
            if (count == scratch.size) scratch = scratch.copyOf(count * 2)
            scratch[count++] = frame.levelDb
        }
        if (count == 0) return null
        scratch.sort(0, count)
        return scratch[(count - KEYWORD_LEVEL_TOP_RANK).coerceAtLeast(0)]
    }

    private fun toDb(rms: Float): Float =
        if (!rms.isFinite() || rms <= 0f) SILENCE_DB
        else (20.0 * log10(rms.toDouble())).toFloat().coerceAtLeast(SILENCE_DB)

    private fun evaluatePending(): Decision {
        val hit = pendingHitMs ?: return Decision.NONE
        val thresholdDb = pendingThresholdDb ?: thresholdForHitDb(hit)
        val windowEnd = hit + confirmWindowMs
        val speechMs = history
            .filter { it.endMs > hit && it.endMs <= windowEnd && it.levelDb >= thresholdDb }
            .sumOf { it.durationMs }
        if (speechMs >= speechResumeMs) {
            pendingHitMs = null
            pendingThresholdDb = null
            return Decision.NONE
        }
        if (lastFrameEndMs >= windowEnd) {
            pendingHitMs = null
            pendingThresholdDb = null
            stopped = true
            stopCutMs = keywordStartMs(hit, thresholdDb)
            return Decision.STOP
        }
        return Decision.NONE
    }

    /**
     * Walks back from the hit through the last burst of speech (the keyword) to the pause that
     * precedes it. If no speech was seen within [MAX_KEYWORD_LAG_MS] of the hit, or if that burst
     * is longer than [MAX_KEYWORD_SPEECH_MS] (no pause before the keyword), only a fixed
     * [FALLBACK_KEYWORD_MS] is cut so words said before "nudge" are kept.
     */
    private fun keywordStartMs(hitMs: Long, thresholdDb: Float): Long {
        val frames = history.filter { it.endMs <= hitMs }
        val lastSpeech = frames.indexOfLast { it.levelDb >= thresholdDb }
        if (lastSpeech < 0 || hitMs - frames[lastSpeech].endMs > MAX_KEYWORD_LAG_MS) {
            return (hitMs - FALLBACK_KEYWORD_MS).coerceAtLeast(0L)
        }
        val speechEnd = frames[lastSpeech].endMs
        val fallback = (speechEnd - FALLBACK_KEYWORD_MS).coerceAtLeast(0L)
        var start = frames[lastSpeech].endMs - frames[lastSpeech].durationMs
        var silenceMs = 0L
        for (i in lastSpeech - 1 downTo 0) {
            val frame = frames[i]
            if (frame.levelDb >= thresholdDb) {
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
