package dev.tehcmanmax.saynudge.ai

import dev.tehcmanmax.saynudge.domain.SpeechEndpointer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class SilenceAutoStopSessionTest {

    private val executor = Executors.newSingleThreadExecutor()

    @After
    fun tearDown() {
        executor.shutdownNow()
    }

    /** Loud samples (any value above 0) read as speech; zeros as silence. */
    private class EnergyStream : SpeechProbabilityStream {
        val released = CountDownLatch(1)
        override val windowSize = 512
        override fun speechProbability(window: FloatArray): Float =
            if (window.any { it != 0f }) 1f else 0f

        override fun release() = released.countDown()
    }

    private fun frame(loud: Boolean) = ShortArray(512) { if (loud) 8_000 else 0 }

    /** Feeds frames in real recording order and returns the recording time after them. */
    private fun SilenceAutoStopSession.feed(frames: Int, loud: Boolean, startMs: Long): Long {
        var ms = startMs
        repeat(frames) {
            ms += 32
            onPcmFrame(frame(loud), 512, ms, 0f)
            Thread.sleep(1) // let the detector keep up so its backlog is never dropped
        }
        return ms
    }

    @Test
    fun firesOnceWithTheEndOfSpeechAfterThePause() {
        val stopped = CountDownLatch(1)
        val stops = AtomicInteger()
        var speechEnd = -1L
        val stream = EnergyStream()
        val session = SilenceAutoStopSession(
            openDetector = { stream },
            endpointer = SpeechEndpointer(silenceMs = 640L),
            onStop = { end -> speechEnd = end; stops.incrementAndGet(); stopped.countDown() },
            executor = executor
        )
        session.start()
        Thread.sleep(50)
        var t = session.feed(10, loud = false, startMs = 0L)
        t = session.feed(20, loud = true, startMs = t)
        val expectedSpeechEnd = t
        session.feed(40, loud = false, startMs = t)

        assertTrue(stopped.await(2, TimeUnit.SECONDS))
        assertEquals(expectedSpeechEnd, speechEnd)
        assertTrue(stream.released.await(2, TimeUnit.SECONDS))
        session.feed(40, loud = false, startMs = 2_000L)
        Thread.sleep(50)
        assertEquals(1, stops.get())
        assertFalse(session.isDetectionEnabled)
    }

    @Test
    fun cancelledSessionNeverFires() {
        val stops = AtomicInteger()
        val stream = EnergyStream()
        val session = SilenceAutoStopSession(
            openDetector = { stream },
            endpointer = SpeechEndpointer(silenceMs = 320L),
            onStop = { stops.incrementAndGet() },
            executor = executor
        )
        session.start()
        Thread.sleep(50)
        val t = session.feed(20, loud = true, startMs = 0L)
        session.cancel()
        session.feed(40, loud = false, startMs = t)
        assertTrue(stream.released.await(2, TimeUnit.SECONDS))
        assertEquals(0, stops.get())
    }

    @Test
    fun missingDetectorDisablesAutoStopForThisRecordingOnly() {
        val stops = AtomicInteger()
        val session = SilenceAutoStopSession(
            openDetector = { null },
            endpointer = SpeechEndpointer(silenceMs = 320L),
            onStop = { stops.incrementAndGet() },
            executor = executor
        )
        session.start()
        Thread.sleep(100)
        assertFalse(session.isDetectionEnabled)
        session.feed(30, loud = true, startMs = 0L)
        assertEquals(0, stops.get())
    }

    @Test
    fun oddSizedReadsAreRegroupedIntoFullWindows() {
        val windows = AtomicInteger()
        val stream = object : SpeechProbabilityStream {
            override val windowSize = 512
            override fun speechProbability(window: FloatArray): Float {
                windows.incrementAndGet()
                return 0f
            }
            override fun release() {}
        }
        val session = SilenceAutoStopSession(
            openDetector = { stream },
            endpointer = SpeechEndpointer(silenceMs = 320L),
            onStop = {},
            executor = executor
        )
        session.start()
        Thread.sleep(50)
        repeat(8) { i -> session.onPcmFrame(ShortArray(256), 256, (i + 1) * 16L, 0f); Thread.sleep(1) }
        Thread.sleep(100)
        assertEquals(4, windows.get())
        session.cancel()
    }
}
