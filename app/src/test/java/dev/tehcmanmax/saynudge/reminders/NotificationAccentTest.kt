package dev.tehcmanmax.saynudge.reminders

import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.AppThemePreset
import org.junit.Assert.assertEquals
import org.junit.Test

/** Notification icons follow the theme the user picked, not a fixed purple. */
class NotificationAccentTest {

    @Test
    fun greenThemeTintsNotificationsGreen() {
        val color = NotificationHelper.accentColorFor(AppSettings(themePreset = AppThemePreset.EMERALD_NOIR))
        assertEquals(0xFF10B981.toInt(), color)
    }
}
