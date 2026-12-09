package dev.tehcmanmax.saynudge.audio

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavTailTest {

    private val file: File = File.createTempFile("saynudge_wavtail", ".wav")

    @After
    fun cleanup() {
        file.delete()
    }

    /** Writes a recorder-style WAV with [ms] of audio where every sample equals its index. */
    private fun writeWav(ms: Long) {
        val samples = (ms * 16).toInt()
        val data = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN)
        repeat(samples) { data.putShort(it.toShort()) }
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + samples * 2); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1); putInt(16_000)
            putInt(32_000); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(samples * 2)
        }.array()
        file.writeBytes(header + data.array())
    }

    private fun le32(bytes: ByteArray, offset: Int) =
        ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int

    @Test
    fun truncatesAudioAndPatchesHeader() {
        writeWav(3_000)
        val original = file.readBytes()

        assertEquals(2_000L, WavTail.truncateAt(file, 2_000))

        val cut = file.readBytes()
        assertEquals(44 + 64_000, cut.size)
        assertEquals(36 + 64_000, le32(cut, 4))
        assertEquals(64_000, le32(cut, 40))
        assertArrayEquals(original.copyOfRange(44, 44 + 64_000), cut.copyOfRange(44, cut.size))
    }

    @Test
    fun leavesFileUntouchedWhenCutIsPastEndOrTooEarly() {
        writeWav(1_000)
        val original = file.readBytes()
        assertNull(WavTail.truncateAt(file, 1_000))
        assertNull(WavTail.truncateAt(file, 5_000))
        assertNull(WavTail.truncateAt(file, WavTail.MIN_KEPT_MS - 1))
        assertArrayEquals(original, file.readBytes())
    }

    @Test
    fun ignoresFilesThatAreNotRecorderWavs() {
        file.writeBytes(ByteArray(10_000) { 7 })
        assertNull(WavTail.truncateAt(file, 1_000))
        assertEquals(10_000L, file.length())
    }
}
