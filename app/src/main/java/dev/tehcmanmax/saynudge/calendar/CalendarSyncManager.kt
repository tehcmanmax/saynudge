package dev.tehcmanmax.saynudge.calendar

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.database.Cursor
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Reminders
import androidx.core.content.ContextCompat
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.DeviceCalendar
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext

/**
 * Strictly opt-in Calendar & DAVx5 synchronization manager.
 * Uses Android's native [CalendarContract] Content Provider so events created here
 * synchronize seamlessly through DAVx5 (CalDAV) to Nextcloud, Radicale, Baikal,
 * Fastmail, or any CalDAV server without requiring Saynudge to store server passwords.
 */
interface CalendarEventSync {
    suspend fun insertReminderEvent(calendarId: Long, reminder: ReminderEntity): Long?
    suspend fun deleteCalendarEvent(eventId: Long, calendarId: Long?): Boolean
    suspend fun inspect(reminder: ReminderEntity): EventState?
    suspend fun updateEvent(reminder: ReminderEntity, migrating: Boolean = false)
}

sealed interface EventState {
    data object Deleted : EventState
    data class Present(val calendarId: Long, val timed: Boolean) : EventState
}

internal fun ReminderEntity.calendarDay(zone: ZoneId = ZoneId.systemDefault()) =
    Instant.ofEpochMilli(notifyAtMillis ?: createdAtMillis).atZone(zone).toLocalDate()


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

        val values = eventValues(reminder).apply { put(Events.CALENDAR_ID, calendarId) }
        runCatching {
            context.contentResolver.insert(Events.CONTENT_URI, values)?.let(ContentUris::parseId)
        }.getOrNull()
    }

    private fun eventValues(reminder: ReminderEntity) = ContentValues().apply {
        val day = reminder.calendarDay()
        put(Events.TITLE, reminder.title)
        put(Events.DESCRIPTION, reminder.rawTranscript.ifBlank { reminder.title } + "\n\nCaptured with Saynudge")
        put(Events.ALL_DAY, 1)
        put(Events.EVENT_TIMEZONE, "UTC")
        put(Events.DTSTART, day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        put(Events.DTEND, day.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    }

    fun changes() = callbackFlow {
        val observer = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) { trySend(Unit) }
        }
        val resolver = context.contentResolver
        runCatching { resolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer) }
        trySend(Unit)
        awaitClose { resolver.unregisterContentObserver(observer) }
    }.conflate()

    // A missing event is meaningful only while its original calendar is still available.
    override suspend fun inspect(reminder: ReminderEntity): EventState? = withContext(Dispatchers.IO) {
        if (!hasCalendarPermissions()) return@withContext null
        val id = reminder.calendarEventId ?: return@withContext null
        val resolver = context.contentResolver
        resolver.query(
            ContentUris.withAppendedId(Events.CONTENT_URI, id),
            arrayOf(Events.CALENDAR_ID, Events.DELETED, Events.ALL_DAY, Events.DESCRIPTION),
            null, null, null
        )?.use { cursor -> inspectRow(cursor, reminder.calendarId) }
    }

    private fun inspectRow(cursor: Cursor, owner: Long?): EventState? {
        // Version 1 stored no calendar ID. Without even a deleted row we cannot verify the owner.
        if (!cursor.moveToFirst()) return owner?.let { confirmDeletion(it) }
        val calendar = cursor.getLong(0)
        if (owner != null && calendar != owner) return null
        if (owner == null && !cursor.getString(3).orEmpty().endsWith("Captured with Saynudge")) return null
        if (cursor.getInt(1) != 0) return confirmDeletion(calendar)
        return EventState.Present(calendar, cursor.getInt(2) == 0)
    }

    private fun confirmDeletion(calendar: Long): EventState? =
        context.contentResolver.query(
            ContentUris.withAppendedId(Calendars.CONTENT_URI, calendar),
            arrayOf(Calendars.SYNC_EVENTS), null, null, null
        )?.use { cursor ->
            if (cursor.moveToFirst() && cursor.getInt(0) == 1) EventState.Deleted else null
        }

    override suspend fun updateEvent(reminder: ReminderEntity, migrating: Boolean) = withContext(Dispatchers.IO) {
        val id = reminder.calendarEventId ?: return@withContext
        val calendar = reminder.calendarId ?: return@withContext
        if (!hasCalendarPermissions()) return@withContext
        val changed = context.contentResolver.update(
            Events.CONTENT_URI, eventValues(reminder),
            "${Events._ID}=? AND ${Events.CALENDAR_ID}=? AND ${Events.DELETED}=0",
            arrayOf(id.toString(), calendar.toString())
        )
        if (migrating && changed > 0) {
            // Previous versions attached an alert at the start of the 30-minute event.
            context.contentResolver.delete(
                Reminders.CONTENT_URI,
                "${Reminders.EVENT_ID}=? AND ${Reminders.MINUTES}=0 AND ${Reminders.METHOD}=?",
                arrayOf(id.toString(), Reminders.METHOD_ALERT.toString())
            )
        }
        Unit
    }

    override suspend fun deleteCalendarEvent(eventId: Long, calendarId: Long?): Boolean =
        withContext(Dispatchers.IO) {
            if (!hasCalendarPermissions()) return@withContext false
            runCatching {
                val owner = if (calendarId != null) "${Events.CALENDAR_ID}=?" else "${Events.DESCRIPTION} LIKE ?"
                context.contentResolver.delete(
                    Events.CONTENT_URI, "${Events._ID}=? AND $owner AND ${Events.DELETED}=0",
                    arrayOf(eventId.toString(), calendarId?.toString() ?: "%Captured with Saynudge")
                )
                true
            }.getOrDefault(false)
        }
}

private const val ICS_CRLF = "\r\n"
private const val ICS_MAX_LINE_OCTETS = 75

/**
 * Generates a standards-compliant RFC 5545 iCalendar (.ics) block for sharing
 * directly with DAVx5, Nextcloud, or any CalDAV client.
 */
internal fun buildIcsExport(reminder: ReminderEntity, zone: ZoneId = ZoneId.systemDefault()): String {
    val formatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
    val start = reminder.calendarDay(zone)
    val date = DateTimeFormatter.BASIC_ISO_DATE
    val nowUtc = Instant.now().atOffset(ZoneOffset.UTC)

    fun escapeIcs(text: String): String =
        text.replace("\\", "\\\\")
            .replace(";", "\\;")
            .replace(",", "\\,")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace("\n", "\\n")

    fun foldIcsLine(line: String): String {
        val out = StringBuilder(line.length)
        var currentOctets = 0
        var i = 0
        while (i < line.length) {
            val cp = line.codePointAt(i)
            val charCount = Character.charCount(cp)
            val cpOctets = when {
                cp <= 0x7F -> 1
                cp <= 0x7FF -> 2
                cp <= 0xFFFF -> 3
                else -> 4
            }
            if (currentOctets > 0 && currentOctets + cpOctets > ICS_MAX_LINE_OCTETS) {
                out.append(ICS_CRLF).append(' ')
                currentOctets = 1
            }
            out.append(line, i, i + charCount)
            currentOctets += cpOctets
            i += charCount
        }
        return out.toString()
    }

    val lines = listOf(
        "BEGIN:VCALENDAR",
        "VERSION:2.0",
        "PRODID:-//Saynudge//Voice Reminders//EN",
        "BEGIN:VEVENT",
        "UID:saynudge-${reminder.id}@saynudge.local",
        "DTSTAMP:${formatter.format(nowUtc)}",
        "DTSTART;VALUE=DATE:${date.format(start)}",
        "DTEND;VALUE=DATE:${date.format(start.plusDays(1))}",
        "SUMMARY:${escapeIcs(reminder.title)}",
        "DESCRIPTION:${escapeIcs(reminder.rawTranscript.ifBlank { reminder.title })}",
        "END:VEVENT",
        "END:VCALENDAR"
    )

    return buildString {
        for (line in lines) {
            append(foldIcsLine(line))
            append(ICS_CRLF)
        }
    }
}
