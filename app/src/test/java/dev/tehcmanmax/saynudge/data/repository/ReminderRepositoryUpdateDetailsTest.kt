package dev.tehcmanmax.saynudge.data.repository

import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.ReminderStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class ReminderRepositoryUpdateDetailsTest {

    private val zone = ZoneId.of("Europe/Zurich")
    private val now = ZonedDateTime.of(2026, 12, 8, 15, 0, 0, 0, zone)

    @Test
    fun timeOnlyEditPreservesScheduledDateIsoFromNotifyAtAndKeepsHasExplicitDateFalse() = runTest {
        val dao = InMemoryReminderDao()
        dao.insert(existingReminder(id = 1L))
        val repository = ReminderRepository(
            dao = dao,
            settingsRepository = FakeSettingsProvider(AppSettings()),
            scheduler = RecordingScheduler(),
            calendarSyncManager = FakeCalendarEventSync()
        )

        val updated = repository.updateReminderDetails(
            reminderId = 1L,
            newTitle = "Call dentist",
            newDate = null,
            newTime = LocalTime.of(18, 30),
            now = now
        )

        assertNotNull(updated)
        val notifyDate = Instant.ofEpochMilli(updated!!.notifyAtMillis!!).atZone(zone).toLocalDate()
        assertEquals(LocalDate.of(2026, 12, 8), notifyDate)
        assertEquals(notifyDate.toString(), updated.scheduledDateIso)
        assertFalse(updated.hasExplicitDate)
        assertEquals(updated, dao.getById(1L))
    }

    @Test
    fun timeOnlyEditPastCurrentTimeRollsScheduledDateIsoToNextDay() = runTest {
        val dao = InMemoryReminderDao()
        dao.insert(existingReminder(id = 2L))
        val repository = ReminderRepository(
            dao = dao,
            settingsRepository = FakeSettingsProvider(AppSettings()),
            scheduler = RecordingScheduler(),
            calendarSyncManager = FakeCalendarEventSync()
        )

        val updated = repository.updateReminderDetails(
            reminderId = 2L,
            newTitle = "Morning standup",
            newDate = null,
            newTime = LocalTime.of(9, 0),
            now = now
        )

        assertNotNull(updated)
        val notifyDate = Instant.ofEpochMilli(updated!!.notifyAtMillis!!).atZone(zone).toLocalDate()
        assertEquals(LocalDate.of(2026, 12, 9), notifyDate)
        assertEquals("2026-12-09", updated.scheduledDateIso)
        assertFalse(updated.hasExplicitDate)
    }

    @Test
    fun clearingBothDateAndTimeClearsScheduledDateIsoAndNotifyAt() = runTest {
        val dao = InMemoryReminderDao()
        dao.insert(existingReminder(id = 3L, scheduledDateIso = "2026-12-10", hasExplicitDate = true))
        val repository = ReminderRepository(
            dao = dao,
            settingsRepository = FakeSettingsProvider(AppSettings()),
            scheduler = RecordingScheduler(),
            calendarSyncManager = FakeCalendarEventSync()
        )

        val updated = repository.updateReminderDetails(
            reminderId = 3L,
            newTitle = "Buy groceries",
            newDate = null,
            newTime = null,
            now = now
        )

        assertNotNull(updated)
        assertNull(updated!!.scheduledDateIso)
        assertNull(updated.notifyAtMillis)
        assertFalse(updated.hasExplicitDate)
        assertEquals(updated, dao.getById(3L))
    }

    @Test
    fun explicitDateEditStoresScheduledDateIsoAndSetsHasExplicitDateTrue() = runTest {
        val dao = InMemoryReminderDao()
        dao.insert(existingReminder(id = 4L))
        val repository = ReminderRepository(
            dao = dao,
            settingsRepository = FakeSettingsProvider(AppSettings()),
            scheduler = RecordingScheduler(),
            calendarSyncManager = FakeCalendarEventSync()
        )

        val targetDate = LocalDate.of(2026, 12, 14)
        val updated = repository.updateReminderDetails(
            reminderId = 4L,
            newTitle = "Submit report",
            newDate = targetDate,
            newTime = null,
            now = now
        )

        assertNotNull(updated)
        assertEquals("2026-12-14", updated!!.scheduledDateIso)
        assertTrue(updated.hasExplicitDate)
    }

    private fun existingReminder(
        id: Long,
        scheduledDateIso: String? = "2026-12-08",
        hasExplicitDate: Boolean = false
    ): ReminderEntity = ReminderEntity(
        id = id,
        title = "Initial title",
        rawTranscript = "Initial title",
        audioFilePath = "/tmp/voice_$id.wav",
        audioDurationMs = 2_000L,
        createdAtMillis = now.minusHours(1).toInstant().toEpochMilli(),
        scheduledDateIso = scheduledDateIso,
        notifyAtMillis = now.plusHours(2).toInstant().toEpochMilli(),
        expiresAtMillis = now.plusHours(13).toInstant().toEpochMilli(),
        status = ReminderStatus.ACTIVE,
        transcriptionEngine = "on-device",
        hasExplicitDate = hasExplicitDate
    )
}
