package dev.tehcmanmax.saynudge.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.tehcmanmax.saynudge.SaynudgeApplication
import dev.tehcmanmax.saynudge.domain.ReminderStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ReminderAlarmReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_FIRE_REMINDER = "dev.tehcmanmax.saynudge.action.FIRE_REMINDER"
        const val ACTION_DAILY_RESET_4AM = "dev.tehcmanmax.saynudge.action.DAILY_RESET_4AM"
        const val ACTION_SNOOZE_REMINDER = "dev.tehcmanmax.saynudge.action.SNOOZE_REMINDER"
        const val ACTION_COMPLETE_REMINDER = "dev.tehcmanmax.saynudge.action.COMPLETE_REMINDER"
        const val EXTRA_REMINDER_ID = "extra_reminder_id"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? SaynudgeApplication ?: return
        val pendingResult = goAsync()
        val repository = app.container.reminderRepository

        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    ACTION_FIRE_REMINDER -> {
                        val id = intent.getLongExtra(EXTRA_REMINDER_ID, -1L)
                        if (id > 0L) {
                            val reminder = repository.getById(id)
                            if (reminder != null && reminder.status == ReminderStatus.ACTIVE) {
                                NotificationHelper.showReminderNotification(context, reminder)
                            }
                        }
                    }
                    ACTION_DAILY_RESET_4AM -> {
                        repository.runLifecycleSweep()
                    }
                    ACTION_SNOOZE_REMINDER -> {
                        val id = intent.getLongExtra(EXTRA_REMINDER_ID, -1L)
                        if (id > 0L) {
                            NotificationHelper.cancelReminderNotification(context, id)
                            repository.snoozeReminder(id, minutes = 15L)
                        }
                    }
                    ACTION_COMPLETE_REMINDER -> {
                        val id = intent.getLongExtra(EXTRA_REMINDER_ID, -1L)
                        if (id > 0L) {
                            NotificationHelper.cancelReminderNotification(context, id)
                            repository.moveToBin(id)
                        }
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
