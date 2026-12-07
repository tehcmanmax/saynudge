package dev.tehcmanmax.saynudge.reminders

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.tehcmanmax.saynudge.SaynudgeApplication

/**
 * Periodic WorkManager safety net ensuring 04:00 AM daily resets and 30-day Bin purges
 * execute reliably even if the device was powered off or in deep Doze at 04:00 AM.
 */
class DailyLifecycleWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? SaynudgeApplication ?: return Result.failure()
        app.container.reminderRepository.runLifecycleSweep()
        return Result.success()
    }
}
