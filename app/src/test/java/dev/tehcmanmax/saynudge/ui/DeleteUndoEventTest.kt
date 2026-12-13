package dev.tehcmanmax.saynudge.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeleteUndoEventTest {

    @Test
    fun undoSnackbarCopy() {
        val event = UndoEvent.DeletedForever(eventId = 1, reminderId = 7)
        assertEquals("Deleted forever", event.message)
        assertEquals("Undo", event.actionLabel)
    }

    @Test
    fun undoWindowOutlastsShortSnackbar() {
        // SnackbarDuration.Short is 4 s; the delete must not commit while Undo is still visible.
        assertTrue(DELETE_UNDO_WINDOW_MS > 4_000L)
    }
}
