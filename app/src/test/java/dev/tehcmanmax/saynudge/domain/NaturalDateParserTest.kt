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

    @Test
    fun parsesRelativeMinutesAndHoursLateAtNightOnActualFutureCalendarDate() {
        // Tuesday Dec 8 at 01:26:45 AM (before 04:00 reset)
        val lateNight = ZonedDateTime.of(2026, 12, 8, 1, 26, 45, 0, ZoneId.of("Europe/Zurich"))

        val inFiveMins = NaturalDateParser.parse("Remind me to check laundry in 5 minutes", lateNight)
        assertTrue(inFiveMins.hasExplicitDate)
        assertEquals(LocalDate.of(2026, 12, 8), inFiveMins.scheduledDate)
        assertEquals(LocalTime.of(1, 31, 45), inFiveMins.scheduledTime)

        val inHalfHour = NaturalDateParser.parse("Take medicine in half an hour", lateNight)
        assertTrue(inHalfHour.hasExplicitDate)
        assertEquals(LocalDate.of(2026, 12, 8), inHalfHour.scheduledDate)
        assertEquals(LocalTime.of(1, 56, 45), inHalfHour.scheduledTime)

        val inTwoHours = NaturalDateParser.parse("Lock door in 2 hours", lateNight)
        assertTrue(inTwoHours.hasExplicitDate)
        assertEquals(LocalDate.of(2026, 12, 8), inTwoHours.scheduledDate)
        assertEquals(LocalTime.of(3, 26, 45), inTwoHours.scheduledTime)
    }

    @Test
    fun parsesBare24HourTimeWithoutAtKeyword() {
        val parsed = NaturalDateParser.parse("Team standup tomorrow 14:30", now)
        assertTrue(parsed.hasExplicitDate)
        assertEquals(LocalDate.of(2026, 12, 8), parsed.scheduledDate)
        assertEquals(LocalTime.of(14, 30), parsed.scheduledTime)
    }

    @Test
    fun parsesSpokenWordHoursAndSpacedMeridiemWithoutOneHourFallback() {
        val variants = listOf(
            "Schedule a task today at 5 p.m. to ask how to set",
            "Schedule a task today at five p.m. to ask how to set",
            "Schedule a task today at five pm to ask how to set",
            "Schedule a task today at five p m to ask how to set",
            "Schedule a task today at 5 p m to ask how to set",
            "Schedule a task today at 5 p. m. to ask how to set",
            "Schedule a task today at 5 o'clock pm to ask how to set",
            "Schedule a task today at five o'clock p.m. to ask how to set"
        )

        variants.forEach { transcript ->
            val parsed = NaturalDateParser.parse(transcript, now)
            assertTrue("Expected explicit date for: $transcript", parsed.hasExplicitDate)
            assertEquals("Wrong date for: $transcript", LocalDate.of(2026, 12, 7), parsed.scheduledDate)
            assertEquals("Wrong time for: $transcript", LocalTime.of(17, 0), parsed.scheduledTime)

            val notifyAt = ReminderLifecyclePolicy.computeNotifyAt(
                createdAt = now,
                scheduledDate = parsed.scheduledDate,
                scheduledTime = parsed.scheduledTime
            )
            assertEquals(
                "Reminder must fire at 17:00, not +1h fallback, for: $transcript",
                ZonedDateTime.of(2026, 12, 7, 17, 0, 0, 0, ZoneId.of("Europe/Zurich")),
                notifyAt
            )
        }
    }

    @Test
    fun parsesSpokenMinutesAndDotSeparatedTimesWithMeridiem() {
        val spoken = NaturalDateParser.parse("Call dentist today at five thirty p.m.", now)
        assertEquals(LocalTime.of(17, 30), spoken.scheduledTime)

        val ohFive = NaturalDateParser.parse("Check oven today at five oh five pm", now)
        assertEquals(LocalTime.of(17, 5), ohFive.scheduledTime)

        val dotTime = NaturalDateParser.parse("Meet Alex today at 5.30 p.m.", now)
        assertEquals(LocalTime.of(17, 30), dotTime.scheduledTime)
    }

    @Test
    fun resolvesBareAfternoonHourAndAvoidsFalseWordMatches() {
        val bareDigit = NaturalDateParser.parse("Schedule a task today at 5 to ask how to set", now)
        assertEquals(LocalTime.of(17, 0), bareDigit.scheduledTime)

        val bareWord = NaturalDateParser.parse("Schedule a task today at five to ask how to set", now)
        assertEquals(LocalTime.of(17, 0), bareWord.scheduledTime)

        val oClock = NaturalDateParser.parse("Schedule a task today at five o'clock", now)
        assertEquals(LocalTime.of(17, 0), oClock.scheduledTime)

        val nonTimePhrase = NaturalDateParser.parse("Look at one thing today", now)
        assertNull(nonTimePhrase.scheduledTime)
    }

    @Test
    fun tonightDoesNotOverrideExplicitSpokenTime() {
        val explicit = NaturalDateParser.parse("Call mom tonight at 9 p.m.", now)
        assertEquals(LocalDate.of(2026, 12, 7), explicit.scheduledDate)
        assertEquals(LocalTime.of(21, 0), explicit.scheduledTime)

        val bareTonightHour = NaturalDateParser.parse("Call mom tonight at 9", now)
        assertEquals(LocalTime.of(21, 0), bareTonightHour.scheduledTime)

        val defaultTonight = NaturalDateParser.parse("Take out trash tonight", now)
        assertEquals(LocalTime.of(20, 0), defaultTonight.scheduledTime)
    }

    @Test
    fun lateNightTodayAtFivePmSchedulesAt1700NotOneHourAhead() {
        val lateNight = ZonedDateTime.of(2026, 12, 8, 2, 47, 0, 0, ZoneId.of("Europe/Zurich"))
        val parsed = NaturalDateParser.parse("Schedule a task today at five p.m. to ask how to set", lateNight)
        val notifyAt = ReminderLifecyclePolicy.computeNotifyAt(
            createdAt = lateNight,
            scheduledDate = parsed.scheduledDate,
            scheduledTime = parsed.scheduledTime
        )
        assertEquals(
            ZonedDateTime.of(2026, 12, 8, 17, 0, 0, 0, ZoneId.of("Europe/Zurich")),
            notifyAt
        )
    }

    @Test
    fun extractSingleUnambiguousClockTimeGuardsAgainstMultiTimeAndRelativeOffsets() {
        assertEquals(
            LocalTime.of(17, 0),
            NaturalDateParser.extractSingleUnambiguousClockTime("Schedule a task today at 5 p.m. to ask how to set")
        )
        assertEquals(
            LocalTime.of(17, 0),
            NaturalDateParser.extractSingleUnambiguousClockTime("Schedule a task today at five p.m. to ask how to set")
        )
        assertNull(
            NaturalDateParser.extractSingleUnambiguousClockTime("Move the 3 p.m. call to 5 p.m.")
        )
        assertNull(
            NaturalDateParser.extractSingleUnambiguousClockTime("Remind me 30 minutes before the 5 p.m. meeting")
        )
        assertNull(
            NaturalDateParser.extractSingleUnambiguousClockTime("Have dinner at 7")
        )
    }
}
