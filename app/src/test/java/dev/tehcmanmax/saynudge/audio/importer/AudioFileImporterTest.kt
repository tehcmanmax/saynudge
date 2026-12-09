package dev.tehcmanmax.saynudge.audio.importer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

class AudioFileImporterTest {

    private lateinit var root: File
    private lateinit var recordingsDir: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("saynudge_import_test").toFile()
        recordingsDir = File(root, "voice_reminders")
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private class FileSource(
        private val file: File,
        override val scheme: String? = "content",
        private val failWith: Throwable? = null
    ) : AudioImportSource {
        var opens = 0
        override fun openStream(): InputStream {
            opens++
            failWith?.let { throw it }
            return file.inputStream()
        }
    }

    private fun importer(decoder: PlatformAudioDecoder = PlatformAudioDecoder { _, _ -> fail("platform decoder must not be used") }) =
        AudioFileImporter(
            recordingsDir = recordingsDir,
            platformDecoder = decoder,
            ioDispatcher = Dispatchers.IO,
            clockMillis = { 1_765_000_000_000L },
            idSuffix = { "abcd1234" }
        )

    private fun sourceFile(name: String, bytes: ByteArray): File =
        File(root, name).apply { writeBytes(bytes) }

    private fun pcm16StereoBytes(rate: Int, seconds: Double): ByteArray {
        val frames = (rate * seconds).roundToInt()
        val buf = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            val v = (8_000 * sin(2 * PI * 440 * i / rate)).roundToInt().toShort()
            buf.putShort(v); buf.putShort(v)
        }
        return buf.array()
    }

    private fun assertCanonical16kMonoWav(file: File, expectedMs: Long) {
        val bytes = file.readBytes()
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
        assertEquals(bytes.size - 8, b.getInt(4))
        assertEquals(1, b.getShort(22).toInt())
        assertEquals(16_000, b.getInt(24))
        assertEquals(16, b.getShort(34).toInt())
        assertEquals(bytes.size - 44, b.getInt(40))
        val ms = (bytes.size - 44) / 2 * 1000L / 16_000
        assertTrue("duration $ms vs $expectedMs", abs(ms - expectedMs) <= expectedMs / 100)
    }

    private fun recordingsContents(): List<String> = recordingsDir.list()?.sorted().orEmpty()

    private fun assertFails(expected: ImportError, block: suspend () -> Unit) = runBlocking {
        try {
            block()
            fail("expected $expected")
        } catch (e: AudioImportException) {
            assertEquals(expected, e.error)
        }
        assertEquals("no leftover files", emptyList<String>(), recordingsContents())
    }

    @Test
    fun stereo44kWav_isNormalisedInRecordingsDirWithLiveNaming_sourceUntouched() = runBlocking {
        val wavBytes = WavFormatTest.buildWav(1, 2, 44_100, 16, pcm16StereoBytes(44_100, 3.0))
        val src = sourceFile("memo.wav", wavBytes)
        val before = src.lastModified()

        val clip = importer().importToWav(FileSource(src))

        assertEquals(File(recordingsDir, "rec_1765000000000_abcd1234.wav"), clip.file)
        assertEquals(listOf("rec_1765000000000_abcd1234.wav"), recordingsContents())
        assertTrue(clip.durationMs in 2_970L..3_030L)
        assertCanonical16kMonoWav(clip.file, 3_000)
        assertArrayEquals(wavBytes, src.readBytes())
        assertEquals(before, src.lastModified())
    }

    @Test
    fun eightBitFloatAndExtensibleWav_readDirectlyWithoutMediaCodec() = runBlocking {
        val eightBit = WavFormatTest.buildWav(1, 1, 8_000, 8, ByteArray(8_000) { (128 + it % 50).toByte() })
        val floatBuf = ByteBuffer.allocate(48_000 * 2 * 4).order(ByteOrder.LITTLE_ENDIAN)
        repeat(48_000 * 2) { floatBuf.putFloat(0.25f * sin(it / 10.0).toFloat()) }
        val float = WavFormatTest.buildWav(3, 2, 48_000, 32, floatBuf.array())
        val ext24 = WavFormatTest.buildWav(0xFFFE, 2, 22_050, 24, ByteArray(22_050 * 6), subFormat = 1)

        var n = 0
        for (bytes in listOf(eightBit, float, ext24)) {
            val clip = AudioFileImporter(recordingsDir, { _, _ -> fail("no MediaCodec for PCM WAV") }, Dispatchers.IO,
                { 1L }, { "id${n++}" }).importToWav(FileSource(sourceFile("in$n.wav", bytes)))
            assertCanonical16kMonoWav(clip.file, 1_000)
        }
    }

    @Test
    fun nonWav_usesPlatformDecoder_withFormatChangeMidStream() = runBlocking {
        val src = sourceFile("memo.m4a", "....ftypM4A not really aac".toByteArray())
        val decoder = PlatformAudioDecoder { source, normalizer ->
            assertEquals("content", source.scheme)
            // 1 s of 48 kHz stereo float, then 1 s of 44.1 kHz stereo 16-bit
            val f = FloatArray(48_000 * 2) { 0.1f }
            normalizer.acceptInterleaved(f, f.size, 2, 48_000)
            val s = ShortArray(44_100 * 2) { 1_000 }
            normalizer.acceptInterleaved(s, s.size, 2, 44_100)
        }
        val clip = importer(decoder).importToWav(FileSource(src))
        assertCanonical16kMonoWav(clip.file, 2_000)
        assertEquals(2_000L, clip.durationMs)
    }

    @Test
    fun zeroByteFile_isEmpty() = assertFails(ImportError.EMPTY) {
        importer().importToWav(FileSource(sourceFile("empty.m4a", ByteArray(0))))
    }

    @Test
    fun underHalfSecond_isEmpty() = assertFails(ImportError.EMPTY) {
        val wav = WavFormatTest.buildWav(1, 2, 44_100, 16, pcm16StereoBytes(44_100, 0.3))
        importer().importToWav(FileSource(sourceFile("short.wav", wav)))
    }

    @Test
    fun headerOnlyWav_isEmpty() = assertFails(ImportError.EMPTY) {
        importer().importToWav(FileSource(sourceFile("hdr.wav", WavFormatTest.buildWav(1, 1, 16_000, 16, ByteArray(0)))))
    }

    @Test
    fun declaredOversizeWav_isRejectedEarlyFromMetadata() = assertFails(ImportError.TOO_LONG) {
        // Declares 11 minutes of 16 kHz mono but carries only a few bytes.
        val wav = WavFormatTest.buildWav(1, 1, 16_000, 16, ByteArray(64), dataSizeOverride = 11L * 60 * 32_000)
        importer().importToWav(FileSource(sourceFile("long.wav", wav)))
    }

    @Test
    fun decodedOversize_isRejectedDuringDecodingEvenWithoutMetadata() = assertFails(ImportError.TOO_LONG) {
        var fedSeconds = 0
        val decoder = PlatformAudioDecoder { _, normalizer ->
            val oneSecond = ShortArray(8_000)
            repeat(11 * 60) {
                normalizer.acceptInterleaved(oneSecond, oneSecond.size, 1, 8_000)
                fedSeconds++
            }
        }
        try {
            importer(decoder).importToWav(FileSource(sourceFile("long.ogg", "OggS....".toByteArray())))
        } finally {
            assertTrue("aborted right after 10 min, fed=$fedSeconds", fedSeconds in 600..601)
        }
    }

    @Test
    fun exactlyTenMinutes_isAccepted() = runBlocking {
        val decoder = PlatformAudioDecoder { _, normalizer ->
            val oneSecond = ShortArray(16_000)
            repeat(600) { normalizer.acceptInterleaved(oneSecond, oneSecond.size, 1, 16_000) }
        }
        val clip = importer(decoder).importToWav(FileSource(sourceFile("ten.flac", "fLaC".toByteArray())))
        assertEquals(600_000L, clip.durationMs)
    }

    @Test
    fun nonContentSchemes_rejectedWithoutReading() {
        for (scheme in listOf("file", "http", "https", null)) {
            val source = FileSource(sourceFile("x.wav", ByteArray(10)), scheme = scheme)
            assertFails(ImportError.UNREADABLE) { importer().importToWav(source) }
            assertEquals(0, source.opens)
        }
    }

    @Test
    fun revokedPermissionOrProviderFailure_isUnreadable() {
        assertFails(ImportError.UNREADABLE) {
            importer().importToWav(FileSource(root, failWith = SecurityException("grant revoked")))
        }
        assertFails(ImportError.UNREADABLE) {
            importer(PlatformAudioDecoder { _, _ -> throw IllegalStateException("no audio track") })
                .importToWav(FileSource(sourceFile("video.bin", "not audio".toByteArray())))
        }
    }

    @Test
    fun decoderFailingMidway_cleansPartialOutput() = assertFails(ImportError.UNREADABLE) {
        importer(PlatformAudioDecoder { _, normalizer ->
            val s = ShortArray(32_000)
            normalizer.acceptInterleaved(s, s.size, 1, 16_000)
            throw IllegalStateException("CodecException: corrupt frame")
        }).importToWav(FileSource(sourceFile("corrupt.mp3", "ID3".toByteArray())))
    }

    @Test
    fun malformedRiff_fallsBackToPlatformDecoder() = runBlocking {
        var platformUsed = false
        val decoder = PlatformAudioDecoder { _, normalizer ->
            platformUsed = true
            val s = ShortArray(16_000)
            normalizer.acceptInterleaved(s, s.size, 1, 16_000)
        }
        val bytes = "RIFF\u0000\u0000\u0000\u0000WAVEjunk".toByteArray()
        importer(decoder).importToWav(FileSource(sourceFile("odd.wav", bytes)))
        assertTrue(platformUsed)
    }

    @Test
    fun staleTempFilesFromInterruptedImportAreSwept() = runBlocking {
        recordingsDir.mkdirs()
        val stale = File(recordingsDir, "rec_1_dead.wav.importing").apply { writeBytes(ByteArray(100)) }
        val liveRecording = File(recordingsDir, "rec_2_live.wav").apply { writeBytes(ByteArray(100)) }
        val wav = WavFormatTest.buildWav(1, 1, 16_000, 16, ByteArray(32_000))
        importer().importToWav(FileSource(sourceFile("a.wav", wav)))
        assertFalse(stale.exists())
        assertTrue(liveRecording.exists())
    }

    @Test
    fun cancellationDeletesPartialOutputAndPropagates() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val decoder = PlatformAudioDecoder { _, normalizer ->
            val s = ShortArray(16_000)
            normalizer.acceptInterleaved(s, s.size, 1, 16_000)
            started.complete(Unit)
            awaitCancellation()
        }
        val job = async(Dispatchers.Default) {
            importer(decoder).importToWav(FileSource(sourceFile("c.ogg", "OggS".toByteArray())))
        }
        started.await()
        job.cancel()
        try {
            job.await()
            fail("expected cancellation")
        } catch (_: CancellationException) {
        }
        assertEquals(emptyList<String>(), recordingsContents())
    }

    @Test
    fun normalizer_enforcesConfiguredLimitAndReportsDuration() {
        val out = ByteArrayOutputStream()
        val normalizer = PcmNormalizer(sink = { s, n -> out.write(ByteArray(n * 2)); assertTrue(s.size >= n) }, maxDurationMs = 1_000)
        normalizer.acceptInterleaved(ShortArray(44_100), 44_100, 2, 44_100) // 0.5 s stereo
        assertEquals(500L, normalizer.finish())
        val limited = PcmNormalizer(sink = { _, _ -> }, maxDurationMs = 1_000)
        try {
            limited.acceptInterleaved(ShortArray(16_001), 16_001, 1, 16_000)
            fail()
        } catch (e: AudioImportException) {
            assertEquals(ImportError.TOO_LONG, e.error)
        }
        try {
            limited.acceptInterleaved(ShortArray(10), 10, 0, 16_000)
            fail()
        } catch (e: AudioImportException) {
            assertEquals(ImportError.UNREADABLE, e.error)
        }
    }
}
