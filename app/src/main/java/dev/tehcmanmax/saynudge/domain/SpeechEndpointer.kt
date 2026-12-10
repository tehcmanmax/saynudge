package dev.tehcmanmax.saynudge.domain

/**
 * End-of-speech detection from a VAD's per-frame speech probability, the same rule Parakeetype's
 * instant mode uses (github.com/theScrabi/Parakeetype, GPL-3.0, `SpeechEndpointer`).
 *
 * Only [SUSTAINED_SPEECH_FRAMES] consecutive frames of likely speech count as speech, so a breath,
 * a tap or a cough after the user stopped talking does not postpone the end. Silence is measured
 * from the end of the last such run, counting only frames below the speech threshold. Nothing is
 * reported before the first speech, so a recording where the user has not started talking yet
 * never stops on its own.
 *
 * Time is counted in frames, which arrive in real time from the microphone, so no clock is needed.
 * Not thread-safe: feed it from one thread.
 *
 * @param silenceMs Silence after speech that ends it.
 * @param frameMs Duration of one VAD frame (512 samples at 16 kHz = 32 ms).
 */
class SpeechEndpointer(
    private val silenceMs: Long,
    private val frameMs: Long = FRAME_MS
) {
    companion object {
        /** Speech probability from which a frame counts towards speech (Silero's reference threshold). */
        const val SPEECH_PROBABILITY = 0.5f

        /**
         * Consecutive speech frames (8 × 32 ms = 256 ms) that make up speech. Short words stay above
         * [SPEECH_PROBABILITY] for 12+ frames; taps and breaths on their own never reach it.
         */
        const val SUSTAINED_SPEECH_FRAMES = 8

        const val FRAME_MS = 32L
    }

    private var frames = 0L
    private var speechRun = 0
    private var silentFrames = 0L
    private var done = false

    /** True once sustained speech has been heard. */
    var heardSpeech = false
        private set

    /** Recording time (ms) at which the last sustained speech run ended; 0 before any speech. */
    var lastSpeechEndMs = 0L
        private set

    /** One frame's speech probability; returns true exactly once, when the user stopped speaking. */
    fun onFrame(speechProbability: Float): Boolean {
        if (done) return false
        frames++
        speechRun = if (speechProbability >= SPEECH_PROBABILITY) speechRun + 1 else 0
        if (speechRun >= SUSTAINED_SPEECH_FRAMES) {
            heardSpeech = true
            silentFrames = 0
            lastSpeechEndMs = frames * frameMs
            return false
        }
        // A speech-like frame that is not (yet) a sustained run neither resets the pause nor
        // lengthens it, so the first words of resumed speech can never end the recording.
        if (speechRun == 0) silentFrames++
        if (heardSpeech && silentFrames * frameMs >= silenceMs) {
            done = true
            return true
        }
        return false
    }
}
