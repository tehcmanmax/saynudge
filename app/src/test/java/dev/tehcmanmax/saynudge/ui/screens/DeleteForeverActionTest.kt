package dev.tehcmanmax.saynudge.ui.screens

import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeleteForeverActionTest {

    @Test
    fun actionCopyIsExplicit() {
        assertEquals("Delete forever", SWIPE_DELETE_FOREVER_LABEL)
        assertEquals("Delete forever?", DELETE_FOREVER_DIALOG_TITLE)
        assertEquals("Delete", DELETE_FOREVER_CONFIRM_LABEL)
    }

    @Test
    fun dialogNamesTheReminderAndWarnsItSkipsTheArchive() {
        val message = deleteForeverDialogMessage(reminder("Call dentist"))
        assertTrue(message.contains("\"Call dentist\""))
        assertTrue(message.contains("permanently"))
        assertTrue(message.contains("won't go to the Archive"))
    }

    @Test
    fun archivedDialogDoesNotMentionSkippingTheArchive() {
        val message = deleteForeverDialogMessage(reminder("Call dentist"), isArchived = true)
        assertTrue(message.contains("\"Call dentist\""))
        assertTrue(message.contains("permanently"))
        assertTrue(message.contains("can't be undone"))
        assertFalse(message.contains("won't go to the Archive"))
    }

    @Test
    fun dialogFallsBackWhenTitleIsBlank() {
        assertTrue(deleteForeverDialogMessage(reminder("   ")).startsWith("\"This reminder\""))
    }

    private fun reminder(title: String) = ReminderEntity(
        id = 1L,
        title = title,
        rawTranscript = title,
        audioFilePath = "/tmp/r_1.wav",
        audioDurationMs = 2_500L,
        createdAtMillis = 1_000L,
        expiresAtMillis = 2_000L
    )
}
