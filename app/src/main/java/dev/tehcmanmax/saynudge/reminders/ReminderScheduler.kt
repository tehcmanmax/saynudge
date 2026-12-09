package dev.tehcmanmax.saynudge.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.ReminderLifecyclePolicy
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * Coordinates reliable reminder delivery on standard and de-Googled Android devices
 * (zero Google Play Services, zero persistent background service):
 *
 * - Scheduled user reminders and daily reset housekeeping use
 *   [AlarmManager.setExactAndAllowWhileIdle] (with inexact fallback), which fires out of Doze
 *   without Play Services or a background process. Daily reset also has a WorkManager safety net.
 * - Reminders must NEVER use [AlarmManager.setAlarmClock]: Android then treats Saynudge as the
 *   user's next alarm clock, and the Quick Settings / lock-screen "next alarm" shortcut opens
 *   Saynudge instead of the Clock app.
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
        scheduleExactAlarm(effectiveTrigger, reminderPendingIntent(reminder.id))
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
        scheduleExactAlarm(triggerAt, pendingIntent)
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
        scheduleExactAlarm(nextReset.toInstant().toEpochMilli(), pendingIntent)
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

    private fun scheduleExactAlarm(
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
