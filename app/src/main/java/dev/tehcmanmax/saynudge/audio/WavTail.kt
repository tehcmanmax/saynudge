package dev.tehcmanmax.saynudge.audio

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Cuts the end off a recorder WAV (44-byte header, 16 kHz mono 16-bit PCM) in place.
 *
 * Used to drop the spoken "nudge" stop keyword from a voice-stopped recording, so it is neither
 * transcribed nor heard on playback.
 */
object WavTail {
    private const val HEADER_BYTES = 44L
    private const val BYTES_PER_MS = 32L // 16 000 samples/s × 2 bytes / 1000

    /** Shortest audio kept after a cut; a shorter remainder is left untouched. */
    const val MIN_KEPT_MS = 300L

    /**
     * Truncates [file] so it ends at [cutMs] of audio and patches the RIFF/data sizes.
     * Returns the new audio length in ms, or null when nothing was cut (cut past the end,
     * remainder too short, or not a file this recorder wrote).
     */
    fun truncateAt(file: File, cutMs: Long): Long? {
        if (cutMs < MIN_KEPT_MS || !file.isFile) return null
        val dataBytes = file.length() - HEADER_BYTES
        val keepBytes = cutMs * BYTES_PER_MS
        if (dataBytes <= 0L || keepBytes >= dataBytes) return null
        return runCatching {
            RandomAccessFile(file, "rw").use { raf ->
                val header = ByteArray(HEADER_BYTES.toInt())
                raf.readFully(header)
                if (String(header, 0, 4, Charsets.US_ASCII) != "RIFF" ||
                    String(header, 36, 4, Charsets.US_ASCII) != "data"
                ) {
                    return null
                }
                raf.setLength(HEADER_BYTES + keepBytes)
                raf.seek(4)
                raf.write(le32(36L + keepBytes))
                raf.seek(40)
                raf.write(le32(keepBytes))
            }
            keepBytes / BYTES_PER_MS
        }.getOrNull()
    }

    private fun le32(value: Long): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value.toInt()).array()
}
