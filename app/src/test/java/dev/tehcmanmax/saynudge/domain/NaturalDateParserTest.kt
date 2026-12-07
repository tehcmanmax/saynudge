package dev.tehcmanmax.saynudge.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class NaturalDateParserTest {

    // Monday, Dec 7, 2026 at 14:00
    private val now = ZonedDateTime.of(2026, 12, 7, 14, 0, 0, 0, ZoneId.of("Europe/Zurich"))

    @Test
    fun plainReminderWithoutDateDefaultsToNoExplicitDate() {
        val parsed = NaturalDateParser.parse("Remind me to pick up fresh sourdough bread", now)
        assertEquals("Pick up fresh sourdough bread", parsed.cleanedText)
        assertFalse(parsed.hasExplicitDate)
        assertNull(parsed.scheduledDate)
        assertNull(parsed.scheduledTime)
    }

    @Test
    fun parsesTomorrowAndTwelveHourTime() {
        val parsed = NaturalDateParser.parse("Remind me to call dentist tomorrow at 3:30 pm", now)
        assertTrue(parsed.hasExplicitDate)
        assertEquals(LocalDate.of(2026, 12, 8), parsed.scheduledDate)
        assertEquals(LocalTime.of(15, 30), parsed.scheduledTime)
        assertEquals("Call dentist tomorrow at 3:30 pm", parsed.cleanedText)
    }

    @Test
    fun parsesExplicitMonthDayAnd24HourTime() {
        val parsed = NaturalDateParser.parse("Pay rent on December 15th at 09:45", now)
        assertTrue(parsed.hasExplicitDate)
        assertEquals(LocalDate.of(2026, 12, 15), parsed.scheduledDate)
        assertEquals(LocalTime.of(9, 45), parsed.scheduledTime)
    }

    @Test
    fun parsesWeekdayAndMorningHint() {
        val parsed = NaturalDateParser.parse("Don't forget to send invoice on Friday in the morning", now)
        assertTrue(parsed.hasExplicitDate)
        assertEquals(LocalDate.of(2026, 12, 11), parsed.scheduledDate)
        assertEquals(LocalTime.of(9, 0), parsed.scheduledTime)
    }

    @Test
    fun parsesRelativeMinutesDuration() {
        val parsed = NaturalDateParser.parse("Check oven in 30 minutes", now)
        assertTrue(parsed.hasExplicitDate)
        assertEquals(LocalDate.of(2026, 12, 7), parsed.scheduledDate)
        assertEquals(LocalTime.of(14, 30), parsed.scheduledTime)
    }

    @Test
    fun parsesIsoDate() {
        val parsed = NaturalDateParser.parse("Renew passport 2027-01-14 at 10:00", now)
        assertTrue(parsed.hasExplicitDate)
        assertEquals(LocalDate.of(2027, 1, 14), parsed.scheduledDate)
        assertEquals(LocalTime.of(10, 0), parsed.scheduledTime)
    }

    @Test
    fun respects4AmLogicalDayWhenParsingTomorrowLateAtNight() {
        // Tuesday Dec 8 at 01:30 AM is still Monday Dec 7's logical day!
        val lateNight = ZonedDateTime.of(2026, 12, 8, 1, 30, 0, 0, ZoneId.of("Europe/Zurich"))
        val parsed = NaturalDateParser.parse("Buy train ticket tomorrow at 8am", lateNight)
        assertTrue(parsed.hasExplicitDate)
        assertEquals(LocalDate.of(2026, 12, 8), parsed.scheduledDate)
        assertEquals(LocalTime.of(8, 0), parsed.scheduledTime)
    }
}
