package dev.tehcmanmax.saynudge.audio.importer

import android.content.ContentResolver
import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.UUID

/** Read-only view of a `content://` document granted by the SAF picker or a share intent. */
class ContentUriAudioImportSource(
    private val contentResolver: ContentResolver,
    val uri: Uri
) : AudioImportSource {
    override val scheme: String? get() = uri.scheme

    override fun openStream(): InputStream =
        contentResolver.openInputStream(uri) ?: throw FileNotFoundException("No stream for import source")

    /** Opens a read-only file descriptor (never `w`), or null if the provider cannot supply one. */
    fun openReadOnlyDescriptor(): ParcelFileDescriptor? = contentResolver.openFileDescriptor(uri, "r")
}

/**
 * Decodes the first audio track with the platform `MediaExtractor` + `MediaCodec` (no third-party
 * decoders). Supports whatever the device provides (MP3, AAC/M4A, 3GP/AMR, OGG Vorbis/Opus, FLAC,
 * WebM/Opus, …). Non-seekable provider streams are copied to a size-capped cache file that is
 * always deleted afterwards.
 */
class MediaCodecAudioDecoder(private val context: Context) : PlatformAudioDecoder {

    companion object {
        private const val TIMEOUT_US = 10_000L
        private const val MAX_IDLE_ITERATIONS = 500
        private const val MAX_FALLBACK_COPY_BYTES = 512L * 1024 * 1024
        private const val TEMP_DIR = "audio_import_tmp"
    }

    override suspend fun decode(source: AudioImportSource, normalizer: PcmNormalizer) {
        val uriSource = source as? ContentUriAudioImportSource
            ?: throw AudioImportException(ImportError.UNREADABLE)

        val descriptor = runCatching { uriSource.openReadOnlyDescriptor() }.getOrNull()
        val extractor = MediaExtractor()
        var copiedFile: File? = null
        try {
            val attached = descriptor != null &&
                runCatching { extractor.setDataSource(descriptor.fileDescriptor) }.isSuccess
            if (!attached) {
                // Pipe-backed / non-seekable providers: copy once to private cache, then decode.
                val copy = copyToCache(uriSource).also { copiedFile = it }
                extractor.setDataSource(copy.absolutePath)
            }
            decodeFirstAudioTrack(extractor, normalizer)
        } finally {
            runCatching { extractor.release() }
            runCatching { descriptor?.close() }
            copiedFile?.let { Files.deleteIfExists(it.toPath()) }
        }
    }

    private suspend fun decodeFirstAudioTrack(extractor: MediaExtractor, normalizer: PcmNormalizer) {
        val trackIndex = (0 until extractor.trackCount).firstOrNull { index ->
            extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
        } ?: throw AudioImportException(ImportError.UNREADABLE)

        extractor.selectTrack(trackIndex)
        val format = extractor.getTrackFormat(trackIndex)
        val mime = format.getString(MediaFormat.KEY_MIME) ?: throw AudioImportException(ImportError.UNREADABLE)
        if (format.containsKey(MediaFormat.KEY_DURATION)) {
            val declaredMs = format.getLong(MediaFormat.KEY_DURATION) / 1_000L
            AudioImportPolicy.declaredDurationError(declaredMs)?.let { throw AudioImportException(it) }
        }

        var sampleRate = format.intOrNull(MediaFormat.KEY_SAMPLE_RATE) ?: 0
        var channels = format.intOrNull(MediaFormat.KEY_CHANNEL_COUNT) ?: 0
        var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT

        val codec = MediaCodec.createDecoderByType(mime)
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var idle = 0
            var shortScratch = ShortArray(0)
            var floatScratch = FloatArray(0)

            while (true) {
                currentCoroutineContext().ensureActive()
                var fedInput = false
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (inIndex >= 0) {
                        val inBuf = codec.getInputBuffer(inIndex) ?: throw AudioImportException(ImportError.UNREADABLE)
                        val size = extractor.readSampleData(inBuf, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime.coerceAtLeast(0L), 0)
                            extractor.advance()
                        }
                        fedInput = true
                    }
                }

                val outIndex = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                when {
                    outIndex >= 0 -> {
                        idle = 0
                        if (info.size > 0) {
                            if (sampleRate <= 0 || channels <= 0) throw AudioImportException(ImportError.UNREADABLE)
                            val outBuf = codec.getOutputBuffer(outIndex)
                                ?: throw AudioImportException(ImportError.UNREADABLE)
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            val ordered = outBuf.slice().order(ByteOrder.nativeOrder())
                            when (pcmEncoding) {
                                AudioFormat.ENCODING_PCM_FLOAT -> {
                                    val fb = ordered.asFloatBuffer()
                                    val n = fb.remaining()
                                    if (floatScratch.size < n) floatScratch = FloatArray(n)
                                    fb.get(floatScratch, 0, n)
                                    normalizer.acceptInterleaved(floatScratch, n, channels, sampleRate)
                                }
                                AudioFormat.ENCODING_PCM_8BIT -> {
                                    val bytes = ByteArray(ordered.remaining())
                                    ordered.get(bytes)
                                    val shorts = pcmBytesToShorts(bytes, bytes.size, 8, isFloat = false)
                                    normalizer.acceptInterleaved(shorts, shorts.size, channels, sampleRate)
                                }
                                else -> {
                                    val sb = ordered.asShortBuffer()
                                    val n = sb.remaining()
                                    if (shortScratch.size < n) shortScratch = ShortArray(n)
                                    sb.get(shortScratch, 0, n)
                                    normalizer.acceptInterleaved(shortScratch, n, channels, sampleRate)
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        idle = 0
                        val outFormat = codec.outputFormat
                        outFormat.intOrNull(MediaFormat.KEY_SAMPLE_RATE)?.let { sampleRate = it }
                        outFormat.intOrNull(MediaFormat.KEY_CHANNEL_COUNT)?.let { channels = it }
                        pcmEncoding = outFormat.intOrNull(MediaFormat.KEY_PCM_ENCODING)
                            ?: AudioFormat.ENCODING_PCM_16BIT
                    }
                    else -> {
                        // INFO_TRY_AGAIN_LATER (or deprecated buffers-changed): guard against stalls.
                        if (!fedInput && ++idle > MAX_IDLE_ITERATIONS) {
                            throw AudioImportException(ImportError.UNREADABLE)
                        }
                    }
                }
            }
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
        }
    }

    private suspend fun copyToCache(source: ContentUriAudioImportSource): File {
        val dir = File(context.cacheDir, TEMP_DIR).apply { mkdirs() }
        val target = File(dir, "import_${UUID.randomUUID().toString().take(8)}.bin")
        try {
            source.openStream().use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val r = input.read(buffer)
                        if (r < 0) break
                        total += r
                        if (total > MAX_FALLBACK_COPY_BYTES) throw AudioImportException(ImportError.UNREADABLE)
                        output.write(buffer, 0, r)
                    }
                }
            }
            return target
        } catch (error: Throwable) {
            Files.deleteIfExists(target.toPath())
            throw error
        }
    }

    private fun MediaFormat.intOrNull(key: String): Int? =
        if (containsKey(key)) runCatching { getInteger(key) }.getOrNull() else null
}
