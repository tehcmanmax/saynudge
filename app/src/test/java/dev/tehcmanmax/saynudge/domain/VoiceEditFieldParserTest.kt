package dev.tehcmanmax.saynudge.domain

import dev.tehcmanmax.saynudge.ai.OnDeviceOfflineEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class VoiceEditFieldParserTest {

    // Monday, Dec 7, 2026 at 15:00 Europe/Zurich
    private val now = ZonedDateTime.of(2026, 12, 7, 15, 0, 0, 0, ZoneId.of("Europe/Zurich"))

    private val initialDraft = VoiceEditDraft(
        title = "Buy milk",
        dateInput = "2026-12-08",
        timeInput = "09:00"
    )

    private fun resultFor(
        raw: String,
        title: String = "",
        date: LocalDate? = null,
        time: LocalTime? = null
    ) = TranscriptionResult(
        rawTranscript = raw,
        reminderTitle = title,
        scheduledDate = date,
        scheduledTime = time,
        hasExplicitDate = date != null,
        engineLabel = "Test",
        usedNetwork = false
    )

    @Test
    fun taskTargetCleansLeadingFillerAndPreservesDateAndTime() {
        val applied = VoiceEditFieldParser.apply(
            target = VoiceEditTarget.TASK,
            current = initialDraft,
            transcription = resultFor(raw = "remind me to buy oat milk", title = "remind me to buy oat milk"),
            now = now
        )

        assertNull(applied.errorMessage)
        assertEquals("Buy oat milk", applied.draft.title)
        assertEquals("2026-12-08", applied.draft.dateInput)
        assertEquals("09:00", applied.draft.timeInput)
    }

    @Test
    fun taskTargetBlankOrFallbackPlaceholderPreservesExistingTitleWithHint() {
        val blank = VoiceEditFieldParser.apply(
            target = VoiceEditTarget.TASK,
            current = initialDraft,
            transcription = resultFor(raw = "   ", title = ""),
            now = now
        )
        assertEquals(initialDraft, blank.draft)
        assertNotNull(blank.errorMessage)

        val placeholders = listOf(
            "Voice reminder",
            "Voice reminder (audio saved)",
            "Voice reminder (offline audio saved)",
            "  VOICE REMINDER (OFFLINE AUDIO SAVED)  ",
            OnDeviceOfflineEngine.NO_SPEECH_TITLE
        )
        placeholders.forEach { placeholder ->
            val fallback = VoiceEditFieldParser.apply(
                target = VoiceEditTarget.TASK,
                current = initialDraft,
                transcription = resultFor(raw = "", title = placeholder),
                now = now
            )
            assertEquals("Expected TASK to keep existing title for '$placeholder'", initialDraft, fallback.draft)
            assertEquals(
                "Didn't catch any speech for Task. Try again.",
                fallback.errorMessage
            )
        }
    }

    @Test
    fun allTargetBlankOrFallbackPlaceholderPreservesExistingDraftWithHint() {
        val blank = VoiceEditFieldParser.apply(
            target = VoiceEditTarget.ALL,
            current = initialDraft,
            transcription = resultFor(raw = "   ", title = ""),
            now = now
        )
        assertEquals(initialDraft, blank.draft)
        assertEquals("Didn't catch any speech for All fields. Try again.", blank.errorMessage)

        val placeholders = listOf(
            "Voice reminder",
            "Voice reminder (audio saved)",
            "Voice reminder (offline audio saved)",
            "  voice reminder  ",
            OnDeviceOfflineEngine.NO_SPEECH_TITLE
        )
        placeholders.forEach { placeholder ->
            val fallback = VoiceEditFieldParser.apply(
                target = VoiceEditTarget.ALL,
                current = initialDraft,
                transcription = resultFor(raw = "", title = placeholder),
                now = now
            )
            assertEquals("Expected ALL to keep existing draft for '$placeholder'", initialDraft, fallback.draft)
            assertEquals(
                "Didn't catch any speech for All fields. Try again.",
                fallback.errorMessage
            )
        }
    }

    @Test
    fun dateTargetParsesNaturalDatesTodayAndClearCommands() {
        val tomorrow = VoiceEditFieldParser.apply(
            target = VoiceEditTarget.DATE,
            current = initialDraft,
            transcription = resultFor("tomorrow"),
            now = now
        )
        assertNull(tomorrow.errorMessage)
        assertEquals("2026-12-08", tomorrow.draft.dateInput)
        assertEquals(initialDraft.title, tomorrow.draft.title)
        assertEquals(initialDraft.timeInput, tomorrow.draft.timeInput)

        val nextFriday = VoiceEditFieldParser.apply(
            target = VoiceEditTarget.DATE,
            current = initialDraft,
            transcription = resultFor("next Friday"),
            now = now
        )
        assertNull(nextFriday.errorMessage)
        assertEquals("2026-12-11", nextFriday.draft.dateInput)

        val dec15 = VoiceEditFieldParser.apply(
            target = VoiceEditTarget.DATE,
            current = initialDraft,
            transcription = resultFor("December 15"),
            now = now
        )
        assertNull(dec15.errorMessage)
        assertEquals("2026-12-15", dec15.draft.dateInput)

        val iso = VoiceEditFieldParser.apply(
            target = VoiceEditTarget.DATE,
            current = initialDraft,
            transcription = resultFor("2027-01-14"),
            now = now
        )
        assertNull(iso.errorMessage)
        assertEquals("2027-01-14", iso.draft.dateInput)

        val inThreeDays = VoiceEditFieldParser.apply(
            target = VoiceEditTarget.DATE,
            current = initialDraft,
            transcription = resultFor("in 3 days"),
            now = now
        )
        assertNull(inThreeDays.errorMessage)
        assertEquals("2026-12-10", inThreeDays.draft.dateInput)

        val today = VoiceEditFieldParser.apply(
            target = VoiceEditTarget.DATE,
            current = initialDraft,
            transcription = resultFor("today"),
            now = now
        )
        assertNull(today.errorMessage)
        assertEquals("2026-12-07", today.draft.dateInput)

        listOf("clear", "none", "no date", "remove date").forEach { cmd ->
            val cleared = VoiceEditFieldParser.apply(
                target = VoiceEditTarget.DATE,
                current = initialDraft,
                transcription = resultFor(cmd),
                now = now
            )
            assertNull("Expected clear command '$cmd' to succeed", cleared.errorMessage)
            assertEquals("", cleared.draft.dateInput)
        }
    }

    @Test
    fun dateTargetUnrecognizedSpeechPreservesExistingDateAndReturnsError() {
        val applied = VoiceEditFieldParser.apply(
            target = VoiceEditTarget.DATE,
            current = initialDraft,
            transcription = resultFor("purple elephant"),
            now = now
        )

        assertEquals(initialDraft, applied.draft)
        assertNotNull(applied.errorMessage)
        assertTrue(applied.errorMessage!!.contains("Couldn't parse a date"))
    }

    @Test
    fun timeTargetParsesNatural24hWordAndRelativeTimesPlusClearCommands() {
        val cases = listOf(
            "5 pm" to "17:00",
            "at 17" to "17:00",
            "seventeen" to "17:00",
            "17:30" to "17:30",
            "9:15 am" to "09:15",
            "noon" to "12:00",
            "in 30 minutes" to "15:30"
        )

        cases.forEach { (spoken, expected) ->
            val applied = VoiceEditFieldParser.apply(
                target = VoiceEditTarget.TIME,
                current = initialDraft,
                transcription = resultFor(spoken),
                now = now
            )
            assertNull("Expected '$spoken' to parse cleanly", applied.errorMessage)
            assertEquals("Wrong time for '$spoken'", expected, applied.draft.timeInput)
            assertEquals(initialDraft.title, applied.draft.title)
            assertEquals(initialDraft.dateInput, applied.draft.dateInput)
        }

        listOf("clear", "none", "no time", "remove time").forEach { cmd ->
            val cleared = VoiceEditFieldParser.apply(
                target = VoiceEditTarget.TIME,
                current = initialDraft,
                transcription = resultFor(cmd),
                now = now
            )
            assertNull("Expected clear command '$cmd' to succeed", cleared.errorMessage)
            assertEquals("", cleared.draft.timeInput)
        }
    }

    @Test
    fun timeTargetUnrecognizedSpeechPreservesExistingTimeAndReturnsError() {
        val applied = VoiceEditFieldParser.apply(
            target = VoiceEditTarget.TIME,
            current = initialDraft,
            transcription = resultFor("banana smoothie"),
            now = now
        )

        assertEquals(initialDraft, applied.draft)
        assertNotNull(applied.errorMessage)
        assertTrue(applied.errorMessage!!.contains("Couldn't parse a time"))
    }

    @Test
    fun allTargetUpdatesMentionedFieldsAndPreservesUnmentionedFields() {
        // Full utterance updates title, date, and time
        val full = VoiceEditFieldParser.apply(
            target = VoiceEditTarget.ALL,
            current = initialDraft,
            transcription = resultFor(
                raw = "Remind me to call dentist December 15 at 17",
                title = "Call dentist",
                date = LocalDate.of(2026, 12, 15),
                time = LocalTime.of(17, 0)
            ),
            now = now
        )
        assertNull(full.errorMessage)
        assertEquals(VoiceEditDraft("Call dentist", "2026-12-15", "17:00"), full.draft)

        // Utterance without date/time updates title while preserving existing date & time
        val titleOnly = VoiceEditFieldParser.apply(
            target = VoiceEditTarget.ALL,
            current = initialDraft,
            transcription = resultFor(
                raw = "Remind me to buy oat milk",
                title = "Buy oat milk"
            ),
            now = now
        )
        assertNull(titleOnly.errorMessage)
        assertEquals(VoiceEditDraft("Buy oat milk", "2026-12-08", "09:00"), titleOnly.draft)
    }
}
