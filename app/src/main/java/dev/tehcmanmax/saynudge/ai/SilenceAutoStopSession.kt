package dev.tehcmanmax.saynudge.ai

import dev.tehcmanmax.saynudge.audio.PcmFrameListener
import dev.tehcmanmax.saynudge.domain.SpeechEndpointer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** One streaming voice-activity detector bound to a single recording. */
interface SpeechProbabilityStream {
    /** Speech probability (0..1) of exactly [windowSize] 16 kHz mono float samples. */
    fun speechProbability(window: FloatArray): Float

    fun release()

    val windowSize: Int
}

/**
 * Per-recording "finish when I stop talking" pipeline.
 *
 * - [onPcmFrame] runs on the recorder's read thread and only copies the samples into a bounded
 *   queue; if the detector falls behind it drops its own backlog, never recording audio.
 * - The VAD is opened and driven on [executor], so starting a recording never waits for it.
 * - Any VAD failure disables the auto-stop for this recording only (logged via [logWarning]).
 * - [onStop] receives where speech last ended in the recording (ms) and is invoked at most once,
 *   never after [cancel].
 */
class SilenceAutoStopSession(
    private val openDetector: () -> SpeechProbabilityStream?,
    private val endpointer: SpeechEndpointer,
    private val onStop: (speechEndMs: Long) -> Unit,
    private val executor: Executor,
    private val logWarning: (String, Throwable?) -> Unit = { _, _ -> },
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
    private val active = AtomicBoolean(true)
    private val stopFired = AtomicBoolean(false)
    private val started = AtomicBoolean(false)

    @Volatile
    private var detectorUsable = true

    val isDetectionEnabled: Boolean get() = detectorUsable && active.get()

    fun start() {
        if (!started.compareAndSet(false, true)) return
        try {
            executor.execute { runDetectorLoop() }
        } catch (error: Exception) {
            detectorUsable = false
            logWarning("Silence detector could not be scheduled; auto-stop off for this recording", error)
        }
    }

    fun cancel() {
        active.set(false)
        queue.clear()
    }

    override fun onPcmFrame(samples: ShortArray, count: Int, frameEndMs: Long, rms: Float) {
        if (!active.get() || !detectorUsable || count <= 0) return
        val copy = FloatArray(count)
        for (i in 0 until count) copy[i] = samples[i] * SAMPLE_SCALE
        val chunk = Chunk(copy, frameEndMs)
        if (!queue.offer(chunk)) {
            queue.clear()
            queue.offer(chunk)
        }
    }

    private fun runDetectorLoop() {
        var stream: SpeechProbabilityStream? = null
        try {
            if (!active.get()) return
            stream = openDetector()
            if (stream == null) {
                detectorUsable = false
                queue.clear()
                return
            }
            val window = FloatArray(stream.windowSize)
            var filled = 0
            var speechEndMs = 0L
            var lastEndpointerSpeechEnd = 0L
            while (active.get() && detectorUsable) {
                val chunk = queue.poll(POLL_TIMEOUT_MS, TimeUnit.MILLISECONDS) ?: continue
                var offset = 0
                while (offset < chunk.samples.size && active.get()) {
                    val n = minOf(window.size - filled, chunk.samples.size - offset)
                    chunk.samples.copyInto(window, filled, offset, offset + n)
                    filled += n
                    offset += n
                    if (filled < window.size) continue
                    filled = 0
                    val ended = endpointer.onFrame(stream.speechProbability(window))
                    if (endpointer.lastSpeechEndMs != lastEndpointerSpeechEnd) {
                        lastEndpointerSpeechEnd = endpointer.lastSpeechEndMs
                        speechEndMs = chunk.endMs
                    }
                    if (ended) {
                        fireStop(speechEndMs)
                        return
                    }
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (error: Throwable) {
            detectorUsable = false
            logWarning("Silence detector failed; auto-stop off for this recording", error)
        } finally {
            queue.clear()
            stream?.let { s ->
                try {
                    s.release()
                } catch (error: Throwable) {
                    logWarning("Silence detector release failed", error)
                }
            }
        }
    }

    private fun fireStop(speechEndMs: Long) {
        if (!active.get()) return
        if (!stopFired.compareAndSet(false, true)) return
        active.set(false)
        queue.clear()
        try {
            onStop(speechEndMs)
        } catch (error: Throwable) {
            logWarning("Silence stop callback failed", error)
        }
    }
}
