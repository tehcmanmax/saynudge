package dev.tehcmanmax.saynudge.ai

import dev.tehcmanmax.saynudge.domain.OfflineModelOption
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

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
        val released = AtomicBoolean(false)
        val releasedDuringDecode = AtomicBoolean(false)

        override fun decode(samples: FloatArray, sampleRate: Int): String {
            check(!released.get()) { "Use-after-free: decode started after release for $label" }
            inDecode.set(true)
            events += "decode-start:$label"
            decodeStarted.countDown()
            try {
                assertTrue(
                    "Timed out waiting to finish decode for $label",
                    allowDecodeFinish.await(5, TimeUnit.SECONDS)
                )
                check(!released.get()) { "Use-after-free: released mid-decode for $label" }
                events += "decode-end:$label"
                return transcript
            } finally {
                inDecode.set(false)
            }
        }

        override fun release() {
            if (inDecode.get()) {
                releasedDuringDecode.set(true)
            }
            released.set(true)
            events += "release:$label"
        }
    }

    private fun createDummyWavFile(): File {
        val wav = tempFolder.newFile("sample.wav")
        // 44-byte header + 32 bytes (16 PCM16 samples)
        wav.writeBytes(ByteArray(44 + 32) { index -> if (index >= 44) 1 else 0 })
        return wav
    }

    @Test
    fun `releaseCachedRecognizer waits until active decode finishes`() {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val decodeStarted = CountDownLatch(1)
        val allowDecodeFinish = CountDownLatch(1)
        val releaseFinished = CountDownLatch(1)
        val handle = FakeRecognizerHandle(
            label = "A",
            transcript = "hello world",
            events = events,
            decodeStarted = decodeStarted,
            allowDecodeFinish = allowDecodeFinish
        )
        val engine = SherpaOnnxRecognizerEngine(assets = null) { _, _ -> handle }
        val modelDir = tempFolder.newFolder("model-a")
        val wavFile = createDummyWavFile()
        val optionA = OfflineModelOption.entries[0]

        val transcriptRef = AtomicReference<String?>()
        val errorRef = AtomicReference<Throwable?>()

        val decodeThread = Thread {
            runCatching {
                transcriptRef.set(engine.transcribeWav(modelDir, optionA, wavFile))
            }.onFailure { errorRef.set(it) }
        }
        decodeThread.start()
        assertTrue("Decode did not start in time", decodeStarted.await(5, TimeUnit.SECONDS))

        val releaseThread = Thread {
            runCatching {
                engine.releaseCachedRecognizer()
            }.onFailure { errorRef.set(it) }
            releaseFinished.countDown()
        }
        releaseThread.start()

        assertFalse(
            "releaseCachedRecognizer must block while decode holds the recognizer lock",
            releaseFinished.await(100, TimeUnit.MILLISECONDS)
        )
        assertFalse("Recognizer was released while decode was active", handle.released.get())

        allowDecodeFinish.countDown()
        decodeThread.join(5_000)
        releaseThread.join(5_000)

        errorRef.get()?.let { throw it }
        assertFalse("Decode thread did not finish", decodeThread.isAlive)
        assertFalse("Release thread did not finish", releaseThread.isAlive)
        assertEquals("hello world", transcriptRef.get())
        assertFalse(handle.releasedDuringDecode.get())
        assertTrue(handle.released.get())
        assertEquals(listOf("decode-start:A", "decode-end:A", "release:A"), events)
    }

    @Test
    fun `releaseIfModelMatches waits until active decode finishes`() {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val decodeStarted = CountDownLatch(1)
        val allowDecodeFinish = CountDownLatch(1)
        val releaseFinished = CountDownLatch(1)
        val handle = FakeRecognizerHandle(
            label = "A",
            transcript = "reminder saved",
            events = events,
            decodeStarted = decodeStarted,
            allowDecodeFinish = allowDecodeFinish
        )
        val engine = SherpaOnnxRecognizerEngine(assets = null) { _, _ -> handle }
        val modelDir = tempFolder.newFolder("model-a")
        val wavFile = createDummyWavFile()
        val optionA = OfflineModelOption.entries[0]
        val optionB = OfflineModelOption.entries[1]

        val transcriptRef = AtomicReference<String?>()
        val errorRef = AtomicReference<Throwable?>()

        val decodeThread = Thread {
            runCatching {
                transcriptRef.set(engine.transcribeWav(modelDir, optionA, wavFile))
            }.onFailure { errorRef.set(it) }
        }
        decodeThread.start()
        assertTrue("Decode did not start in time", decodeStarted.await(5, TimeUnit.SECONDS))

        val releaseThread = Thread {
            runCatching {
                engine.releaseIfModelMatches(optionB.id)
                engine.releaseIfModelMatches(optionA.id)
            }.onFailure { errorRef.set(it) }
            releaseFinished.countDown()
        }
        releaseThread.start()

        assertFalse(
            "releaseIfModelMatches must block while decode holds the recognizer lock",
            releaseFinished.await(100, TimeUnit.MILLISECONDS)
        )
        assertFalse("Recognizer was released while decode was active", handle.released.get())

        allowDecodeFinish.countDown()
        decodeThread.join(5_000)
        releaseThread.join(5_000)

        errorRef.get()?.let { throw it }
        assertEquals("reminder saved", transcriptRef.get())
        assertFalse(handle.releasedDuringDecode.get())
        assertTrue(handle.released.get())
        assertEquals(listOf("decode-start:A", "decode-end:A", "release:A"), events)
    }

    @Test
    fun `concurrent model swap waits until active decode finishes before releasing old recognizer`() {
        val events = Collections.synchronizedList(mutableListOf<String>())
        val decodeAStarted = CountDownLatch(1)
        val allowDecodeAFinish = CountDownLatch(1)
        val swapFinished = CountDownLatch(1)

        val optionA = OfflineModelOption.entries[0]
        val optionB = OfflineModelOption.entries[1]
        val handleA = FakeRecognizerHandle(
            label = "A",
            transcript = "from model a",
            events = events,
            decodeStarted = decodeAStarted,
            allowDecodeFinish = allowDecodeAFinish
        )
        val handleB = FakeRecognizerHandle(
            label = "B",
            transcript = "from model b",
            events = events
        )
        val engine = SherpaOnnxRecognizerEngine(assets = null) { _, option ->
            when (option.id) {
                optionA.id -> handleA
                optionB.id -> handleB
                else -> error("Unexpected model ${option.id}")
            }
        }
        val modelDir = tempFolder.newFolder("models")
        val wavFile = createDummyWavFile()

        val transcriptARef = AtomicReference<String?>()
        val transcriptBRef = AtomicReference<String?>()
        val errorRef = AtomicReference<Throwable?>()

        val decodeAThread = Thread {
            runCatching {
                transcriptARef.set(engine.transcribeWav(modelDir, optionA, wavFile))
            }.onFailure { errorRef.set(it) }
        }
        decodeAThread.start()
        assertTrue("Decode A did not start in time", decodeAStarted.await(5, TimeUnit.SECONDS))

        val swapThread = Thread {
            runCatching {
                transcriptBRef.set(engine.transcribeWav(modelDir, optionB, wavFile))
            }.onFailure { errorRef.set(it) }
            swapFinished.countDown()
        }
        swapThread.start()

        assertFalse(
            "Model swap must block while decode A holds the recognizer lock",
            swapFinished.await(100, TimeUnit.MILLISECONDS)
        )
        assertFalse("Old recognizer was released while decode A was active", handleA.released.get())

        allowDecodeAFinish.countDown()
        decodeAThread.join(5_000)
        swapThread.join(5_000)

        errorRef.get()?.let { throw it }
        assertEquals("from model a", transcriptARef.get())
        assertEquals("from model b", transcriptBRef.get())
        assertFalse(handleA.releasedDuringDecode.get())
        assertTrue(handleA.released.get())
        assertFalse(handleB.released.get())
        assertEquals(
            listOf("decode-start:A", "decode-end:A", "release:A", "decode-start:B", "decode-end:B"),
            events
        )
    }
}
