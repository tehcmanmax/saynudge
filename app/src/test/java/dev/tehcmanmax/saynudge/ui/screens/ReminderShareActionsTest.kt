package dev.tehcmanmax.saynudge.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ReminderShareActionsTest {

    @Test
    fun activeReminderCardShareAndIcsExportActionsHaveDistinctAccessibilityLabels() {
        assertEquals("Share audio and text", SHARE_AUDIO_AND_TEXT_CONTENT_DESCRIPTION)
        assertEquals("Export .ics", EXPORT_ICS_CONTENT_DESCRIPTION)
        assertNotEquals(SHARE_AUDIO_AND_TEXT_CONTENT_DESCRIPTION, EXPORT_ICS_CONTENT_DESCRIPTION)
    }

    @Test
    fun captureConfirmationCardShareActionLabel() {
        assertEquals("Share", CAPTURE_SHARE_ACTION_LABEL)
    }
}
