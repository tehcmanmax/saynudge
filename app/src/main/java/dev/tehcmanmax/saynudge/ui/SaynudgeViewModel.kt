package dev.tehcmanmax.saynudge.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.tehcmanmax.saynudge.SaynudgeApplication
import dev.tehcmanmax.saynudge.audio.VoiceRecorderController
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.AiProviderType
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.DeviceCalendar
import dev.tehcmanmax.saynudge.reminders.NotificationHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

data class CaptureBannerState(
    val reminder: ReminderEntity,
    val warningMessage: String? = null
)

class SaynudgeViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as SaynudgeApplication
    private val container = app.container
    private val repository = container.reminderRepository
    private val settingsRepo = container.settingsRepository
    private val router = container.transcriptionRouter
    private val calendarManager = container.calendarSyncManager
    private val audioPlayer = container.audioPlayer

    val recorder = VoiceRecorderController(application, viewModelScope)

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

    val playingReminderId: StateFlow<Long?> = audioPlayer.playingReminderId

    private val _isProcessing = MutableStateFlow(false)
    val isProcessing: StateFlow<Boolean> = _isProcessing.asStateFlow()

    private val _lastCaptured = MutableStateFlow<CaptureBannerState?>(null)
    val lastCaptured: StateFlow<CaptureBannerState?> = _lastCaptured.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _deviceCalendars = MutableStateFlow<List<DeviceCalendar>>(emptyList())
    val deviceCalendars: StateFlow<List<DeviceCalendar>> = _deviceCalendars.asStateFlow()

    init {
        runLifecycleSweepQuietly()
    }

    fun startRecording(): Boolean {
        audioPlayer.stop()
        _lastCaptured.value = null
        val started = recorder.startRecording()
        if (!started) {
            _statusMessage.value = "Microphone permission is required to record voice reminders."
        }
        return started
    }

    fun stopAndProcessRecording() {
        viewModelScope.launch {
            val clip = recorder.stopRecording()
            if (clip == null) {
                _statusMessage.value = "Hold the button slightly longer while speaking."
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
        }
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
            val report = repository.runLifecycleSweep()
            _statusMessage.value =
                "4:00 AM lifecycle check: ${report.movedToBinCount} moved to Bin, ${report.permanentlyPurgedCount} permanently purged."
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
                "Offline Mode ON — all outbound network calls blocked."
            } else {
                "Offline Mode OFF — online AI speech recognition allowed."
            }
        }
    }

    fun setAiProvider(provider: AiProviderType) {
        viewModelScope.launch {
            settingsRepo.setAiProvider(provider)
        }
    }

    fun setGroqApiKey(key: String) {
        viewModelScope.launch {
            settingsRepo.setGroqApiKey(key)
            _statusMessage.value = "Groq API key saved locally."
        }
    }

    fun setGeminiApiKey(key: String) {
        viewModelScope.launch {
            settingsRepo.setGeminiApiKey(key)
            _statusMessage.value = "Gemini API key saved locally."
        }
    }

    fun setCustomEndpoint(baseUrl: String, apiKey: String, sttModel: String, llmModel: String) {
        viewModelScope.launch {
            settingsRepo.setCustomEndpoint(baseUrl, apiKey, sttModel, llmModel)
            _statusMessage.value = "Custom AI endpoint saved locally."
        }
    }

    fun setLockScreenNotificationEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.setLockScreenNotificationEnabled(enabled)
            NotificationHelper.updateLockScreenShortcutNotification(app, enabled)
        }
    }

    fun setAutoStartRecordingOnLockScreen(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.setAutoStartRecordingOnLockScreen(enabled)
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

    fun blockedOfflineRequestsCount(): Int = container.offlineModeGate.blockedCount()

    override fun onCleared() {
        audioPlayer.stop()
        super.onCleared()
    }
}
