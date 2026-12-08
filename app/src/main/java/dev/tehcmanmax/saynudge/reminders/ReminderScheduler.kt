package dev.tehcmanmax.saynudge.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.ReminderLifecyclePolicy
import dev.tehcmanmax.saynudge.ui.MainActivity
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * Coordinates reliable reminder delivery on standard and de-Googled Android devices
 * (zero Google Play Services, zero persistent background service):
 *
 * - Scheduled user reminders use [AlarmManager.setAlarmClock] which wakes the device reliably
 *   out of Deep Doze to the exact second without needing Play Services or a background process.
 * - Daily reset housekeeping uses [AlarmManager.setExactAndAllowWhileIdle] (with inexact fallback)
 *   plus a periodic WorkManager safety net.
 */
interface ReminderAlarmScheduler {
    fun scheduleReminderAlarm(reminder: ReminderEntity)
    fun cancelReminderAlarm(reminderId: Long)
    fun scheduleNextDailyReset(
        now: ZonedDateTime = ZonedDateTime.now(),
        resetTime: LocalTime = ReminderLifecyclePolicy.DEFAULT_RESET_TIME
    )
}

class ReminderScheduler(private val context: Context) : ReminderAlarmScheduler {

    companion object {
        private const val REQUEST_CODE_DAILY_RESET = 40_004
        private const val REQUEST_CODE_TEST_REMINDER = 40_009
        private const val REMINDER_ALARM_OFFSET = 50_000
        private const val SHOW_INTENT_OFFSET = 80_000
        private const val PAST_GRACE_MS = 60_000L
    }

    private val alarmManager: AlarmManager
        get() = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun canScheduleExactAlarms(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }
    }

    fun isIgnoringBatteryOptimizations(): Boolean {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return true
        return powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    override fun scheduleReminderAlarm(reminder: ReminderEntity) {
        val triggerAt = reminder.notifyAtMillis ?: return
        val now = System.currentTimeMillis()
        if (triggerAt <= now - PAST_GRACE_MS) return

        val effectiveTrigger = maxOf(triggerAt, now + 500L)
        val pendingIntent = reminderPendingIntent(reminder.id)
        val showIntent = showReminderPendingIntent(reminder.id)
        scheduleUserAlarmClock(effectiveTrigger, showIntent, pendingIntent)
    }

    fun scheduleTestReminderInSeconds(seconds: Int = 5) {
        val triggerAt = System.currentTimeMillis() + seconds.coerceIn(2, 60) * 1_000L
        val intent = Intent(context, ReminderAlarmReceiver::class.java).apply {
            action = ReminderAlarmReceiver.ACTION_TEST_REMINDER
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_TEST_REMINDER,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val showIntent = showReminderPendingIntent(-1L)
        scheduleUserAlarmClock(triggerAt, showIntent, pendingIntent)
    }

    override fun cancelReminderAlarm(reminderId: Long) {
        alarmManager.cancel(reminderPendingIntent(reminderId))
        NotificationHelper.cancelReminderNotification(context, reminderId)
    }

    override fun scheduleNextDailyReset(
        now: ZonedDateTime,
        resetTime: LocalTime
    ) {
        val nextReset = ReminderLifecyclePolicy.nextDailyResetAfter(now, resetTime)
        val intent = Intent(context, ReminderAlarmReceiver::class.java).apply {
            action = ReminderAlarmReceiver.ACTION_DAILY_RESET_4AM
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_DAILY_RESET,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        scheduleBackgroundHousekeepingAlarm(nextReset.toInstant().toEpochMilli(), pendingIntent)
    }

    private fun reminderPendingIntent(reminderId: Long): PendingIntent {
        val intent = Intent(context, ReminderAlarmReceiver::class.java).apply {
            action = ReminderAlarmReceiver.ACTION_FIRE_REMINDER
            putExtra(ReminderAlarmReceiver.EXTRA_REMINDER_ID, reminderId)
        }
        return PendingIntent.getBroadcast(
            context,
            (REMINDER_ALARM_OFFSET + reminderId).toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun showReminderPendingIntent(reminderId: Long): PendingIntent {
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (reminderId > 0L) {
                putExtra("open_reminder_id", reminderId)
            }
        }
        return PendingIntent.getActivity(
            context,
            (SHOW_INTENT_OFFSET + reminderId.coerceAtLeast(0L)).toInt(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * Uses [AlarmManager.setAlarmClock] as primary delivery so scheduled reminders wake Deep Doze
     * accurately on de-Googled / GrapheneOS / Android 14+ devices with zero background service.
     */
    private fun scheduleUserAlarmClock(
        triggerAtMillis: Long,
        showIntent: PendingIntent,
        operation: PendingIntent
    ) {
        val scheduled = runCatching {
            alarmManager.setAlarmClock(
                AlarmManager.AlarmClockInfo(triggerAtMillis, showIntent),
                operation
            )
            true
        }.getOrDefault(false)

        if (!scheduled) {
            scheduleBackgroundHousekeepingAlarm(triggerAtMillis, operation)
        }
    }

    private fun scheduleBackgroundHousekeepingAlarm(
        triggerAtMillis: Long,
        pendingIntent: PendingIntent
    ) {
        runCatching {
            if (canScheduleExactAlarms()) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAtMillis,
                    pendingIntent
                )
            }
        }
    }
}
