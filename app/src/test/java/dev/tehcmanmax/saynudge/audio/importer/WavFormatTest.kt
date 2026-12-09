package dev.tehcmanmax.saynudge.audio.importer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavFormatTest {

    @Test
    fun header_isCanonical16kMonoPcm() {
        val h = WavHeader.build(pcmDataBytes = 32_000)
        assertEquals(44, h.size)
        val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(h, 0, 4, Charsets.US_ASCII))
        assertEquals(36 + 32_000, b.getInt(4))
        assertEquals("WAVE", String(h, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(h, 12, 4, Charsets.US_ASCII))
        assertEquals(16, b.getInt(16))
        assertEquals(1, b.getShort(20).toInt())        // PCM
        assertEquals(1, b.getShort(22).toInt())        // mono
        assertEquals(16_000, b.getInt(24))             // sample rate
        assertEquals(32_000, b.getInt(28))             // byte rate
        assertEquals(2, b.getShort(32).toInt())        // block align
        assertEquals(16, b.getShort(34).toInt())       // bits
        assertEquals("data", String(h, 36, 4, Charsets.US_ASCII))
        assertEquals(32_000, b.getInt(40))
    }

    @Test
    fun writer_patchesSizesAndRoundTripsSamples() {
        val file = File.createTempFile("wav_writer", ".wav")
        try {
            val writer = Pcm16WavWriter(file)
            writer.write(shortArrayOf(1, -1, 32767))
            writer.write(shortArrayOf(-32768, 5, 6), count = 2)
            assertEquals(10L, writer.finish())

            val bytes = file.readBytes()
            assertEquals(44 + 10, bytes.size)
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(46, b.getInt(4))
            assertEquals(10, b.getInt(40))
            val samples = ShortArray(5) { b.getShort(44 + it * 2) }
            assertArrayEquals(shortArrayOf(1, -1, 32767, -32768, 5), samples)

            val info = WavParser.readHeader(file.inputStream())
            assertNotNull(info)
            assertEquals(16_000, info!!.sampleRate)
            assertEquals(1, info.channels)
            assertEquals(10L, info.dataSize)
        } finally {
            file.delete()
        }
    }

    @Test
    fun parser_handlesExtraChunksOddPaddingAndPositionsAtData() {
        val pcm = byteArrayOf(1, 0, 2, 0, 3, 0, 4, 0)
        val wav = buildWav(formatTag = 1, channels = 2, rate = 44_100, bits = 16, data = pcm, extraChunk = true)
        val input = ByteArrayInputStream(wav)
        val info = WavParser.readHeader(input)!!
        assertEquals(1, info.formatTag)
        assertEquals(2, info.channels)
        assertEquals(44_100, info.sampleRate)
        assertEquals(4, info.blockAlign)
        assertEquals(8L, info.dataSize)
        assertTrue(info.isDirectlyReadable)
        assertArrayEquals(pcm, input.readBytes())
    }

    @Test
    fun parser_supportsFloatAndExtensible() {
        val float = WavParser.readHeader(ByteArrayInputStream(buildWav(3, 1, 48_000, 32, ByteArray(8))))!!
        assertTrue(float.isFloat)
        assertTrue(float.isDirectlyReadable)

        val ext = WavParser.readHeader(ByteArrayInputStream(buildWav(0xFFFE, 2, 48_000, 24, ByteArray(12), subFormat = 1)))!!
        assertEquals(WavParser.FORMAT_PCM, ext.formatTag)
        assertTrue(ext.isDirectlyReadable)
    }

    @Test
    fun parser_marksCompressedWavForPlatformDecoder() {
        val muLaw = WavParser.readHeader(ByteArrayInputStream(buildWav(7, 1, 8_000, 8, ByteArray(4))))!!
        assertFalse(muLaw.isDirectlyReadable)
    }

    @Test
    fun parser_rejectsNonWaveAndTruncatedInput() {
        assertNull(WavParser.readHeader(ByteArrayInputStream("ID3\u0004 not a wav file".toByteArray())))
        assertNull(WavParser.readHeader(ByteArrayInputStream(ByteArray(0))))
        val wav = buildWav(1, 1, 16_000, 16, ByteArray(4))
        assertNull(WavParser.readHeader(ByteArrayInputStream(wav.copyOf(20))))
        assertTrue(WavParser.isRiffWave(wav))
        assertFalse(WavParser.isRiffWave("OggS".toByteArray()))
    }

    @Test
    fun parser_streamingDataSizeIsUnknownAndDeclaredDurationComputed() {
        val streaming = buildWav(1, 1, 16_000, 16, ByteArray(4), dataSizeOverride = 0xFFFF_FFFFL)
        assertEquals(-1L, WavParser.readHeader(ByteArrayInputStream(streaming))!!.dataSize)
        assertNull(WavParser.readHeader(ByteArrayInputStream(streaming))!!.declaredDurationMs)

        val oneSecond = buildWav(1, 2, 44_100, 16, ByteArray(44_100 * 4))
        assertEquals(1_000L, WavParser.readHeader(ByteArrayInputStream(oneSecond))!!.declaredDurationMs)
    }

    companion object {
        /** Builds a RIFF/WAVE byte stream for tests. */
        fun buildWav(
            formatTag: Int,
            channels: Int,
            rate: Int,
            bits: Int,
            data: ByteArray,
            extraChunk: Boolean = false,
            subFormat: Int = 1,
            dataSizeOverride: Long? = null
        ): ByteArray {
            val out = ByteArrayOutputStream()
            fun le16(v: Int) { out.write(v and 0xFF); out.write((v shr 8) and 0xFF) }
            fun le32(v: Long) { for (i in 0 until 4) out.write(((v shr (8 * i)) and 0xFF).toInt()) }
            val blockAlign = channels * bits / 8
            out.write("RIFF".toByteArray()); le32(0); out.write("WAVE".toByteArray())
            if (extraChunk) {
                out.write("LIST".toByteArray()); le32(3); out.write(byteArrayOf(1, 2, 3, 0)) // odd + pad
            }
            out.write("fmt ".toByteArray())
            if (formatTag == 0xFFFE) {
                le32(40); le16(formatTag); le16(channels); le32(rate.toLong()); le32(rate.toLong() * blockAlign)
                le16(blockAlign); le16(bits); le16(22); le16(bits); le32(0)
                le16(subFormat); out.write(ByteArray(14))
            } else {
                le32(16); le16(formatTag); le16(channels); le32(rate.toLong()); le32(rate.toLong() * blockAlign)
                le16(blockAlign); le16(bits)
            }
            out.write("data".toByteArray()); le32(dataSizeOverride ?: data.size.toLong()); out.write(data)
            return out.toByteArray()
        }
    }
}
