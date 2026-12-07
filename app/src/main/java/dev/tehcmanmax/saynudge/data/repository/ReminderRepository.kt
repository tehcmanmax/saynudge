package dev.tehcmanmax.saynudge.data.repository

import dev.tehcmanmax.saynudge.calendar.CalendarSyncManager
import dev.tehcmanmax.saynudge.data.db.ReminderDao
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.data.prefs.SettingsRepository
import dev.tehcmanmax.saynudge.domain.ReminderLifecyclePolicy
import dev.tehcmanmax.saynudge.domain.ReminderStatus
import dev.tehcmanmax.saynudge.domain.TranscriptionResult
import dev.tehcmanmax.saynudge.reminders.ReminderScheduler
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

class ReminderRepository(
    private val dao: ReminderDao,
    private val settingsRepository: SettingsRepository,
    private val scheduler: ReminderScheduler,
    private val calendarSyncManager: CalendarSyncManager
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
        val notifyAt = ReminderLifecyclePolicy.computeNotifyAt(
            createdAt = createdAt,
            scheduledDate = transcription.scheduledDate,
            scheduledTime = transcription.scheduledTime
        )
        val effectiveDate = transcription.scheduledDate
            ?: notifyAt?.let { ReminderLifecyclePolicy.logicalDayOf(it) }
        val expiresAt = ReminderLifecyclePolicy.computeExpiresAt(
            createdAt = createdAt,
            scheduledDate = if (transcription.hasExplicitDate) effectiveDate else null,
            notifyAt = notifyAt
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

        // Optional Calendar / DAVx5 synchronization (strictly opt-in)
        val settings = settingsRepository.currentSettings()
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
        scheduler.scheduleNext4AmReset(createdAt)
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
        val createdZoned = ReminderLifecyclePolicy.toZonedDateTime(existing.createdAtMillis, now.zone)
        val notifyAt = ReminderLifecyclePolicy.computeNotifyAt(
            createdAt = createdZoned,
            scheduledDate = newDate,
            scheduledTime = newTime
        )
        val expiresAt = ReminderLifecyclePolicy.computeExpiresAt(
            createdAt = now,
            scheduledDate = newDate,
            notifyAt = notifyAt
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
        return updated
    }

    suspend fun snoozeReminder(
        reminderId: Long,
        minutes: Long = 15L,
        now: ZonedDateTime = ZonedDateTime.now()
    ) {
        val existing = dao.getById(reminderId) ?: return
        val nextNotify = now.plusMinutes(minutes)
        val expiresAt = ReminderLifecyclePolicy.computeExpiresAt(
            createdAt = now,
            scheduledDate = ReminderLifecyclePolicy.parseLocalDateOrNull(existing.scheduledDateIso),
            notifyAt = nextNotify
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
    }

    suspend fun moveToBin(
        reminderId: Long,
        now: ZonedDateTime = ZonedDateTime.now()
    ) {
        val existing = dao.getById(reminderId) ?: return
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
    }

    suspend fun restoreFromBin(
        reminderId: Long,
        now: ZonedDateTime = ZonedDateTime.now()
    ) {
        val existing = dao.getById(reminderId) ?: return
        val restoredExpiresAt = ReminderLifecyclePolicy.computeRestoredExpiresAt(
            now = now,
            originalExpiresAtMillis = existing.expiresAtMillis
        )
        val updated = existing.copy(
            status = ReminderStatus.ACTIVE,
            expiresAtMillis = restoredExpiresAt.toInstant().toEpochMilli(),
            binnedAtMillis = null,
            purgeAtMillis = null
        )
        dao.update(updated)
        scheduler.scheduleReminderAlarm(updated)
        scheduler.scheduleNext4AmReset(now)
    }

    suspend fun deletePermanently(reminderId: Long) {
        val existing = dao.getById(reminderId) ?: return
        deleteAudioFileQuietly(existing.audioFilePath)
        existing.calendarEventId?.let { calendarSyncManager.deleteCalendarEvent(it) }
        scheduler.cancelReminderAlarm(existing.id)
        dao.deleteById(existing.id)
    }

    suspend fun emptyBin(): Int {
        val binned = dao.getAllBinned()
        if (binned.isEmpty()) return 0
        binned.forEach { entity ->
            deleteAudioFileQuietly(entity.audioFilePath)
            entity.calendarEventId?.let { calendarSyncManager.deleteCalendarEvent(it) }
        }
        dao.deleteByIds(binned.map { it.id })
        return binned.size
    }

    /**
     * Executes the 04:00 AM daily reset + 30-day permanent Bin purge sweep:
     * 1. Moves all expired ACTIVE reminders (text + voice audio) into the BIN with a 30-day retention clock.
     * 2. Permanently removes BINNED reminders past 30 days and deletes their local audio files from disk.
     */
    suspend fun runLifecycleSweep(
        now: ZonedDateTime = ZonedDateTime.now(ZoneId.systemDefault())
    ): LifecycleSweepReport {
        val nowMillis = now.toInstant().toEpochMilli()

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

        scheduler.scheduleNext4AmReset(now)
        return LifecycleSweepReport(
            movedToBinCount = expired.size,
            permanentlyPurgedCount = purgeable.size
        )
    }

    suspend fun rescheduleAllActiveAlarms() {
        val now = ZonedDateTime.now()
        runLifecycleSweep(now)
        dao.getAllActive().forEach { reminder ->
            scheduler.scheduleReminderAlarm(reminder)
        }
        scheduler.scheduleNext4AmReset(now)
    }

    private suspend fun deleteAudioFileQuietly(path: String) = withContext(Dispatchers.IO) {
        if (path.isNotBlank()) {
            runCatching { File(path).delete() }
        }
    }
}
