package dev.tehcmanmax.saynudge.ui.screens

import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class TranscriptCopyActionTest {

    private fun reminder(title: String, transcript: String) = ReminderEntity(
        title = title,
        rawTranscript = transcript,
        audioFilePath = "",
        audioDurationMs = 0L,
        createdAtMillis = 0L,
        expiresAtMillis = 0L
    )

    @Test
    fun copiesFullRawTranscriptNotTheShortenedTitle() {
        val r = reminder(title = "Buy milk", transcript = "  remind me to buy milk tomorrow at nine  ")
        assertEquals("remind me to buy milk tomorrow at nine", resolveTranscriptCopyText(r))
    }

    @Test
    fun fallsBackToTitleWhenTranscriptBlank() {
        assertEquals("Buy milk", resolveTranscriptCopyText(reminder(title = " Buy milk ", transcript = "   ")))
    }

    @Test
    fun nothingToCopyWhenBothBlank() {
        assertEquals("", resolveTranscriptCopyText(reminder(title = "", transcript = "")))
    }

    @Test
    fun copyActionHasItsOwnAccessibilityLabel() {
        assertEquals("Copy transcript", COPY_TRANSCRIPT_CONTENT_DESCRIPTION)
        assertNotEquals(SHARE_AUDIO_AND_TEXT_CONTENT_DESCRIPTION, COPY_TRANSCRIPT_CONTENT_DESCRIPTION)
    }
}
