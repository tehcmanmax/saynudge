package dev.tehcmanmax.saynudge.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FreshNudgesTest {

    @Test
    fun freshInstall_withoutHistory_doesNotShow() {
        assertFalse(FreshNudges.shouldShow(lastSeenVersionCode = null, currentVersionCode = 9, isUpdatedInstall = false))
    }

    @Test
    fun updateFromVersionWithoutHistory_shows() {
        assertTrue(FreshNudges.shouldShow(lastSeenVersionCode = null, currentVersionCode = 9, isUpdatedInstall = true))
    }

    @Test
    fun olderSeenVersion_shows_sameOrNewer_doesNot() {
        assertTrue(FreshNudges.shouldShow(8, 9, isUpdatedInstall = true))
        assertFalse(FreshNudges.shouldShow(9, 9, isUpdatedInstall = true))
        assertFalse(FreshNudges.shouldShow(10, 9, isUpdatedInstall = true))
    }

    @Test
    fun notesLookup_ignoresDebugSuffix_andUnknownVersionsReturnNull() {
        assertNotNull(FreshNudges.notesFor("0.3.0"))
        assertEquals("0.3.0", FreshNudges.notesFor("0.3.0-debug")?.versionName)
        assertNull(FreshNudges.notesFor("9.9.9"))
    }

    @Test
    fun notesAreShort_andSingleDismissButton() {
        FreshNudges.catalog.forEach { notes ->
            (notes.newItems + notes.fixedItems).forEach { item ->
                assertTrue("Keep notes to one short line: $item", item.length <= 60)
            }
        }
        assertEquals("Got it", FreshNudges.DISMISS_LABEL)
        assertEquals("Fresh Nudges", FreshNudges.TITLE)
    }
}
