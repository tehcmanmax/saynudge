package dev.tehcmanmax.saynudge.ai

import dev.tehcmanmax.saynudge.ai.SherpaOnnxRecognizerEngine.Companion.MAX_CHUNK_SAMPLES
import dev.tehcmanmax.saynudge.ai.SherpaOnnxRecognizerEngine.Companion.MIN_TAIL_SAMPLES
import dev.tehcmanmax.saynudge.ai.SherpaOnnxRecognizerEngine.Companion.SPLIT_SEARCH_SAMPLES
import dev.tehcmanmax.saynudge.ai.SherpaOnnxRecognizerEngine.Companion.groupRanges
import dev.tehcmanmax.saynudge.ai.SherpaOnnxRecognizerEngine.Companion.joinChunkTexts
import dev.tehcmanmax.saynudge.ai.SherpaOnnxRecognizerEngine.Companion.keepRanges
import dev.tehcmanmax.saynudge.ai.SherpaOnnxRecognizerEngine.Companion.mergePaddedRanges
import dev.tehcmanmax.saynudge.ai.SherpaOnnxRecognizerEngine.Companion.speechChunks
import dev.tehcmanmax.saynudge.ai.SherpaOnnxRecognizerEngine.Companion.splitAtQuietest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechChunksTest {
    private val rate = 16_000
    private val pad = 4_000

    /** Loud alternating signal (stands in for speech) with silent stretches at [quiet]. */
    private fun clip(seconds: Int, vararg quiet: IntRange): FloatArray =
        FloatArray(seconds * rate) { i -> if (quiet.any { i in it }) 0f else if (i % 2 == 0) 0.5f else -0.5f }

    private fun concat(chunks: List<FloatArray>): FloatArray {
        val out = FloatArray(chunks.sumOf { it.size })
        var offset = 0
        for (c in chunks) {
            c.copyInto(out, offset)
            offset += c.size
        }
        return out
    }

    @Test
    fun `short speech gives one chunk identical to the old trimmed audio`() {
        val samples = clip(20)
        val speech = listOf(2 * rate until 6 * rate, 9 * rate until 15 * rate)
        val chunks = speechChunks(samples, speech, pad)
        assertEquals(1, chunks.size)
        assertArrayEquals(keepRanges(samples, speech, pad), chunks.single(), 0f)
    }

    @Test
    fun `VAD found no speech gives no chunks`() {
        assertTrue(speechChunks(clip(10), emptyList(), pad).isEmpty())
    }

    @Test
    fun `VAD unavailable decodes a short clip whole`() {
        val samples = clip(12)
        val chunks = speechChunks(samples, speech = null, pad = pad)
        assertEquals(1, chunks.size)
        assertArrayEquals(samples, chunks.single(), 0f)
    }

    @Test
    fun `long speech is split into chunks of at most 25 seconds without losing audio`() {
        val samples = clip(70)
        val speech = listOf(
            1 * rate until 12 * rate,
            14 * rate until 27 * rate,
            30 * rate until 41 * rate,
            44 * rate until 68 * rate
        )
        val chunks = speechChunks(samples, speech, pad)
        assertTrue("expected several chunks, got ${chunks.size}", chunks.size > 1)
        chunks.forEach { assertTrue(it.size <= MAX_CHUNK_SAMPLES) }
        assertArrayEquals(keepRanges(samples, speech, pad), concat(chunks), 0f)
    }

    @Test
    fun `VAD unavailable still splits a long clip so its end is decoded`() {
        val samples = clip(65)
        val chunks = speechChunks(samples, speech = null, pad = pad)
        assertEquals(3, chunks.size)
        chunks.forEach { assertTrue(it.size <= MAX_CHUNK_SAMPLES) }
        assertArrayEquals(samples, concat(chunks), 0f)
    }

    @Test
    fun `over-long segment is cut in the pause near the limit`() {
        val gap = 22 * rate until 22 * rate + 3_200
        val samples = clip(40, gap)
        val pieces = splitAtQuietest(samples, samples.indices)
        assertEquals(2, pieces.size)
        assertTrue("cut ${pieces[0].last + 1} should fall in $gap", pieces[0].last + 1 in gap)
        assertEquals(0, pieces[0].first)
        assertEquals(pieces[0].last + 1, pieces[1].first)
        assertEquals(samples.size - 1, pieces[1].last)
    }

    @Test
    fun `segment without a pause is cut no later than the limit`() {
        val samples = clip(60)
        val pieces = splitAtQuietest(samples, 1_000 until samples.size)
        pieces.forEach { assertTrue(it.last - it.first + 1 <= MAX_CHUNK_SAMPLES) }
        pieces.zipWithNext().forEach { (a, b) -> assertEquals(a.last + 1, b.first) }
        assertEquals(1_000, pieces.first().first)
        assertEquals(samples.size - 1, pieces.last().last)
        // Each cut stays in the search window, so chunks are not needlessly short.
        pieces.dropLast(1).forEach {
            assertTrue(it.last - it.first + 1 >= MAX_CHUNK_SAMPLES - SPLIT_SEARCH_SAMPLES)
        }
    }

    @Test
    fun `segment slightly over 25 seconds ending in silence leaves no tiny silent tail chunk`() {
        // 24.844 s of speech + 0.25 s trailing silence = 25.094 s padded range.
        // Without a minimum tail guard, the cut lands inside the trailing silence and sends
        // a pure-silence scrap to Whisper, which hallucinates "[ Silence ]".
        val speechEnd = 24 * rate + 13_504 // 24.844 s
        val samples = clip(26, speechEnd until 26 * rate)
        val chunks = speechChunks(samples, listOf(0 until speechEnd), pad)
        assertEquals(2, chunks.size)
        chunks.forEach { chunk ->
            assertTrue("chunk length ${chunk.size} exceeds limit", chunk.size <= MAX_CHUNK_SAMPLES)
            assertTrue("chunk tail ${chunk.size} is too short", chunk.size >= MIN_TAIL_SAMPLES)
            assertTrue("chunk must contain actual speech energy", chunk.any { it != 0f })
        }
    }

    @Test
    fun `empty ranges in mergePaddedRanges are ignored`() {
        val merged = mergePaddedRanges(10 * rate, listOf(5 * rate until 5 * rate), pad)
        assertTrue(merged.isEmpty())
    }

    @Test
    fun `ranges are packed in order without exceeding the limit`() {
        val groups = groupRanges(listOf(0..3, 10..13, 20..25, 30..31), maxLen = 10)
        assertEquals(listOf(listOf(0..3, 10..13), listOf(20..25, 30..31)), groups)
    }

    @Test
    fun `chunk texts are joined with single spaces and blanks dropped`() {
        assertEquals("Buy milk at the store", joinChunkTexts(listOf(" Buy milk ", null, "", "at the store")))
        assertNull(joinChunkTexts(listOf(null, "  ")))
    }
}
