package dev.tehcmanmax.saynudge.ui.screens

import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

class FullNoteAndDatesTest {

    private val zone = ZoneId.of("Europe/Zurich")
    private val today = LocalDate.of(2026, 12, 11)

    private fun reminder(
        title: String = "Call mom",
        raw: String = "Call mom tomorrow at 8 p.m.",
        notifyAt: Long? = null,
        dateIso: String? = null
    ) = ReminderEntity(
        title = title,
        rawTranscript = raw,
        audioFilePath = "/tmp/a.wav",
        audioDurationMs = 1_000L,
        createdAtMillis = 0L,
        scheduledDateIso = dateIso,
        notifyAtMillis = notifyAt,
        expiresAtMillis = 0L
    )

    @Test
    fun tappingACardRevealsTheWholeSpokenNote() {
        assertEquals("Call mom tomorrow at 8 p.m.", fullNoteTextOrNull(reminder()))
    }

    @Test
    fun nothingToRevealWhenTheNoteOnlyRepeatsTheTitle() {
        assertNull(fullNoteTextOrNull(reminder(title = "Buy milk", raw = "buy milk.")))
        assertNull(fullNoteTextOrNull(reminder(raw = "  ")))
    }

    @Test
    fun scheduledForShowsWeekdayDateAndTime() {
        val due = ZonedDateTime.of(2026, 12, 12, 20, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("Sat 12 Dec, 20:00", formatScheduledFor(reminder(notifyAt = due), zone, today, Locale.UK))
        val nextYear = ZonedDateTime.of(2027, 1, 4, 9, 30, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("Mon 4 Jan 2027, 09:30", formatScheduledFor(reminder(notifyAt = nextYear), zone, today, Locale.UK))
    }

    @Test
    fun scheduledForFallsBackToTheDateOrNothing() {
        assertEquals("Mon 14 Dec", formatScheduledFor(reminder(dateIso = "2026-12-14"), zone, today, Locale.UK))
        assertNull(formatScheduledFor(reminder(), zone, today, Locale.UK))
    }

    @Test
    fun captureCardLabelsBothDates() {
        assertEquals("Scheduled for", SCHEDULED_FOR_PREFIX)
        assertEquals("Captured", CAPTURED_AT_PREFIX)
        val source = sourceFile("src/main/java/dev/tehcmanmax/saynudge/ui/screens/CaptureScreen.kt").readText()
        assertTrue(source.contains("\"\$CAPTURED_AT_PREFIX \${formatRecordedAt(reminder.createdAtMillis)}\""))
        assertTrue(source.contains("formatScheduledFor(reminder)"))
    }

    @Test
    fun settingsEndsWithTheAuthorsGithubLink() {
        assertEquals("https://github.com/tehcmanmax", AUTHOR_GITHUB_URL)
        val source = sourceFile("src/main/java/dev/tehcmanmax/saynudge/ui/screens/SettingsScreen.kt").readText()
        val credit = source.indexOf("item(key = \"author_credit\")")
        assertTrue(credit > 0)
        // Nothing but the bottom spacer comes after it.
        assertTrue(source.indexOf("item(key = ", credit + 1) == source.indexOf("item(key = \"bottom_spacer\")"))
        assertTrue(source.contains("onOpenUrl(AUTHOR_GITHUB_URL)"))
    }

    private fun sourceFile(relative: String): File =
        listOf(File(relative), File("app", relative)).first { it.isFile }
}
