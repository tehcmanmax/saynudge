package dev.tehcmanmax.saynudge.ui

import android.app.Application
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.tehcmanmax.saynudge.SaynudgeApplication
import dev.tehcmanmax.saynudge.ai.OfflineModelDownloadState
import dev.tehcmanmax.saynudge.audio.VoiceRecorderController
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.AiProviderType
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.AppThemePreset
import dev.tehcmanmax.saynudge.domain.DeviceCalendar
import dev.tehcmanmax.saynudge.domain.OfflineModelOption
import dev.tehcmanmax.saynudge.domain.ReminderLifecyclePolicy
import dev.tehcmanmax.saynudge.domain.WidgetSizePreset
import dev.tehcmanmax.saynudge.reminders.NotificationHelper
import dev.tehcmanmax.saynudge.triggers.HardwareTriggerBus
import dev.tehcmanmax.saynudge.widget.TasksWidgetProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicBoolean

@Immutable
data class CaptureBannerState(
    val reminder: ReminderEntity,
    val warningMessage: String? = null
)

class SaynudgeViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as SaynudgeApplication
    private val container = app.container
    private val repository by lazy { container.reminderRepository }
    private val settingsRepo by lazy { container.settingsRepository }
    private val router by lazy { container.transcriptionRouter }
    private val calendarManager by lazy { container.calendarSyncManager }
    private val voskManager by lazy { container.voskModelManager }
    private val audioPlayer by lazy { container.audioPlayer }

    /** Process-wide single microphone recorder shared safely across capture hosts. */
    val recorder: VoiceRecorderController = container.voiceRecorder

    private val stopInFlight = AtomicBoolean(false)

    val settings: StateFlow<AppSettings> = settingsRepo.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AppSettings()
    )

    val activeReminders: StateFlow<List<ReminderEntity>> = repository.activeReminders.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    val binnedReminders: StateFlow<List<ReminderEntity>> = repository.binnedReminders.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    val playingReminderId: StateFlow<Long?> get() = audioPlayer.playingReminderId
    val offlineDownloadState: StateFlow<OfflineModelDownloadState> get() = voskManager.downloadState
    val installedOfflineModelIds: StateFlow<Set<String>> get() = voskManager.installedModelIds

    private val _isProcessing = MutableStateFlow(false)
    val isProcessing: StateFlow<Boolean> = _isProcessing.asStateFlow()

    private val _isTestingApi = MutableStateFlow(false)
    val isTestingApi: StateFlow<Boolean> = _isTestingApi.asStateFlow()

    private val _apiTestStatus = MutableStateFlow<String?>(null)
    val apiTestStatus: StateFlow<String?> = _apiTestStatus.asStateFlow()

    private val _lastCaptured = MutableStateFlow<CaptureBannerState?>(null)
    val lastCaptured: StateFlow<CaptureBannerState?> = _lastCaptured.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _deviceCalendars = MutableStateFlow<List<DeviceCalendar>>(emptyList())
    val deviceCalendars: StateFlow<List<DeviceCalendar>> = _deviceCalendars.asStateFlow()

    init {
        runLifecycleSweepQuietly()
    }

    fun toggleRecordingFromHardwareTrigger() {
        if (_isProcessing.value || stopInFlight.get()) return
        if (recorder.isRecording.value) {
            stopAndProcessRecording()
        } else {
            startRecording()
        }
    }

    fun startRecording(): Boolean {
        if (_isProcessing.value || stopInFlight.get()) return false
        audioPlayer.stop()
        _lastCaptured.value = null
        val started = recorder.startRecording()
        if (!started) {
            _statusMessage.value = "Microphone permission is required to record voice reminders."
        }
        return started
    }

    fun stopAndProcessRecording() {
        if (!stopInFlight.compareAndSet(false, true)) return
        // Immediately stop hardware AudioRecord synchronously (0 ms delay) before transcribing.
        recorder.stopHardwareCaptureImmediately()
        // Run on appScope so even if the lock-screen activity closes immediately after
        // releasing the microphone, transcription and Room saving still complete cleanly.
        container.appScope.launch {
            try {
                val clip = recorder.stopRecording()
                if (clip == null) {
                    _statusMessage.value = "Speak briefly before pressing Vol+ & Vol− again."
                    return@launch
                }
                _isProcessing.value = true
                try {
                    val now = ZonedDateTime.now()
                    val currentSettings = settingsRepo.currentSettings()
                    val result = router.processAudio(
                        audioFile = clip.file,
                        settings = currentSettings,
                        now = now
                    )
                    val saved = repository.createFromTranscription(
                        audioFile = clip.file,
                        durationMs = clip.durationMs,
                        transcription = result,
                        createdAt = now
                    )
                    _lastCaptured.value = CaptureBannerState(
                        reminder = saved,
                        warningMessage = result.warningMessage
                    )
                } catch (error: Exception) {
                    _statusMessage.value = "Could not process recording: ${error.message ?: "unknown error"}"
                } finally {
                    _isProcessing.value = false
                }
            } finally {
                stopInFlight.set(false)
            }
        }
    }

    /**
     * Ensures the microphone never stays active when the user backgrounds the app or turns
     * the screen off mid-recording: stops hardware capture immediately and saves valid speech.
     */
    fun stopRecordingIfActiveOnBackground() {
        if (recorder.isRecording.value) {
            stopAndProcessRecording()
        }
    }

    fun releaseMicrophoneImmediate() {
        recorder.releaseImmediate()
    }

    fun clearLastCaptured() {
        _lastCaptured.value = null
    }

    fun consumeStatusMessage() {
        _statusMessage.value = null
    }

    fun togglePlayback(reminder: ReminderEntity) {
        audioPlayer.togglePlayback(reminder.id, reminder.audioFilePath)
    }

    fun moveToBin(reminderId: Long) {
        viewModelScope.launch {
            if (playingReminderId.value == reminderId) audioPlayer.stop()
            repository.moveToBin(reminderId)
            if (_lastCaptured.value?.reminder?.id == reminderId) {
                _lastCaptured.value = null
            }
        }
    }

    fun restoreFromBin(reminderId: Long) {
        viewModelScope.launch {
            repository.restoreFromBin(reminderId)
            _statusMessage.value = "Reminder restored from Bin."
        }
    }

    fun deleteForever(reminderId: Long) {
        viewModelScope.launch {
            if (playingReminderId.value == reminderId) audioPlayer.stop()
            repository.deletePermanently(reminderId)
        }
    }

    fun emptyBin() {
        viewModelScope.launch {
            audioPlayer.stop()
            val removed = repository.emptyBin()
            if (removed > 0) {
                _statusMessage.value = "Permanently deleted $removed item(s) and audio files."
            }
        }
    }

    fun updateReminder(reminderId: Long, title: String, date: LocalDate?, time: LocalTime?) {
        viewModelScope.launch {
            val updated = repository.updateReminderDetails(reminderId, title, date, time)
            if (updated != null && _lastCaptured.value?.reminder?.id == reminderId) {
                _lastCaptured.value = _lastCaptured.value?.copy(reminder = updated)
            }
            _statusMessage.value = "Reminder updated."
        }
    }

    fun runLifecycleSweepNow() {
        viewModelScope.launch {
            val resetLabel = ReminderLifecyclePolicy.formatResetTime(settingsRepo.currentSettings().resetTime)
            val report = repository.runLifecycleSweep()
            _statusMessage.value =
                "$resetLabel reset check: ${report.movedToBinCount} moved to Bin, ${report.permanentlyPurgedCount} permanently purged."
        }
    }

    private fun runLifecycleSweepQuietly() {
        viewModelScope.launch {
            repository.runLifecycleSweep()
        }
    }

    // Settings updates
    fun setOfflineMode(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.setOfflineMode(enabled)
            _statusMessage.value = if (enabled) {
                "Offline — all outbound network requests blocked."
            } else {
                "Online — cloud AI speech recognition enabled."
            }
        }
    }

    fun setThemePreset(preset: AppThemePreset) {
        viewModelScope.launch {
            settingsRepo.setThemePreset(preset)
            TasksWidgetProvider.refreshAll(app)
        }
    }

    fun setWidgetSizePreset(preset: WidgetSizePreset) {
        viewModelScope.launch {
            settingsRepo.setWidgetSizePreset(preset)
            TasksWidgetProvider.refreshAll(app)
        }
    }

    fun pinTasksWidget() {
        val pinned = TasksWidgetProvider.requestPinWidget(app)
        _statusMessage.value = if (pinned) {
            "Confirm to place the Saynudge Tasks widget on your home screen."
        } else {
            "Long-press your home screen → Widgets → Saynudge Tasks to add and resize."
        }
    }

    fun setDailyResetTime(hour: Int, minute: Int) {
        viewModelScope.launch {
            settingsRepo.setResetTime(hour, minute)
            val newTime = LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
            repository.applyNewResetTime(newTime)
            _statusMessage.value =
                "Daily reset time updated to ${ReminderLifecyclePolicy.formatResetTime(newTime)}."
        }
    }

    fun setAiProvider(provider: AiProviderType) {
        viewModelScope.launch {
            _apiTestStatus.value = null
            settingsRepo.setAiProvider(provider)
        }
    }

    fun setGroqApiKey(key: String) {
        viewModelScope.launch {
            settingsRepo.setGroqApiKey(key)
            _statusMessage.value = "Groq API key saved locally."
        }
    }

    fun setGeminiConfig(key: String, modelOverride: String) {
        viewModelScope.launch {
            settingsRepo.setGeminiConfig(key, modelOverride)
            _statusMessage.value = "Gemini settings saved locally."
        }
    }

    fun setCustomEndpoint(baseUrl: String, apiKey: String, sttModel: String, llmModel: String) {
        viewModelScope.launch {
            settingsRepo.setCustomEndpoint(baseUrl, apiKey, sttModel, llmModel)
            _statusMessage.value = "Custom AI endpoint saved locally."
        }
    }

    fun testActiveAiProvider() {
        viewModelScope.launch {
            _isTestingApi.value = true
            _apiTestStatus.value = "Testing connection..."
            val current = settingsRepo.currentSettings()
            val result = router.testOnlineProvider(current)
            _apiTestStatus.value = result.fold(
                onSuccess = { model -> "Connected ✓ Ready using $model" },
                onFailure = { err -> "Failed: ${err.message ?: "unknown error"}" }
            )
            _isTestingApi.value = false
        }
    }

    fun downloadOfflineModel(option: OfflineModelOption) {
        viewModelScope.launch {
            val current = settingsRepo.currentSettings()
            if (current.offlineMode) {
                _statusMessage.value = "Temporarily switch Connection to Online to download the ${option.displayName} model, then switch back to Offline."
                return@launch
            }
            val result = voskManager.downloadModel(option)
            result.onSuccess {
                settingsRepo.setOfflineVoskModelId(option.id)
                _statusMessage.value = "Downloaded ${option.displayName} offline model — ready for 100% offline use."
            }.onFailure { err ->
                _statusMessage.value = "Model download failed: ${err.message ?: "network error"}"
            }
        }
    }

    fun selectOfflineModel(option: OfflineModelOption) {
        viewModelScope.launch {
            settingsRepo.setOfflineVoskModelId(option.id)
            _statusMessage.value = "Active offline model set to ${option.displayName}."
        }
    }

    fun deleteOfflineModel(option: OfflineModelOption) {
        viewModelScope.launch {
            voskManager.deleteModel(option.id)
            _statusMessage.value = "Removed ${option.displayName} offline model."
        }
    }

    fun setCalendarSyncEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.setCalendarSyncEnabled(enabled)
            if (enabled) {
                refreshCalendars()
            }
        }
    }

    fun refreshCalendars() {
        viewModelScope.launch {
            _deviceCalendars.value = calendarManager.loadWritableCalendars()
        }
    }

    fun selectCalendar(calendar: DeviceCalendar) {
        viewModelScope.launch {
            settingsRepo.setSelectedCalendar(
                id = calendar.id,
                name = calendar.displayName,
                account = calendar.accountName
            )
            _statusMessage.value = "Synced calendar set to ${calendar.displayName}"
        }
    }

    fun buildIcsForReminder(reminder: ReminderEntity): String =
        calendarManager.buildIcsExport(reminder)

    fun hasCalendarPermissions(): Boolean = calendarManager.hasCalendarPermissions()

    fun canPostNotifications(): Boolean = NotificationHelper.canPostNotifications(app)

    fun canScheduleExactAlarms(): Boolean = container.reminderScheduler.canScheduleExactAlarms()

    fun isIgnoringBatteryOptimizations(): Boolean =
        container.reminderScheduler.isIgnoringBatteryOptimizations()

    fun scheduleTestReminder() {
        if (!canPostNotifications()) {
            _statusMessage.value = "Allow Notifications first to receive reminder alerts."
            return
        }
        container.reminderScheduler.scheduleTestReminderInSeconds(5)
        _statusMessage.value = "Test alarm scheduled — fires in 5 seconds via AlarmManager."
    }

    fun blockedOfflineRequestsCount(): Int = container.offlineModeGate.blockedCount()

    override fun onCleared() {
        audioPlayer.stop()
        if (!HardwareTriggerBus.isCaptureForeground()) {
            recorder.releaseImmediate()
        }
        super.onCleared()
    }
}
