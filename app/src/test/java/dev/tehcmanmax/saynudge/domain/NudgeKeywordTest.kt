package dev.tehcmanmax.saynudge.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class NudgeKeywordTest {

    @Test
    fun stripsTrailingKeywordWithPunctuation() {
        assertEquals("Buy milk tomorrow at five.", stripTrailingNudge("Buy milk tomorrow at five. Nudge."))
        assertEquals("Buy milk tomorrow at five.", stripTrailingNudge("Buy milk tomorrow at five. nudge"))
        assertEquals("Buy milk tomorrow at five!", stripTrailingNudge("Buy milk tomorrow at five! NUDGE!  "))
    }

    @Test
    fun stripsBareTrailingKeyword() {
        assertEquals("call mom", stripTrailingNudge("call mom nudge"))
        assertEquals("call mom", stripTrailingNudge("call mom, nudge."))
        assertEquals("call mom", stripTrailingNudge("call mom — Nudge…"))
    }

    @Test
    fun caseInsensitive() {
        assertEquals("water plants", stripTrailingNudge("water plants NuDgE"))
    }

    @Test
    fun preservesNonFinalOccurrences() {
        assertEquals(
            "nudge me tomorrow at nine",
            stripTrailingNudge("nudge me tomorrow at nine")
        )
        assertEquals(
            "give him a nudge about the report",
            stripTrailingNudge("give him a nudge about the report nudge")
        )
    }

    @Test
    fun doesNotStripInflectionsOrEmbeddedWords() {
        assertEquals("he nudges", stripTrailingNudge("he nudges"))
        assertEquals("it was nudged", stripTrailingNudge("it was nudged"))
        assertEquals("renudge", stripTrailingNudge("renudge"))
        assertEquals("a gentle nudge's", stripTrailingNudge("a gentle nudge's"))
    }

    @Test
    fun keywordOnlyBecomesEmpty() {
        assertEquals("", stripTrailingNudge("Nudge."))
        assertEquals("", stripTrailingNudge("  nudge  "))
        assertEquals("", stripTrailingNudge(""))
    }

    @Test
    fun resultCleanupStripsTranscriptAndTitle() {
        val result = transcription(raw = "Buy milk tomorrow at five. Nudge.", title = "Buy milk nudge")
        val cleaned = result.withTrailingNudgeRemoved()
        assertEquals("Buy milk tomorrow at five.", cleaned.rawTranscript)
        assertEquals("Buy milk", cleaned.reminderTitle)
    }

    @Test
    fun resultCleanupNeverLeavesBlankTitle() {
        val onlyKeyword = transcription(raw = "Nudge.", title = "Nudge")
        val cleaned = onlyKeyword.withTrailingNudgeRemoved()
        assertEquals("", cleaned.rawTranscript)
        assertEquals("Voice reminder", cleaned.reminderTitle)
    }

    @Test
    fun resultCleanupIsNoOpWithoutKeyword() {
        val result = transcription(raw = "call mom", title = "Call mom")
        assertSame(result, result.withTrailingNudgeRemoved())
    }

    private fun transcription(raw: String, title: String) = TranscriptionResult(
        rawTranscript = raw,
        reminderTitle = title,
        scheduledDate = null,
        scheduledTime = null,
        hasExplicitDate = false,
        engineLabel = "Test",
        usedNetwork = false
    )

    @Test
    fun stripsCommonMishearingsOfTheKeyword() {
        assertEquals("call mom", stripTrailingNudge("call mom notch"))
        assertEquals("Call mom.", stripTrailingNudge("Call mom. Notch."))
        assertEquals("buy milk", stripTrailingNudge("buy milk, nadge"))
        assertEquals("top notch work", stripTrailingNudge("top notch work"))
        assertEquals("he notches", stripTrailingNudge("he notches"))
    }
}
