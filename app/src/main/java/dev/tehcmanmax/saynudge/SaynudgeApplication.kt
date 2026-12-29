package dev.tehcmanmax.saynudge

import android.app.Application
import android.content.ComponentCallbacks2
import android.os.Handler
import android.os.Looper
import android.util.Log
import dev.tehcmanmax.saynudge.ai.AndroidKeywordModelAssets
import dev.tehcmanmax.saynudge.ai.BundledNudgeKeywordModel
import dev.tehcmanmax.saynudge.ai.LegacyKeywordModelCleanup
import dev.tehcmanmax.saynudge.ai.NudgeKeywordSpotterEngine
import dev.tehcmanmax.saynudge.ai.NudgeKeywordStopManager
import dev.tehcmanmax.saynudge.ai.OnDeviceOfflineEngine
import dev.tehcmanmax.saynudge.ai.SileroSpeechProbabilityStream
import dev.tehcmanmax.saynudge.ai.SilenceAutoStopManager
import dev.tehcmanmax.saynudge.ai.TranscriptionRouter
import dev.tehcmanmax.saynudge.ai.VoskModelManager
import dev.tehcmanmax.saynudge.audio.AudioPlayerController
import dev.tehcmanmax.saynudge.audio.VoiceRecorderController
import dev.tehcmanmax.saynudge.calendar.CalendarSyncManager
import dev.tehcmanmax.saynudge.data.db.SaynudgeDatabase
import dev.tehcmanmax.saynudge.data.prefs.SettingsRepository
import dev.tehcmanmax.saynudge.data.repository.ReminderRepository
import dev.tehcmanmax.saynudge.network.OfflineGuardInterceptor
import dev.tehcmanmax.saynudge.network.OfflineModeGate
import dev.tehcmanmax.saynudge.reminders.NotificationHelper
import dev.tehcmanmax.saynudge.reminders.ReminderScheduler
import dev.tehcmanmax.saynudge.ui.VoiceCaptureCoordinator
import dev.tehcmanmax.saynudge.ui.VoiceEditCoordinator
import dev.tehcmanmax.saynudge.widget.TasksWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import okhttp3.OkHttpClient
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

class SaynudgeContainer(private val app: Application) {
    private companion object {
        const val TAG = "SaynudgeContainer"
    }

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val offlineModeGate = OfflineModeGate(initialOffline = true)

    val httpClient: OkHttpClient by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        OkHttpClient.Builder()
            .addInterceptor(OfflineGuardInterceptor(offlineModeGate))
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    val database: SaynudgeDatabase by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        SaynudgeDatabase.build(app)
    }

    val settingsRepository: SettingsRepository by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        SettingsRepository(app, offlineModeGate)
    }

    val reminderScheduler: ReminderScheduler by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        ReminderScheduler(app)
    }

    val calendarSyncManager: CalendarSyncManager by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        CalendarSyncManager(app)
    }

    private val voskModelManagerLazy = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        VoskModelManager(app, httpClient, appScope)
    }
    val voskModelManager: VoskModelManager by voskModelManagerLazy

    val onDeviceOfflineEngine: OnDeviceOfflineEngine by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        OnDeviceOfflineEngine(app, voskModelManager)
    }

    val transcriptionRouter: TranscriptionRouter by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        TranscriptionRouter(
            httpClient = httpClient,
            offlineModeGate = offlineModeGate,
            offlineEngine = onDeviceOfflineEngine
        )
    }

    val reminderRepository: ReminderRepository by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        ReminderRepository(
            dao = database.reminderDao(),
            settingsRepository = settingsRepository,
            scheduler = reminderScheduler,
            calendarSyncManager = calendarSyncManager,
            onRemindersChanged = { TasksWidgetProvider.refreshAll(app) }
        )
    }

    val audioPlayer: AudioPlayerController by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        AudioPlayerController()
    }

    /**
     * Single process-wide microphone recorder so two Activities can never hold overlapping
     * [android.media.AudioRecord] handles.
     */
    val voiceRecorder: VoiceRecorderController by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        VoiceRecorderController(app, appScope)
    }

    /**
     * Spec 010: the "nudge" keyword model ships inside the APK (`assets/kws/`), so it is ready on
     * first launch with no download. Its readiness drives the Capture hint copy.
     */
    val bundledNudgeKeywordModel: BundledNudgeKeywordModel by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        BundledNudgeKeywordModel(AndroidKeywordModelAssets(app.assets))
    }

    private val nudgeKeywordStopManagerLazy = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        val mainHandler = Handler(Looper.getMainLooper())
        NudgeKeywordStopManager(
            scope = appScope,
            isModelAvailable = { bundledNudgeKeywordModel.isAvailable() },
            engine = NudgeKeywordSpotterEngine(app.assets, bundledNudgeKeywordModel),
            describeModelStatus = { bundledNudgeKeywordModel.lastStatus?.name ?: "unchecked" },
            activeRecordingId = { voiceRecorder.activeRecordingId() },
            attachFrameListener = { recordingId, listener ->
                voiceRecorder.attachFrameListener(recordingId, listener)
            },
            postToMain = { action -> mainHandler.post(action) }
        )
    }

    /**
     * Spec 008 "say nudge to finish": keyword detection armed only during main capture
     * recordings, tapping [voiceRecorder]'s frames (never a second AudioRecord).
     */
    val nudgeKeywordStopManager: NudgeKeywordStopManager by nudgeKeywordStopManagerLazy

    /**
     * Opt-in "finish when I stop talking": Silero VAD (bundled `assets/vad/`) on the active
     * recording's frames ends a main capture recording after the pause chosen in Settings.
     */
    val silenceAutoStopManager: SilenceAutoStopManager by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        val mainHandler = Handler(Looper.getMainLooper())
        SilenceAutoStopManager(
            scope = appScope,
            silenceMsForNextRecording = {
                settingsRepository.currentSettings().let { s ->
                    if (s.autoStopOnSilence) s.autoStopSilenceMs else null
                }
            },
            openDetector = { SileroSpeechProbabilityStream(app.assets) },
            activeRecordingId = { voiceRecorder.activeRecordingId() },
            attachFrameListener = { recordingId, listener ->
                voiceRecorder.attachFrameListener(recordingId, listener)
            },
            postToMain = { action -> mainHandler.post(action) }
        )
    }

    private val voiceEditCoordinatorLazy = lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        val tempDir = File(app.cacheDir, "voice_edit_tmp")
        VoiceEditCoordinator(
            scope = appScope,
            isMainCaptureBusy = { captureCoordinator.isProcessing.value || voiceRecorder.hasActiveCapture() },
            createTempAudioFile = {
                tempDir.mkdirs()
                File(tempDir, "edit_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.wav")
            },
            startHardwareRecording = { tempFile -> voiceRecorder.startRecording(tempFile) },
            beginStopForSave = { voiceRecorder.beginStopForSave() },
            awaitClip = { session -> voiceRecorder.awaitClip(session) },
            releaseHardwareImmediate = { voiceRecorder.releaseImmediate() },
            stopAudioPlayback = { audioPlayer.stop() },
            currentSettings = { settingsRepository.currentSettings() },
            processAudio = { file, settings, now ->
                transcriptionRouter.processAudio(file, settings, now)
            },
            callbackDispatcher = Dispatchers.Main.immediate
        )
    }

    /**
     * Dedicated temporary-file voice-editing coordinator for [EditReminderDialog].
     * Always deletes temp WAV files after transcription/cancel and never overwrites saved audio.
     */
    val voiceEditCoordinator: VoiceEditCoordinator by voiceEditCoordinatorLazy

    /**
     * Single process-wide capture, transcription, and persistence pipeline shared across
     * HomeActivity and LockScreenCaptureActivity so finishing a recording always saves & schedules.
     */
    val captureCoordinator: VoiceCaptureCoordinator by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        VoiceCaptureCoordinator.create(
            context = app,
            container = this,
            isVoiceEditActive = {
                voiceEditCoordinatorLazy.isInitialized() && voiceEditCoordinator.isActive()
            }
        )
    }

    /**
     * Spec 010 REQ-06: delete the keyword model v0.3.0 downloaded to
     * `filesDir/sherpa_models/kws-gigaspeech-3.3m` (and its partial download). Call off the main
     * thread; failures are logged locally and ignored.
     */
    fun cleanUpLegacyKeywordModel() {
        val outcome = LegacyKeywordModelCleanup.run(
            sherpaRoot = File(app.filesDir, VoskModelManager.SHERPA_MODELS_DIR),
            cacheDir = app.cacheDir
        )
        outcome.failures.forEach { (entry, error) ->
            Log.w(TAG, "Could not delete legacy keyword model file ${entry.name}", error)
        }
        if (outcome.deleted.isNotEmpty()) {
            Log.i(TAG, "Removed ${outcome.deleted.size} legacy keyword model item(s); the model is now built in")
        }
    }

    fun releaseIdleNativeMemory() {
        if (voskModelManagerLazy.isInitialized()) {
            voskModelManager.releaseCachedModel()
        }
        if (nudgeKeywordStopManagerLazy.isInitialized()) {
            nudgeKeywordStopManager.releaseModel()
        }
    }
}

class SaynudgeApplication : Application() {
    lateinit var container: SaynudgeContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = SaynudgeContainer(this)

        // Defer all disk/WorkManager/DB warm-up off the main thread so cold launch and
        // Accessibility Service wakeups stay instant and lightweight.
        container.appScope.launch(Dispatchers.IO) {
            NotificationHelper.ensureChannels(this@SaynudgeApplication)
            // Hydrate SettingsRepository so OfflineModeGate reflects persisted DataStore state.
            container.settingsRepository.currentSettings()
            // Reschedule all active reminder alarms (exact, Doze-safe) and sweep expired items
            container.reminderRepository.rescheduleAllActiveAlarms()
        }
        container.appScope.launch(Dispatchers.IO) {
            container.settingsRepository.settingsFlow.map { it.calendarSyncEnabled }
                .distinctUntilChanged().collectLatest { enabled ->
                    if (enabled) container.calendarSyncManager.changes().collect {
                        container.reminderRepository.reconcileCalendar()
                    }
                }
        }
        // Independent job so a cleanup failure can never affect the warm-up above (and vice versa).
        container.appScope.launch(Dispatchers.IO) {
            runCatching { container.cleanUpLegacyKeywordModel() }
                .onFailure { Log.w("SaynudgeApplication", "Legacy keyword model cleanup failed", it) }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            container.releaseIdleNativeMemory()
        }
    }
}
