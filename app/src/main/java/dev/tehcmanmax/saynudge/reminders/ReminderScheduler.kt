package dev.tehcmanmax.saynudge.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.ReminderLifecyclePolicy
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * Coordinates exact/inexact reminder notifications, the 04:00 AM daily reset alarm,
 * and a periodic WorkManager safety net for 04:00 AM rollover & 30-day Bin purge.
 */
class ReminderScheduler(private val context: Context) {

    companion object {
        private const val REQUEST_CODE_4AM_RESET = 40_004
        private const val REMINDER_ALARM_OFFSET = 50_000
        private const val WORK_NAME_LIFECYCLE = "saynudge_lifecycle_safety_net"
    }

    private val alarmManager: AlarmManager
        get() = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun scheduleReminderAlarm(reminder: ReminderEntity) {
        val triggerAt = reminder.notifyAtMillis ?: return
        if (triggerAt <= System.currentTimeMillis()) return

        val pendingIntent = reminderPendingIntent(reminder.id)
        scheduleAlarmAt(triggerAt, pendingIntent)
    }

    fun cancelReminderAlarm(reminderId: Long) {
        alarmManager.cancel(reminderPendingIntent(reminderId))
        NotificationHelper.cancelReminderNotification(context, reminderId)
    }

    fun scheduleNext4AmReset(now: ZonedDateTime = ZonedDateTime.now()) {
        val nextReset = ReminderLifecyclePolicy.nextDailyResetAfter(now)
        val intent = Intent(context, ReminderAlarmReceiver::class.java).apply {
            action = ReminderAlarmReceiver.ACTION_DAILY_RESET_4AM
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_4AM_RESET,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        scheduleAlarmAt(nextReset.toInstant().toEpochMilli(), pendingIntent)
    }

    fun ensurePeriodicLifecycleWorker() {
        val request = PeriodicWorkRequestBuilder<DailyLifecycleWorker>(6, TimeUnit.HOURS).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME_LIFECYCLE,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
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

    private fun scheduleAlarmAt(triggerAtMillis: Long, pendingIntent: PendingIntent) {
        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else {
            true
        }
        runCatching {
            if (canExact) {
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
