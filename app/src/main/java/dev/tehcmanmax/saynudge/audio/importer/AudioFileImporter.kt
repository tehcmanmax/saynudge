package dev.tehcmanmax.saynudge.audio.importer

import dev.tehcmanmax.saynudge.audio.RecordedAudioClip
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** A user-granted audio document. Implementations must open it read-only. */
interface AudioImportSource {
    /** URI scheme (only `content` is accepted). */
    val scheme: String?

    /** Opens a fresh read-only stream from the beginning of the document. */
    fun openStream(): InputStream
}

/** Platform decoder (MediaExtractor + MediaCodec) feeding decoded PCM into a [PcmNormalizer]. */
fun interface PlatformAudioDecoder {
    suspend fun decode(source: AudioImportSource, normalizer: PcmNormalizer)
}

/**
 * Converts a user-picked/shared audio document into the same 16 kHz mono 16-bit WAV that live
 * captures store, in the same recordings directory with the same `rec_<millis>_<id>.wav` naming.
 *
 * - Plain PCM / float WAV is read directly; everything else goes through [platformDecoder].
 * - Output is written to `*.wav.importing` and atomically renamed on success, so a failure or
 *   process death never leaves a half-written recording; any failure deletes the output.
 * - The source document is only ever opened for reading.
 * - Throws [AudioImportException] with a user-facing [ImportError] on every failure.
 */
class AudioFileImporter(
    private val recordingsDir: File,
    private val platformDecoder: PlatformAudioDecoder,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clockMillis: () -> Long = System::currentTimeMillis,
    private val idSuffix: () -> String = { UUID.randomUUID().toString().take(8) }
) {
    companion object {
        const val TEMP_SUFFIX = ".importing"
        private const val SNIFF_BYTES = 12
        private const val READ_CHUNK_FRAMES = 4_096
    }

    suspend fun importToWav(source: AudioImportSource): RecordedAudioClip = withContext(ioDispatcher) {
        if (!AudioImportPolicy.isAcceptedUriScheme(source.scheme)) {
            throw AudioImportException(ImportError.UNREADABLE)
        }

        val baseName = "rec_${clockMillis()}_${idSuffix()}.wav"
        val finalFile = File(recordingsDir, baseName)
        val partFile = File(recordingsDir, baseName + TEMP_SUFFIX)
        var writer: Pcm16WavWriter? = null
        try {
            val head = sniff(source)
            if (head.isEmpty()) throw AudioImportException(ImportError.EMPTY)

            if (!recordingsDir.isDirectory && !recordingsDir.mkdirs()) {
                throw AudioImportException(ImportError.UNREADABLE)
            }
            sweepStaleTempFiles()

            val wavWriter = Pcm16WavWriter(partFile).also { writer = it }
            val normalizer = PcmNormalizer(sink = { samples, count -> wavWriter.write(samples, count) })

            val decodedDirectly = WavParser.isRiffWave(head) && tryDecodeWavDirectly(source, normalizer)
            if (!decodedDirectly) {
                platformDecoder.decode(source, normalizer)
            }

            val durationMs = normalizer.finish()
            wavWriter.finish()
            AudioImportPolicy.validateDuration(durationMs)?.let { throw AudioImportException(it) }

            Files.move(partFile.toPath(), finalFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            RecordedAudioClip(file = finalFile, durationMs = durationMs)
        } catch (error: Throwable) {
            writer?.close()
            Files.deleteIfExists(partFile.toPath())
            Files.deleteIfExists(finalFile.toPath())
            if (error is CancellationException) throw error
            throw error as? AudioImportException ?: AudioImportException(AudioImportPolicy.mapFailure(error), error)
        }
    }

    /** Reads the first bytes for format detection; an empty array means a zero-byte document. */
    private fun sniff(source: AudioImportSource): ByteArray = source.openStream().use { input ->
        val buf = ByteArray(SNIFF_BYTES)
        var read = 0
        while (read < SNIFF_BYTES) {
            val r = input.read(buf, read, SNIFF_BYTES - read)
            if (r < 0) break
            read += r
        }
        buf.copyOf(read)
    }

    /**
     * Decodes integer/float PCM WAV without MediaCodec. Returns false (nothing written) when the
     * WAV uses a compressed codec (ADPCM, µ-law, …) so the platform decoder can try instead.
     */
    private suspend fun tryDecodeWavDirectly(source: AudioImportSource, normalizer: PcmNormalizer): Boolean {
        source.openStream().use { input ->
            val info = WavParser.readHeader(input) ?: return false
            if (!info.isDirectlyReadable) return false
            AudioImportPolicy.declaredDurationError(info.declaredDurationMs)?.let { throw AudioImportException(it) }

            val buffer = ByteArray(info.blockAlign * READ_CHUNK_FRAMES)
            var remaining = if (info.dataSize >= 0) info.dataSize else Long.MAX_VALUE
            var filled = 0
            while (remaining > 0) {
                currentCoroutineContext().ensureActive()
                val want = minOf((buffer.size - filled).toLong(), remaining).toInt()
                val r = input.read(buffer, filled, want)
                if (r < 0) break
                filled += r
                remaining -= r
                val whole = filled - filled % info.blockAlign
                if (whole > 0 && (filled == buffer.size || remaining == 0L)) {
                    val shorts = pcmBytesToShorts(buffer, whole, info.bitsPerSample, info.isFloat)
                    normalizer.acceptInterleaved(shorts, shorts.size, info.channels, info.sampleRate)
                    System.arraycopy(buffer, whole, buffer, 0, filled - whole)
                    filled -= whole
                }
            }
            val whole = filled - filled % info.blockAlign
            if (whole > 0) {
                val shorts = pcmBytesToShorts(buffer, whole, info.bitsPerSample, info.isFloat)
                normalizer.acceptInterleaved(shorts, shorts.size, info.channels, info.sampleRate)
            }
            return true
        }
    }

    /** Only one import runs at a time, so any leftover temp file is from an interrupted run. */
    private fun sweepStaleTempFiles() {
        recordingsDir.listFiles { file -> file.name.endsWith(TEMP_SUFFIX) }?.forEach {
            Files.deleteIfExists(it.toPath())
        }
    }
}
