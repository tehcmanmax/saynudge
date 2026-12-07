package dev.tehcmanmax.saynudge

import android.app.Application
import dev.tehcmanmax.saynudge.ai.OnDeviceOfflineEngine
import dev.tehcmanmax.saynudge.ai.TranscriptionRouter
import dev.tehcmanmax.saynudge.ai.VoskModelManager
import dev.tehcmanmax.saynudge.audio.AudioPlayerController
import dev.tehcmanmax.saynudge.calendar.CalendarSyncManager
import dev.tehcmanmax.saynudge.data.db.SaynudgeDatabase
import dev.tehcmanmax.saynudge.data.prefs.SettingsRepository
import dev.tehcmanmax.saynudge.data.repository.ReminderRepository
import dev.tehcmanmax.saynudge.network.OfflineGuardInterceptor
import dev.tehcmanmax.saynudge.network.OfflineModeGate
import dev.tehcmanmax.saynudge.reminders.NotificationHelper
import dev.tehcmanmax.saynudge.reminders.ReminderScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class SaynudgeContainer(app: Application) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val offlineModeGate = OfflineModeGate(initialOffline = false)

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(OfflineGuardInterceptor(offlineModeGate))
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    val database: SaynudgeDatabase = SaynudgeDatabase.build(app)
    val settingsRepository = SettingsRepository(app, offlineModeGate)
    val reminderScheduler = ReminderScheduler(app)
    val calendarSyncManager = CalendarSyncManager(app)
    val voskModelManager = VoskModelManager(app, httpClient)
    val onDeviceOfflineEngine = OnDeviceOfflineEngine(app, voskModelManager)

    val transcriptionRouter = TranscriptionRouter(
        httpClient = httpClient,
        offlineModeGate = offlineModeGate,
        offlineEngine = onDeviceOfflineEngine
    )

    val reminderRepository = ReminderRepository(
        dao = database.reminderDao(),
        settingsRepository = settingsRepository,
        scheduler = reminderScheduler,
        calendarSyncManager = calendarSyncManager
    )

    val audioPlayer = AudioPlayerController()
}

class SaynudgeApplication : Application() {
    lateinit var container: SaynudgeContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = SaynudgeContainer(this)
        NotificationHelper.ensureChannels(this)
        container.reminderScheduler.ensurePeriodicLifecycleWorker()

        container.appScope.launch(Dispatchers.IO) {
            val settings = container.settingsRepository.currentSettings()
            container.offlineModeGate.setOffline(settings.offlineMode)
            container.reminderScheduler.scheduleNextDailyReset(resetTime = settings.resetTime)
            if (settings.lockScreenNotificationEnabled) {
                NotificationHelper.updateLockScreenShortcutNotification(this@SaynudgeApplication, true)
            }
            container.reminderRepository.runLifecycleSweep()
        }
    }
}
