package dev.tehcmanmax.saynudge.reminders

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import dev.tehcmanmax.saynudge.R
import dev.tehcmanmax.saynudge.SaynudgeApplication
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.ui.HomeActivity
import dev.tehcmanmax.saynudge.ui.theme.paletteForPreset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

object NotificationHelper {
    const val CHANNEL_REMINDERS = "saynudge_reminders"
    internal const val REMINDER_CHANNEL_LOCKSCREEN_VISIBILITY = Notification.VISIBILITY_PRIVATE
    internal const val REMINDER_NOTIFICATION_VISIBILITY = NotificationCompat.VISIBILITY_PRIVATE
    internal const val PUBLIC_VERSION_TITLE = "Saynudge reminder"
    private const val LEGACY_LOCKSCREEN_NOTIFICATION_ID = 4001
    private const val TEST_REMINDER_NOTIFICATION_ID = 9_999
    private const val REMINDER_NOTIF_OFFSET = 10_000

    internal data class PublicNotificationContent(
        val smallIconRes: Int,
        val accentColor: Int,
        val title: String,
        val category: String
    )

    internal fun publicReminderContent(accentColor: Int): PublicNotificationContent =
        PublicNotificationContent(
            smallIconRes = R.drawable.ic_mic_tile,
            accentColor = accentColor,
            title = PUBLIC_VERSION_TITLE,
            category = NotificationCompat.CATEGORY_REMINDER
        )

    internal fun buildPublicReminderNotification(
        context: Context,
        accentColor: Int
    ): Notification {
        val content = publicReminderContent(accentColor)
        return NotificationCompat.Builder(context, CHANNEL_REMINDERS)
            .setSmallIcon(content.smallIconRes)
            .setColor(content.accentColor)
            .setContentTitle(content.title)
            .setCategory(content.category)
            .build()
    }

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val reminderChannel = NotificationChannel(
            CHANNEL_REMINDERS,
            "Voice Reminders",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Scheduled voice reminder alerts from Saynudge"
            enableVibration(true)
            setShowBadge(true)
            lockscreenVisibility = REMINDER_CHANNEL_LOCKSCREEN_VISIBILITY
        }

        manager.createNotificationChannel(reminderChannel)

        // Clean up any legacy lock-screen shortcut notification from v0.1.0 upgrades
        runCatching {
            manager.cancel(LEGACY_LOCKSCREEN_NOTIFICATION_ID)
            manager.deleteNotificationChannel("saynudge_lockscreen_shortcut")
            manager.deleteNotificationChannel("saynudge_lockscreen_shortcut_v2")
        }
    }

    private const val SETTINGS_READ_TIMEOUT_MS = 500L

    /** Notification tint for the theme the user picked in Settings. */
    fun accentColorFor(settings: AppSettings): Int =
        paletteForPreset(settings.themePreset).accent.toArgb()

    /**
     * Reads the current theme so the notification icon and action text match the app.
     * Falls back to the default theme if settings can't be read quickly.
     */
    suspend fun themeAccentColor(context: Context): Int {
        val app = context.applicationContext as? SaynudgeApplication
        val settings = withTimeoutOrNull(SETTINGS_READ_TIMEOUT_MS) {
            try {
                app?.container?.settingsRepository?.currentSettings()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
        } ?: AppSettings()
        return accentColorFor(settings)
    }

    fun canPostNotifications(context: Context): Boolean {
        val permissionGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        return permissionGranted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    suspend fun showReminderNotification(context: Context, reminder: ReminderEntity) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)

        val openIntent = Intent(context, HomeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("open_reminder_id", reminder.id)
        }
        val openPending = PendingIntent.getActivity(
            context,
            (REMINDER_NOTIF_OFFSET + reminder.id).toInt(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snooze15Intent = Intent(context, ReminderAlarmReceiver::class.java).apply {
            action = ReminderAlarmReceiver.ACTION_SNOOZE_REMINDER
            putExtra(ReminderAlarmReceiver.EXTRA_REMINDER_ID, reminder.id)
        }
        val snooze15Pending = PendingIntent.getBroadcast(
            context,
            (REMINDER_NOTIF_OFFSET + 100_000 + reminder.id).toInt(),
            snooze15Intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snooze1hIntent = Intent(context, ReminderAlarmReceiver::class.java).apply {
            action = ReminderAlarmReceiver.ACTION_SNOOZE_REMINDER_1H
            putExtra(ReminderAlarmReceiver.EXTRA_REMINDER_ID, reminder.id)
        }
        val snooze1hPending = PendingIntent.getBroadcast(
            context,
            (REMINDER_NOTIF_OFFSET + 150_000 + reminder.id).toInt(),
            snooze1hIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val doneIntent = Intent(context, ReminderAlarmReceiver::class.java).apply {
            action = ReminderAlarmReceiver.ACTION_COMPLETE_REMINDER
            putExtra(ReminderAlarmReceiver.EXTRA_REMINDER_ID, reminder.id)
        }
        val donePending = PendingIntent.getBroadcast(
            context,
            (REMINDER_NOTIF_OFFSET + 200_000 + reminder.id).toInt(),
            doneIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val accentColor = themeAccentColor(context)
        val publicVersion = buildPublicReminderNotification(context, accentColor)

        val notification = NotificationCompat.Builder(context, CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_mic_tile)
            .setColor(accentColor)
            .setContentTitle(reminder.title)
            .setContentText("Tap to open & replay voice note")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(REMINDER_NOTIFICATION_VISIBILITY)
            .setPublicVersion(publicVersion)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .addAction(0, "Done ✓", donePending)
            .addAction(0, "+15m", snooze15Pending)
            .addAction(0, "+1h", snooze1hPending)
            .build()

        runCatching {
            NotificationManagerCompat.from(context)
                .notify(notificationIdFor(reminder.id), notification)
        }
    }

    suspend fun showTestReminderNotification(context: Context) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)

        val openIntent = Intent(context, HomeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context,
            TEST_REMINDER_NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val accentColor = themeAccentColor(context)
        val publicVersion = buildPublicReminderNotification(context, accentColor)

        val notification = NotificationCompat.Builder(context, CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_mic_tile)
            .setColor(accentColor)
            .setContentTitle("Saynudge Reminders Ready ✓")
            .setContentText("Exact AlarmManager delivery works without Google Services or background apps.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(REMINDER_NOTIFICATION_VISIBILITY)
            .setPublicVersion(publicVersion)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .build()

        runCatching {
            NotificationManagerCompat.from(context)
                .notify(TEST_REMINDER_NOTIFICATION_ID, notification)
        }
    }

    fun cancelReminderNotification(context: Context, reminderId: Long) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(notificationIdFor(reminderId))
        }
    }

    fun notificationIdFor(reminderId: Long): Int = (REMINDER_NOTIF_OFFSET + reminderId).toInt()
}
