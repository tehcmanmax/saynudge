package dev.tehcmanmax.saynudge.calendar

import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BuildIcsExportTest {

    private val zone: ZoneId = ZoneId.of("UTC")

    private fun reminder(
        id: Long = 42L,
        title: String = "Buy milk",
        rawTranscript: String = "Remind me to buy milk"
    ): ReminderEntity {
        val instant = ZonedDateTime.of(2026, 6, 15, 9, 0, 0, 0, zone).toInstant().toEpochMilli()
        return ReminderEntity(
            id = id,
            title = title,
            rawTranscript = rawTranscript,
            audioFilePath = "/tmp/test.m4a",
            audioDurationMs = 1500L,
            createdAtMillis = instant,
            notifyAtMillis = instant,
            expiresAtMillis = instant + 86_400_000L
        )
    }

    private fun assertStrictCrlf(ics: String) {
        assertTrue("ICS export must end with CRLF", ics.endsWith("\r\n"))
        val stripped = ics.replace("\r\n", "")
        assertFalse("ICS export must not contain bare CR", stripped.contains('\r'))
        assertFalse("ICS export must not contain bare LF", stripped.contains('\n'))
    }

    private fun physicalLines(ics: String): List<String> =
        ics.removeSuffix("\r\n").split("\r\n")

    private fun unfoldedLines(ics: String): List<String> =
        ics.replace("\r\n ", "").removeSuffix("\r\n").split("\r\n")

    @Test
    fun emitsStrictCrlfLineEndings() {
        val ics = buildIcsExport(reminder(), zone)

        assertStrictCrlf(ics)
        val lines = physicalLines(ics)
        assertEquals("BEGIN:VCALENDAR", lines.first())
        assertEquals("END:VCALENDAR", lines.last())
        assertTrue(lines.contains("DTSTART;VALUE=DATE:20260615"))
        assertTrue(lines.contains("DTEND;VALUE=DATE:20260616"))
    }

    @Test
    fun escapesCrLfCrBackslashSemicolonAndComma() {
        val ics = buildIcsExport(
            reminder(
                title = "A\\B;C,D\r\nE\rF\nG",
                rawTranscript = "Line1\r\nLine2\rLine3\nPath\\to;file,name"
            ),
            zone
        )

        assertStrictCrlf(ics)
        val unfolded = unfoldedLines(ics)
        assertTrue(unfolded.contains("SUMMARY:A\\\\B\\;C\\,D\\nE\\nF\\nG"))
        assertTrue(unfolded.contains("DESCRIPTION:Line1\\nLine2\\nLine3\\nPath\\\\to\\;file\\,name"))
    }

    @Test
    fun foldsLongLinesAt75Utf8OctetsWithoutSplittingMultibyteCodePoints() {
        // 66 ASCII bytes ("SUMMARY:" is 8 + 65 'a' = 73 octets), followed by 4-byte emoji, 3-byte CJK, 2-byte Latin
        val boundaryTitle = "a".repeat(65) + "🎉" + "日".repeat(30) + "é".repeat(45)
        // Exact 75-octet DESCRIPTION line: "DESCRIPTION:" is 12 bytes + 63 ASCII chars = 75 octets
        val exact75Transcript = "b".repeat(63)

        val ics = buildIcsExport(
            reminder(title = boundaryTitle, rawTranscript = exact75Transcript),
            zone
        )

        assertStrictCrlf(ics)
        val lines = physicalLines(ics)
        for (line in lines) {
            val octets = line.toByteArray(Charsets.UTF_8).size
            assertTrue("Line exceeded 75 octets ($octets): $line", octets <= 75)
            if (line.isNotEmpty()) {
                assertFalse("Line ended with high surrogate: $line", Character.isHighSurrogate(line.last()))
                assertFalse("Line started with low surrogate: $line", Character.isLowSurrogate(line.first()))
            }
        }

        // Exact 75-octet line must not be folded
        assertTrue(lines.contains("DESCRIPTION:$exact75Transcript"))

        // Folded SUMMARY must have continuation lines starting with space and unfold losslessly
        val summaryStartIdx = lines.indexOfFirst { it.startsWith("SUMMARY:") }
        assertTrue(summaryStartIdx >= 0)
        assertTrue(lines[summaryStartIdx + 1].startsWith(" "))

        val unfolded = unfoldedLines(ics)
        assertTrue(unfolded.contains("SUMMARY:$boundaryTitle"))
        assertTrue(unfolded.contains("DESCRIPTION:$exact75Transcript"))
    }

    @Test
    fun fallsBackToEscapedTitleWhenTranscriptIsBlank() {
        val blankTranscript = buildIcsExport(
            reminder(title = "Call; Alex, now\r\nplease", rawTranscript = "  \r\n\t "),
            zone
        )
        val emptyTranscript = buildIcsExport(
            reminder(title = "Walk dog", rawTranscript = ""),
            zone
        )

        assertStrictCrlf(blankTranscript)
        assertTrue(unfoldedLines(blankTranscript).contains("DESCRIPTION:Call\\; Alex\\, now\\nplease"))

        assertStrictCrlf(emptyTranscript)
        assertTrue(unfoldedLines(emptyTranscript).contains("DESCRIPTION:Walk dog"))
    }
}
