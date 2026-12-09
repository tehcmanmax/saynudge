package dev.tehcmanmax.saynudge.audio.importer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class PcmDspTest {

    private fun sine(freq: Double, rate: Int, seconds: Double, amplitude: Double = 12_000.0): ShortArray =
        ShortArray((rate * seconds).roundToInt()) { i -> (amplitude * sin(2 * PI * freq * i / rate)).roundToInt().toShort() }

    private fun rms(samples: ShortArray, skip: Int = 0): Double {
        val body = samples.copyOfRange(skip, samples.size - skip)
        return sqrt(body.sumOf { it.toDouble() * it } / body.size)
    }

    private fun zeroCrossings(samples: ShortArray): Int =
        (1 until samples.size).count { (samples[it - 1] < 0) != (samples[it] < 0) }

    // --- downmix ---

    @Test
    fun downmixShortStereo_averagesChannels() {
        val stereo = shortArrayOf(100, 300, -200, 200, 32767, 32767, -32768, -32768)
        assertArrayEquals(shortArrayOf(200, 0, 32767, -32768), downmixToMono(stereo, 2))
    }

    @Test
    fun downmixMono_isCopy() {
        val mono = shortArrayOf(1, 2, 3)
        val out = downmixToMono(mono, 1)
        assertArrayEquals(mono, out)
        assertTrue(out !== mono)
    }

    @Test
    fun downmixDropsTrailingPartialFrameAndSupportsManyChannels() {
        val sixCh = ShortArray(13) { 600 } // 2 full frames + 1 stray sample
        val out = downmixToMono(sixCh, 6)
        assertArrayEquals(shortArrayOf(600, 600), out)
    }

    @Test
    fun downmixFloat_averagesAndClamps() {
        val stereo = floatArrayOf(0.5f, -0.5f, 1f, 1f, 2f, 2f, -3f, -1f, Float.NaN, Float.NaN)
        assertArrayEquals(shortArrayOf(0, 32767, 32767, -32767, 0), downmixToMono(stereo, 2))
    }

    // --- sample formats ---

    @Test
    fun pcmBytesToShorts_convertsAllSupportedFormats() {
        // 8-bit unsigned: 0x80 = silence, 0xFF ≈ max, 0x00 = min
        assertArrayEquals(
            shortArrayOf(0, 32512, -32768),
            pcmBytesToShorts(byteArrayOf(0x80.toByte(), 0xFF.toByte(), 0), 3, 8, isFloat = false)
        )
        // 16-bit LE
        assertArrayEquals(
            shortArrayOf(0x1234, -2),
            pcmBytesToShorts(byteArrayOf(0x34, 0x12, 0xFE.toByte(), 0xFF.toByte()), 4, 16, isFloat = false)
        )
        // 24-bit LE keeps two most significant bytes
        assertArrayEquals(
            shortArrayOf(0x1234),
            pcmBytesToShorts(byteArrayOf(0x56, 0x34, 0x12), 3, 24, isFloat = false)
        )
        // 32-bit int
        assertArrayEquals(
            shortArrayOf(-32768),
            pcmBytesToShorts(byteArrayOf(0, 0, 0, 0x80.toByte()), 4, 32, isFloat = false)
        )
        // 32-bit float 0.5
        val half = java.lang.Float.floatToIntBits(0.5f)
        val floatBytes = byteArrayOf(half.toByte(), (half shr 8).toByte(), (half shr 16).toByte(), (half shr 24).toByte())
        assertArrayEquals(shortArrayOf(16384), pcmBytesToShorts(floatBytes, 4, 32, isFloat = true))
        // 64-bit float -1.0
        val minus = java.lang.Double.doubleToLongBits(-1.0)
        val doubleBytes = ByteArray(8) { (minus shr (8 * it)).toByte() }
        assertArrayEquals(shortArrayOf(-32767), pcmBytesToShorts(doubleBytes, 8, 64, isFloat = true))
    }

    // --- resampling ---

    @Test
    fun resample_commonRatesPreserveDurationWithinOnePercent() {
        for (rate in intArrayOf(8_000, 11_025, 22_050, 32_000, 44_100, 48_000, 96_000)) {
            val seconds = 3.0
            val input = sine(440.0, rate, seconds)
            val out = resampleTo16k(input, rate)
            val expected = 16_000 * seconds
            assertTrue("rate $rate → ${out.size}", abs(out.size - expected) / expected <= 0.01)
            // Exact contract: ceil(n * 16000 / src)
            assertEquals((input.size.toLong() * 16_000 + rate - 1) / rate, out.size.toLong())
        }
    }

    @Test
    fun resample_16kIsIdentity() {
        val input = sine(300.0, 16_000, 0.5)
        assertArrayEquals(input, resampleTo16k(input, 16_000))
    }

    @Test
    fun resample_preservesPitch() {
        val out = resampleTo16k(sine(440.0, 44_100, 2.0), 44_100)
        // 440 Hz → 880 zero crossings per second
        val crossings = zeroCrossings(out)
        assertTrue("crossings=$crossings", crossings in 1_740..1_780)
    }

    @Test
    fun resample_upsamplingPreservesPitchAndLevel() {
        val input = sine(500.0, 8_000, 1.0)
        val out = resampleTo16k(input, 8_000)
        assertEquals(16_000, out.size)
        assertTrue(zeroCrossings(out) in 990..1_010)
        assertEquals(rms(input, 50), rms(out, 100), rms(input, 50) * 0.05)
    }

    @Test
    fun resample_streamingChunksMatchOneShot() {
        val rate = 44_100
        val input = sine(1_000.0, rate, 1.5)
        val oneShot = resampleTo16k(input, rate)

        val resampler = StreamingResampler(rate)
        val chunks = mutableListOf<ShortArray>()
        var offset = 0
        val sizes = intArrayOf(1, 7, 1024, 333, 4096, 2, 9999)
        var s = 0
        while (offset < input.size) {
            val n = minOf(sizes[s++ % sizes.size], input.size - offset)
            chunks += resampler.process(input.copyOfRange(offset, offset + n))
            offset += n
        }
        chunks += resampler.flush()
        val streamed = chunks.fold(ShortArray(0)) { acc, c -> acc + c }
        assertArrayEquals(oneShot, streamed)
    }

    @Test
    fun resample_antiAliasAttenuatesContentAboveNyquistButKeepsSpeechBand() {
        val speech = resampleTo16k(sine(1_000.0, 48_000, 1.0), 48_000)
        val ultrasonic = resampleTo16k(sine(12_000.0, 48_000, 1.0), 48_000)
        assertTrue("1 kHz kept: ${rms(speech, 100)}", rms(speech, 100) > 12_000 / sqrt(2.0) * 0.9)
        val consonants = resampleTo16k(sine(3_400.0, 44_100, 1.0), 44_100)
        assertTrue("3.4 kHz kept: ${rms(consonants, 100)}", rms(consonants, 100) > 12_000 / sqrt(2.0) * 0.85)
        assertTrue("12 kHz alias suppressed: ${rms(ultrasonic, 100)}", rms(ultrasonic, 100) < 12_000 / sqrt(2.0) * 0.1)
    }

    @Test
    fun resample_emptyInput() {
        assertEquals(0, resampleTo16k(ShortArray(0), 44_100).size)
    }
}
