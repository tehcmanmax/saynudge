package dev.tehcmanmax.saynudge.ai

import dev.tehcmanmax.saynudge.audio.PcmFrameListener
import dev.tehcmanmax.saynudge.domain.NudgeStopDecider
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** One streaming keyword-detector instance bound to a single recording. */
interface KeywordDetectorStream {
    /** Feeds 16 kHz mono float samples; returns true if the keyword was detected in them. */
    fun acceptAndDetect(samples: FloatArray): Boolean

    fun release()
}

/**
 * Per-recording "say nudge to finish" pipeline (spec 008, REQ-03/04/05/11).
 *
 * - [onPcmFrame] runs on the recorder's read thread and only does O(chunk) work: it feeds the
 *   frame energy to the [NudgeStopDecider] and copies the samples into a bounded queue. If the
 *   detector falls behind, the queue drops its OWN backlog; the recording is never affected.
 * - The detector is opened and driven on [executor] (a dedicated single thread), so starting a
 *   recording never waits for model initialisation. Frames queued before it is ready are
 *   discarded rather than analysed.
 * - Any detector failure disables detection for this recording only (logged via [logWarning]).
 * - [onStop] is invoked at most once, and never after [cancel].
 */
class NudgeKeywordSession(
    private val openDetector: () -> KeywordDetectorStream?,
    /** Receives where the keyword starts in the recording (ms), so it can be cut off. */
    private val onStop: (keywordStartMs: Long?) -> Unit,
    private val executor: Executor,
    private val logWarning: (String, Throwable?) -> Unit = { _, _ -> },
    private val decider: NudgeStopDecider = NudgeStopDecider(),
    maxQueuedChunks: Int = MAX_QUEUED_CHUNKS
) : PcmFrameListener {

    companion object {
        /** ~2 s of 32 ms chunks. */
        const val MAX_QUEUED_CHUNKS = 64
        private const val SAMPLE_SCALE = 1f / 32768f
        private const val POLL_TIMEOUT_MS = 50L
    }

    private class Chunk(val samples: FloatArray, val endMs: Long)

    private val queue = ArrayBlockingQueue<Chunk>(maxQueuedChunks)
    private val deciderLock = Any()
    private val active = AtomicBoolean(true)
    private val stopFired = AtomicBoolean(false)
    private val started = AtomicBoolean(false)

    @Volatile
    private var detectorUsable = true

    @Volatile
    var droppedBacklogCount: Int = 0
        private set

    val isDetectionEnabled: Boolean get() = detectorUsable && active.get()

    fun start() {
        if (!started.compareAndSet(false, true)) return
        try {
            executor.execute { runDetectorLoop() }
        } catch (error: Exception) {
            detectorUsable = false
            logWarning("Keyword detector could not be scheduled; voice stop disabled for this recording", error)
        }
    }

    fun cancel() {
        active.set(false)
        queue.clear()
    }

    override fun onPcmFrame(samples: ShortArray, count: Int, frameEndMs: Long, rms: Float) {
        if (!active.get() || count <= 0) return
        val decision = synchronized(deciderLock) { decider.onFrame(frameEndMs, rms) }
        if (decision == NudgeStopDecider.Decision.STOP) {
            fireStop()
            return
        }
        if (!detectorUsable) return
        val copy = FloatArray(count)
        for (i in 0 until count) copy[i] = samples[i] * SAMPLE_SCALE
        val chunk = Chunk(copy, frameEndMs)
        if (!queue.offer(chunk)) {
            // Detector is behind: drop its own backlog, never recording audio.
            queue.clear()
            droppedBacklogCount++
            queue.offer(chunk)
        }
    }

    private fun runDetectorLoop() {
        var stream: KeywordDetectorStream? = null
        try {
            if (!active.get()) return
            stream = openDetector()
            if (stream == null) {
                detectorUsable = false
                queue.clear()
                return
            }
            // Frames that arrived while the detector was initialising are not analysed.
            queue.clear()
            while (active.get() && detectorUsable) {
                val chunk = queue.poll(POLL_TIMEOUT_MS, TimeUnit.MILLISECONDS) ?: continue
                if (!active.get()) break
                if (stream.acceptAndDetect(chunk.samples)) {
                    val decision = synchronized(deciderLock) { decider.onKeywordHit(chunk.endMs) }
                    if (decision == NudgeStopDecider.Decision.STOP) fireStop()
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (error: Throwable) {
            detectorUsable = false
            logWarning("Keyword detector failed; voice stop disabled for this recording", error)
        } finally {
            queue.clear()
            stream?.let { s ->
                try {
                    s.release()
                } catch (error: Throwable) {
                    logWarning("Keyword detector stream release failed", error)
                }
            }
        }
    }

    private fun fireStop() {
        if (!active.get()) return
        if (!stopFired.compareAndSet(false, true)) return
        active.set(false)
        queue.clear()
        val cutMs = synchronized(deciderLock) { decider.stopCutMs }
        try {
            onStop(cutMs)
        } catch (error: Throwable) {
            logWarning("Voice stop callback failed", error)
        }
    }
}
