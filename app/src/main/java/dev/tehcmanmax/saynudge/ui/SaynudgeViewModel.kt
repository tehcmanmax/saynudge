package dev.tehcmanmax.saynudge.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.tehcmanmax.saynudge.SaynudgeApplication
import dev.tehcmanmax.saynudge.ai.OfflineModelDownloadState
import dev.tehcmanmax.saynudge.audio.importer.AudioFileImporter
import dev.tehcmanmax.saynudge.audio.importer.AudioImportPolicy
import dev.tehcmanmax.saynudge.audio.importer.ContentUriAudioImportSource
import dev.tehcmanmax.saynudge.audio.importer.ImportError
import dev.tehcmanmax.saynudge.audio.importer.MediaCodecAudioDecoder
import dev.tehcmanmax.saynudge.audio.VoiceRecorderController
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.AiProviderType
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.AppThemePreset
import dev.tehcmanmax.saynudge.domain.DeviceCalendar
import dev.tehcmanmax.saynudge.domain.OfflineModelOption
import dev.tehcmanmax.saynudge.domain.ReminderLifecyclePolicy
import dev.tehcmanmax.saynudge.domain.VoiceEditApplyResult
import dev.tehcmanmax.saynudge.domain.VoiceEditDraft
import dev.tehcmanmax.saynudge.domain.VoiceEditTarget
import dev.tehcmanmax.saynudge.domain.WidgetSizePreset
import dev.tehcmanmax.saynudge.reminders.NotificationHelper
import dev.tehcmanmax.saynudge.share.ReminderShareContract
import dev.tehcmanmax.saynudge.triggers.HardwareTriggerBus
import dev.tehcmanmax.saynudge.widget.TasksWidgetProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate
import java.time.LocalTime

class SaynudgeViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as SaynudgeApplication
    private val container = app.container
    private val repository by lazy { container.reminderRepository }
    private val settingsRepo by lazy { container.settingsRepository }
    private val router by lazy { container.transcriptionRouter }
    private val calendarManager by lazy { container.calendarSyncManager }
    private val voskManager by lazy { container.voskModelManager }
    private val audioPlayer by lazy { container.audioPlayer }
    private val captureCoordinator: VoiceCaptureCoordinator = container.captureCoordinator
    private val voiceEditCoordinator: VoiceEditCoordinator = container.voiceEditCoordinator
    private val clearRemindersCoordinator = ActiveRemindersClearCoordinator(
        moveAllActiveToBin = { now -> repository.moveAllActiveToBin(now) },
        restoreBatchFromBin = { batch, now -> repository.restoreBatchFromBin(batch, now) },
        currentPlayingReminderId = { playingReminderId.value },
        stopAudioPlayback = { audioPlayer.stop() },
        onRemindersBinned = { ids -> captureCoordinator.onRemindersBinned(ids) }
    )

    /** Process-wide single microphone recorder shared safely across capture hosts. */
    val recorder: VoiceRecorderController = container.voiceRecorder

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
    val keywordModelInstalled: StateFlow<Boolean> get() = voskManager.keywordModelInstalled
    val lastStopEvent: StateFlow<CaptureStopEvent?> get() = captureCoordinator.lastStopEvent

    val isProcessing: StateFlow<Boolean> get() = captureCoordinator.isProcessing
    val isImporting: StateFlow<Boolean> get() = captureCoordinator.isImporting
    val lastCaptured: StateFlow<CaptureBannerState?> get() = captureCoordinator.lastCaptured
    val statusMessage: StateFlow<String?> get() = captureCoordinator.statusMessage
    val voiceEditState: StateFlow<VoiceEditUiState> get() = voiceEditCoordinator.state
    val clearAllSnackbarEvent: StateFlow<ClearAllSnackbarEvent?> get() = clearRemindersCoordinator.snackbarEvent

    private val _isTestingApi = MutableStateFlow(false)
    val isTestingApi: StateFlow<Boolean> = _isTestingApi.asStateFlow()

    private val _apiTestStatus = MutableStateFlow<String?>(null)
    val apiTestStatus: StateFlow<String?> = _apiTestStatus.asStateFlow()

    private val _deviceCalendars = MutableStateFlow<List<DeviceCalendar>>(emptyList())
    val deviceCalendars: StateFlow<List<DeviceCalendar>> = _deviceCalendars.asStateFlow()

    init {
        runLifecycleSweepQuietly()
    }

    fun toggleRecordingFromHardwareTrigger() {
        captureCoordinator.toggleRecordingFromHardwareTrigger()
    }

    fun startRecording(): Boolean = captureCoordinator.startRecording()

    fun stopAndProcessRecording() {
        captureCoordinator.stopAndProcessRecording()
    }

    /** Same recordings directory as live captures, so imported clips play/share/purge identically. */
    private val audioFileImporter by lazy {
        AudioFileImporter(
            recordingsDir = File(app.filesDir, ReminderShareContract.VOICE_REMINDERS_DIR),
            platformDecoder = MediaCodecAudioDecoder(app)
        )
    }

    /**
     * Imports one picked/shared audio document. Only `content://` URIs from other apps' providers
     * are accepted (never Saynudge's own FileProvider); anything else
     * (file://, http(s)://, …) is rejected with the read-error message before any I/O.
     */
    fun importAudio(uri: Uri) {
        if (!AudioImportPolicy.isAcceptedImportUri(uri.scheme, uri.authority, app.packageName)) {
            captureCoordinator.emitStatusMessage(ImportError.UNREADABLE.message)
            return
        }
        val source = ContentUriAudioImportSource(app.contentResolver, uri)
        captureCoordinator.importAudio { audioFileImporter.importToWav(source) }
    }

    /**
     * Ensures the microphone never stays active when the user backgrounds the app or turns
     * the screen off mid-recording: stops hardware capture immediately and saves valid speech.
     */
    fun stopRecordingIfActiveOnBackground() {
        captureCoordinator.stopRecordingIfActiveOnBackground()
    }

    fun releaseMicrophoneImmediate() {
        captureCoordinator.releaseMicrophoneIfAbandoned()
    }

    fun toggleVoiceEdit(
        target: VoiceEditTarget,
        currentDraft: VoiceEditDraft,
        onApplied: (VoiceEditApplyResult) -> Unit
    ) {
        voiceEditCoordinator.toggleRecording(target, currentDraft, onApplied)
    }

    fun cancelVoiceEdit() {
        voiceEditCoordinator.cancel()
    }

    fun clearVoiceEditError() {
        voiceEditCoordinator.clearError()
    }

    fun clearLastCaptured() {
        captureCoordinator.clearLastCaptured()
    }

    fun consumeStatusMessage() {
        captureCoordinator.consumeStatusMessage()
    }

    /** Surfaces a brief user-visible status (snackbar) message, e.g. share fallbacks. */
    fun showStatusMessage(message: String) {
        captureCoordinator.emitStatusMessage(message)
    }

    fun togglePlayback(reminder: ReminderEntity) {
        audioPlayer.togglePlayback(reminder.id, reminder.audioFilePath)
    }

    fun moveToBin(reminderId: Long) {
        viewModelScope.launch {
            if (playingReminderId.value == reminderId) audioPlayer.stop()
            repository.moveToBin(reminderId)
            captureCoordinator.onReminderBinned(reminderId)
        }
    }

    fun clearAllActiveReminders() {
        viewModelScope.launch {
            clearRemindersCoordinator.clearAllActiveReminders()
        }
    }

    fun undoClearAllActiveReminders(eventId: Long? = null) {
        viewModelScope.launch {
            clearRemindersCoordinator.undoClearAllActiveReminders(eventId)
        }
    }

    fun dismissClearAllSnackbar(eventId: Long) {
        clearRemindersCoordinator.dismissClearAllSnackbar(eventId)
    }

    fun restoreFromBin(reminderId: Long) {
        viewModelScope.launch {
            repository.restoreFromBin(reminderId)
            captureCoordinator.emitStatusMessage(RESTORED_FROM_ARCHIVE_MESSAGE)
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
                captureCoordinator.emitStatusMessage(
                    "Permanently deleted $removed item(s) and audio files."
                )
            }
        }
    }

    fun updateReminder(reminderId: Long, title: String, date: LocalDate?, time: LocalTime?) {
        viewModelScope.launch {
            val updated = repository.updateReminderDetails(reminderId, title, date, time)
            if (updated != null) {
                captureCoordinator.onReminderUpdated(updated)
            }
            captureCoordinator.emitStatusMessage("Reminder updated.")
        }
    }

    fun runLifecycleSweepNow() {
        viewModelScope.launch {
            val resetLabel = ReminderLifecyclePolicy.formatResetTime(settingsRepo.currentSettings().resetTime)
            val report = repository.runLifecycleSweep()
            captureCoordinator.emitStatusMessage(
                formatResetSweepStatus(
                    resetLabel = resetLabel,
                    movedToArchiveCount = report.movedToBinCount,
                    permanentlyPurgedCount = report.permanentlyPurgedCount
                )
            )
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
            captureCoordinator.emitStatusMessage(
                if (enabled) {
                    "Offline — all outbound network requests blocked."
                } else {
                    "Online — cloud AI speech recognition enabled."
                }
            )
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
        captureCoordinator.emitStatusMessage(
            if (pinned) {
                "Confirm to place the Saynudge Tasks widget on your home screen."
            } else {
                "Long-press your home screen → Widgets → Saynudge Tasks to add and resize."
            }
        )
    }

    fun setDailyResetTime(hour: Int, minute: Int) {
        viewModelScope.launch {
            settingsRepo.setResetTime(hour, minute)
            val newTime = LocalTime.of(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
            repository.applyNewResetTime(newTime)
            captureCoordinator.emitStatusMessage(
                "Daily reset time updated to ${ReminderLifecyclePolicy.formatResetTime(newTime)}."
            )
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
            captureCoordinator.emitStatusMessage("Groq API key saved locally.")
        }
    }

    fun setGeminiConfig(key: String, modelOverride: String) {
        viewModelScope.launch {
            settingsRepo.setGeminiConfig(key, modelOverride)
            captureCoordinator.emitStatusMessage("Gemini settings saved locally.")
        }
    }

    fun setCustomEndpoint(baseUrl: String, apiKey: String, sttModel: String, llmModel: String) {
        viewModelScope.launch {
            settingsRepo.setCustomEndpoint(baseUrl, apiKey, sttModel, llmModel)
            captureCoordinator.emitStatusMessage("Custom AI endpoint saved locally.")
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
                captureCoordinator.emitStatusMessage(
                    "Temporarily switch Connection to Online to download the ${option.displayName} model, then switch back to Offline."
                )
                return@launch
            }
            val result = voskManager.downloadModel(option)
            result.onSuccess {
                settingsRepo.setOfflineVoskModelId(option.id)
                captureCoordinator.emitStatusMessage(
                    "Downloaded ${option.displayName} offline model — ready for 100% offline use."
                )
            }.onFailure { err ->
                captureCoordinator.emitStatusMessage(
                    "Model download failed: ${err.message ?: "network error"}"
                )
            }
        }
    }

    fun selectOfflineModel(option: OfflineModelOption) {
        viewModelScope.launch {
            settingsRepo.setOfflineVoskModelId(option.id)
            captureCoordinator.emitStatusMessage("Active offline model set to ${option.displayName}.")
        }
    }

    fun deleteOfflineModel(option: OfflineModelOption) {
        viewModelScope.launch {
            voskManager.deleteModel(option.id)
            captureCoordinator.emitStatusMessage("Removed ${option.displayName} offline model.")
        }
    }

    fun setNudgeKeywordStopEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.setNudgeKeywordStopEnabled(enabled)
            if (!enabled) container.nudgeKeywordStopManager.disarmAndRelease()
        }
    }

    fun downloadKeywordModel() {
        viewModelScope.launch {
            if (settingsRepo.currentSettings().offlineMode) {
                captureCoordinator.emitStatusMessage(
                    "Temporarily switch Connection to Online to download the “nudge” keyword model, then switch back to Offline."
                )
                return@launch
            }
            voskManager.downloadKeywordModel()
                .onSuccess {
                    captureCoordinator.emitStatusMessage("Keyword model ready — say “nudge” to finish recording.")
                }
                .onFailure { err ->
                    captureCoordinator.emitStatusMessage(
                        "Keyword model download failed: ${err.message ?: "network error"}"
                    )
                }
        }
    }

    fun deleteKeywordModel() {
        viewModelScope.launch {
            container.nudgeKeywordStopManager.disarmAndRelease()
            voskManager.deleteKeywordModel()
            captureCoordinator.emitStatusMessage("Removed the “nudge” keyword model.")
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
            captureCoordinator.emitStatusMessage("Synced calendar set to ${calendar.displayName}")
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
            captureCoordinator.emitStatusMessage("Allow Notifications first to receive reminder alerts.")
            return
        }
        container.reminderScheduler.scheduleTestReminderInSeconds(5)
        captureCoordinator.emitStatusMessage("Test alarm scheduled — fires in 5 seconds via AlarmManager.")
    }

    fun blockedOfflineRequestsCount(): Int = container.offlineModeGate.blockedCount()

    override fun onCleared() {
        audioPlayer.stop()
        voiceEditCoordinator.cancel()
        if (!HardwareTriggerBus.isCaptureForeground()) {
            captureCoordinator.releaseMicrophoneIfAbandoned()
        }
        super.onCleared()
    }

    companion object {
        internal const val RESTORED_FROM_ARCHIVE_MESSAGE = "Reminder restored from Archive."

        internal fun formatResetSweepStatus(
            resetLabel: String,
            movedToArchiveCount: Int,
            permanentlyPurgedCount: Int
        ): String =
            "$resetLabel reset check: $movedToArchiveCount moved to Archive, $permanentlyPurgedCount permanently purged."
    }
}
