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
    fun todayAfterMidnightBeforeResetMeansCurrentCalendarDay() {
        // Tuesday Dec 8 at 00:40 — before the 04:00 reset, "today" is still Tuesday, not Monday.
        val pastMidnight = ZonedDateTime.of(2026, 12, 8, 0, 40, 0, 0, ZoneId.of("Europe/Zurich"))

        val bare = NaturalDateParser.parse("Call the bank today", pastMidnight)
        assertTrue(bare.hasExplicitDate)
        assertEquals(LocalDate.of(2026, 12, 8), bare.scheduledDate)

        val withTime = NaturalDateParser.parse("Call the bank today at 9", pastMidnight)
        assertEquals(LocalDate.of(2026, 12, 8), withTime.scheduledDate)
        assertEquals(LocalTime.of(9, 0), withTime.scheduledTime)

        val tonight = NaturalDateParser.parse("Water the plants tonight", pastMidnight)
        assertEquals(LocalDate.of(2026, 12, 8), tonight.scheduledDate)
        assertEquals(LocalTime.of(20, 0), tonight.scheduledTime)

        val notifyAt = ReminderLifecyclePolicy.computeNotifyAt(
            createdAt = pastMidnight,
            scheduledDate = withTime.scheduledDate,
            scheduledTime = withTime.scheduledTime
        )
        assertEquals(ZonedDateTime.of(2026, 12, 8, 9, 0, 0, 0, ZoneId.of("Europe/Zurich")), notifyAt)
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

    @Test
    fun parakeetAnd24hEuropeanFormatsScheduleExactLocal1700At1500NeverPlusOneHour() {
        val threePm = ZonedDateTime.of(2026, 12, 7, 15, 0, 0, 0, ZoneId.of("Europe/Zurich"))
        val expectedNotifyAt = ZonedDateTime.of(2026, 12, 7, 17, 0, 0, 0, ZoneId.of("Europe/Zurich"))

        val variants1700 = listOf(
            "Remind me today at 5pm to call John",
            "Remind me today at 17 to call John",
            "Remind me today at seventeen to call John",
            "Today at seventeen remind me to take pills",
            "Today at five remind me to call John",
            "At five, buy milk today",
            "Today at five call mom",
            "Today at 17 hours remind me to leave",
            "Today at 17 hrs remind me to leave",
            "Today 17 hours remind me to leave",
            "Today at seventeen o'clock call Alex",
            "Today 1700 call Alex",
            "Today at 1700 call Alex",
            "Today 17 hundred call Alex",
            "Today seventeen hundred call Alex",
            "Today 17h call Alex",
            "Today 17h00 call Alex",
            "Today at 17h call Alex",
            "Today 17 Uhr call Alex",
            "Heute um 17 Uhr anrufen",
            "Today at 17.00 call Alex",
            "Today 17.00 call Alex",
            "Today at 5.00 call Alex",
            "Today 17 remind me to call Alex",
            "Today 5pm remind me to call Alex",
            "Today five pm call mom",
            "Today 17:00 remind me to call Alex",
            "Today at 17, remind me to call Alex",
            "Today at 5 p.m., remind me to call Alex",
            "Today call Alex at 17:00."
        )

        variants1700.forEach { transcript ->
            val parsed = NaturalDateParser.parse(transcript, threePm)
            assertEquals("Expected 17:00 for: $transcript", LocalTime.of(17, 0), parsed.scheduledTime)

            val notifyAt = ReminderLifecyclePolicy.computeNotifyAt(
                createdAt = threePm,
                scheduledDate = parsed.scheduledDate,
                scheduledTime = parsed.scheduledTime
            )
            assertEquals(
                "Must fire at exact 17:00 (never 16:00 +1h fallback) for: $transcript",
                expectedNotifyAt,
                notifyAt
            )
        }
    }

    @Test
    fun parsesSpelledOut24hHoursMinutesDotAndHalfQuarterPhrasing() {
        val threePm = ZonedDateTime.of(2026, 12, 7, 15, 0, 0, 0, ZoneId.of("Europe/Zurich"))

        assertEquals(LocalTime.of(17, 30), NaturalDateParser.parse("Call mom at seventeen thirty", threePm).scheduledTime)
        assertEquals(LocalTime.of(21, 0), NaturalDateParser.parse("Take medicine at twenty-one", threePm).scheduledTime)
        assertEquals(LocalTime.of(21, 0), NaturalDateParser.parse("Take medicine at twenty one", threePm).scheduledTime)
        assertEquals(LocalTime.of(22, 15), NaturalDateParser.parse("Lock door at twenty two fifteen", threePm).scheduledTime)
        assertEquals(LocalTime.of(0, 0), NaturalDateParser.parse("Backup server at zero", threePm).scheduledTime)
        assertEquals(LocalTime.of(0, 30), NaturalDateParser.parse("Backup server at zero thirty", threePm).scheduledTime)
        assertEquals(LocalTime.of(17, 30), NaturalDateParser.parse("Meet Alex at 17h30", threePm).scheduledTime)
        assertEquals(LocalTime.of(17, 30), NaturalDateParser.parse("Erinnere mich um 17:30 Uhr", threePm).scheduledTime)
        assertEquals(LocalTime.of(17, 30), NaturalDateParser.parse("Erinnere mich um 17.30 Uhr", threePm).scheduledTime)
        assertEquals(LocalTime.of(17, 30), NaturalDateParser.parse("Meet Alex at 17.30", threePm).scheduledTime)
        assertEquals(LocalTime.of(17, 30), NaturalDateParser.parse("Meet Alex 17.30", threePm).scheduledTime)
        assertEquals(LocalTime.of(17, 30), NaturalDateParser.parse("Meet Alex at 5.30", threePm).scheduledTime)
        assertEquals(LocalTime.of(17, 0), NaturalDateParser.parse("Tomorrow 17 call Alex", threePm).scheduledTime)
        assertEquals(LocalDate.of(2026, 12, 8), NaturalDateParser.parse("Tomorrow 17 call Alex", threePm).scheduledDate)

        // Half past, quarter past, quarter to
        assertEquals(LocalTime.of(17, 30), NaturalDateParser.parse("Call mom half past 5", threePm).scheduledTime)
        assertEquals(LocalTime.of(17, 30), NaturalDateParser.parse("Call mom half past five", threePm).scheduledTime)
        assertEquals(LocalTime.of(17, 15), NaturalDateParser.parse("Call mom quarter past 5", threePm).scheduledTime)
        assertEquals(LocalTime.of(17, 15), NaturalDateParser.parse("Call mom quarter past five", threePm).scheduledTime)
        assertEquals(LocalTime.of(17, 45), NaturalDateParser.parse("Call mom quarter to 6", threePm).scheduledTime)
        assertEquals(LocalTime.of(17, 45), NaturalDateParser.parse("Call mom quarter to six", threePm).scheduledTime)

        // Even at 17:10, "half past five" still resolves to upcoming 17:30, not 05:30
        val fiveTenPm = ZonedDateTime.of(2026, 12, 7, 17, 10, 0, 0, ZoneId.of("Europe/Zurich"))
        assertEquals(LocalTime.of(17, 30), NaturalDateParser.parse("Call mom half past five", fiveTenPm).scheduledTime)
    }

    @Test
    fun rejectsNonTimePhrasesDatesDecimalsAndPreservesRelativeDurationsAndUntimedFallback() {
        val threePm = ZonedDateTime.of(2026, 12, 7, 15, 0, 0, 0, ZoneId.of("Europe/Zurich"))

        val nonTimePhrases = listOf(
            "Look at one thing today",
            "Think about it at one point tomorrow",
            "Check at two places today",
            "Buy coffee at five dollars",
            "Tip at three percent",
            "Rest at ten minutes",
            "Study for 2 hours",
            "Called 2 hours ago",
            "Started 17 hours ago",
            "Appointment on 17.12.2026",
            "Buy 5.5 kg of potatoes",
            "Pay 17.50 euros for lunch",
            "Spend $17.30 on snacks",
            "Renew membership in 2026"
        )

        nonTimePhrases.forEach { transcript ->
            val parsed = NaturalDateParser.parse(transcript, threePm)
            assertNull("Must NOT parse a clock time from: $transcript", parsed.scheduledTime)
        }

        // Relative duration "in 2 hours" resolves to now + 2h (not 02:00)
        val elevenAm = ZonedDateTime.of(2026, 12, 7, 11, 0, 0, 0, ZoneId.of("Europe/Zurich"))
        val inTwoHours = NaturalDateParser.parse("Remind me in 2 hours to stretch", elevenAm)
        assertEquals(LocalTime.of(13, 0), inTwoHours.scheduledTime)

        // Untimed explicit date keeps existing +60m fallback when past 09:00
        val untimedToday = NaturalDateParser.parse("Remind me today to buy milk", threePm)
        assertEquals(LocalDate.of(2026, 12, 7), untimedToday.scheduledDate)
        assertNull(untimedToday.scheduledTime)
        val fallbackNotify = ReminderLifecyclePolicy.computeNotifyAt(
            createdAt = threePm,
            scheduledDate = untimedToday.scheduledDate,
            scheduledTime = untimedToday.scheduledTime
        )
        assertEquals(ZonedDateTime.of(2026, 12, 7, 16, 0, 0, 0, ZoneId.of("Europe/Zurich")), fallbackNotify)
    }

    @Test
    fun extractSingleUnambiguousClockTimeHandles24hAndEuFormatsWhileRejectingMultiTime() {
        assertEquals(LocalTime.of(17, 0), NaturalDateParser.extractSingleUnambiguousClockTime("Call John at 17"))
        assertEquals(LocalTime.of(17, 0), NaturalDateParser.extractSingleUnambiguousClockTime("Call John at seventeen"))
        assertEquals(LocalTime.of(17, 0), NaturalDateParser.extractSingleUnambiguousClockTime("Call John 17.00"))
        assertEquals(LocalTime.of(17, 0), NaturalDateParser.extractSingleUnambiguousClockTime("Call John 17h"))
        assertEquals(LocalTime.of(17, 30), NaturalDateParser.extractSingleUnambiguousClockTime("Call John 17h30"))
        assertEquals(LocalTime.of(17, 0), NaturalDateParser.extractSingleUnambiguousClockTime("Call John at 17 hours"))
        assertEquals(LocalTime.of(17, 0), NaturalDateParser.extractSingleUnambiguousClockTime("Call John 1700"))
        assertEquals(LocalTime.of(17, 0), NaturalDateParser.extractSingleUnambiguousClockTime("Erinnere mich um 17 Uhr"))
        assertEquals(LocalTime.of(17, 0), NaturalDateParser.extractSingleUnambiguousClockTime("Call John seventeen o'clock"))
        assertEquals(LocalTime.of(17, 0), NaturalDateParser.extractSingleUnambiguousClockTime("Today 17 remind me"))

        // Multi-time and relative durations/anchors must still return null
        assertNull(NaturalDateParser.extractSingleUnambiguousClockTime("Move the 15h call to 17h"))
        assertNull(NaturalDateParser.extractSingleUnambiguousClockTime("Remind me after 17:00"))
        assertNull(NaturalDateParser.extractSingleUnambiguousClockTime("Remind me in 2 hours"))
        assertNull(NaturalDateParser.extractSingleUnambiguousClockTime("Remind me 30 minutes before 17 Uhr"))
    }
}
