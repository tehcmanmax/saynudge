package dev.tehcmanmax.saynudge.ui.screens

import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemindersDeepLinkIndexTest {

    private fun reminder(id: Long) = ReminderEntity(
        id = id,
        title = "Reminder $id",
        rawTranscript = "Reminder $id",
        audioFilePath = "/tmp/r_$id.wav",
        audioDurationMs = 1_000L,
        createdAtMillis = 1_000L,
        expiresAtMillis = 10_000L
    )

    @Test
    fun findsReminderInTodaySectionWhenBothSectionsPresent() {
        val today = listOf(reminder(10L), reminder(20L), reminder(30L))
        val upcoming = listOf(reminder(40L), reminder(50L))

        // Index 0 is the "Today" section header.
        assertEquals(1, findReminderListIndex(today, upcoming, 10L))
        assertEquals(2, findReminderListIndex(today, upcoming, 20L))
        assertEquals(3, findReminderListIndex(today, upcoming, 30L))
    }

    @Test
    fun findsReminderInUpcomingSectionAccountingForTodayHeaderAndItems() {
        val today = listOf(reminder(10L), reminder(20L))
        val upcoming = listOf(reminder(30L), reminder(40L), reminder(50L))

        // 0: Today header, 1: 10L, 2: 20L, 3: Upcoming header, 4: 30L, 5: 40L, 6: 50L
        assertEquals(4, findReminderListIndex(today, upcoming, 30L))
        assertEquals(5, findReminderListIndex(today, upcoming, 40L))
        assertEquals(6, findReminderListIndex(today, upcoming, 50L))
    }

    @Test
    fun findsReminderWhenOnlyTodaySectionPresent() {
        val today = listOf(reminder(1L), reminder(2L))

        assertEquals(1, findReminderListIndex(today, emptyList(), 1L))
        assertEquals(2, findReminderListIndex(today, emptyList(), 2L))
    }

    @Test
    fun findsReminderWhenOnlyUpcomingSectionPresent() {
        val upcoming = listOf(reminder(7L), reminder(8L))

        // Index 0 is the "Upcoming" section header when Today is empty.
        assertEquals(1, findReminderListIndex(emptyList(), upcoming, 7L))
        assertEquals(2, findReminderListIndex(emptyList(), upcoming, 8L))
    }

    @Test
    fun returnsNullForMissingIdOrEmptyLists() {
        val today = listOf(reminder(1L))
        val upcoming = listOf(reminder(2L))

        assertNull(findReminderListIndex(today, upcoming, 999L))
        assertNull(findReminderListIndex(today, emptyList(), 999L))
        assertNull(findReminderListIndex(emptyList(), upcoming, 999L))
        assertNull(findReminderListIndex(emptyList(), emptyList(), 1L))
    }
}
