package dev.tehcmanmax.saynudge.domain

import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class ReminderSortOrderTest {

    private fun reminder(id: Long, title: String, created: Long, notifyAt: Long?, expires: Long = 10_000L) =
        ReminderEntity(
            id = id,
            title = title,
            rawTranscript = title,
            audioFilePath = "/tmp/$id.wav",
            audioDurationMs = 1_000L,
            createdAtMillis = created,
            notifyAtMillis = notifyAt,
            expiresAtMillis = expires
        )

    private val bread = reminder(1, "buy bread", created = 300, notifyAt = 5_000)
    private val alex = reminder(2, "Call Alex", created = 100, notifyAt = 2_000)
    private val zoo = reminder(3, "Zoo tickets", created = 200, notifyAt = null, expires = 8_000)

    private val all = listOf(bread, alex, zoo)

    @Test
    fun dueSoonestOrdersByReminderTimeThenResetTime() {
        assertEquals(listOf(alex, bread, zoo), sortReminders(all, ReminderSortOrder.DUE_SOONEST))
    }

    @Test
    fun newestAndOldestFirstOrderByCreationTime() {
        assertEquals(listOf(bread, zoo, alex), sortReminders(all, ReminderSortOrder.NEWEST_FIRST))
        assertEquals(listOf(alex, zoo, bread), sortReminders(all, ReminderSortOrder.OLDEST_FIRST))
    }

    @Test
    fun titleSortIsCaseInsensitive() {
        assertEquals(listOf("buy bread", "Call Alex", "Zoo tickets"), sortReminders(all, ReminderSortOrder.TITLE_A_TO_Z).map { it.title })
    }

    @Test
    fun unknownStoredValueFallsBackToDefault() {
        assertEquals(ReminderSortOrder.DUE_SOONEST, ReminderSortOrder.fromNameOrDefault(null))
        assertEquals(ReminderSortOrder.DUE_SOONEST, ReminderSortOrder.fromNameOrDefault("BOGUS"))
        assertEquals(ReminderSortOrder.TITLE_A_TO_Z, ReminderSortOrder.fromNameOrDefault("TITLE_A_TO_Z"))
    }
}
