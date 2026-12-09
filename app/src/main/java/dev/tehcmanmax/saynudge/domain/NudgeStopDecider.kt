package dev.tehcmanmax.saynudge.domain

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
 * 2. A hit opens a [confirmWindowMs] window. If frames above [speechRmsThreshold] add up to at
 *    least [speechResumeMs] inside that window, the hit is discarded ("nudge me at 9…").
 * 3. Otherwise exactly one [Decision.STOP] is emitted once audio past the window end is seen.
 * 4. Later hits are evaluated fresh; after STOP nothing else is ever emitted.
 * 5. On STOP, [stopCutMs] is where the spoken keyword starts: the recording is cut there so the
 *    word "nudge" never reaches speech-to-text or the saved audio.
 *
 * Not thread-safe: callers serialise access.
 */
class NudgeStopDecider(
    private val ignoreInitialMs: Long = IGNORE_INITIAL_MS,
    private val confirmWindowMs: Long = CONFIRM_WINDOW_MS,
    private val speechResumeMs: Long = SPEECH_RESUME_MS,
    private val speechRmsThreshold: Float = SPEECH_RMS_THRESHOLD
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

    private data class Frame(val endMs: Long, val durationMs: Long, val rms: Float)

    private val history = ArrayDeque<Frame>()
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
        history.addLast(Frame(timestampMs, duration, rmsEnergy))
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

    private fun evaluatePending(): Decision {
        val hit = pendingHitMs ?: return Decision.NONE
        val windowEnd = hit + confirmWindowMs
        val speechMs = history
            .filter { it.endMs > hit && it.endMs <= windowEnd && it.rms >= speechRmsThreshold }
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
        val lastSpeech = frames.indexOfLast { it.rms >= speechRmsThreshold }
        if (lastSpeech < 0) return (hitMs - FALLBACK_KEYWORD_MS).coerceAtLeast(0L)
        val speechEnd = frames[lastSpeech].endMs
        val fallback = (speechEnd - FALLBACK_KEYWORD_MS).coerceAtLeast(0L)
        var start = frames[lastSpeech].endMs - frames[lastSpeech].durationMs
        var silenceMs = 0L
        for (i in lastSpeech - 1 downTo 0) {
            val frame = frames[i]
            if (frame.rms >= speechRmsThreshold) {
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
