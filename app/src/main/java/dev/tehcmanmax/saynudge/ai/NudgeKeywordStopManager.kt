package dev.tehcmanmax.saynudge.ai

import android.util.Log
import dev.tehcmanmax.saynudge.audio.PcmFrameListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Process-wide owner of the "say nudge to finish" detector (spec 008).
 *
 * Detection is armed only for main capture recordings (the capture coordinator calls
 * [onCaptureRecordingStarted] / [onCaptureRecordingEnded]); it never runs while idle or during
 * Edit-Reminder dictation. It taps the active recorder's PCM frames (no second AudioRecord) and
 * loads the model asynchronously on a dedicated single thread, so recording start latency is
 * unchanged. The model ships inside the APK (spec 010), so it is available without any download;
 * the loaded model is cached across recordings and unloaded after the same 20 s idle policy used
 * for offline speech-to-text.
 */
class NudgeKeywordStopManager(
    private val scope: CoroutineScope,
    private val isFeatureEnabled: suspend () -> Boolean,
    private val isModelAvailable: () -> Boolean,
    private val engine: NudgeKeywordSpotterEngine,
    private val describeModelStatus: () -> String = { "unknown" },
    private val activeRecordingId: () -> Long?,
    private val attachFrameListener: (Long, PcmFrameListener) -> Boolean,
    private val postToMain: (() -> Unit) -> Unit
) {
    companion object {
        private const val TAG = "SaynudgeNudgeStop"
        private const val IDLE_UNLOAD_MS = 20_000L
    }

    private val lock = Any()
    private var generation = 0L
    private var currentSession: NudgeKeywordSession? = null

    @Volatile
    private var unloadJob: Job? = null

    private val executorLazy = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "saynudge-keyword-detector").apply { isDaemon = true }
        }
    }
    private val executor: ExecutorService by executorLazy

    fun onCaptureRecordingStarted(onVoiceStop: () -> Unit) {
        val recordingId = activeRecordingId() ?: return
        val myGeneration = synchronized(lock) {
            currentSession?.cancel()
            currentSession = null
            ++generation
        }
        unloadJob?.cancel()
        scope.launch(Dispatchers.IO) {
            val enabled = runCatching { isFeatureEnabled() }.getOrDefault(false)
            if (!enabled) return@launch
            if (!isModelAvailable()) {
                Log.w(TAG, "Keyword model unavailable (${describeModelStatus()}); voice stop off for this recording")
                return@launch
            }
            val session = NudgeKeywordSession(
                openDetector = {
                    engine.openStream().also { stream ->
                        if (stream == null) {
                            Log.w(TAG, "Keyword model check failed (${describeModelStatus()}); voice stop off for this recording")
                        }
                    }
                },
                onStop = {
                    // Re-check at fire time: turning the feature off during a recording must stop
                    // "nudge" from finishing it.
                    scope.launch {
                        val stillEnabled = runCatching { isFeatureEnabled() }.getOrDefault(false)
                        if (stillEnabled) postToMain(onVoiceStop)
                    }
                },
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
        val hadSession = synchronized(lock) {
            generation++
            val session = currentSession
            currentSession = null
            session?.cancel()
            session != null
        }
        if (hadSession || executorLazy.isInitialized()) scheduleIdleUnload()
    }

    /**
     * Feature turned off: cancel any live detection session immediately, then free the native
     * model, so nothing keyword-related keeps acting on the current recording.
     */
    fun disarmAndRelease() {
        synchronized(lock) {
            generation++
            currentSession?.cancel()
            currentSession = null
        }
        releaseModel()
    }

    /** Frees the native model as soon as no recording uses it (feature off / trim memory). */
    fun releaseModel() {
        unloadJob?.cancel()
        unloadJob = null
        releaseNow()
    }

    private fun releaseNow() {
        if (!executorLazy.isInitialized()) return
        runCatching { executor.execute { engine.releaseIfIdle() } }
    }

    private fun scheduleIdleUnload() {
        unloadJob?.cancel()
        unloadJob = scope.launch {
            delay(IDLE_UNLOAD_MS)
            releaseNow()
        }
    }
}
