package dev.tehcmanmax.saynudge.ui

import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.AppThemePreset
import dev.tehcmanmax.saynudge.domain.ReminderLifecyclePolicy
import dev.tehcmanmax.saynudge.domain.ReminderStatus
import dev.tehcmanmax.saynudge.ui.screens.ARCHIVE_EMPTY_ACTION_LABEL
import dev.tehcmanmax.saynudge.ui.screens.ARCHIVE_EMPTY_DESCRIPTION
import dev.tehcmanmax.saynudge.ui.screens.ARCHIVE_EMPTY_DIALOG_BODY
import dev.tehcmanmax.saynudge.ui.screens.ARCHIVE_EMPTY_DIALOG_TITLE
import dev.tehcmanmax.saynudge.ui.screens.ARCHIVE_EMPTY_TITLE
import dev.tehcmanmax.saynudge.ui.screens.ARCHIVE_SCREEN_SUBTITLE
import dev.tehcmanmax.saynudge.ui.screens.ARCHIVE_SCREEN_TITLE
import dev.tehcmanmax.saynudge.ui.screens.CAPTURE_ARCHIVE_ACTION_LABEL
import dev.tehcmanmax.saynudge.ui.screens.captureHeaderSubtitle
import dev.tehcmanmax.saynudge.ui.screens.formatCompactReminderTiming
import dev.tehcmanmax.saynudge.ui.theme.paletteForPreset
import dev.tehcmanmax.saynudge.widget.formatWidgetTimeBadge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class UiPolishAndArchiveCopyTest {

    private val zone = ZoneId.of("Europe/Zurich")
    private val today = LocalDate.of(2026, 12, 7)

    private fun reminder(
        notifyAt: ZonedDateTime?,
        resetTime: LocalTime = ReminderLifecyclePolicy.DEFAULT_RESET_TIME
    ): ReminderEntity {
        val created = ZonedDateTime.of(2026, 12, 7, 15, 0, 0, 0, zone)
        val expires = ReminderLifecyclePolicy.computeExpiresAt(
            createdAt = created,
            scheduledDate = null,
            notifyAt = notifyAt,
            resetTime = resetTime
        )
        return ReminderEntity(
            id = 1L,
            title = "Buy oat milk",
            rawTranscript = "Buy oat milk",
            audioFilePath = "/tmp/sample.wav",
            audioDurationMs = 1_500L,
            createdAtMillis = created.toInstant().toEpochMilli(),
            notifyAtMillis = notifyAt?.toInstant()?.toEpochMilli(),
            expiresAtMillis = expires.toInstant().toEpochMilli()
        )
    }

    @Test
    fun untimedRemindersReturnNullForCompactTimingAndWidgetBadgeRegardlessOfResetTime() {
        val defaultResetUntimed = reminder(notifyAt = null, resetTime = LocalTime.of(4, 0))
        val customResetUntimed = reminder(notifyAt = null, resetTime = LocalTime.of(2, 30))

        assertNull(formatCompactReminderTiming(defaultResetUntimed, zone, today))
        assertNull(formatCompactReminderTiming(customResetUntimed, zone, today))
        assertNull(formatWidgetTimeBadge(defaultResetUntimed, zone, today))
        assertNull(formatWidgetTimeBadge(customResetUntimed, zone, today))
    }

    @Test
    fun timedRemindersFormatScheduledTimeWithoutResetWording() {
        val sameDay = reminder(notifyAt = ZonedDateTime.of(2026, 12, 7, 17, 30, 0, 0, zone))
        val nextDay = reminder(notifyAt = ZonedDateTime.of(2026, 12, 8, 9, 15, 0, 0, zone))

        val sameDayCompact = formatCompactReminderTiming(sameDay, zone, today)
        val nextDayCompact = formatCompactReminderTiming(nextDay, zone, today)
        val sameDayWidget = formatWidgetTimeBadge(sameDay, zone, today)
        val nextDayWidget = formatWidgetTimeBadge(nextDay, zone, today)

        assertEquals("17:30", sameDayCompact)
        assertEquals("17:30", sameDayWidget)
        assertTrue(nextDayCompact != null && nextDayCompact.endsWith("09:15") && !nextDayCompact.contains("Resets"))
        assertTrue(nextDayWidget != null && nextDayWidget.endsWith("09:15") && !nextDayWidget.contains("↻"))
    }

    @Test
    fun captureHeaderSubtitleHidesResetCopyInNormalModeAndKeepsLockScreenLabel() {
        assertNull(captureHeaderSubtitle(isLockScreenMode = false))
        assertEquals("Lock screen", captureHeaderSubtitle(isLockScreenMode = true))
    }

    @Test
    fun navBadgeStyleUsesThemeAccentOnAccentAndCutoutBorderAcrossAllSixThemes() {
        assertEquals(6, AppThemePreset.entries.size)

        AppThemePreset.entries.forEach { preset ->
            val palette = paletteForPreset(preset)

            val selectedStyle = navBadgeStyle(palette = palette, isSelected = true)
            assertEquals("Selected badge container must use accent for $preset", palette.accent, selectedStyle.containerColor)
            assertNotEquals("Selected badge must never use danger red for $preset", palette.danger, selectedStyle.containerColor)
            assertEquals("Selected badge text must use onAccent for $preset", palette.onAccent, selectedStyle.contentColor)
            assertEquals("Selected badge border must match background cutout for $preset", palette.background, selectedStyle.borderColor)
            assertNotEquals("Badge container and cutout border must contrast for $preset", selectedStyle.containerColor, selectedStyle.borderColor)
            assertNotEquals("Badge container and text must contrast for $preset", selectedStyle.containerColor, selectedStyle.contentColor)

            val unselectedStyle = navBadgeStyle(palette = palette, isSelected = false)
            assertEquals("Unselected badge container must use accent for $preset", palette.accent, unselectedStyle.containerColor)
            assertNotEquals("Unselected badge must never use danger red for $preset", palette.danger, unselectedStyle.containerColor)
            assertEquals("Unselected badge text must use onAccent for $preset", palette.onAccent, unselectedStyle.contentColor)
            assertEquals("Unselected badge border must match surface cutout for $preset", palette.surface, unselectedStyle.borderColor)
            assertNotEquals("Unselected badge container and cutout border must contrast for $preset", unselectedStyle.containerColor, unselectedStyle.borderColor)
        }
    }

    @Test
    fun userFacingArchiveLabelsContainZeroBinOrResetTimeStringsWhilePreservingRoomEnum() {
        assertEquals("Archive", ARCHIVE_TAB_LABEL)
        assertEquals("Archive", ARCHIVE_SCREEN_TITLE)
        assertEquals("Auto-clears after 30 days", ARCHIVE_SCREEN_SUBTITLE)
        assertEquals("Empty Archive", ARCHIVE_EMPTY_ACTION_LABEL)
        assertEquals("Archive is empty", ARCHIVE_EMPTY_TITLE)
        assertEquals(
            "Expired or completed reminders remain restorable here for 30 days.",
            ARCHIVE_EMPTY_DESCRIPTION
        )
        assertEquals("Empty Archive Permanently?", ARCHIVE_EMPTY_DIALOG_TITLE)
        assertEquals(
            "This immediately deletes all archived reminders and wipes their voice audio files from storage.",
            ARCHIVE_EMPTY_DIALOG_BODY
        )
        assertEquals("Archive", CAPTURE_ARCHIVE_ACTION_LABEL)
        assertEquals("Reminder restored from Archive.", SaynudgeViewModel.RESTORED_FROM_ARCHIVE_MESSAGE)
        assertEquals(
            "04:00 reset check: 2 moved to Archive, 1 permanently purged.",
            SaynudgeViewModel.formatResetSweepStatus("04:00", 2, 1)
        )

        val operationalArchiveStrings = listOf(
            ARCHIVE_TAB_LABEL,
            ARCHIVE_SCREEN_TITLE,
            ARCHIVE_SCREEN_SUBTITLE,
            ARCHIVE_EMPTY_ACTION_LABEL,
            ARCHIVE_EMPTY_TITLE,
            ARCHIVE_EMPTY_DESCRIPTION,
            ARCHIVE_EMPTY_DIALOG_TITLE,
            ARCHIVE_EMPTY_DIALOG_BODY,
            CAPTURE_ARCHIVE_ACTION_LABEL,
            SaynudgeViewModel.RESTORED_FROM_ARCHIVE_MESSAGE
        )
        operationalArchiveStrings.forEach { text ->
            assertFalse("Unexpected 'Bin' in: $text", Regex("""\bBin\b|\bbinned\b""", RegexOption.IGNORE_CASE).containsMatchIn(text))
            assertFalse("Unexpected reset wording in: $text", text.contains("Resets", ignoreCase = true) || text.contains("reset", ignoreCase = true))
        }

        // Underlying Room DB enum invariant remains strictly untouched
        assertEquals("BINNED", ReminderStatus.BINNED.name)
    }
}
