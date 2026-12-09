package dev.tehcmanmax.saynudge.ai

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class NudgeKeywordSessionTest {

    private val executor = Executors.newSingleThreadExecutor()

    @After
    fun tearDown() {
        executor.shutdownNow()
    }

    private companion object {
        const val CHUNK = 512
        const val CHUNK_MS = 32L
        const val MARKER: Short = 12_345
        const val QUIET: Short = 30
        const val LOUD: Short = 3_000
    }

    /** Fake detector: "detects" the keyword in chunks whose first sample is [MARKER]. */
    private class FakeDetector(private val failOnAccept: Boolean = false) : KeywordDetectorStream {
        val received = AtomicInteger(0)
        val markersSeen = AtomicInteger(0)
        val released = CountDownLatch(1)

        override fun acceptAndDetect(samples: FloatArray): Boolean {
            if (failOnAccept) throw IllegalStateException("native decode failed")
            received.incrementAndGet()
            val hit = samples[0] == MARKER / 32768f
            if (hit) markersSeen.incrementAndGet()
            return hit
        }

        override fun release() {
            released.countDown()
        }
    }

    private class Feeder(private val session: NudgeKeywordSession) {
        var timeMs = 0L
        fun frame(value: Short, rms: Float) {
            timeMs += CHUNK_MS
            val samples = ShortArray(CHUNK) { value }
            session.onPcmFrame(samples, CHUNK, timeMs, rms)
        }
        fun until(endMs: Long, value: Short, rms: Float) {
            while (timeMs + CHUNK_MS <= endMs) frame(value, rms)
        }
    }

    private fun awaitTrue(timeoutMs: Long = 3_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(5)
        }
        return condition()
    }

    /** Feeds quiet frames until the detector is ready and analysing (frames before that are dropped). */
    private fun Feeder.warmUp(detector: FakeDetector) {
        assertTrue(awaitTrue {
            frame(QUIET, 0.001f)
            Thread.sleep(2)
            detector.received.get() > 0
        })
    }

    @Test
    fun keywordFollowedBySilenceStopsExactlyOnce() {
        val detector = FakeDetector()
        val stops = AtomicInteger(0)
        val stopped = CountDownLatch(1)
        val session = NudgeKeywordSession(
            openDetector = { detector },
            onStop = { stops.incrementAndGet(); stopped.countDown() },
            executor = executor
        )
        session.start()
        val feeder = Feeder(session)
        feeder.warmUp(detector)
        feeder.until(1_500, LOUD, 0.1f)
        feeder.frame(MARKER, 0.1f)
        assertTrue(awaitTrue { detector.markersSeen.get() == 1 })
        feeder.until(feeder.timeMs + 1_000, QUIET, 0.001f)

        assertTrue(stopped.await(3, TimeUnit.SECONDS))
        // A second keyword or more audio after STOP never stops again.
        feeder.frame(MARKER, 0.1f)
        feeder.until(feeder.timeMs + 1_000, QUIET, 0.001f)
        Thread.sleep(50)
        assertEquals(1, stops.get())
        assertTrue("stream released after stop", detector.released.await(3, TimeUnit.SECONDS))
    }

    @Test
    fun keywordFollowedBySpeechKeepsRecording() {
        val detector = FakeDetector()
        val stops = AtomicInteger(0)
        val session = NudgeKeywordSession({ detector }, { stops.incrementAndGet() }, executor)
        session.start()
        val feeder = Feeder(session)
        feeder.warmUp(detector)
        feeder.until(1_200, LOUD, 0.1f)
        feeder.frame(MARKER, 0.1f) // "nudge me tomorrow at nine…"
        assertTrue(awaitTrue { detector.markersSeen.get() == 1 })
        feeder.until(feeder.timeMs + 1_500, LOUD, 0.1f)
        Thread.sleep(50)
        assertEquals(0, stops.get())
        session.cancel()
    }

    @Test
    fun cancelBeforeConfirmationWindowEndsSuppressesStop() {
        val detector = FakeDetector()
        val stops = AtomicInteger(0)
        val session = NudgeKeywordSession({ detector }, { stops.incrementAndGet() }, executor)
        session.start()
        val feeder = Feeder(session)
        feeder.warmUp(detector)
        feeder.until(1_500, LOUD, 0.1f)
        feeder.frame(MARKER, 0.1f)
        assertTrue(awaitTrue { detector.markersSeen.get() == 1 })
        session.cancel() // × tapped while the voice stop was pending
        feeder.until(feeder.timeMs + 1_500, QUIET, 0.001f)
        Thread.sleep(50)
        assertEquals(0, stops.get())
        assertTrue(detector.released.await(3, TimeUnit.SECONDS))
    }

    @Test
    fun framesArrivingBeforeDetectorIsReadyAreNotAnalysed() {
        val detector = FakeDetector()
        val allowOpen = CountDownLatch(1)
        val opened = CountDownLatch(1)
        val session = NudgeKeywordSession(
            openDetector = { allowOpen.await(3, TimeUnit.SECONDS); opened.countDown(); detector },
            onStop = {},
            executor = executor
        )
        session.start()
        val feeder = Feeder(session)
        repeat(10) { feeder.frame(MARKER, 0.1f) } // recording already running, detector still loading
        allowOpen.countDown()
        assertTrue(opened.await(3, TimeUnit.SECONDS))
        Thread.sleep(100)
        assertEquals(0, detector.received.get())
        assertEquals(0, detector.markersSeen.get())
        session.cancel()
    }

    @Test
    fun decodeFailureDisablesDetectionForThisRecordingOnly() {
        val detector = FakeDetector(failOnAccept = true)
        val warnings = AtomicInteger(0)
        val stops = AtomicInteger(0)
        val session = NudgeKeywordSession(
            openDetector = { detector },
            onStop = { stops.incrementAndGet() },
            executor = executor,
            logWarning = { _, _ -> warnings.incrementAndGet() }
        )
        session.start()
        val feeder = Feeder(session)
        assertTrue(awaitTrue {
            feeder.frame(MARKER, 0.1f)
            Thread.sleep(2)
            !session.isDetectionEnabled
        })
        // Recording frames keep flowing without exceptions.
        feeder.until(feeder.timeMs + 2_000, QUIET, 0.001f)
        assertEquals(1, warnings.get())
        assertEquals(0, stops.get())
        assertTrue(detector.released.await(3, TimeUnit.SECONDS))
    }

    @Test
    fun missingOrBrokenModelDisablesDetectionSilently() {
        val nullSession = NudgeKeywordSession({ null }, { error("must not stop") }, executor)
        nullSession.start()
        assertTrue(awaitTrue { !nullSession.isDetectionEnabled })

        val warnings = AtomicInteger(0)
        val throwingSession = NudgeKeywordSession(
            openDetector = { throw UnsatisfiedLinkError("no native lib") },
            onStop = { error("must not stop") },
            executor = executor,
            logWarning = { _, _ -> warnings.incrementAndGet() }
        )
        throwingSession.start()
        assertTrue(awaitTrue { !throwingSession.isDetectionEnabled })
        Feeder(throwingSession).until(3_000, LOUD, 0.1f)
        assertEquals(1, warnings.get())
    }

    @Test
    fun slowDetectorDropsItsOwnBacklogNeverRecordingFrames() {
        val neverRuns = Executor { }
        val session = NudgeKeywordSession(
            openDetector = { error("unused") },
            onStop = {},
            executor = neverRuns,
            maxQueuedChunks = 8
        )
        session.start()
        val feeder = Feeder(session)
        feeder.until(2_000, LOUD, 0.1f)
        assertTrue(session.droppedBacklogCount > 0)
    }

    @Test
    fun frameTapNeverMutatesRecordedSamples() {
        val session = NudgeKeywordSession({ null }, {}, Executor { })
        val samples = ShortArray(CHUNK) { (it * 7).toShort() }
        val copy = samples.copyOf()
        session.onPcmFrame(samples, CHUNK, 32, 0.05f)
        assertArrayEquals(copy, samples)
        assertFalse(session.droppedBacklogCount > 0)
    }
}
