package dev.tehcmanmax.saynudge.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

class RecordedAtFormatTest {

    private val zone = ZoneId.of("Europe/Zurich")
    private val today = LocalDate.of(2026, 12, 10)

    private fun millis(y: Int, mo: Int, d: Int, h: Int, mi: Int) =
        ZonedDateTime.of(y, mo, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun showsCompactDateAndTimeForThisYear() {
        assertEquals("10 Dec 14:32", formatRecordedAt(millis(2026, 12, 10, 14, 32), zone, today, Locale.UK))
        assertEquals("3 Mar 09:05", formatRecordedAt(millis(2026, 3, 3, 9, 5), zone, today, Locale.UK))
    }

    @Test
    fun addsYearOnlyForOtherYears() {
        assertEquals("28 Dec 2025 23:59", formatRecordedAt(millis(2025, 12, 28, 23, 59), zone, today, Locale.UK))
    }
}
