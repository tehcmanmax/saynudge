package dev.tehcmanmax.saynudge.data.repository

import dev.tehcmanmax.saynudge.calendar.CalendarEventSync
import dev.tehcmanmax.saynudge.calendar.EventState
import dev.tehcmanmax.saynudge.calendar.buildIcsExport
import dev.tehcmanmax.saynudge.data.db.ReminderDao
import dev.tehcmanmax.saynudge.data.db.PendingCalendarDelete
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.data.prefs.ReminderSettingsProvider
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.ReminderLifecyclePolicy
import dev.tehcmanmax.saynudge.domain.ReminderStatus
import dev.tehcmanmax.saynudge.network.OfflineModeGate
import dev.tehcmanmax.saynudge.reminders.ReminderAlarmScheduler
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class ReminderRepositoryClearAllTest {

    private val zone = ZoneId.of("Europe/Zurich")
    private val clearTime = ZonedDateTime.of(2026, 12, 8, 15, 0, 0, 0, zone)
    private val restoreSameDay = ZonedDateTime.of(2026, 12, 8, 15, 2, 0, 0, zone)

    @Test
    fun undoRestoreKeepsOriginalDeadlinesAndRemovesReplacementEvent() = runTest {
        val dao = InMemoryReminderDao()
        dao.insert(sampleReminder(1L, "Call", calendarEventId = 90L).copy(calendarId = 42L))
        val scheduler = RecordingScheduler()
        val calendar = FakeCalendarEventSync(insertResultProvider = { _, _ -> 91L })
        val settings = FakeSettingsProvider(AppSettings(calendarSyncEnabled = true, selectedCalendarId = 42L))
        val repository = ReminderRepository(dao, settings, scheduler, calendar)
        repository.moveToBin(1L, clearTime)
        val settled = dao.getById(1L)
        val snapshot = checkNotNull(repository.restoreFromBin(1L, restoreSameDay))
        assertTrue(repository.undoRestore(snapshot))
        assertEquals(settled, dao.getById(1L))
        assertEquals(listOf(90L, 91L), calendar.deletedEventIds)
        assertEquals(listOf(1L, 1L), scheduler.cancelledIds)
        assertTrue(!repository.undoRestore(snapshot))
    }

    @Test
    fun undoRestoreLeavesLaterEditsAlone() = runTest {
        val dao = InMemoryReminderDao()
        dao.insert(sampleReminder(1L, "Call"))
        val repository = ReminderRepository(dao, FakeSettingsProvider(AppSettings()), RecordingScheduler(), FakeCalendarEventSync())
        repository.moveToBin(1L, clearTime)
        val snapshot = checkNotNull(repository.restoreFromBin(1L, restoreSameDay))
        val edited = snapshot.active.copy(title = "Updated")
        dao.update(edited)
        assertTrue(!repository.undoRestore(snapshot))
        assertEquals(edited, dao.getById(1L))
    }

    @Test
    fun calendarDeletionSettlesOnlyLinkedRemindersWithoutEchoingTheDelete() = runTest {
        val dao = InMemoryReminderDao()
        val row = sampleReminder(1L, "Call", calendarEventId = 90L).copy(calendarId = 42L)
        dao.insert(row)
        dao.insert(sampleReminder(2L, "Local"))
        val scheduler = RecordingScheduler()
        val calendar = FakeCalendarEventSync()
        val settings = FakeSettingsProvider(AppSettings(calendarSyncEnabled = true, selectedCalendarId = 42L))
        val repository = ReminderRepository(dao, settings, scheduler, calendar)
        repository.reconcileCalendar(clearTime)
        assertEquals(row, dao.getById(1L))
        calendar.state = EventState.Deleted
        repository.reconcileCalendar(clearTime)
        repository.reconcileCalendar(clearTime)
        repository.snoozeReminder(1L, now = clearTime)
        assertEquals(listOf(2L), dao.getAllActive().map { it.id })
        assertNull(dao.getById(1L)?.calendarEventId)
        assertEquals(listOf(1L), scheduler.cancelledIds)
        assertTrue(calendar.deletedEventIds.isEmpty())
    }

    @Test
    fun retryAfterPurgeKeepsOnlyCalendarIds() = runTest {
        val dao = InMemoryReminderDao()
        dao.insert(sampleReminder(1L, "Call", calendarEventId = 90L).copy(calendarId = 42L))
        val calendar = FakeCalendarEventSync(throwOnDelete = SecurityException())
        val settings = FakeSettingsProvider(AppSettings(calendarSyncEnabled = true, selectedCalendarId = 42L))
        val repository = ReminderRepository(dao, settings, RecordingScheduler(), calendar)
        repository.moveToBin(1L, clearTime)
        repository.emptyBin()
        assertNull(dao.getById(1L))
        assertEquals(listOf(PendingCalendarDelete(90L, 42L)), dao.pendingDeletes())
        calendar.throwOnDelete = null
        repository.reconcileCalendar(clearTime)
        assertTrue(dao.pendingDeletes().isEmpty())
        assertEquals(listOf(90L, 90L, 90L), calendar.deletedEventIds)
    }

    @Test
    fun settleDeletesTheLinkedEventAndUndoUsesTheReplacementId() = runTest {
        val dao = InMemoryReminderDao()
        val row = sampleReminder(1L, "Call", calendarEventId = 90L).copy(calendarId = 42L)
        dao.insert(row)
        val calendar = FakeCalendarEventSync(insertResultProvider = { _, _ -> 91L })
        val settings = FakeSettingsProvider(AppSettings(calendarSyncEnabled = true, selectedCalendarId = 42L))
        val repository = ReminderRepository(dao, settings, RecordingScheduler(), calendar)
        val before = repository.moveToBin(1L, clearTime)!!
        assertEquals(listOf(90L), calendar.deletedEventIds)
        assertNull(dao.getById(1L)?.calendarEventId)
        assertTrue(repository.undoMoveToBin(before))
        assertEquals(row.copy(calendarEventId = 91L), dao.getById(1L))
    }

    @Test
    fun exportUsesTheLocalDayAndExclusiveEndAcrossDaylightSaving() {
        val time = ZonedDateTime.of(2026, 3, 29, 0, 15, 0, 0, zone)
        val row = sampleReminder(1L, "Call", notifyAtMillis = time.toInstant().toEpochMilli())
        val export = buildIcsExport(row, zone)
        assertTrue(export.contains("DTSTART;VALUE=DATE:20260329"))
        assertTrue(export.contains("DTEND;VALUE=DATE:20260330"))
        assertTrue("VALARM" !in export)
    }

    @Test
    fun moveAllActiveToBinWithNoActiveRemindersIsCleanNoOp() = runTest {
        val dao = InMemoryReminderDao()
        val preExistingBinned = sampleReminder(
            id = 10L,
            title = "Old binned item",
            status = ReminderStatus.BINNED,
            binnedAtMillis = clearTime.minusDays(2).toInstant().toEpochMilli(),
            purgeAtMillis = clearTime.plusDays(28).toInstant().toEpochMilli(),
            calendarEventId = 888L
        )
        dao.insert(preExistingBinned)

        val settingsProvider = FakeSettingsProvider(AppSettings())
        val scheduler = RecordingScheduler()
        val calendar = FakeCalendarEventSync()
        var widgetRefreshes = 0
        val repository = ReminderRepository(
            dao = dao,
            settingsRepository = settingsProvider,
            scheduler = scheduler,
            calendarSyncManager = calendar,
            onRemindersChanged = { widgetRefreshes++ }
        )

        val cleared = repository.moveAllActiveToBin(clearTime)

        assertTrue(cleared.isEmpty())
        assertEquals(0, dao.updateCalls)
        assertTrue(scheduler.cancelledIds.isEmpty())
        assertTrue(calendar.deletedEventIds.isEmpty())
        assertEquals(0, widgetRefreshes)
        assertEquals(preExistingBinned, dao.getById(10L))
    }

    @Test
    fun moveAllActiveToBinMovesTodayAndUpcomingPreservingAudioAndLeavingPreExistingBinnedUntouched() = runTest {
        val todayAudio = File.createTempFile("saynudge_today_", ".wav").apply { writeBytes(ByteArray(64) { 1 }) }
        val upcomingAudio = File.createTempFile("saynudge_upcoming_", ".wav").apply { writeBytes(ByteArray(64) { 2 }) }
        try {
            val dao = InMemoryReminderDao()
            val todayExpiry = ZonedDateTime.of(2026, 12, 9, 4, 0, 0, 0, zone).toInstant().toEpochMilli()
            val upcomingExpiry = ZonedDateTime.of(2026, 12, 15, 4, 0, 0, 0, zone).toInstant().toEpochMilli()
            val todayNotify = ZonedDateTime.of(2026, 12, 8, 18, 30, 0, 0, zone).toInstant().toEpochMilli()
            val upcomingNotify = ZonedDateTime.of(2026, 12, 14, 9, 0, 0, 0, zone).toInstant().toEpochMilli()

            val todayItem = sampleReminder(
                id = 1L,
                title = "Buy milk",
                rawTranscript = "Remind me to buy milk at 6:30pm",
                audioFilePath = todayAudio.absolutePath,
                audioDurationMs = 3_200L,
                scheduledDateIso = "2026-12-08",
                notifyAtMillis = todayNotify,
                expiresAtMillis = todayExpiry,
                status = ReminderStatus.ACTIVE,
                calendarEventId = 501L,
                transcriptionEngine = "Moonshine Tiny",
                hasExplicitDate = false
            )
            val upcomingItem = sampleReminder(
                id = 2L,
                title = "Dentist appointment",
                rawTranscript = "Dentist on December 14 at 9am",
                audioFilePath = upcomingAudio.absolutePath,
                audioDurationMs = 4_800L,
                scheduledDateIso = "2026-12-14",
                notifyAtMillis = upcomingNotify,
                expiresAtMillis = upcomingExpiry,
                status = ReminderStatus.ACTIVE,
                calendarEventId = null,
                transcriptionEngine = "Groq",
                hasExplicitDate = true
            )
            val preExistingBinned = sampleReminder(
                id = 3L,
                title = "Already binned",
                status = ReminderStatus.BINNED,
                binnedAtMillis = clearTime.minusDays(5).toInstant().toEpochMilli(),
                purgeAtMillis = clearTime.plusDays(25).toInstant().toEpochMilli(),
                calendarEventId = 777L
            )
            dao.insert(todayItem)
            dao.insert(upcomingItem)
            dao.insert(preExistingBinned)

            val scheduler = RecordingScheduler()
            val calendar = FakeCalendarEventSync()
            var widgetRefreshes = 0
            val repository = ReminderRepository(
                dao = dao,
                settingsRepository = FakeSettingsProvider(AppSettings(calendarSyncEnabled = true)),
                scheduler = scheduler,
                calendarSyncManager = calendar,
                onRemindersChanged = { widgetRefreshes++ }
            )

            val batch = repository.moveAllActiveToBin(clearTime)

            assertEquals(
                listOf(
                    ClearedReminderSnapshot(reminderId = 1L, hadSyncedCalendarEvent = true),
                    ClearedReminderSnapshot(reminderId = 2L, hadSyncedCalendarEvent = false)
                ),
                batch
            )
            assertTrue(dao.getAllActive().isEmpty())

            val expectedBinnedAt = clearTime.toInstant().toEpochMilli()
            val expectedPurgeAt = ReminderLifecyclePolicy.computePurgeAt(clearTime).toInstant().toEpochMilli()

            val binnedToday = dao.getById(1L)
            assertNotNull(binnedToday)
            assertEquals(
                todayItem.copy(
                    status = ReminderStatus.BINNED,
                    binnedAtMillis = expectedBinnedAt,
                    purgeAtMillis = expectedPurgeAt,
                    calendarEventId = null
                ),
                binnedToday
            )

            val binnedUpcoming = dao.getById(2L)
            assertNotNull(binnedUpcoming)
            assertEquals(
                upcomingItem.copy(
                    status = ReminderStatus.BINNED,
                    binnedAtMillis = expectedBinnedAt,
                    purgeAtMillis = expectedPurgeAt,
                    calendarEventId = null
                ),
                binnedUpcoming
            )

            // Pre-existing binned item must remain completely untouched
            assertEquals(preExistingBinned, dao.getById(3L))

            // Side effects verified
            assertEquals(listOf(1L, 2L), scheduler.cancelledIds)
            assertEquals(listOf(501L), calendar.deletedEventIds)
            assertTrue("Today voice audio must stay on disk", todayAudio.exists())
            assertTrue("Upcoming voice audio must stay on disk", upcomingAudio.exists())
            assertEquals(1, widgetRefreshes)
        } finally {
            todayAudio.delete()
            upcomingAudio.delete()
        }
    }

    @Test
    fun moveAllActiveToBinContinuesCleanlyWhenCalendarDeleteThrows() = runTest {
        val dao = InMemoryReminderDao()
        dao.insert(sampleReminder(id = 1L, title = "Synced 1", calendarEventId = 101L))
        dao.insert(sampleReminder(id = 2L, title = "Synced 2", calendarEventId = 102L))

        val scheduler = RecordingScheduler()
        val calendar = FakeCalendarEventSync(throwOnDelete = SecurityException("Calendar permission revoked"))
        var widgetRefreshes = 0
        val repository = ReminderRepository(
            dao = dao,
            settingsRepository = FakeSettingsProvider(AppSettings(calendarSyncEnabled = true)),
            scheduler = scheduler,
            calendarSyncManager = calendar,
            onRemindersChanged = { widgetRefreshes++ }
        )

        val batch = repository.moveAllActiveToBin(clearTime)

        assertEquals(2, batch.size)
        assertTrue(batch.all { it.hadSyncedCalendarEvent })
        assertTrue(dao.getAllActive().isEmpty())
        assertEquals(ReminderStatus.BINNED, dao.getById(1L)?.status)
        assertEquals(101L, dao.getById(1L)?.calendarEventId)
        assertEquals(ReminderStatus.BINNED, dao.getById(2L)?.status)
        assertEquals(102L, dao.getById(2L)?.calendarEventId)
        assertEquals(listOf(1L, 2L), scheduler.cancelledIds)
        assertEquals(1, widgetRefreshes)
    }

    @Test
    fun restoreBatchFromBinRestoresOnlyClearedBatchPreservingPreExistingBinnedAndNewActiveReminders() = runTest {
        val dao = InMemoryReminderDao()
        val preExistingBinned = sampleReminder(
            id = 1L,
            title = "Older binned",
            status = ReminderStatus.BINNED,
            binnedAtMillis = clearTime.minusDays(4).toInstant().toEpochMilli(),
            purgeAtMillis = clearTime.plusDays(26).toInstant().toEpochMilli()
        )
        val syncedActive = sampleReminder(
            id = 2L,
            title = "Synced task",
            calendarEventId = 500L,
            expiresAtMillis = clearTime.plusHours(13).toInstant().toEpochMilli()
        )
        val unsyncedActive = sampleReminder(
            id = 3L,
            title = "Unsynced task",
            calendarEventId = null,
            expiresAtMillis = clearTime.plusDays(3).toInstant().toEpochMilli()
        )
        dao.insert(preExistingBinned)
        dao.insert(syncedActive)
        dao.insert(unsyncedActive)

        val settingsProvider = FakeSettingsProvider(
            AppSettings(
                calendarSyncEnabled = true,
                selectedCalendarId = 42L
            )
        )
        val scheduler = RecordingScheduler()
        val calendar = FakeCalendarEventSync(insertResultProvider = { _, reminder -> 900L + reminder.id })
        var widgetRefreshes = 0
        val repository = ReminderRepository(
            dao = dao,
            settingsRepository = settingsProvider,
            scheduler = scheduler,
            calendarSyncManager = calendar,
            onRemindersChanged = { widgetRefreshes++ }
        )

        val batch = repository.moveAllActiveToBin(clearTime)
        assertEquals(1, widgetRefreshes)

        // Capture a brand-new active reminder before tapping Undo
        val newlyCaptured = sampleReminder(
            id = 4L,
            title = "Captured after clear",
            status = ReminderStatus.ACTIVE,
            expiresAtMillis = clearTime.plusHours(13).toInstant().toEpochMilli()
        )
        dao.insert(newlyCaptured)

        val restoredCount = repository.restoreBatchFromBin(batch, restoreSameDay)

        assertEquals(2, restoredCount)
        assertEquals(2, widgetRefreshes)

        val restoredSynced = dao.getById(2L)!!
        assertEquals(ReminderStatus.ACTIVE, restoredSynced.status)
        assertNull(restoredSynced.binnedAtMillis)
        assertNull(restoredSynced.purgeAtMillis)
        assertEquals(syncedActive.expiresAtMillis, restoredSynced.expiresAtMillis)
        assertEquals(902L, restoredSynced.calendarEventId)

        val restoredUnsynced = dao.getById(3L)!!
        assertEquals(ReminderStatus.ACTIVE, restoredUnsynced.status)
        assertNull(restoredUnsynced.binnedAtMillis)
        assertNull(restoredUnsynced.purgeAtMillis)
        assertEquals(unsyncedActive.expiresAtMillis, restoredUnsynced.expiresAtMillis)
        assertNull(restoredUnsynced.calendarEventId)

        // Pre-existing binned item remains untouched in Bin
        assertEquals(preExistingBinned, dao.getById(1L))
        // Newly captured active reminder remains untouched
        assertEquals(newlyCaptured, dao.getById(4L))

        // Calendar re-insert only called for previously synced reminder
        assertEquals(listOf(42L to 2L), calendar.insertedCalls)
        // Alarms rescheduled for both restored items + daily reset ensured
        assertEquals(listOf(2L, 3L), scheduler.scheduledReminders.map { it.id })
        assertEquals(1, scheduler.dailyResetCalls.size)
        assertEquals(restoreSameDay, scheduler.dailyResetCalls.single().first)
    }

    @Test
    fun restoreBatchFromBinRecalculatesExpiredExpiryUsingResetTimeAndKeepsFutureExpiry() = runTest {
        val dao = InMemoryReminderDao()
        val expiredToday = sampleReminder(
            id = 1L,
            title = "Expired today item",
            expiresAtMillis = ZonedDateTime.of(2026, 12, 9, 4, 0, 0, 0, zone).toInstant().toEpochMilli()
        )
        val futureUpcoming = sampleReminder(
            id = 2L,
            title = "Future upcoming item",
            expiresAtMillis = ZonedDateTime.of(2026, 12, 20, 4, 0, 0, 0, zone).toInstant().toEpochMilli()
        )
        dao.insert(expiredToday)
        dao.insert(futureUpcoming)

        val customResetTime = LocalTime.of(5, 30)
        val scheduler = RecordingScheduler()
        val repository = ReminderRepository(
            dao = dao,
            settingsRepository = FakeSettingsProvider(
                AppSettings(resetHour = customResetTime.hour, resetMinute = customResetTime.minute)
            ),
            scheduler = scheduler,
            calendarSyncManager = FakeCalendarEventSync()
        )

        val batch = repository.moveAllActiveToBin(clearTime)
        val nextDayRestore = ZonedDateTime.of(2026, 12, 9, 10, 0, 0, 0, zone)
        val restoredCount = repository.restoreBatchFromBin(batch, nextDayRestore)

        assertEquals(2, restoredCount)

        val expectedRecalculated = ReminderLifecyclePolicy.computeRestoredExpiresAt(
            now = nextDayRestore,
            originalExpiresAtMillis = expiredToday.expiresAtMillis,
            resetTime = customResetTime
        ).toInstant().toEpochMilli()
        assertEquals(expectedRecalculated, dao.getById(1L)?.expiresAtMillis)
        assertEquals(futureUpcoming.expiresAtMillis, dao.getById(2L)?.expiresAtMillis)
        assertEquals(customResetTime, scheduler.dailyResetCalls.single().second)
    }

    @Test
    fun restoreBatchFromBinSkipsPermanentlyDeletedAndManuallyRestoredItemsGracefully() = runTest {
        val dao = InMemoryReminderDao()
        dao.insert(sampleReminder(id = 1L, title = "Will delete forever"))
        dao.insert(sampleReminder(id = 2L, title = "Will restore manually"))
        dao.insert(sampleReminder(id = 3L, title = "Remains binned"))

        val scheduler = RecordingScheduler()
        var widgetRefreshes = 0
        val repository = ReminderRepository(
            dao = dao,
            settingsRepository = FakeSettingsProvider(AppSettings()),
            scheduler = scheduler,
            calendarSyncManager = FakeCalendarEventSync(),
            onRemindersChanged = { widgetRefreshes++ }
        )

        val batch = repository.moveAllActiveToBin(clearTime)
        dao.deleteById(1L)
        repository.restoreFromBin(2L, restoreSameDay)

        scheduler.clearRecorded()
        widgetRefreshes = 0

        val restoredCount = repository.restoreBatchFromBin(batch, restoreSameDay)

        assertEquals(1, restoredCount)
        assertNull(dao.getById(1L))
        assertEquals(ReminderStatus.ACTIVE, dao.getById(2L)?.status)
        assertEquals(ReminderStatus.ACTIVE, dao.getById(3L)?.status)
        assertEquals(listOf(3L), scheduler.scheduledReminders.map { it.id })
        assertEquals(1, scheduler.dailyResetCalls.size)
        assertEquals(1, widgetRefreshes)

        // Calling restore again when nothing in batch is BINNED anymore is a clean no-op
        scheduler.clearRecorded()
        widgetRefreshes = 0
        assertEquals(0, repository.restoreBatchFromBin(batch, restoreSameDay))
        assertTrue(scheduler.scheduledReminders.isEmpty())
        assertTrue(scheduler.dailyResetCalls.isEmpty())
        assertEquals(0, widgetRefreshes)
    }

    @Test
    fun restoreBatchFromBinHandlesCalendarDisabledNullCalendarIdNullInsertAndInsertException() = runTest {
        suspend fun runRestoreCase(
            settings: AppSettings,
            calendar: FakeCalendarEventSync
        ): ReminderEntity {
            val dao = InMemoryReminderDao()
            dao.insert(sampleReminder(id = 1L, title = "Synced", calendarEventId = 321L))
            val scheduler = RecordingScheduler()
            val repo = ReminderRepository(
                dao = dao,
                settingsRepository = FakeSettingsProvider(settings),
                scheduler = scheduler,
                calendarSyncManager = calendar
            )
            val batch = repo.moveAllActiveToBin(clearTime)
            val restoredCount = repo.restoreBatchFromBin(batch, restoreSameDay)
            assertEquals(1, restoredCount)
            assertEquals(listOf(1L), scheduler.scheduledReminders.map { it.id })
            return dao.getById(1L)!!
        }

        // Disabled calendar sync -> never calls insertReminderEvent
        val disabledCalendar = FakeCalendarEventSync()
        val restoredDisabled = runRestoreCase(
            AppSettings(calendarSyncEnabled = false, selectedCalendarId = 10L),
            disabledCalendar
        )
        assertEquals(ReminderStatus.ACTIVE, restoredDisabled.status)
        assertEquals(321L, restoredDisabled.calendarEventId)
        assertTrue(disabledCalendar.insertedCalls.isEmpty())

        // Enabled sync with null calendar ID -> never calls insertReminderEvent
        val nullIdCalendar = FakeCalendarEventSync()
        val restoredNullId = runRestoreCase(
            AppSettings(calendarSyncEnabled = true, selectedCalendarId = null),
            nullIdCalendar
        )
        assertEquals(ReminderStatus.ACTIVE, restoredNullId.status)
        assertNull(restoredNullId.calendarEventId)
        assertTrue(nullIdCalendar.insertedCalls.isEmpty())

        // Revoked permission -> insertReminderEvent returns null, restore still succeeds
        val revokedCalendar = FakeCalendarEventSync(insertResultProvider = { _, _ -> null })
        val restoredRevoked = runRestoreCase(
            AppSettings(calendarSyncEnabled = true, selectedCalendarId = 10L),
            revokedCalendar
        )
        assertEquals(ReminderStatus.ACTIVE, restoredRevoked.status)
        assertNull(restoredRevoked.calendarEventId)
        assertEquals(1, revokedCalendar.insertedCalls.size)

        // ContentProvider failure -> insertReminderEvent throws, restore still succeeds
        val crashingCalendar = FakeCalendarEventSync(throwOnInsert = IllegalStateException("Provider crashed"))
        val restoredCrashed = runRestoreCase(
            AppSettings(calendarSyncEnabled = true, selectedCalendarId = 10L),
            crashingCalendar
        )
        assertEquals(ReminderStatus.ACTIVE, restoredCrashed.status)
        assertNull(restoredCrashed.calendarEventId)
    }

    @Test
    fun restoreBatchFromBinWithEmptyBatchIsCleanNoOp() = runTest {
        val dao = InMemoryReminderDao()
        val scheduler = RecordingScheduler()
        var widgetRefreshes = 0
        val repository = ReminderRepository(
            dao = dao,
            settingsRepository = FakeSettingsProvider(AppSettings()),
            scheduler = scheduler,
            calendarSyncManager = FakeCalendarEventSync(),
            onRemindersChanged = { widgetRefreshes++ }
        )

        val restored = repository.restoreBatchFromBin(emptyList(), restoreSameDay)

        assertEquals(0, restored)
        assertEquals(0, dao.updateCalls)
        assertTrue(scheduler.scheduledReminders.isEmpty())
        assertTrue(scheduler.dailyResetCalls.isEmpty())
        assertEquals(0, widgetRefreshes)
    }

    @Test
    fun deletePermanentlyRemovesActiveReminderWithoutArchivingIt() = runTest {
        val audio = File.createTempFile("saynudge_delete_forever_", ".wav").apply { writeBytes(ByteArray(64) { 3 }) }
        try {
            val dao = InMemoryReminderDao()
            dao.insert(sampleReminder(id = 1L, title = "Cancelled thought", audioFilePath = audio.absolutePath, calendarEventId = 501L))
            dao.insert(sampleReminder(id = 2L, title = "Keep me"))
            val scheduler = RecordingScheduler()
            val calendar = FakeCalendarEventSync()
            var widgetRefreshes = 0
            val repository = ReminderRepository(
                dao = dao,
                settingsRepository = FakeSettingsProvider(AppSettings()),
                scheduler = scheduler,
                calendarSyncManager = calendar,
                onRemindersChanged = { widgetRefreshes++ }
            )

            repository.deletePermanently(1L)

            assertNull(dao.getById(1L))
            assertTrue("Must not be archived", dao.getAllBinned().isEmpty())
            assertEquals(listOf(2L), dao.getAllActive().map { it.id })
            assertEquals(listOf(1L), scheduler.cancelledIds)
            assertEquals(listOf(501L), calendar.deletedEventIds)
            assertTrue("Audio file must be removed", !audio.exists())
            assertEquals(1, widgetRefreshes)
        } finally {
            audio.delete()
        }
    }

    @Test
    fun deletePermanentlyStillDeletesWhenCalendarDeleteThrows() = runTest {
        val dao = InMemoryReminderDao()
        dao.insert(sampleReminder(id = 1L, title = "Synced", calendarEventId = 77L))
        val scheduler = RecordingScheduler()
        val repository = ReminderRepository(
            dao = dao,
            settingsRepository = FakeSettingsProvider(AppSettings()),
            scheduler = scheduler,
            calendarSyncManager = FakeCalendarEventSync(throwOnDelete = SecurityException("revoked"))
        )

        repository.deletePermanently(1L)

        assertNull(dao.getById(1L))
        assertEquals(listOf(1L), scheduler.cancelledIds)
    }

    @Test
    fun clearAllAndUndoPerformZeroNetworkRequestsInOfflineMode() = runTest {
        val offlineGate = OfflineModeGate(initialOffline = true)
        val dao = InMemoryReminderDao()
        dao.insert(sampleReminder(id = 1L, title = "Offline task 1"))
        dao.insert(sampleReminder(id = 2L, title = "Offline task 2"))

        val repository = ReminderRepository(
            dao = dao,
            settingsRepository = FakeSettingsProvider(AppSettings(offlineMode = true)),
            scheduler = RecordingScheduler(),
            calendarSyncManager = FakeCalendarEventSync()
        )

        val batch = repository.moveAllActiveToBin(clearTime)
        val restored = repository.restoreBatchFromBin(batch, restoreSameDay)

        assertEquals(2, batch.size)
        assertEquals(2, restored)
        assertTrue(offlineGate.isOffline())
        assertEquals(0, offlineGate.blockedCount())
    }

    @Test
    fun undoMoveToBinPutsBackTheExactRowAndRearmsItsAlarm() = runTest {
        val dao = InMemoryReminderDao()
        val original = sampleReminder(id = 5L, title = "Call mom")
        dao.insert(original)
        val scheduler = RecordingScheduler()
        val repository = ReminderRepository(
            dao = dao,
            settingsRepository = FakeSettingsProvider(AppSettings()),
            scheduler = scheduler,
            calendarSyncManager = FakeCalendarEventSync(),
            onRemindersChanged = {}
        )

        val before = repository.moveToBin(5L, clearTime)
        assertEquals(original, before)
        assertEquals(ReminderStatus.BINNED, dao.getById(5L)?.status)

        assertTrue(repository.undoMoveToBin(before!!))
        assertEquals(original, dao.getById(5L))
        assertEquals(listOf(original), scheduler.scheduledReminders)
    }

    @Test
    fun undoMoveToBinIsNoOpWhenTheReminderIsNoLongerSettled() = runTest {
        val dao = InMemoryReminderDao()
        val original = sampleReminder(id = 6L, title = "Water plants")
        dao.insert(original)
        val repository = ReminderRepository(
            dao = dao,
            settingsRepository = FakeSettingsProvider(AppSettings()),
            scheduler = RecordingScheduler(),
            calendarSyncManager = FakeCalendarEventSync(),
            onRemindersChanged = {}
        )

        val before = repository.moveToBin(6L, clearTime)!!
        repository.restoreFromBin(6L, restoreSameDay)
        val restored = dao.getById(6L)

        assertEquals(false, repository.undoMoveToBin(before))
        assertEquals(restored, dao.getById(6L))
    }

    private fun sampleReminder(
        id: Long,
        title: String,
        rawTranscript: String = title,
        audioFilePath: String = "/tmp/voice_$id.wav",
        audioDurationMs: Long = 2_000L,
        createdAtMillis: Long = clearTime.minusHours(1).toInstant().toEpochMilli(),
        scheduledDateIso: String? = "2026-12-08",
        notifyAtMillis: Long? = clearTime.plusHours(2).toInstant().toEpochMilli(),
        expiresAtMillis: Long = clearTime.plusHours(13).toInstant().toEpochMilli(),
        status: ReminderStatus = ReminderStatus.ACTIVE,
        binnedAtMillis: Long? = null,
        purgeAtMillis: Long? = null,
        calendarEventId: Long? = null,
        transcriptionEngine: String = "on-device",
        hasExplicitDate: Boolean = false
    ): ReminderEntity = ReminderEntity(
        id = id,
        title = title,
        rawTranscript = rawTranscript,
        audioFilePath = audioFilePath,
        audioDurationMs = audioDurationMs,
        createdAtMillis = createdAtMillis,
        scheduledDateIso = scheduledDateIso,
        notifyAtMillis = notifyAtMillis,
        expiresAtMillis = expiresAtMillis,
        status = status,
        binnedAtMillis = binnedAtMillis,
        purgeAtMillis = purgeAtMillis,
        calendarEventId = calendarEventId,
        transcriptionEngine = transcriptionEngine,
        hasExplicitDate = hasExplicitDate
    )
}

internal class InMemoryReminderDao : ReminderDao {
    private val pending = mutableMapOf<Long, PendingCalendarDelete>()
    override suspend fun queueDelete(pending: PendingCalendarDelete) { this.pending[pending.eventId] = pending }
    override suspend fun pendingDeletes() = pending.values.toList()
    override suspend fun finishDelete(eventId: Long) { pending.remove(eventId) }

    private val rows = LinkedHashMap<Long, ReminderEntity>()
    private val state = MutableStateFlow<List<ReminderEntity>>(emptyList())
    private var nextId = 1L
    var updateCalls: Int = 0
        private set

    override fun observeByStatus(status: ReminderStatus): Flow<List<ReminderEntity>> =
        state.map { list ->
            list.filter { it.status == status }
                .sortedWith(
                    compareBy<ReminderEntity> { it.notifyAtMillis ?: it.expiresAtMillis }
                        .thenByDescending { it.createdAtMillis }
                )
        }

    override suspend fun getById(id: Long): ReminderEntity? = rows[id]

    override suspend fun getAllActive(): List<ReminderEntity> =
        rows.values.filter { it.status == ReminderStatus.ACTIVE }

    override suspend fun findExpiredActive(nowMillis: Long): List<ReminderEntity> =
        rows.values.filter { it.status == ReminderStatus.ACTIVE && it.expiresAtMillis <= nowMillis }

    override suspend fun findPurgeableBinned(nowMillis: Long): List<ReminderEntity> =
        rows.values.filter {
            it.status == ReminderStatus.BINNED && it.purgeAtMillis != null && it.purgeAtMillis <= nowMillis
        }

    override suspend fun getAllBinned(): List<ReminderEntity> =
        rows.values.filter { it.status == ReminderStatus.BINNED }

    override suspend fun insert(entity: ReminderEntity): Long {
        val assignedId = if (entity.id > 0L) entity.id else nextId++
        if (assignedId >= nextId) nextId = assignedId + 1L
        rows[assignedId] = entity.copy(id = assignedId)
        emitSnapshot()
        return assignedId
    }

    override suspend fun update(entity: ReminderEntity) {
        updateCalls++
        rows[entity.id] = entity
        emitSnapshot()
    }

    override suspend fun deleteById(id: Long) {
        rows.remove(id)
        emitSnapshot()
    }

    override suspend fun deleteByIds(ids: List<Long>) {
        ids.forEach { rows.remove(it) }
        emitSnapshot()
    }

    private fun emitSnapshot() {
        state.value = rows.values.toList()
    }
}

internal class FakeSettingsProvider(var settings: AppSettings) : ReminderSettingsProvider {
    override suspend fun currentSettings(): AppSettings = settings
}

internal class RecordingScheduler : ReminderAlarmScheduler {
    val scheduledReminders = mutableListOf<ReminderEntity>()
    val cancelledIds = mutableListOf<Long>()
    val dailyResetCalls = mutableListOf<Pair<ZonedDateTime, LocalTime>>()

    override fun scheduleReminderAlarm(reminder: ReminderEntity) {
        scheduledReminders.add(reminder)
    }

    override fun cancelReminderAlarm(reminderId: Long) {
        cancelledIds.add(reminderId)
    }

    override fun scheduleNextDailyReset(now: ZonedDateTime, resetTime: LocalTime) {
        dailyResetCalls.add(now to resetTime)
    }

    fun clearRecorded() {
        scheduledReminders.clear()
        cancelledIds.clear()
        dailyResetCalls.clear()
    }
}

internal class FakeCalendarEventSync(
    private val insertResultProvider: (Long, ReminderEntity) -> Long? = { _, _ -> null },
    var throwOnDelete: Throwable? = null,
    private val throwOnInsert: Throwable? = null
) : CalendarEventSync {
    val deletedEventIds = mutableListOf<Long>()
    val insertedCalls = mutableListOf<Pair<Long, Long>>()

    override suspend fun insertReminderEvent(calendarId: Long, reminder: ReminderEntity): Long? {
        insertedCalls.add(calendarId to reminder.id)
        throwOnInsert?.let { throw it }
        return insertResultProvider(calendarId, reminder)
    }

    var state: EventState? = null
    override suspend fun inspect(reminder: ReminderEntity) = state
    override suspend fun updateEvent(reminder: ReminderEntity, migrating: Boolean) = Unit

    override suspend fun deleteCalendarEvent(eventId: Long, calendarId: Long?): Boolean {
        deletedEventIds.add(eventId)
        throwOnDelete?.let { throw it }
        return true
    }
}
