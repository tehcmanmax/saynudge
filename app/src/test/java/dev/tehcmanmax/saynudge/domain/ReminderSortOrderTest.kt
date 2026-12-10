package dev.tehcmanmax.saynudge.domain

import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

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

    @Test
    fun sectionsKeepChosenOrderAndPutTodayBeforeUpcoming() {
        // Untimed "tomorrow" reminder created first, so oldest-first would otherwise put it on top.
        val tomorrow = reminder(4, "Arrange tomorrow", created = 50, notifyAt = null, expires = 20_000)
        val list = all + tomorrow

        val oldest = sectionReminders(list, ReminderSortOrder.OLDEST_FIRST, todayEndMillis = 10_000L)
        assertEquals(listOf(alex, zoo, bread), oldest.today)
        assertEquals(listOf(tomorrow), oldest.upcoming)
        assertEquals(listOf(alex, zoo, bread, tomorrow), oldest.inDisplayOrder)

        val byTitle = sectionReminders(list, ReminderSortOrder.TITLE_A_TO_Z, todayEndMillis = 10_000L)
        assertEquals(listOf(bread, alex, zoo, tomorrow), byTitle.inDisplayOrder)

        // Every order yields the same members per section; only the order inside each section changes.
        ReminderSortOrder.entries.forEach { order ->
            val sections = sectionReminders(list, order, todayEndMillis = 10_000L)
            assertEquals(sortReminders(all, order), sections.today)
            assertEquals(listOf(tomorrow), sections.upcoming)
        }
    }

    @Test
    fun todaySectionEndsAtNextResetAfterNow() {
        val zone = ZoneId.of("Europe/Berlin")
        val reset = LocalTime.of(4, 0)

        val evening = ZonedDateTime.of(2026, 12, 10, 18, 0, 0, 0, zone)
        assertEquals(
            ZonedDateTime.of(2026, 12, 11, 4, 0, 0, 0, zone).toInstant().toEpochMilli(),
            todaySectionEndMillis(reset, evening)
        )

        // Between midnight and the reset, Today still covers the new calendar day.
        val afterMidnight = ZonedDateTime.of(2026, 12, 11, 1, 0, 0, 0, zone)
        assertEquals(
            ZonedDateTime.of(2026, 12, 12, 4, 0, 0, 0, zone).toInstant().toEpochMilli(),
            todaySectionEndMillis(reset, afterMidnight)
        )
    }
}
