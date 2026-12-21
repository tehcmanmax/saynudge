package dev.tehcmanmax.saynudge.data.repository

import dev.tehcmanmax.saynudge.calendar.CalendarEventSync
import dev.tehcmanmax.saynudge.calendar.EventState
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import dev.tehcmanmax.saynudge.data.db.ReminderDao
import dev.tehcmanmax.saynudge.data.db.PendingCalendarDelete
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.data.prefs.ReminderSettingsProvider
import dev.tehcmanmax.saynudge.domain.ReminderLifecyclePolicy
import dev.tehcmanmax.saynudge.domain.ReminderStatus
import dev.tehcmanmax.saynudge.domain.TranscriptionResult
import dev.tehcmanmax.saynudge.reminders.ReminderAlarmScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

data class LifecycleSweepReport(
    val movedToBinCount: Int,
    val permanentlyPurgedCount: Int
)

data class ClearedReminderSnapshot(
    val reminderId: Long,
    val hadSyncedCalendarEvent: Boolean
)

class ReminderRepository(
    private val dao: ReminderDao,
    private val settingsRepository: ReminderSettingsProvider,
    private val scheduler: ReminderAlarmScheduler,
    private val calendarSyncManager: CalendarEventSync,
    private val onRemindersChanged: () -> Unit = {}
) {
    // Serialize provider callbacks with edits, settlement and undo.
    private val mutations = Mutex()

    val activeReminders: Flow<List<ReminderEntity>> = dao.observeByStatus(ReminderStatus.ACTIVE)
    val binnedReminders: Flow<List<ReminderEntity>> = dao.observeByStatus(ReminderStatus.BINNED)

    suspend fun getById(id: Long): ReminderEntity? = dao.getById(id)

    suspend fun createFromTranscription(
        audioFile: File,
        durationMs: Long,
        transcription: TranscriptionResult,
        createdAt: ZonedDateTime = ZonedDateTime.now()
    ): ReminderEntity = mutations.withLock {
        val settings = settingsRepository.currentSettings()
        val resetTime = settings.resetTime

        val notifyAt = ReminderLifecyclePolicy.computeNotifyAt(
            createdAt = createdAt,
            scheduledDate = transcription.scheduledDate,
            scheduledTime = transcription.scheduledTime,
            resetTime = resetTime
        )
        val effectiveDate = notifyAt?.toLocalDate() ?: transcription.scheduledDate
        val expiresAt = ReminderLifecyclePolicy.computeExpiresAt(
            createdAt = createdAt,
            scheduledDate = if (transcription.hasExplicitDate) effectiveDate else null,
            notifyAt = notifyAt,
            resetTime = resetTime
        )

        val draft = ReminderEntity(
            title = transcription.reminderTitle.ifBlank { "Voice reminder" },
            rawTranscript = transcription.rawTranscript,
            audioFilePath = audioFile.absolutePath,
            audioDurationMs = durationMs,
            createdAtMillis = createdAt.toInstant().toEpochMilli(),
            scheduledDateIso = effectiveDate?.toString(),
            notifyAtMillis = notifyAt?.toInstant()?.toEpochMilli(),
            expiresAtMillis = expiresAt.toInstant().toEpochMilli(),
            status = ReminderStatus.ACTIVE,
            transcriptionEngine = transcription.engineLabel,
            hasExplicitDate = transcription.hasExplicitDate
        )

        val insertedId = dao.insert(draft)
        var saved = draft.copy(id = insertedId)

        if (settings.calendarSyncEnabled && settings.selectedCalendarId != null) {
            val eventId = calendarSyncManager.insertReminderEvent(
                calendarId = settings.selectedCalendarId,
                reminder = saved
            )
            if (eventId != null) {
                saved = saved.copy(calendarEventId = eventId, calendarId = settings.selectedCalendarId)
                dao.update(saved)
            }
        }

        scheduler.scheduleReminderAlarm(saved)
        scheduler.scheduleNextDailyReset(createdAt, resetTime)
        onRemindersChanged()
        return@withLock saved
    }

    suspend fun updateReminderDetails(
        reminderId: Long,
        newTitle: String,
        newDate: LocalDate?,
        newTime: LocalTime?,
        now: ZonedDateTime = ZonedDateTime.now()
    ): ReminderEntity? = mutations.withLock {
        val existing = dao.getById(reminderId) ?: return@withLock null
        val resetTime = settingsRepository.currentSettings().resetTime
        val notifyAt = ReminderLifecyclePolicy.computeNotifyAt(
            createdAt = now,
            scheduledDate = newDate,
            scheduledTime = newTime,
            resetTime = resetTime
        )
        val effectiveDate = notifyAt?.toLocalDate() ?: newDate
        val expiresAt = ReminderLifecyclePolicy.computeExpiresAt(
            createdAt = now,
            scheduledDate = newDate,
            notifyAt = notifyAt,
            resetTime = resetTime
        )

        val updated = existing.copy(
            title = newTitle.trim().ifBlank { existing.title },
            scheduledDateIso = effectiveDate?.toString(),
            notifyAtMillis = notifyAt?.toInstant()?.toEpochMilli(),
            expiresAtMillis = expiresAt.toInstant().toEpochMilli(),
            hasExplicitDate = newDate != null
        )
        dao.update(updated)
        if (updated.calendarEventId != null && settingsRepository.currentSettings().calendarSyncEnabled) {
            runBestEffort { calendarSyncManager.updateEvent(updated) }
        }
        scheduler.cancelReminderAlarm(updated.id)
        if (updated.status == ReminderStatus.ACTIVE) {
            scheduler.scheduleReminderAlarm(updated)
        }
        onRemindersChanged()
        return@withLock updated
    }

    /**
     * Recomputes expiry times for all currently active reminders when the user customizes
     * their daily reset time, and reschedules the next daily reset alarm.
     */
    suspend fun applyNewResetTime(
        newResetTime: LocalTime,
        now: ZonedDateTime = ZonedDateTime.now()
    ) = mutations.withLock {
        val active = dao.getAllActive()
        active.forEach { entity ->
            val createdZoned = ReminderLifecyclePolicy.toZonedDateTime(entity.createdAtMillis, now.zone)
            val notifyZoned = entity.notifyAtMillis?.let {
                ReminderLifecyclePolicy.toZonedDateTime(it, now.zone)
            }
            val scheduledDate = if (entity.hasExplicitDate) {
                ReminderLifecyclePolicy.parseLocalDateOrNull(entity.scheduledDateIso)
            } else {
                null
            }
            val newExpires = ReminderLifecyclePolicy.computeExpiresAt(
                createdAt = if (scheduledDate == null) now else createdZoned,
                scheduledDate = scheduledDate,
                notifyAt = notifyZoned,
                resetTime = newResetTime
            )
            dao.update(entity.copy(expiresAtMillis = newExpires.toInstant().toEpochMilli()))
        }
        scheduler.scheduleNextDailyReset(now, newResetTime)
        onRemindersChanged()
    }

    suspend fun snoozeReminder(
        reminderId: Long,
        minutes: Long = 15L,
        now: ZonedDateTime = ZonedDateTime.now()
    ) = mutations.withLock {
        val existing = dao.getById(reminderId) ?: return@withLock
        val resetTime = settingsRepository.currentSettings().resetTime
        if (existing.status != ReminderStatus.ACTIVE) return@withLock
        val nextNotify = now.plusMinutes(minutes)
        val expiresAt = ReminderLifecyclePolicy.computeExpiresAt(
            createdAt = now,
            scheduledDate = ReminderLifecyclePolicy.parseLocalDateOrNull(existing.scheduledDateIso),
            notifyAt = nextNotify,
            resetTime = resetTime
        )
        val updated = existing.copy(
            status = ReminderStatus.ACTIVE,
            notifyAtMillis = nextNotify.toInstant().toEpochMilli(),
            expiresAtMillis = maxOf(existing.expiresAtMillis, expiresAt.toInstant().toEpochMilli()),
            binnedAtMillis = null,
            purgeAtMillis = null
        )
        dao.update(updated)
        if (updated.calendarEventId != null && settingsRepository.currentSettings().calendarSyncEnabled) {
            runBestEffort { calendarSyncManager.updateEvent(updated) }
        }
        scheduler.scheduleReminderAlarm(updated)
        onRemindersChanged()
    }

    suspend fun reconcileCalendar(now: ZonedDateTime = ZonedDateTime.now()) = mutations.withLock {
        if (!settingsRepository.currentSettings().calendarSyncEnabled) return@withLock
        for (pending in dao.pendingDeletes()) {
            if (tryDelete(pending)) dao.finishDelete(pending.eventId)
        }
        for (row in dao.getAllBinned()) {
            if (row.calendarEventId != null) removeEvent(row)
        }
        for (row in dao.getAllActive()) {
            if (row.calendarEventId != null) reconcileActiveEvent(row, now)
        }
    }

    private suspend fun reconcileActiveEvent(row: ReminderEntity, now: ZonedDateTime) {
        when (val state = runBestEffortOrNull { calendarSyncManager.inspect(row) }) {
            EventState.Deleted -> {
                settle(row, now, deleteEvent = false)
                onRemindersChanged()
            }
            is EventState.Present -> {
                if (row.calendarId != null) return
                val linked = row.copy(calendarId = state.calendarId)
                runBestEffort {
                    if (state.timed) calendarSyncManager.updateEvent(linked, migrating = true)
                    dao.update(linked)
                }
            }
            null -> Unit
        }
    }

    private suspend fun settle(row: ReminderEntity, now: ZonedDateTime, deleteEvent: Boolean = true) {
        val settled = row.copy(
            status = ReminderStatus.BINNED,
            binnedAtMillis = now.toInstant().toEpochMilli(),
            purgeAtMillis = ReminderLifecyclePolicy.computePurgeAt(now).toInstant().toEpochMilli(),
            calendarEventId = if (deleteEvent) row.calendarEventId else null
        )
        dao.update(settled)
        scheduler.cancelReminderAlarm(row.id)
        if (settled.calendarEventId != null && settingsRepository.currentSettings().calendarSyncEnabled) {
            removeEvent(settled)
        }
    }

    // Keep the link until the provider accepts the delete. Undo can reuse a pending link.
    private suspend fun removeEvent(row: ReminderEntity) {
        val id = row.calendarEventId ?: return
        runBestEffort {
            if (calendarSyncManager.deleteCalendarEvent(id, row.calendarId)) {
                dao.update(row.copy(calendarEventId = null))
            }
        }
    }

    private suspend fun relink(row: ReminderEntity, wasLinked: Boolean): ReminderEntity {
        val detached = row.copy(calendarEventId = null, calendarId = null)
        if (!wasLinked) return detached
        val settings = settingsRepository.currentSettings()
        val calendar = settings.selectedCalendarId ?: return detached
        if (!settings.calendarSyncEnabled || (row.calendarId != null && row.calendarId != calendar)) return detached
        val id = runBestEffortOrNull { calendarSyncManager.insertReminderEvent(calendar, detached) }
            ?: return detached
        return detached.copy(calendarEventId = id, calendarId = calendar)
    }

    /** Archives one reminder and returns the row as it was before, so the caller can undo it. */
    suspend fun moveToBin(
        reminderId: Long,
        now: ZonedDateTime = ZonedDateTime.now()
    ): ReminderEntity? = mutations.withLock {
        val existing = dao.getById(reminderId) ?: return@withLock null
        if (existing.status != ReminderStatus.ACTIVE) return@withLock null
        settle(existing, now)
        onRemindersChanged()
        return@withLock existing
    }

    /**
     * Undoes [moveToBin]: puts back the row exactly as [before] held it and re-arms its alarm.
     * Does nothing if the reminder was restored, edited back to active or deleted in the meantime.
     */
    suspend fun undoMoveToBin(before: ReminderEntity): Boolean = mutations.withLock {
        val current = dao.getById(before.id) ?: return@withLock false
        if (current.status != ReminderStatus.BINNED) return@withLock false
        val restored = if (current.calendarEventId != null) before else relink(before, before.calendarEventId != null)
        dao.update(restored)
        scheduler.scheduleReminderAlarm(restored)
        onRemindersChanged()
        return@withLock true
    }

    data class RestoreSnapshot(val settled: ReminderEntity, val active: ReminderEntity)

    suspend fun restoreFromBin(
        reminderId: Long,
        now: ZonedDateTime = ZonedDateTime.now()
    ): RestoreSnapshot? = mutations.withLock {
        val existing = dao.getById(reminderId) ?: return@withLock null
        val resetTime = settingsRepository.currentSettings().resetTime
        val restoredExpiresAt = ReminderLifecyclePolicy.computeRestoredExpiresAt(
            now = now,
            originalExpiresAtMillis = existing.expiresAtMillis,
            resetTime = resetTime
        )
        if (existing.status != ReminderStatus.BINNED) return@withLock null
        val active = existing.copy(
            status = ReminderStatus.ACTIVE,
            expiresAtMillis = restoredExpiresAt.toInstant().toEpochMilli(),
            binnedAtMillis = null,
            purgeAtMillis = null
        )
        val updated = if (existing.calendarEventId != null) active else relink(active, existing.calendarId != null)
        dao.update(updated)
        scheduler.scheduleReminderAlarm(updated)
        scheduler.scheduleNextDailyReset(now, resetTime)
        onRemindersChanged()
        RestoreSnapshot(existing, updated)
    }

    suspend fun undoRestore(snapshot: RestoreSnapshot): Boolean = mutations.withLock {
        if (dao.getById(snapshot.active.id) != snapshot.active) return@withLock false
        val settled = snapshot.settled.copy(calendarEventId = snapshot.active.calendarEventId)
        dao.update(settled)
        scheduler.cancelReminderAlarm(settled.id)
        // Only remove an event created by this restore. Keep its ID for retry if deletion fails.
        if (snapshot.settled.calendarEventId == null && settled.calendarEventId != null) {
            removeEvent(settled)
        }
        onRemindersChanged()
        true
    }

    suspend fun moveAllActiveToBin(
        now: ZonedDateTime = ZonedDateTime.now()
    ): List<ClearedReminderSnapshot> = mutations.withLock {
        val active = dao.getAllActive()
        if (active.isEmpty()) return@withLock emptyList()

        val clearedSnapshots = ArrayList<ClearedReminderSnapshot>(active.size)

        active.forEach { entity ->
            val hadSyncedCalendarEvent = entity.calendarEventId != null
            settle(entity, now)
            clearedSnapshots.add(
                ClearedReminderSnapshot(
                    reminderId = entity.id,
                    hadSyncedCalendarEvent = hadSyncedCalendarEvent
                )
            )
        }

        onRemindersChanged()
        return@withLock clearedSnapshots
    }

    suspend fun restoreBatchFromBin(
        batch: List<ClearedReminderSnapshot>,
        now: ZonedDateTime = ZonedDateTime.now()
    ): Int = mutations.withLock {
        if (batch.isEmpty()) return@withLock 0

        val settings = settingsRepository.currentSettings()
        val resetTime = settings.resetTime
        var restoredCount = 0

        batch.distinctBy { it.reminderId }.forEach { snapshot ->
            val existing = dao.getById(snapshot.reminderId) ?: return@forEach
            if (existing.status != ReminderStatus.BINNED) return@forEach

            val restoredExpiresAt = ReminderLifecyclePolicy.computeRestoredExpiresAt(
                now = now,
                originalExpiresAtMillis = existing.expiresAtMillis,
                resetTime = resetTime
            )
            val active = existing.copy(
                status = ReminderStatus.ACTIVE,
                expiresAtMillis = restoredExpiresAt.toInstant().toEpochMilli(),
                binnedAtMillis = null,
                purgeAtMillis = null
            )

            val restored = if (active.calendarEventId != null) active else relink(active, snapshot.hadSyncedCalendarEvent)
            dao.update(restored)
            scheduler.scheduleReminderAlarm(restored)
            restoredCount++
        }

        if (restoredCount > 0) {
            scheduler.scheduleNextDailyReset(now, resetTime)
            onRemindersChanged()
        }
        return@withLock restoredCount
    }

    private suspend fun tryDelete(pending: PendingCalendarDelete) = runBestEffortOrNull {
        calendarSyncManager.deleteCalendarEvent(pending.eventId, pending.calendarId)
    } == true

    private suspend fun purge(rows: List<ReminderEntity>) {
        dao.purge(rows)
        rows.forEach { row ->
            deleteAudioFileQuietly(row.audioFilePath)
            val id = row.calendarEventId ?: return@forEach
            if (tryDelete(PendingCalendarDelete(id, row.calendarId))) dao.finishDelete(id)
        }
    }

    suspend fun deletePermanently(reminderId: Long) = mutations.withLock {
        val existing = dao.getById(reminderId) ?: return@withLock
        scheduler.cancelReminderAlarm(existing.id)
        purge(listOf(existing))
        onRemindersChanged()
    }

    suspend fun emptyBin(): Int = mutations.withLock {
        val binned = dao.getAllBinned()
        if (binned.isEmpty()) return@withLock 0
        purge(binned)
        onRemindersChanged()
        return@withLock binned.size
    }

    suspend fun runLifecycleSweep(
        now: ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault())
    ): LifecycleSweepReport = mutations.withLock {
        val nowMillis = now.toInstant().toEpochMilli()
        val resetTime = settingsRepository.currentSettings().resetTime

        val expired = dao.findExpiredActive(nowMillis)
        expired.forEach { settle(it, now) }

        val purgeable = dao.findPurgeableBinned(nowMillis)
        if (purgeable.isNotEmpty()) purge(purgeable)

        scheduler.scheduleNextDailyReset(now, resetTime)
        if (expired.isNotEmpty() || purgeable.isNotEmpty()) {
            onRemindersChanged()
        }
        return@withLock LifecycleSweepReport(
            movedToBinCount = expired.size,
            permanentlyPurgedCount = purgeable.size
        )
    }

    suspend fun rescheduleAllActiveAlarms() {
        val now = ZonedDateTime.now()
        val resetTime = settingsRepository.currentSettings().resetTime
        runLifecycleSweep(now)
        dao.getAllActive().forEach { reminder ->
            scheduler.scheduleReminderAlarm(reminder)
        }
        scheduler.scheduleNextDailyReset(now, resetTime)
    }

    private suspend fun deleteAudioFileQuietly(path: String) = withContext(Dispatchers.IO) {
        if (path.isNotBlank()) {
            runCatching { File(path).delete() }
        }
    }

    private suspend inline fun runBestEffort(block: suspend () -> Unit) {
        try {
            block()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            // Best-effort side effect (e.g., revoked calendar permission or provider failure).
        }
    }

    private suspend inline fun <T> runBestEffortOrNull(block: suspend () -> T?): T? {
        return try {
            block()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            null
        }
    }
}
