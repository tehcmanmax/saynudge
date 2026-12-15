package dev.tehcmanmax.saynudge.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import dev.tehcmanmax.saynudge.SaynudgeApplication
import dev.tehcmanmax.saynudge.domain.ReminderStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Fires scheduled reminder notifications and daily lifecycle sweeps directly from Android's
 * [android.app.AlarmManager] with zero persistent background service or Google Play Services.
 *
 * Acquires a brief, bounded partial WakeLock synchronously inside [onReceive] so the CPU never
 * returns to Deep Doze before Room finishes reading the reminder and posting the notification.
 */
class ReminderAlarmReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_FIRE_REMINDER = "dev.tehcmanmax.saynudge.action.FIRE_REMINDER"
        const val ACTION_TEST_REMINDER = "dev.tehcmanmax.saynudge.action.TEST_REMINDER"
        const val ACTION_DAILY_RESET_4AM = "dev.tehcmanmax.saynudge.action.DAILY_RESET_4AM"
        const val ACTION_SNOOZE_REMINDER = "dev.tehcmanmax.saynudge.action.SNOOZE_REMINDER"
        const val ACTION_SNOOZE_REMINDER_1H = "dev.tehcmanmax.saynudge.action.SNOOZE_REMINDER_1H"
        const val ACTION_COMPLETE_REMINDER = "dev.tehcmanmax.saynudge.action.COMPLETE_REMINDER"
        const val EXTRA_REMINDER_ID = "extra_reminder_id"
        private const val WAKE_LOCK_TIMEOUT_MS = 15_000L
    }

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? SaynudgeApplication ?: return
        val pendingResult = goAsync()

        val wakeLock = runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "saynudge:reminder_alarm")?.apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        }.getOrNull()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    ACTION_FIRE_REMINDER -> {
                        val id = intent.getLongExtra(EXTRA_REMINDER_ID, -1L)
                        if (id > 0L) {
                            app.container.reminderRepository.reconcileCalendar()
                            val reminder = app.container.reminderRepository.getById(id)
                            if (reminder != null && reminder.status == ReminderStatus.ACTIVE) {
                                NotificationHelper.showReminderNotification(context, reminder)
                            }
                        }
                    }
                    ACTION_TEST_REMINDER -> {
                        NotificationHelper.showTestReminderNotification(context)
                    }
                    ACTION_DAILY_RESET_4AM -> {
                        app.container.reminderRepository.runLifecycleSweep()
                    }
                    ACTION_SNOOZE_REMINDER -> {
                        val id = intent.getLongExtra(EXTRA_REMINDER_ID, -1L)
                        if (id > 0L) {
                            NotificationHelper.cancelReminderNotification(context, id)
                            app.container.reminderRepository.snoozeReminder(id, minutes = 15L)
                        }
                    }
                    ACTION_SNOOZE_REMINDER_1H -> {
                        val id = intent.getLongExtra(EXTRA_REMINDER_ID, -1L)
                        if (id > 0L) {
                            NotificationHelper.cancelReminderNotification(context, id)
                            app.container.reminderRepository.snoozeReminder(id, minutes = 60L)
                        }
                    }
                    ACTION_COMPLETE_REMINDER -> {
                        val id = intent.getLongExtra(EXTRA_REMINDER_ID, -1L)
                        if (id > 0L) {
                            NotificationHelper.cancelReminderNotification(context, id)
                            app.container.reminderRepository.moveToBin(id)
                        }
                    }
                }
            } finally {
                runCatching {
                    if (wakeLock?.isHeld == true) wakeLock.release()
                }
                pendingResult.finish()
            }
        }
    }
}
