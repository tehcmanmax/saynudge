package dev.tehcmanmax.saynudge.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import dev.tehcmanmax.saynudge.domain.ReminderStatus

@Entity(tableName = "voice_reminders")
data class ReminderEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val title: String,
    val rawTranscript: String,
    val audioFilePath: String,
    val audioDurationMs: Long,
    val createdAtMillis: Long,
    val scheduledDateIso: String? = null,
    val notifyAtMillis: Long? = null,
    val expiresAtMillis: Long,
    val status: ReminderStatus = ReminderStatus.ACTIVE,
    val binnedAtMillis: Long? = null,
    val purgeAtMillis: Long? = null,
    val calendarEventId: Long? = null,
    val calendarId: Long? = null,
    val transcriptionEngine: String = "on-device",
    val hasExplicitDate: Boolean = false
)

@Entity(tableName = "pending_calendar_deletes")
data class PendingCalendarDelete(@PrimaryKey val eventId: Long, val calendarId: Long?)
