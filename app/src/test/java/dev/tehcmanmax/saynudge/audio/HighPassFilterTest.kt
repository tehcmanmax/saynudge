package dev.tehcmanmax.saynudge.audio

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class HighPassFilterTest {

    private val rate = 16_000

    private fun sine(freq: Double, seconds: Double, amplitude: Double = 10_000.0, offset: Double = 0.0): ShortArray =
        ShortArray((rate * seconds).roundToInt()) { i ->
            (offset + amplitude * sin(2 * PI * freq * i / rate)).roundToInt().toShort()
        }

    /** RMS of [samples] after dropping the first [skip] samples (filter start-up transient). */
    private fun rms(samples: ShortArray, skip: Int): Double {
        var sum = 0.0
        for (i in skip until samples.size) sum += samples[i].toDouble() * samples[i]
        return sqrt(sum / (samples.size - skip))
    }

    private fun filtered(input: ShortArray): ShortArray =
        input.copyOf().also { HighPassFilter(rate).process(it) }

    private fun gainDb(freq: Double): Double {
        val input = sine(freq, seconds = 2.0)
        val output = filtered(input)
        val skip = rate / 2 // 500 ms settles even the 30 Hz case
        return 20.0 * log10(rms(output, skip) / rms(input, skip))
    }

    @Test
    fun dcOffsetIsRemoved() {
        val input = ShortArray(rate) { 4_000 }
        val output = filtered(input)
        for (i in rate / 4 until output.size) {
            assertTrue("sample $i = ${output[i]}", abs(output[i].toInt()) <= 1)
        }
    }

    @Test
    fun dcOffsetUnderSpeechToneIsRemovedButToneKept() {
        val input = sine(440.0, seconds = 1.0, amplitude = 6_000.0, offset = 3_000.0)
        val output = filtered(input)
        val skip = rate / 4
        var mean = 0.0
        for (i in skip until output.size) mean += output[i]
        mean /= (output.size - skip)
        assertEquals(0.0, mean, 5.0)
        assertEquals(6_000.0 / sqrt(2.0), rms(output, skip), 60.0)
    }

    @Test
    fun oneKilohertzPassesWithinHalfDecibel() {
        val gain = gainDb(1_000.0)
        assertTrue("1 kHz gain $gain dB", abs(gain) < 0.5)
    }

    @Test
    fun speechBandFundamentalIsBarelyTouched() {
        val gain = gainDb(200.0)
        assertTrue("200 Hz gain $gain dB", gain > -0.5)
    }

    @Test
    fun thirtyHertzRumbleIsStronglyAttenuated() {
        val gain = gainDb(30.0)
        assertTrue("30 Hz gain $gain dB", gain < -15.0)
    }

    @Test
    fun chunkedFilteringEqualsFilteringAtOnce() {
        var seed = 12345L
        val input = ShortArray(rate) { i ->
            seed = seed * 6364136223846793005L + 1442695040888963407L
            val noise = ((seed ushr 33) % 4_000).toInt() - 2_000
            (1_500 + 8_000 * sin(2 * PI * 300.0 * i / rate) + noise).roundToInt().toShort()
        }
        val whole = filtered(input)

        val chunked = input.copyOf()
        val filter = HighPassFilter(rate)
        val chunkSizes = intArrayOf(1, 7, 512, 333, 2, 1024)
        var pos = 0
        var k = 0
        val scratch = ShortArray(1024)
        while (pos < chunked.size) {
            val n = minOf(chunkSizes[k++ % chunkSizes.size], chunked.size - pos)
            // Feed each chunk through a reused buffer, like the recorder's read loop does.
            System.arraycopy(chunked, pos, scratch, 0, n)
            filter.process(scratch, n)
            System.arraycopy(scratch, 0, chunked, pos, n)
            pos += n
        }
        assertArrayEquals(whole, chunked)
    }

    @Test
    fun processOnlyTouchesTheFirstCountSamples() {
        val buffer = ShortArray(8) { 1_000 }
        HighPassFilter(rate).process(buffer, 3)
        for (i in 3 until buffer.size) assertEquals(1_000.toShort(), buffer[i])
    }

    @Test
    fun fullScaleStepClampsInsteadOfWrapping() {
        val input = ShortArray(rate) { i -> if (i < rate / 2) Short.MIN_VALUE else Short.MAX_VALUE }
        val output = filtered(input)
        // The +65535 step overshoots the 16-bit range; it must clamp, not wrap to a negative value.
        assertEquals(Short.MAX_VALUE, output[rate / 2])

        val down = ShortArray(rate) { i -> if (i < rate / 2) Short.MAX_VALUE else Short.MIN_VALUE }
        assertEquals(Short.MIN_VALUE, filtered(down)[rate / 2])
    }

    @Test
    fun fullScaleToneStaysCloseToInputWithoutWrapping() {
        val input = sine(1_000.0, seconds = 0.5, amplitude = 32_767.0)
        val output = filtered(input)
        // About 6.5 degrees of phase shift at 1 kHz allows ~3.7k of difference; a wrap would be ~65k.
        for (i in rate / 10 until output.size) {
            val diff = abs(output[i].toInt() - input[i].toInt())
            assertTrue("sample $i differs by $diff", diff < 6_000)
        }
    }

    @Test
    fun resetClearsState() {
        val filter = HighPassFilter(rate)
        val first = ShortArray(256) { 5_000 }
        filter.process(first)
        filter.reset()
        val again = ShortArray(256) { 5_000 }
        filter.process(again)
        assertArrayEquals(first, again)
    }
}
