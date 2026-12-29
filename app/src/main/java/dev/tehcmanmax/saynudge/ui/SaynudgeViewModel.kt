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
import dev.tehcmanmax.saynudge.data.repository.ReminderRepository.RestoreSnapshot
import dev.tehcmanmax.saynudge.domain.ReminderSortOrder
import dev.tehcmanmax.saynudge.domain.AiProviderType
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.AppThemePreset
import dev.tehcmanmax.saynudge.domain.DeviceCalendar
import dev.tehcmanmax.saynudge.domain.OfflineModelOption
import dev.tehcmanmax.saynudge.domain.ReminderLifecyclePolicy
import dev.tehcmanmax.saynudge.domain.VoiceEditApplyResult
import dev.tehcmanmax.saynudge.domain.VoiceEditDraft
import dev.tehcmanmax.saynudge.domain.VoiceEditTarget
import dev.tehcmanmax.saynudge.reminders.NotificationHelper
import dev.tehcmanmax.saynudge.share.ReminderShareContract
import dev.tehcmanmax.saynudge.triggers.HardwareTriggerBus
import dev.tehcmanmax.saynudge.widget.QuickRecordWidgetProvider
import dev.tehcmanmax.saynudge.widget.TasksWidgetProvider
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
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

    /** Reminders deleted forever whose Undo window is still open: hidden now, removed when it closes. */
    private val pendingDeleteIds = MutableStateFlow<Set<Long>>(emptySet())
    private val pendingDeleteJobs = java.util.concurrent.ConcurrentHashMap<Long, Job>()
    private var undoSequence = 0L
    private val _undoEvent = MutableStateFlow<UndoEvent?>(null)
    /** The latest single-reminder action that the Undo snackbar can reverse. */
    val undoEvent: StateFlow<UndoEvent?> = _undoEvent.asStateFlow()

    /**
     * Null until Room delivers the first list, so the Reminders screen can tell "still loading"
     * from "this reminder is gone" when a notification or widget asks it to open one.
     */
    val activeReminders: StateFlow<List<ReminderEntity>?> = repository.activeReminders
        .combine(pendingDeleteIds) { list, pending -> list.filterNot { it.id in pending } }
        .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = null
    )

    val binnedReminders: StateFlow<List<ReminderEntity>> = repository.binnedReminders
        .combine(pendingDeleteIds) { list, pending -> list.filterNot { it.id in pending } }
        .stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    val playingReminderId: StateFlow<Long?> get() = audioPlayer.playingReminderId
    val offlineDownloadState: StateFlow<OfflineModelDownloadState> get() = voskManager.downloadState
    val installedOfflineModelIds: StateFlow<Set<String>> get() = voskManager.installedModelIds

    /** Spec 010: the "nudge" keyword model is bundled in the APK, so this is true from first launch. */
    val keywordModelReady: StateFlow<Boolean> get() = container.bundledNudgeKeywordModel.ready
    val lastStopEvent: StateFlow<CaptureStopEvent?> get() = captureCoordinator.lastStopEvent
    val lastSavedStopEvent: StateFlow<CaptureStopEvent?> get() = captureCoordinator.lastSavedStopEvent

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

    /** Archives the just-saved take and immediately records a new one. */
    fun redoLastCapture(): Boolean = captureCoordinator.redoLastCapture()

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
            val before = repository.moveToBin(reminderId) ?: return@launch
            captureCoordinator.onReminderBinned(reminderId)
            _undoEvent.value = UndoEvent.Archived(eventId = ++undoSequence, before = before)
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
            val snapshot = repository.restoreFromBin(reminderId) ?: return@launch
            _undoEvent.value = UndoEvent.Restored(++undoSequence, snapshot)
        }
    }

    /**
     * Deletes a reminder forever without a confirmation dialog. The card disappears at once and an
     * Undo snackbar is offered; the row and its audio are only removed when the Undo window closes.
     * The commit runs on the app scope so it still happens if this screen goes away.
     */
    fun deleteForever(reminderId: Long) {
        if (playingReminderId.value == reminderId) audioPlayer.stop()
        pendingDeleteIds.update { it + reminderId }
        captureCoordinator.onReminderBinned(reminderId)
        pendingDeleteJobs.remove(reminderId)?.cancel()
        pendingDeleteJobs[reminderId] = container.appScope.launch {
            delay(DELETE_UNDO_WINDOW_MS)
            pendingDeleteJobs.remove(reminderId)
            repository.deletePermanently(reminderId)
            pendingDeleteIds.update { it - reminderId }
        }
        _undoEvent.value = UndoEvent.DeletedForever(eventId = ++undoSequence, reminderId = reminderId)
    }

    /** Clears a closed Undo snackbar so a config change does not show it again. */
    fun consumeUndoEvent(eventId: Long) {
        _undoEvent.update { if (it?.eventId == eventId) null else it }
    }

    /** Reverses the action behind an Undo snackbar tap. */
    fun undo(event: UndoEvent) {
        when (event) {
            is UndoEvent.DeletedForever -> undoDeleteForever(event.reminderId)
            is UndoEvent.Restored -> viewModelScope.launch {
                if (repository.undoRestore(event.snapshot)) {
                    val id = event.snapshot.active.id
                    if (playingReminderId.value == id) audioPlayer.stop()
                    captureCoordinator.onReminderBinned(id)
                }
            }
            is UndoEvent.Archived -> viewModelScope.launch { repository.undoMoveToBin(event.before) }
        }
    }

    private fun undoDeleteForever(reminderId: Long) {
        val job = pendingDeleteJobs.remove(reminderId) ?: return
        job.cancel()
        pendingDeleteIds.update { it - reminderId }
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
            QuickRecordWidgetProvider.refreshAll(app)
        }
    }

    fun setReminderSortOrder(order: ReminderSortOrder) {
        viewModelScope.launch {
            settingsRepo.setReminderSortOrder(order)
            // The widget lists reminders in the same order, so re-render it right away.
            TasksWidgetProvider.refreshAll(app)
        }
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

    fun setUseParakeetype(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setUseParakeetype(enabled) }
    }

    fun setAutoStopOnSilence(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setAutoStopOnSilence(enabled) }
    }

    fun setAutoStopSilenceMs(ms: Long) {
        viewModelScope.launch { settingsRepo.setAutoStopSilenceMs(ms) }
    }

    fun setCalendarSyncEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.setCalendarSyncEnabled(enabled)
            if (enabled) {
                refreshCalendars()
            }
        }
    }

    fun reconcileCalendar() {
        viewModelScope.launch { repository.reconcileCalendar() }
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
        dev.tehcmanmax.saynudge.calendar.buildIcsExport(reminder)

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
        internal const val RESTORED_FROM_ARCHIVE_MESSAGE = "Reminder restored from Settled."

        internal fun formatResetSweepStatus(
            resetLabel: String,
            movedToArchiveCount: Int,
            permanentlyPurgedCount: Int
        ): String =
            "$resetLabel reset check: $movedToArchiveCount moved to Settled, $permanentlyPurgedCount permanently purged."
    }
}

/** A single-reminder action that the Undo snackbar can reverse. */
sealed interface UndoEvent {
    val eventId: Long
    val message: String
    val actionLabel: String get() = UNDO_ACTION_LABEL

    data class Restored(override val eventId: Long, val snapshot: RestoreSnapshot) : UndoEvent {
        override val message: String get() = SaynudgeViewModel.RESTORED_FROM_ARCHIVE_MESSAGE
    }

    data class DeletedForever(override val eventId: Long, val reminderId: Long) : UndoEvent {
        override val message: String get() = DELETE_UNDO_MESSAGE
    }

    /** [before] is the row as it was before archiving, so Undo puts it back unchanged. */
    data class Archived(override val eventId: Long, val before: ReminderEntity) : UndoEvent {
        override val message: String get() = ARCHIVE_UNDO_MESSAGE
    }
}

internal const val DELETE_UNDO_MESSAGE = "Deleted forever"
internal const val ARCHIVE_UNDO_MESSAGE = "Moved to $ARCHIVE_TAB_LABEL"
internal const val UNDO_ACTION_LABEL = "Undo"
/** Longer than SnackbarDuration.Short (4 s) so Undo is always tappable while the snackbar shows. */
internal const val DELETE_UNDO_WINDOW_MS = 5_000L
