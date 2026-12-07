package dev.tehcmanmax.saynudge.reminders

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.tehcmanmax.saynudge.SaynudgeApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? SaynudgeApplication ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                app.container.reminderRepository.rescheduleAllActiveAlarms()
            } finally {
                pendingResult.finish()
            }
        }
    }
}
