package dev.tehcmanmax.saynudge.audio.importer

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Canonical 44-byte RIFF/WAVE header, identical in layout to live captures. */
object WavHeader {
    const val SIZE = 44

    fun build(
        pcmDataBytes: Long,
        sampleRate: Int = TARGET_SAMPLE_RATE,
        channels: Int = 1,
        bitsPerSample: Int = 16
    ): ByteArray {
        val data = pcmDataBytes.coerceIn(0L, 0xFFFF_FFFFL - 36L)
        val blockAlign = channels * bitsPerSample / 8
        return ByteBuffer.allocate(SIZE).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt((36L + data).toInt())
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(sampleRate * blockAlign)
            putShort(blockAlign.toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(data.toInt())
        }.array()
    }
}

/**
 * Streams 16 kHz mono 16-bit PCM into [file]: writes a header placeholder, appends samples and
 * patches the RIFF/data sizes in [finish].
 */
class Pcm16WavWriter(
    private val file: File,
    private val sampleRate: Int = TARGET_SAMPLE_RATE
) : Closeable {
    private val out = BufferedOutputStream(FileOutputStream(file), 64 * 1024)
    private var scratch = ByteArray(0)
    private var closed = false

    var dataBytes: Long = 0L
        private set

    init {
        out.write(ByteArray(WavHeader.SIZE))
    }

    fun write(samples: ShortArray, count: Int = samples.size) {
        check(!closed) { "Writer closed" }
        val n = count.coerceIn(0, samples.size)
        if (n == 0) return
        if (scratch.size < n * 2) scratch = ByteArray(n * 2)
        var p = 0
        for (i in 0 until n) {
            val v = samples[i].toInt()
            scratch[p++] = (v and 0xFF).toByte()
            scratch[p++] = ((v shr 8) and 0xFF).toByte()
        }
        out.write(scratch, 0, n * 2)
        dataBytes += n * 2L
    }

    /** Flushes, closes and writes the final header. Returns the PCM data size in bytes. */
    fun finish(): Long {
        if (!closed) {
            closed = true
            out.flush()
            out.close()
        }
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.write(WavHeader.build(dataBytes, sampleRate))
        }
        return dataBytes
    }

    /** Closes without finalising (used on failure before the file is deleted). */
    override fun close() {
        if (closed) return
        closed = true
        runCatching { out.close() }
    }
}

/** Parsed `fmt ` + `data` chunk information for a RIFF/WAVE stream. */
data class WavInfo(
    val formatTag: Int,
    val channels: Int,
    val sampleRate: Int,
    val bitsPerSample: Int,
    val blockAlign: Int,
    /** Declared `data` chunk size, or -1 when unknown/streaming (read until EOF). */
    val dataSize: Long
) {
    val isFloat: Boolean get() = formatTag == WavParser.FORMAT_IEEE_FLOAT

    /** True for formats read directly without MediaCodec (integer PCM 8–32 bit, float 32/64 bit). */
    val isDirectlyReadable: Boolean
        get() = channels in 1..32 &&
            sampleRate in 1_000..768_000 &&
            blockAlign == channels * (bitsPerSample / 8) &&
            when (formatTag) {
                WavParser.FORMAT_PCM -> bitsPerSample in intArrayOf(8, 16, 24, 32)
                WavParser.FORMAT_IEEE_FLOAT -> bitsPerSample == 32 || bitsPerSample == 64
                else -> false
            }

    val declaredDurationMs: Long?
        get() {
            val byteRate = sampleRate.toLong() * blockAlign
            if (dataSize <= 0 || byteRate <= 0) return null
            return dataSize * 1000L / byteRate
        }
}

/** Minimal RIFF chunk walker. Pure JVM; never reads beyond the start of the `data` payload. */
object WavParser {
    const val FORMAT_PCM = 1
    const val FORMAT_IEEE_FLOAT = 3
    const val FORMAT_EXTENSIBLE = 0xFFFE
    private const val MAX_FMT_CHUNK = 4_096L
    private const val MAX_CHUNKS = 64

    fun isRiffWave(header: ByteArray, length: Int = header.size): Boolean =
        length >= 12 &&
            header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
            header[8] == 'W'.code.toByte() && header[9] == 'A'.code.toByte() &&
            header[10] == 'V'.code.toByte() && header[11] == 'E'.code.toByte()

    /**
     * Reads the RIFF header and chunks up to the start of the `data` payload. On return the
     * stream is positioned at the first PCM byte. Returns null for non-WAVE or malformed input.
     */
    fun readHeader(input: InputStream): WavInfo? = runCatching {
        val riff = readExactly(input, 12)
        if (!isRiffWave(riff)) return null
        var fmt: WavInfo? = null
        repeat(MAX_CHUNKS) {
            val chunkHeader = readExactly(input, 8)
            val id = String(chunkHeader, 0, 4, Charsets.US_ASCII)
            val size = le32(chunkHeader, 4)
            when (id) {
                "fmt " -> {
                    if (size < 16 || size > MAX_FMT_CHUNK) return null
                    val body = readExactly(input, size.toInt())
                    fmt = parseFmt(body)
                    if (size % 2 == 1L) skipFully(input, 1)
                }
                "data" -> {
                    val info = fmt ?: return null
                    val declared = if (size == 0L || size == 0xFFFF_FFFFL) -1L else size
                    return info.copy(dataSize = declared)
                }
                else -> skipFully(input, size + (size and 1L))
            }
        }
        null
    }.getOrNull()

    private fun parseFmt(body: ByteArray): WavInfo {
        var tag = le16(body, 0)
        val channels = le16(body, 2)
        val sampleRate = le32(body, 4).toInt()
        val blockAlign = le16(body, 12)
        val bits = le16(body, 14)
        if (tag == FORMAT_EXTENSIBLE && body.size >= 26) {
            // SubFormat GUID begins at offset 24; its first two bytes are the real format tag.
            tag = le16(body, 24)
        }
        return WavInfo(
            formatTag = tag,
            channels = channels,
            sampleRate = sampleRate,
            bitsPerSample = bits,
            blockAlign = blockAlign,
            dataSize = -1L
        )
    }

    private fun le16(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun le32(b: ByteArray, o: Int): Long =
        ((b[o].toLong() and 0xFF) or
            ((b[o + 1].toLong() and 0xFF) shl 8) or
            ((b[o + 2].toLong() and 0xFF) shl 16) or
            ((b[o + 3].toLong() and 0xFF) shl 24))

    private fun readExactly(input: InputStream, n: Int): ByteArray {
        val buf = ByteArray(n)
        var read = 0
        while (read < n) {
            val r = input.read(buf, read, n - read)
            if (r < 0) throw EOFException()
            read += r
        }
        return buf
    }

    private fun skipFully(input: InputStream, n: Long) {
        var remaining = n
        val scratch = ByteArray(8_192)
        while (remaining > 0) {
            val r = input.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
            if (r < 0) throw EOFException()
            remaining -= r
        }
    }
}
