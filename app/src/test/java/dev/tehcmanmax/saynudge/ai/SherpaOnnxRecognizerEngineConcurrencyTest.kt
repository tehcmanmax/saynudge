package dev.tehcmanmax.saynudge.ai

import dev.tehcmanmax.saynudge.domain.OfflineModelOption
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Proves that release requests never wait for a decode (the main thread calls them from
 * `onTrimMemory`) and that a recognizer is never freed while a decode uses it.
 */
class SherpaOnnxRecognizerEngineConcurrencyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeRecognizerHandle(
        private val label: String,
        private val transcript: String,
        private val events: MutableList<String>,
        private val decodeStarted: CountDownLatch = CountDownLatch(1),
        private val allowDecodeFinish: CountDownLatch = CountDownLatch(0)
    ) : SherpaOnnxRecognizerEngine.RecognizerHandle {
        val inDecode = AtomicBoolean(false)
        val releaseCount = AtomicInteger(0)
        val releasedDuringDecode = AtomicBoolean(false)

        override fun decode(samples: FloatArray, sampleRate: Int): String {
            check(releaseCount.get() == 0) { "Use-after-free: decode started after release for $label" }
            inDecode.set(true)
            events += "decode-start:$label"
            decodeStarted.countDown()
            try {
                assertTrue(
                    "Timed out waiting to finish decode for $label",
                    allowDecodeFinish.await(5, TimeUnit.SECONDS)
                )
                check(releaseCount.get() == 0) { "Use-after-free: released mid-decode for $label" }
                events += "decode-end:$label"
                return transcript
            } finally {
                inDecode.set(false)
            }
        }

        override fun release() {
            if (inDecode.get()) releasedDuringDecode.set(true)
            releaseCount.incrementAndGet()
            events += "release:$label"
        }
    }

    private val optionA = OfflineModelOption.entries[0]
    private val optionB = OfflineModelOption.entries[1]

    private fun createDummyWavFile(): File {
        val wav = tempFolder.newFile()
        // 44-byte header + 32 bytes (16 PCM16 samples)
        wav.writeBytes(ByteArray(44 + 32) { index -> if (index >= 44) 1 else 0 })
        return wav
    }

    /** Runs [block] on a new thread, storing its result or failure. */
    private class Worker<T>(block: () -> T) {
        val result = AtomicReference<T?>()
        val error = AtomicReference<Throwable?>()
        private val thread = Thread {
            runCatching { result.set(block()) }.onFailure { error.set(it) }
        }.also { it.start() }

        fun join(): T? {
            thread.join(5_000)
            assertFalse("Worker thread did not finish", thread.isAlive)
            error.get()?.let { throw it }
            return result.get()
        }

        fun isAlive() = thread.isAlive
    }

    /** Runs [release] on another thread and returns how long it blocked, in milliseconds. */
    private fun timedRelease(release: () -> Unit): Long {
        val done = CountDownLatch(1)
        val start = System.nanoTime()
        val worker = Worker { release(); done.countDown() }
        assertTrue("Release call blocked behind the decode", done.await(2, TimeUnit.SECONDS))
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        worker.join()
        return elapsedMs
    }

    @Test
    fun `releaseCachedRecognizer during a long decode returns promptly and frees once after decode`() {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val decodeStarted = CountDownLatch(1)
        val allowDecodeFinish = CountDownLatch(1)
        val handle = FakeRecognizerHandle("A", "hello world", events, decodeStarted, allowDecodeFinish)
        val engine = SherpaOnnxRecognizerEngine(assets = null) { _, _ -> handle }
        val modelDir = tempFolder.newFolder("model-a")
        val wavFile = createDummyWavFile()

        val decode = Worker { engine.transcribeWav(modelDir, optionA, wavFile) }
        assertTrue("Decode did not start in time", decodeStarted.await(5, TimeUnit.SECONDS))

        val elapsedMs = timedRelease {
            engine.releaseCachedRecognizer()
            engine.releaseCachedRecognizer()
        }
        assertTrue("Release took $elapsedMs ms while a decode ran", elapsedMs < 100)
        assertEquals("Recognizer was freed while decode was active", 0, handle.releaseCount.get())
        assertTrue(decode.isAlive())

        allowDecodeFinish.countDown()
        assertEquals(OfflineTranscript.Text("hello world"), decode.join())
        assertFalse(handle.releasedDuringDecode.get())
        assertEquals("Recognizer must be freed exactly once", 1, handle.releaseCount.get())
        assertEquals(listOf("decode-start:A", "decode-end:A", "release:A"), events)
    }

    @Test
    fun `releaseCachedRecognizer when idle frees the recognizer immediately`() {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val created = mutableListOf<FakeRecognizerHandle>()
        val engine = SherpaOnnxRecognizerEngine(assets = null) { _, _ ->
            FakeRecognizerHandle("A${created.size}", "ok", events).also { created += it }
        }
        val modelDir = tempFolder.newFolder("model-a")

        assertEquals(OfflineTranscript.Text("ok"), engine.transcribeWav(modelDir, optionA, createDummyWavFile()))
        assertEquals(1, created.size)
        assertEquals("Idle recognizer stays cached after decode", 0, created[0].releaseCount.get())

        engine.releaseCachedRecognizer()
        assertEquals(1, created[0].releaseCount.get())

        engine.releaseCachedRecognizer()
        assertEquals("Second release must not free it again", 1, created[0].releaseCount.get())

        assertEquals(OfflineTranscript.Text("ok"), engine.transcribeWav(modelDir, optionA, createDummyWavFile()))
        assertEquals("Next decode loads a fresh recognizer", 2, created.size)
    }

    @Test
    fun `model deleted mid-decode is freed after decode and never reused`() {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val decodeStarted = CountDownLatch(1)
        val allowDecodeFinish = CountDownLatch(1)
        val first = FakeRecognizerHandle("A1", "reminder saved", events, decodeStarted, allowDecodeFinish)
        val second = FakeRecognizerHandle("A2", "second run", events)
        val factoryCalls = AtomicInteger(0)
        val engine = SherpaOnnxRecognizerEngine(assets = null) { _, _ ->
            if (factoryCalls.getAndIncrement() == 0) first else second
        }
        val modelDir = tempFolder.newFolder("model-a")

        val decode = Worker { engine.transcribeWav(modelDir, optionA, createDummyWavFile()) }
        assertTrue("Decode did not start in time", decodeStarted.await(5, TimeUnit.SECONDS))

        val elapsedMs = timedRelease {
            engine.releaseIfModelMatches(optionB.id)
            engine.releaseIfModelMatches(optionA.id)
        }
        assertTrue("releaseIfModelMatches took $elapsedMs ms while a decode ran", elapsedMs < 100)
        assertEquals(0, first.releaseCount.get())

        allowDecodeFinish.countDown()
        assertEquals(OfflineTranscript.Text("reminder saved"), decode.join())
        assertFalse(first.releasedDuringDecode.get())
        assertEquals(1, first.releaseCount.get())

        assertEquals(OfflineTranscript.Text("second run"), engine.transcribeWav(modelDir, optionA, createDummyWavFile()))
        assertEquals("Deleted model's recognizer must not be reused", 2, factoryCalls.get())
        assertEquals(1, first.releaseCount.get())
        assertEquals(
            listOf("decode-start:A1", "decode-end:A1", "release:A1", "decode-start:A2", "decode-end:A2"),
            events
        )
    }

    @Test
    fun `releaseIfModelMatches for another model keeps the cached recognizer`() {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val handle = FakeRecognizerHandle("A", "ok", events)
        val factoryCalls = AtomicInteger(0)
        val engine = SherpaOnnxRecognizerEngine(assets = null) { _, _ ->
            factoryCalls.incrementAndGet()
            handle
        }
        val modelDir = tempFolder.newFolder("model-a")

        engine.transcribeWav(modelDir, optionA, createDummyWavFile())
        engine.releaseIfModelMatches(optionB.id)
        engine.transcribeWav(modelDir, optionA, createDummyWavFile())

        assertEquals(0, handle.releaseCount.get())
        assertEquals("Cached recognizer is reused", 1, factoryCalls.get())
    }

    @Test
    fun `release during model load frees the new recognizer after its first decode`() {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val loadStarted = CountDownLatch(1)
        val allowLoadFinish = CountDownLatch(1)
        val created = Collections.synchronizedList(mutableListOf<FakeRecognizerHandle>())
        val engine = SherpaOnnxRecognizerEngine(assets = null) { _, _ ->
            if (created.isEmpty()) {
                loadStarted.countDown()
                assertTrue(allowLoadFinish.await(5, TimeUnit.SECONDS))
            }
            FakeRecognizerHandle("A${created.size}", "ok", events).also { created += it }
        }
        val modelDir = tempFolder.newFolder("model-a")

        val decode = Worker { engine.transcribeWav(modelDir, optionA, createDummyWavFile()) }
        assertTrue("Load did not start in time", loadStarted.await(5, TimeUnit.SECONDS))

        val elapsedMs = timedRelease { engine.releaseIfModelMatches(optionA.id) }
        assertTrue("Release took $elapsedMs ms while a load ran", elapsedMs < 100)

        allowLoadFinish.countDown()
        assertEquals(OfflineTranscript.Text("ok"), decode.join())
        assertEquals(1, created[0].releaseCount.get())

        engine.transcribeWav(modelDir, optionA, createDummyWavFile())
        assertEquals("Recognizer loaded from a deleted model must not be cached", 2, created.size)
    }

    @Test
    fun `model swap frees the old recognizer after its decode and before loading the new one`() {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val decodeAStarted = CountDownLatch(1)
        val allowDecodeAFinish = CountDownLatch(1)
        val handleA = FakeRecognizerHandle("A", "from model a", events, decodeAStarted, allowDecodeAFinish)
        val handleB = FakeRecognizerHandle("B", "from model b", events)
        val engine = SherpaOnnxRecognizerEngine(assets = null) { _, option ->
            events += "load:${option.id}"
            when (option.id) {
                optionA.id -> handleA
                optionB.id -> handleB
                else -> error("Unexpected model ${option.id}")
            }
        }
        val modelDir = tempFolder.newFolder("models")

        val decodeA = Worker { engine.transcribeWav(modelDir, optionA, createDummyWavFile()) }
        assertTrue("Decode A did not start in time", decodeAStarted.await(5, TimeUnit.SECONDS))

        val decodeB = Worker { engine.transcribeWav(modelDir, optionB, createDummyWavFile()) }
        Thread.sleep(100)
        assertTrue("Swap must wait for decode A", decodeB.isAlive())
        assertEquals(0, handleA.releaseCount.get())

        allowDecodeAFinish.countDown()
        assertEquals(OfflineTranscript.Text("from model a"), decodeA.join())
        assertEquals(OfflineTranscript.Text("from model b"), decodeB.join())

        assertFalse(handleA.releasedDuringDecode.get())
        assertEquals(1, handleA.releaseCount.get())
        assertEquals(0, handleB.releaseCount.get())
        assertEquals(
            listOf(
                "load:${optionA.id}", "decode-start:A", "decode-end:A",
                "release:A", "load:${optionB.id}", "decode-start:B", "decode-end:B"
            ),
            events
        )
    }
}
