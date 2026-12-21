package dev.tehcmanmax.saynudge.reminders

import android.app.Notification
import androidx.core.app.NotificationCompat
import dev.tehcmanmax.saynudge.R
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.AppThemePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Ensures reminder notifications respect Android's lock-screen sensitive notification setting
 * and provide a redacted public version without leaking reminder text.
 */
class NotificationPrivacyTest {

    @Test
    fun reminderChannelAndNotificationUsePrivateVisibility() {
        assertEquals(
            Notification.VISIBILITY_PRIVATE,
            NotificationHelper.REMINDER_CHANNEL_LOCKSCREEN_VISIBILITY
        )
        assertEquals(
            NotificationCompat.VISIBILITY_PRIVATE,
            NotificationHelper.REMINDER_NOTIFICATION_VISIBILITY
        )
    }

    @Test
    fun publicReminderContentUsesGenericLabelAndThemeAccent() {
        val accentColor = NotificationHelper.accentColorFor(
            AppSettings(themePreset = AppThemePreset.EMERALD_NOIR)
        )
        val content = NotificationHelper.publicReminderContent(accentColor)

        assertEquals(R.drawable.ic_mic_tile, content.smallIconRes)
        assertEquals(accentColor, content.accentColor)
        assertEquals(NotificationHelper.PUBLIC_VERSION_TITLE, content.title)
        assertEquals("Saynudge reminder", content.title)
        assertEquals(NotificationCompat.CATEGORY_REMINDER, content.category)
    }

    @Test
    fun notificationHelperNeverUsesPublicVisibilityAndAttachesPublicVersion() {
        val sourceFile = listOf(
            File("src/main/java/dev/tehcmanmax/saynudge/reminders/NotificationHelper.kt"),
            File("app/src/main/java/dev/tehcmanmax/saynudge/reminders/NotificationHelper.kt")
        ).firstOrNull { it.isFile }
        assertTrue("Could not locate NotificationHelper.kt", sourceFile != null)

        val codeLines = sourceFile!!.readLines()
            .map { it.trim() }
            .filterNot { it.startsWith("*") || it.startsWith("//") || it.startsWith("/*") }

        assertFalse(
            "NotificationHelper must not use VISIBILITY_PUBLIC",
            codeLines.any { it.contains("VISIBILITY_PUBLIC") }
        )
        assertTrue(
            "NotificationHelper must set channel lockscreenVisibility to REMINDER_CHANNEL_LOCKSCREEN_VISIBILITY",
            codeLines.any { it.contains("lockscreenVisibility = REMINDER_CHANNEL_LOCKSCREEN_VISIBILITY") }
        )
        val publicVersionCalls = codeLines.count { it.contains(".setPublicVersion(") }
        assertEquals(
            "Both reminder and test reminder notifications must attach a redacted publicVersion",
            2,
            publicVersionCalls
        )
    }
}
