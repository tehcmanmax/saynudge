package dev.tehcmanmax.saynudge.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** The date / time said in a note already fills its own fields, so it is cut from the note text. */
class ScheduleWordsRemovedFromNoteTest {

    // Monday, Dec 7, 2026 at 14:00
    private val now = ZonedDateTime.of(2026, 12, 7, 14, 0, 0, 0, ZoneId.of("Europe/Zurich"))

    private fun note(spoken: String) = NaturalDateParser.parse(spoken, now).cleanedText

    @Test
    fun dateAndTimeAreCutButStillExtracted() {
        val parsed = NaturalDateParser.parse("Call mom tomorrow at 8 p.m.", now)
        assertEquals("Call mom", parsed.cleanedText)
        assertEquals(LocalDate.of(2026, 12, 8), parsed.scheduledDate)
        assertEquals(LocalTime.of(20, 0), parsed.scheduledTime)
    }

    @Test
    fun leadingScheduleIsCutAndTheTaskCapitalised() {
        assertEquals("Call mom", note("8 P.M. call mom"))
        assertEquals("Call mom", note("Tomorrow, call mom"))
        assertEquals("Send the report", note("By Friday, send the report"))
        assertEquals("Call mom", note("Remind me tomorrow to call mom"))
    }

    @Test
    fun scheduleInTheMiddleKeepsTheRestOfTheSentence() {
        assertEquals("Pay rent, then email the landlord", note("Pay rent on December 15th at 09:45, then email the landlord"))
        assertEquals("Water the plants", note("Water the plants in 30 minutes"))
        assertEquals("Book a table", note("Book a table for next Friday"))
    }

    @Test
    fun partOfDayStaysWhenItIsPartOfTheTask() {
        assertEquals("Prepare the morning routine slides", note("Prepare the morning routine slides tomorrow"))
        assertEquals("Stretch", note("Stretch tomorrow morning"))
        assertEquals("Stretch", note("Stretch in the evening"))
    }

    @Test
    fun noteWithoutScheduleIsUntouched() {
        assertEquals("Buy oat milk and eggs", note("Buy oat milk and eggs"))
        assertEquals("Look at the 3 options", note("Look at the 3 options"))
    }

    @Test
    fun noteThatIsOnlyADateKeepsItsWords() {
        assertEquals("Tomorrow at 8 p.m.", note("tomorrow at 8 p.m."))
    }
}
