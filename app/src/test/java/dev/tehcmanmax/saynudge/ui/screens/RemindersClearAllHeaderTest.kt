package dev.tehcmanmax.saynudge.ui.screens

import androidx.compose.ui.graphics.Color
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.AppThemePreset
import dev.tehcmanmax.saynudge.ui.theme.paletteForPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class RemindersClearAllHeaderTest {

    @Test
    fun clearAllActionUsesExactLabelAndShowsOnlyWhenActiveRemindersExist() {
        assertEquals("Clear All", CLEAR_ALL_BUTTON_LABEL)
        assertFalse(shouldShowClearAllAction(emptyList()))

        val single = listOf(sampleActiveReminder(1L, "Call dentist"))
        assertTrue(shouldShowClearAllAction(single))

        val multiple = listOf(
            sampleActiveReminder(1L, "Call dentist"),
            sampleActiveReminder(2L, "Prepare presentation")
        )
        assertTrue(shouldShowClearAllAction(multiple))
    }

    @Test
    fun clearAllButtonColorMaintainsLegibleContrastAcrossAllSixThemePresets() {
        val presets = AppThemePreset.entries
        assertEquals(6, presets.size)
        assertTrue(presets.contains(AppThemePreset.DAYLIGHT_LAVENDER))
        assertTrue(presets.contains(AppThemePreset.OLED_MONO))

        presets.forEach { preset ->
            val palette = paletteForPreset(preset)
            val buttonColor = clearAllButtonContentColor(palette)
            val contrast = wcagContrastRatio(buttonColor, palette.background)

            assertNotEquals("Button color must differ from background for $preset", palette.background, buttonColor)
            assertEquals("Button color must come from theme palette accent for $preset", palette.accent, buttonColor)
            assertTrue(
                "Expected legible contrast >= 4.0 for $preset, got $contrast",
                contrast >= 4.0
            )
        }
    }

    private fun sampleActiveReminder(id: Long, title: String): ReminderEntity = ReminderEntity(
        id = id,
        title = title,
        rawTranscript = title,
        audioFilePath = "/tmp/r_$id.wav",
        audioDurationMs = 1_500L,
        createdAtMillis = 1_000L,
        expiresAtMillis = 10_000L
    )

    private fun wcagContrastRatio(first: Color, second: Color): Double {
        val l1 = relativeLuminance(first)
        val l2 = relativeLuminance(second)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(color: Color): Double {
        fun linearize(channel: Float): Double {
            val c = channel.toDouble()
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * linearize(color.red) +
            0.7152 * linearize(color.green) +
            0.0722 * linearize(color.blue)
    }
}
