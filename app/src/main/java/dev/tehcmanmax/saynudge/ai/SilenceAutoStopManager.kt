package dev.tehcmanmax.saynudge.ai

import android.content.res.AssetManager
import android.util.Log
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import dev.tehcmanmax.saynudge.audio.PcmFrameListener
import dev.tehcmanmax.saynudge.domain.SpeechEndpointer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Silero VAD (bundled in the APK) as a streaming per-recording speech-probability source. */
class SileroSpeechProbabilityStream(assets: AssetManager) : SpeechProbabilityStream {
    private companion object {
        const val MODEL_ASSET = "vad/silero_vad.onnx"
        const val WINDOW = 512
        const val SAMPLE_RATE_HZ = 16_000
    }

    private val vad = Vad(
        assets,
        VadModelConfig(
            sileroVadModelConfig = SileroVadModelConfig(
                model = MODEL_ASSET,
                threshold = SpeechEndpointer.SPEECH_PROBABILITY,
                windowSize = WINDOW
            ),
            sampleRate = SAMPLE_RATE_HZ,
            numThreads = 1,
            provider = "cpu"
        )
    )

    override val windowSize: Int = WINDOW

    override fun speechProbability(window: FloatArray): Float = vad.compute(window)

    override fun release() = vad.release()
}

/**
 * Process-wide owner of the opt-in "finish when I stop talking" auto-stop.
 *
 * Armed only for main capture recordings (the capture coordinator calls [onCaptureRecordingStarted]
 * / [onCaptureRecordingEnded]) and only while the setting is on. It taps the active recorder's PCM
 * frames (no second AudioRecord) and runs Silero VAD on a dedicated thread; once the user has
 * spoken and then stays silent for the chosen pause, the recording is finished like a tap on ×.
 */
class SilenceAutoStopManager(
    private val scope: CoroutineScope,
    /** Pause (ms) that finishes the recording, or null when the setting is off. */
    private val silenceMsForNextRecording: suspend () -> Long?,
    private val openDetector: () -> SpeechProbabilityStream?,
    private val activeRecordingId: () -> Long?,
    private val attachFrameListener: (Long, PcmFrameListener) -> Boolean,
    private val postToMain: (() -> Unit) -> Unit
) {
    companion object {
        private const val TAG = "SaynudgeSilenceStop"
    }

    private val lock = Any()
    private var generation = 0L
    private var currentSession: SilenceAutoStopSession? = null

    private val executorLazy = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "saynudge-silence-detector").apply { isDaemon = true }
        }
    }
    private val executor: ExecutorService by executorLazy

    fun onCaptureRecordingStarted(onSilence: (speechEndMs: Long) -> Unit) {
        val recordingId = activeRecordingId() ?: return
        val myGeneration = synchronized(lock) {
            currentSession?.cancel()
            currentSession = null
            ++generation
        }
        scope.launch(Dispatchers.IO) {
            val silenceMs = runCatching { silenceMsForNextRecording() }.getOrNull() ?: return@launch
            val session = SilenceAutoStopSession(
                openDetector = {
                    runCatching { openDetector() }
                        .onFailure { Log.w(TAG, "Silero VAD could not be loaded; auto-stop off for this recording", it) }
                        .getOrNull()
                },
                endpointer = SpeechEndpointer(silenceMs),
                onStop = { speechEndMs -> postToMain { onSilence(speechEndMs) } },
                executor = executor,
                logWarning = { message, error -> Log.w(TAG, message, error) }
            )
            synchronized(lock) {
                if (generation != myGeneration) return@launch
                currentSession = session
            }
            if (!attachFrameListener(recordingId, session)) {
                synchronized(lock) {
                    if (currentSession === session) currentSession = null
                }
                session.cancel()
                return@launch
            }
            session.start()
        }
    }

    fun onCaptureRecordingEnded() {
        synchronized(lock) {
            generation++
            currentSession?.cancel()
            currentSession = null
        }
    }
}
