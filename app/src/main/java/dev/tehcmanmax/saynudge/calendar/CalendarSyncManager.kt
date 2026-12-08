package dev.tehcmanmax.saynudge.calendar

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.DeviceCalendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.TimeZone

/**
 * Strictly opt-in Calendar & DAVx5 synchronization manager.
 * Uses Android's native [CalendarContract] Content Provider so events created here
 * synchronize seamlessly through DAVx5 (CalDAV) to Nextcloud, Radicale, Baikal,
 * Fastmail, or any CalDAV server without requiring Saynudge to store server passwords.
 */
interface CalendarEventSync {
    suspend fun insertReminderEvent(calendarId: Long, reminder: ReminderEntity): Long?
    suspend fun deleteCalendarEvent(eventId: Long)
}

class CalendarSyncManager(private val context: Context) : CalendarEventSync {

    companion object {
        private val DAVX5_ACCOUNT_MARKERS = listOf(
            "davdroid",
            "davx5",
            "bitfire",
            "caldav"
        )

        fun isDavx5AccountType(accountType: String): Boolean {
            val lower = accountType.lowercase()
            return DAVX5_ACCOUNT_MARKERS.any { lower.contains(it) }
        }
    }

    fun hasCalendarPermissions(): Boolean {
        val read = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CALENDAR
        ) == PackageManager.PERMISSION_GRANTED
        val write = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_CALENDAR
        ) == PackageManager.PERMISSION_GRANTED
        return read && write
    }

    suspend fun loadWritableCalendars(): List<DeviceCalendar> = withContext(Dispatchers.IO) {
        if (!hasCalendarPermissions()) return@withContext emptyList()

        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.ACCOUNT_TYPE,
            CalendarContract.Calendars.CALENDAR_COLOR,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL
        )

        val selection = "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?"
        val selectionArgs = arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString())

        val results = mutableListOf<DeviceCalendar>()
        runCatching {
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${CalendarContract.Calendars.CALENDAR_DISPLAY_NAME} ASC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(CalendarContract.Calendars._ID)
                val nameIdx = cursor.getColumnIndexOrThrow(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)
                val accNameIdx = cursor.getColumnIndexOrThrow(CalendarContract.Calendars.ACCOUNT_NAME)
                val accTypeIdx = cursor.getColumnIndexOrThrow(CalendarContract.Calendars.ACCOUNT_TYPE)
                val colorIdx = cursor.getColumnIndexOrThrow(CalendarContract.Calendars.CALENDAR_COLOR)

                while (cursor.moveToNext()) {
                    val accountType = cursor.getString(accTypeIdx).orEmpty()
                    results.add(
                        DeviceCalendar(
                            id = cursor.getLong(idIdx),
                            displayName = cursor.getString(nameIdx).orEmpty().ifBlank { "Calendar" },
                            accountName = cursor.getString(accNameIdx).orEmpty(),
                            accountType = accountType,
                            isDavx5 = isDavx5AccountType(accountType),
                            color = cursor.getInt(colorIdx)
                        )
                    )
                }
            }
        }
        // Highlight DAVx5 / CalDAV calendars at the top of the list
        results.sortedWith(compareByDescending<DeviceCalendar> { it.isDavx5 }.thenBy { it.displayName })
    }

    override suspend fun insertReminderEvent(
        calendarId: Long,
        reminder: ReminderEntity
    ): Long? = withContext(Dispatchers.IO) {
        if (!hasCalendarPermissions()) return@withContext null

        val startMillis = reminder.notifyAtMillis ?: reminder.createdAtMillis
        val endMillis = startMillis + 30L * 60L * 1000L // 30-minute default block
        val description = buildString {
            appendLine(reminder.rawTranscript.ifBlank { reminder.title })
            appendLine()
            append("Captured with Saynudge")
        }

        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, reminder.title)
            put(CalendarContract.Events.DESCRIPTION, description)
            put(CalendarContract.Events.DTSTART, startMillis)
            put(CalendarContract.Events.DTEND, endMillis)
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            put(CalendarContract.Events.HAS_ALARM, 1)
        }

        runCatching {
            val uri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            val eventId = uri?.let { ContentUris.parseId(it) } ?: return@runCatching null

            val alarmValues = ContentValues().apply {
                put(CalendarContract.Reminders.EVENT_ID, eventId)
                put(CalendarContract.Reminders.MINUTES, 0)
                put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
            }
            context.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, alarmValues)
            eventId
        }.getOrNull()
    }

    override suspend fun deleteCalendarEvent(eventId: Long) {
        withContext(Dispatchers.IO) {
            if (!hasCalendarPermissions()) return@withContext
            runCatching {
                val deleteUri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
                context.contentResolver.delete(deleteUri, null, null)
            }
        }
    }

    /**
     * Generates a standards-compliant RFC 5545 iCalendar (.ics) block for sharing
     * directly with DAVx5, Nextcloud, or any CalDAV client.
     */
    fun buildIcsExport(reminder: ReminderEntity): String {
        val formatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
        val start = Instant.ofEpochMilli(reminder.notifyAtMillis ?: reminder.createdAtMillis)
            .atOffset(ZoneOffset.UTC)
        val end = start.plusMinutes(30)
        val nowUtc = Instant.now().atOffset(ZoneOffset.UTC)

        fun escapeIcs(text: String): String =
            text.replace("\\", "\\\\")
                .replace(";", "\\;")
                .replace(",", "\\,")
                .replace("\n", "\\n")

        return buildString {
            appendLine("BEGIN:VCALENDAR")
            appendLine("VERSION:2.0")
            appendLine("PRODID:-//Saynudge//Voice Reminders//EN")
            appendLine("BEGIN:VEVENT")
            appendLine("UID:saynudge-${reminder.id}@saynudge.local")
            appendLine("DTSTAMP:${formatter.format(nowUtc)}")
            appendLine("DTSTART:${formatter.format(start)}")
            appendLine("DTEND:${formatter.format(end)}")
            appendLine("SUMMARY:${escapeIcs(reminder.title)}")
            appendLine("DESCRIPTION:${escapeIcs(reminder.rawTranscript.ifBlank { reminder.title })}")
            appendLine("BEGIN:VALARM")
            appendLine("ACTION:DISPLAY")
            appendLine("DESCRIPTION:${escapeIcs(reminder.title)}")
            appendLine("TRIGGER:PT0M")
            appendLine("END:VALARM")
            appendLine("END:VEVENT")
            appendLine("END:VCALENDAR")
        }
    }
}
