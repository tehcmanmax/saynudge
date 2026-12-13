package dev.tehcmanmax.saynudge.data.repository

import dev.tehcmanmax.saynudge.calendar.CalendarEventSync
import dev.tehcmanmax.saynudge.data.db.ReminderDao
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
    val activeReminders: Flow<List<ReminderEntity>> = dao.observeByStatus(ReminderStatus.ACTIVE)
    val binnedReminders: Flow<List<ReminderEntity>> = dao.observeByStatus(ReminderStatus.BINNED)

    suspend fun getById(id: Long): ReminderEntity? = dao.getById(id)

    suspend fun createFromTranscription(
        audioFile: File,
        durationMs: Long,
        transcription: TranscriptionResult,
        createdAt: ZonedDateTime = ZonedDateTime.now()
    ): ReminderEntity {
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
                saved = saved.copy(calendarEventId = eventId)
                dao.update(saved)
            }
        }

        scheduler.scheduleReminderAlarm(saved)
        scheduler.scheduleNextDailyReset(createdAt, resetTime)
        onRemindersChanged()
        return saved
    }

    suspend fun updateReminderDetails(
        reminderId: Long,
        newTitle: String,
        newDate: LocalDate?,
        newTime: LocalTime?,
        now: ZonedDateTime = ZonedDateTime.now()
    ): ReminderEntity? {
        val existing = dao.getById(reminderId) ?: return null
        val resetTime = settingsRepository.currentSettings().resetTime
        val notifyAt = ReminderLifecyclePolicy.computeNotifyAt(
            createdAt = now,
            scheduledDate = newDate,
            scheduledTime = newTime,
            resetTime = resetTime
        )
        val expiresAt = ReminderLifecyclePolicy.computeExpiresAt(
            createdAt = now,
            scheduledDate = newDate,
            notifyAt = notifyAt,
            resetTime = resetTime
        )

        val updated = existing.copy(
            title = newTitle.trim().ifBlank { existing.title },
            scheduledDateIso = newDate?.toString(),
            notifyAtMillis = notifyAt?.toInstant()?.toEpochMilli(),
            expiresAtMillis = expiresAt.toInstant().toEpochMilli(),
            hasExplicitDate = newDate != null
        )
        dao.update(updated)
        scheduler.cancelReminderAlarm(updated.id)
        if (updated.status == ReminderStatus.ACTIVE) {
            scheduler.scheduleReminderAlarm(updated)
        }
        onRemindersChanged()
        return updated
    }

    /**
     * Recomputes expiry times for all currently active reminders when the user customizes
     * their daily reset time, and reschedules the next daily reset alarm.
     */
    suspend fun applyNewResetTime(
        newResetTime: LocalTime,
        now: ZonedDateTime = ZonedDateTime.now()
    ) {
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
    ) {
        val existing = dao.getById(reminderId) ?: return
        val resetTime = settingsRepository.currentSettings().resetTime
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
        scheduler.scheduleReminderAlarm(updated)
        onRemindersChanged()
    }

    /** Archives one reminder and returns the row as it was before, so the caller can undo it. */
    suspend fun moveToBin(
        reminderId: Long,
        now: ZonedDateTime = ZonedDateTime.now()
    ): ReminderEntity? {
        val existing = dao.getById(reminderId) ?: return null
        val binnedAt = now.toInstant().toEpochMilli()
        val purgeAt = ReminderLifecyclePolicy.computePurgeAt(now).toInstant().toEpochMilli()
        dao.update(
            existing.copy(
                status = ReminderStatus.BINNED,
                binnedAtMillis = binnedAt,
                purgeAtMillis = purgeAt
            )
        )
        scheduler.cancelReminderAlarm(reminderId)
        onRemindersChanged()
        return existing
    }

    /**
     * Undoes [moveToBin]: puts back the row exactly as [before] held it and re-arms its alarm.
     * Does nothing if the reminder was restored, edited back to active or deleted in the meantime.
     */
    suspend fun undoMoveToBin(before: ReminderEntity): Boolean {
        val current = dao.getById(before.id) ?: return false
        if (current.status != ReminderStatus.BINNED) return false
        dao.update(before)
        scheduler.scheduleReminderAlarm(before)
        onRemindersChanged()
        return true
    }

    suspend fun restoreFromBin(
        reminderId: Long,
        now: ZonedDateTime = ZonedDateTime.now()
    ) {
        val existing = dao.getById(reminderId) ?: return
        val resetTime = settingsRepository.currentSettings().resetTime
        val restoredExpiresAt = ReminderLifecyclePolicy.computeRestoredExpiresAt(
            now = now,
            originalExpiresAtMillis = existing.expiresAtMillis,
            resetTime = resetTime
        )
        val updated = existing.copy(
            status = ReminderStatus.ACTIVE,
            expiresAtMillis = restoredExpiresAt.toInstant().toEpochMilli(),
            binnedAtMillis = null,
            purgeAtMillis = null
        )
        dao.update(updated)
        scheduler.scheduleReminderAlarm(updated)
        scheduler.scheduleNextDailyReset(now, resetTime)
        onRemindersChanged()
    }

    suspend fun moveAllActiveToBin(
        now: ZonedDateTime = ZonedDateTime.now()
    ): List<ClearedReminderSnapshot> {
        val active = dao.getAllActive()
        if (active.isEmpty()) return emptyList()

        val nowMillis = now.toInstant().toEpochMilli()
        val purgeAtMillis = ReminderLifecyclePolicy.computePurgeAt(now).toInstant().toEpochMilli()
        val clearedSnapshots = ArrayList<ClearedReminderSnapshot>(active.size)

        active.forEach { entity ->
            val hadSyncedCalendarEvent = entity.calendarEventId != null
            entity.calendarEventId?.let { eventId ->
                runBestEffort {
                    calendarSyncManager.deleteCalendarEvent(eventId)
                }
            }
            dao.update(
                entity.copy(
                    status = ReminderStatus.BINNED,
                    binnedAtMillis = nowMillis,
                    purgeAtMillis = purgeAtMillis,
                    calendarEventId = null
                )
            )
            scheduler.cancelReminderAlarm(entity.id)
            clearedSnapshots.add(
                ClearedReminderSnapshot(
                    reminderId = entity.id,
                    hadSyncedCalendarEvent = hadSyncedCalendarEvent
                )
            )
        }

        onRemindersChanged()
        return clearedSnapshots
    }

    suspend fun restoreBatchFromBin(
        batch: List<ClearedReminderSnapshot>,
        now: ZonedDateTime = ZonedDateTime.now()
    ): Int {
        if (batch.isEmpty()) return 0

        val settings = settingsRepository.currentSettings()
        val resetTime = settings.resetTime
        val selectedCalendarId = settings.selectedCalendarId
        var restoredCount = 0

        batch.distinctBy { it.reminderId }.forEach { snapshot ->
            val existing = dao.getById(snapshot.reminderId) ?: return@forEach
            if (existing.status != ReminderStatus.BINNED) return@forEach

            val restoredExpiresAt = ReminderLifecyclePolicy.computeRestoredExpiresAt(
                now = now,
                originalExpiresAtMillis = existing.expiresAtMillis,
                resetTime = resetTime
            )
            var restored = existing.copy(
                status = ReminderStatus.ACTIVE,
                expiresAtMillis = restoredExpiresAt.toInstant().toEpochMilli(),
                binnedAtMillis = null,
                purgeAtMillis = null
            )

            if (snapshot.hadSyncedCalendarEvent && settings.calendarSyncEnabled && selectedCalendarId != null) {
                val newEventId = runBestEffortOrNull {
                    calendarSyncManager.insertReminderEvent(
                        calendarId = selectedCalendarId,
                        reminder = restored
                    )
                }
                if (newEventId != null) {
                    restored = restored.copy(calendarEventId = newEventId)
                }
            }

            dao.update(restored)
            scheduler.scheduleReminderAlarm(restored)
            restoredCount++
        }

        if (restoredCount > 0) {
            scheduler.scheduleNextDailyReset(now, resetTime)
            onRemindersChanged()
        }
        return restoredCount
    }

    suspend fun deletePermanently(reminderId: Long) {
        val existing = dao.getById(reminderId) ?: return
        scheduler.cancelReminderAlarm(existing.id)
        deleteAudioFileQuietly(existing.audioFilePath)
        existing.calendarEventId?.let { eventId ->
            runBestEffort { calendarSyncManager.deleteCalendarEvent(eventId) }
        }
        dao.deleteById(existing.id)
        onRemindersChanged()
    }

    suspend fun emptyBin(): Int {
        val binned = dao.getAllBinned()
        if (binned.isEmpty()) return 0
        binned.forEach { entity ->
            deleteAudioFileQuietly(entity.audioFilePath)
            entity.calendarEventId?.let { calendarSyncManager.deleteCalendarEvent(it) }
        }
        dao.deleteByIds(binned.map { it.id })
        onRemindersChanged()
        return binned.size
    }

    suspend fun runLifecycleSweep(
        now: ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault())
    ): LifecycleSweepReport {
        val nowMillis = now.toInstant().toEpochMilli()
        val resetTime = settingsRepository.currentSettings().resetTime

        val expired = dao.findExpiredActive(nowMillis)
        val purgeAtMillis = ReminderLifecyclePolicy.computePurgeAt(now).toInstant().toEpochMilli()
        expired.forEach { entity ->
            dao.update(
                entity.copy(
                    status = ReminderStatus.BINNED,
                    binnedAtMillis = nowMillis,
                    purgeAtMillis = purgeAtMillis
                )
            )
            scheduler.cancelReminderAlarm(entity.id)
        }

        val purgeable = dao.findPurgeableBinned(nowMillis)
        purgeable.forEach { entity ->
            deleteAudioFileQuietly(entity.audioFilePath)
            entity.calendarEventId?.let { calendarSyncManager.deleteCalendarEvent(it) }
        }
        if (purgeable.isNotEmpty()) {
            dao.deleteByIds(purgeable.map { it.id })
        }

        scheduler.scheduleNextDailyReset(now, resetTime)
        if (expired.isNotEmpty() || purgeable.isNotEmpty()) {
            onRemindersChanged()
        }
        return LifecycleSweepReport(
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
