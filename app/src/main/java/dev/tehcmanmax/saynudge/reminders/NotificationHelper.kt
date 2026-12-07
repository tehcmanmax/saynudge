package dev.tehcmanmax.saynudge.reminders

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.tehcmanmax.saynudge.R
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.ui.LockScreenCaptureActivity
import dev.tehcmanmax.saynudge.ui.MainActivity

object NotificationHelper {
    const val CHANNEL_REMINDERS = "saynudge_reminders"
    const val CHANNEL_LOCKSCREEN_SHORTCUT = "saynudge_lockscreen_shortcut_v2"

    const val LOCKSCREEN_NOTIFICATION_ID = 4001
    private const val REMINDER_NOTIF_OFFSET = 10_000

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
        }

        val lockScreenChannel = NotificationChannel(
            CHANNEL_LOCKSCREEN_SHORTCUT,
            "Lock-Screen Quick Capture",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Silent one-tap shortcut visible on your lock screen (including Pixel devices)"
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
        }

        manager.createNotificationChannel(reminderChannel)
        manager.createNotificationChannel(lockScreenChannel)
    }

    fun canPostNotifications(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun showReminderNotification(context: Context, reminder: ReminderEntity) {
        if (!canPostNotifications(context)) return
        ensureChannels(context)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("open_reminder_id", reminder.id)
        }
        val openPending = PendingIntent.getActivity(
            context,
            (REMINDER_NOTIF_OFFSET + reminder.id).toInt(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snoozeIntent = Intent(context, ReminderAlarmReceiver::class.java).apply {
            action = ReminderAlarmReceiver.ACTION_SNOOZE_REMINDER
            putExtra(ReminderAlarmReceiver.EXTRA_REMINDER_ID, reminder.id)
        }
        val snoozePending = PendingIntent.getBroadcast(
            context,
            (REMINDER_NOTIF_OFFSET + 100_000 + reminder.id).toInt(),
            snoozeIntent,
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

        val notification = NotificationCompat.Builder(context, CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_mic_tile)
            .setContentTitle(reminder.title)
            .setContentText(
                reminder.rawTranscript.takeIf { it.isNotBlank() && it != reminder.title }
                    ?: "Tap to open & replay voice note"
            )
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    reminder.rawTranscript.ifBlank { reminder.title }
                )
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .addAction(0, "Snooze 15m", snoozePending)
            .addAction(0, "Move to Bin", donePending)
            .build()

        runCatching {
            NotificationManagerCompat.from(context)
                .notify(notificationIdFor(reminder.id), notification)
        }
    }

    fun cancelReminderNotification(context: Context, reminderId: Long) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(notificationIdFor(reminderId))
        }
    }

    fun updateLockScreenShortcutNotification(context: Context, enabled: Boolean) {
        ensureChannels(context)
        val manager = NotificationManagerCompat.from(context)
        if (!enabled) {
            runCatching { manager.cancel(LOCKSCREEN_NOTIFICATION_ID) }
            return
        }
        if (!canPostNotifications(context)) return

        val captureIntent = Intent(context, LockScreenCaptureActivity::class.java).apply {
            action = LockScreenCaptureActivity.ACTION_QUICK_CAPTURE
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val capturePending = PendingIntent.getActivity(
            context,
            LOCKSCREEN_NOTIFICATION_ID,
            captureIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_LOCKSCREEN_SHORTCUT)
            .setSmallIcon(R.drawable.ic_mic_tile)
            .setContentTitle("Saynudge Quick Voice Reminder")
            .setContentText("Tap to record a voice reminder over your lock screen")
            .setOngoing(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(capturePending)
            .addAction(R.drawable.ic_mic_tile, "Record Now", capturePending)
            .build()

        runCatching {
            manager.notify(LOCKSCREEN_NOTIFICATION_ID, notification)
        }
    }

    fun notificationIdFor(reminderId: Long): Int = (REMINDER_NOTIF_OFFSET + reminderId).toInt()
}
