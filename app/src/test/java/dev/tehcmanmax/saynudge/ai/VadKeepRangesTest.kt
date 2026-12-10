package dev.tehcmanmax.saynudge.ai

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class VadKeepRangesTest {
    private val samples = FloatArray(20) { it.toFloat() }

    @Test
    fun `keeps padded speech and drops the silence between`() {
        val out = SherpaOnnxRecognizerEngine.keepRanges(samples, listOf(2..3, 15..16), pad = 1)
        assertArrayEquals(floatArrayOf(1f, 2f, 3f, 4f, 14f, 15f, 16f, 17f), out, 0f)
    }

    @Test
    fun `merges overlapping padded ranges and clamps to the clip`() {
        val out = SherpaOnnxRecognizerEngine.keepRanges(samples, listOf(0..2, 4..5, 18..19), pad = 1)
        assertArrayEquals(floatArrayOf(0f, 1f, 2f, 3f, 4f, 5f, 6f, 17f, 18f, 19f), out, 0f)
    }

    @Test
    fun `no ranges returns the clip unchanged`() {
        assertArrayEquals(samples, SherpaOnnxRecognizerEngine.keepRanges(samples, emptyList(), pad = 4), 0f)
    }
}
