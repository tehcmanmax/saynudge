package dev.tehcmanmax.saynudge.ui

import dev.tehcmanmax.saynudge.audio.CaptureSaveService
import android.content.Context
import android.os.PowerManager
import androidx.compose.runtime.Immutable
import dev.tehcmanmax.saynudge.SaynudgeContainer
import dev.tehcmanmax.saynudge.audio.PendingStopSession
import dev.tehcmanmax.saynudge.audio.RecordedAudioClip
import dev.tehcmanmax.saynudge.audio.WavTail
import dev.tehcmanmax.saynudge.audio.importer.AudioImportException
import dev.tehcmanmax.saynudge.audio.importer.AudioImportPolicy
import dev.tehcmanmax.saynudge.audio.importer.ImportError
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.TranscriptionResult
import dev.tehcmanmax.saynudge.domain.withTrailingNudgeRemoved
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** A finished capture stop whose audio was saved, published so hosts can react (spec 008). */
@Immutable
data class CaptureStopEvent(
    val sequence: Long,
    val source: CaptureStopSource
)

@Immutable
data class CaptureBannerState(
    val reminder: ReminderEntity,
    val warningMessage: String? = null
)

/**
 * Process-wide voice capture, transcription, and persistence coordinator shared across
 * [HomeActivity] and [LockScreenCaptureActivity].
 *
 * Guarantees that once the user finishes a recording (via center ×, Vol+ & Vol−, top-right close,
 * Back/Home, or locking the screen):
 * 1. The active WAV recording session is claimed synchronously before Activity teardown can run.
 * 2. [isProcessing] transitions synchronously to `true` with zero idle gap.
 * 3. A bounded partial WakeLock keeps the CPU awake until transcription, Room persistence, and
 *    exact AlarmManager scheduling complete.
 * 4. Even if cloud/offline transcription fails unexpectedly, the recorded voice audio is still
 *    persisted as an active reminder so finished recordings are never silently lost.
 */
class VoiceCaptureCoordinator(
    private val appScope: CoroutineScope,
    private val isRecordingNow: () -> Boolean,
    private val hasActiveCapture: () -> Boolean,
    private val startHardwareRecording: () -> Boolean,
    private val beginStopForSave: () -> PendingStopSession?,
    private val awaitClip: suspend (PendingStopSession) -> RecordedAudioClip?,
    private val releaseHardwareImmediate: () -> Unit,
    private val stopAudioPlayback: () -> Unit,
    private val currentSettings: suspend () -> AppSettings,
    private val processAudio: suspend (File, AppSettings, ZonedDateTime) -> TranscriptionResult,
    private val saveReminder: suspend (File, Long, TranscriptionResult, ZonedDateTime) -> ReminderEntity,
    private val acquireSaveWakeLock: () -> (() -> Unit) = { {} },
    private val nowProvider: () -> ZonedDateTime = { ZonedDateTime.now() },
    private val isVoiceEditActive: () -> Boolean = { false },
    /** Transcription for voice ("nudge") stops: strips the keyword before title/date extraction. */
    private val processKeywordStoppedAudio: (suspend (File, AppSettings, ZonedDateTime) -> TranscriptionResult)? = null,
    /**
     * Arms "say nudge to finish" for the recording that just started (no-op when unavailable).
     * The callback receives where the keyword starts in the recording (ms), if known.
     */
    private val startKeywordStop: (onKeywordStop: (keywordStartMs: Long?) -> Unit) -> Unit = {},
    /** Disarms keyword detection; called on every stop/release path. */
    private val stopKeywordStop: () -> Unit = {},
    /** Haptic confirmation for a voice stop (× / chord buzz from their UI handlers). */
    private val confirmVoiceStopHaptic: () -> Unit = {},
    /**
     * Cuts a hands-free clip: at the keyword so "nudge" is never transcribed or played back, or
     * just after the last speech of a pause-stopped take.
     */
    private val trimKeywordTail: suspend (RecordedAudioClip, Long) -> RecordedAudioClip = { clip, cutMs ->
        withContext(Dispatchers.IO) {
            WavTail.truncateAt(clip.file, cutMs)?.let { clip.copy(durationMs = it) } ?: clip
        }
    },
    /** Archives a reminder that the user chose to redo. */
    private val archiveReminder: suspend (Long) -> Unit = {},
    /** Deletes the audio of a capture too short to keep ([ShortRecordingPolicy]). */
    private val discardShortClip: suspend (File) -> Unit = { file ->
        withContext(Dispatchers.IO) { runCatching { file.delete() } }
    },
    /**
     * Arms the opt-in "finish when I stop talking" auto-stop for the recording that just started
     * (no-op when the setting is off). The callback receives where speech last ended (ms).
     */
    private val startSilenceStop: (onSilence: (speechEndMs: Long) -> Unit) -> Unit = {},
    /** Disarms the silence auto-stop; called on every stop/release path. */
    private val stopSilenceStop: () -> Unit = {}
) {
    companion object {
        private const val SAVE_WAKE_LOCK_TIMEOUT_MS = 45_000L

        /** Audio kept after the last speech of a pause-stopped take, so the final word is never clipped. */
        const val SILENCE_STOP_TAIL_MS = 600L

        fun create(
            context: Context,
            container: SaynudgeContainer,
            isVoiceEditActive: () -> Boolean = { false }
        ): VoiceCaptureCoordinator {
            val keywordStop = container.nudgeKeywordStopManager
            val appContext = context.applicationContext
            return VoiceCaptureCoordinator(
                appScope = container.appScope,
                isRecordingNow = { container.voiceRecorder.isRecording.value },
                hasActiveCapture = { container.voiceRecorder.hasActiveCapture() },
                startHardwareRecording = { container.voiceRecorder.startRecording() },
                beginStopForSave = { container.voiceRecorder.beginStopForSave() },
                awaitClip = { session -> container.voiceRecorder.awaitClip(session) },
                releaseHardwareImmediate = { container.voiceRecorder.releaseImmediate() },
                stopAudioPlayback = { container.audioPlayer.stop() },
                currentSettings = { container.settingsRepository.currentSettings() },
                processAudio = { file, settings, now ->
                    container.transcriptionRouter.processAudio(file, settings, now)
                },
                saveReminder = { file, durationMs, transcription, createdAt ->
                    container.reminderRepository.createFromTranscription(
                        audioFile = file,
                        durationMs = durationMs,
                        transcription = transcription,
                        createdAt = createdAt
                    )
                },
                acquireSaveWakeLock = {
                    // Keep the process alive until saved (+1 s grace) even if the user exits now.
                    val releaseKeepAlive = CaptureSaveService.begin(appContext)
                    val releaseWakeLock = acquirePartialWakeLock(appContext)
                    ({
                        releaseWakeLock()
                        releaseKeepAlive()
                    })
                },
                isVoiceEditActive = isVoiceEditActive,
                processKeywordStoppedAudio = { file, settings, now ->
                    container.transcriptionRouter.processAudio(file, settings, now, stripTrailingKeyword = true)
                },
                startKeywordStop = { onKeywordStop -> keywordStop.onCaptureRecordingStarted(onKeywordStop) },
                stopKeywordStop = { keywordStop.onCaptureRecordingEnded() },
                startSilenceStop = { onSilence -> container.silenceAutoStopManager.onCaptureRecordingStarted(onSilence) },
                stopSilenceStop = { container.silenceAutoStopManager.onCaptureRecordingEnded() },
                confirmVoiceStopHaptic = { appContext.buzzHardwareConfirmation() },
                archiveReminder = { id ->
                    container.audioPlayer.stop()
                    container.reminderRepository.moveToBin(id)
                }
            )
        }

        private fun acquirePartialWakeLock(context: Context): () -> Unit {
            val wakeLock = runCatching {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "saynudge:capture_save")?.apply {
                    setReferenceCounted(false)
                    acquire(SAVE_WAKE_LOCK_TIMEOUT_MS)
                }
            }.getOrNull()
            return {
                runCatching {
                    if (wakeLock?.isHeld == true) wakeLock.release()
                }
            }
        }
    }

    private val stopInFlight = AtomicBoolean(false)

    private val _isProcessing = MutableStateFlow(false)
    val isProcessing: StateFlow<Boolean> = _isProcessing.asStateFlow()

    private val _lastCaptured = MutableStateFlow<CaptureBannerState?>(null)
    val lastCaptured: StateFlow<CaptureBannerState?> = _lastCaptured.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val stopSequence = AtomicLong(0L)
    private val _lastStopEvent = MutableStateFlow<CaptureStopEvent?>(null)

    /** Latest stop whose audio was finalised and handed to background processing. */
    val lastStopEvent: StateFlow<CaptureStopEvent?> = _lastStopEvent.asStateFlow()

    private val _lastSavedStopEvent = MutableStateFlow<CaptureStopEvent?>(null)

    /**
     * The stop whose recording has been transcribed, persisted and scheduled. Published after
     * [lastCaptured] so hosts can auto-close once the reminder is actually set.
     */
    val lastSavedStopEvent: StateFlow<CaptureStopEvent?> = _lastSavedStopEvent.asStateFlow()

    fun toggleRecordingFromHardwareTrigger() {
        if (isVoiceEditActive() || _isProcessing.value || stopInFlight.get()) return
        if (isRecordingNow()) {
            stopAndProcessRecording(CaptureStopSource.HARDWARE_CHORD)
        } else {
            startRecording()
        }
    }

    /**
     * Spoken "nudge" stop (spec 008, REQ-06): exactly the × finish path, guarded so a late
     * keyword decision can never stop anything after × / the chord already finished.
     */
    fun stopFromVoiceKeyword(keywordStartMs: Long? = null): Job? {
        if (!isRecordingNow()) return null
        return stopAndProcessRecording(CaptureStopSource.VOICE_KEYWORD, keywordStartMs)
    }

    /**
     * Opt-in pause stop: the user spoke and then stayed silent. Same finish path as ×; the silent
     * tail is cut off [SILENCE_STOP_TAIL_MS] after the last speech so playback does not end in
     * seconds of nothing.
     */
    fun stopFromSilence(speechEndMs: Long): Job? {
        if (!isRecordingNow()) return null
        return stopAndProcessRecording(CaptureStopSource.SILENCE, speechEndMs + SILENCE_STOP_TAIL_MS)
    }

    /**
     * "Redo" on the just-saved confirmation card: starts a fresh recording right away. The previous
     * take moves to the Archive (recoverable) only once the new take is saved; if recording cannot
     * start, or the new take is empty / fails to save, the previous take stays as it was.
     */
    fun redoLastCapture(): Boolean {
        val previous = _lastCaptured.value ?: return false
        if (isRecordingNow()) return false
        if (!startRecording()) return false
        redoOf = previous
        return true
    }

    /** Take being redone: archived once the new take is saved, restored if it never is. */
    @Volatile
    private var redoOf: CaptureBannerState? = null

    private suspend fun archiveRedoneTake() {
        val previous = redoOf ?: return
        redoOf = null
        try {
            archiveReminder(previous.reminder.id)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Throwable) {
            _statusMessage.value = "Could not archive the previous recording: ${error.message ?: "unknown error"}"
        }
    }

    /** The redo produced nothing to save: show the previous take again, untouched. */
    private fun restoreRedoneTake() {
        val previous = redoOf ?: return
        redoOf = null
        if (_lastCaptured.value == null) _lastCaptured.value = previous
    }

    fun startRecording(): Boolean {
        if (isVoiceEditActive() || _isProcessing.value || stopInFlight.get()) return false
        stopAudioPlayback()
        _lastCaptured.value = null
        val started = startHardwareRecording()
        if (!started) {
            _statusMessage.value = "Microphone permission is required to record voice reminders."
        } else {
            runCatching { startKeywordStop { keywordStartMs -> stopFromVoiceKeyword(keywordStartMs) } }
            runCatching { startSilenceStop { speechEndMs -> stopFromSilence(speechEndMs) } }
        }
        return started
    }

    /**
     * @param cutMs Where a hands-free take is cut ("nudge" keyword start, or just after the last
     *   speech for a pause stop); ignored for ×, chord and lifecycle stops.
     */
    fun stopAndProcessRecording(
        source: CaptureStopSource = CaptureStopSource.BUTTON,
        cutMs: Long? = null
    ): Job? {
        if (isVoiceEditActive()) return null
        if (!stopInFlight.compareAndSet(false, true)) return null

        // Atomically stop hardware capture and claim the WAV session on the calling thread
        // before Activity onStop/onDestroy/onCleared can run.
        val pendingSession = beginStopForSave()
        runCatching { stopKeywordStop() }
        runCatching { stopSilenceStop() }
        if (pendingSession == null) {
            stopInFlight.set(false)
            restoreRedoneTake()
            return null
        }
        if (source.isHandsFree) {
            runCatching { confirmVoiceStopHaptic() }
        }

        // Flip to processing synchronously so the UI and keep-screen-on never flash idle.
        _isProcessing.value = true
        val releaseWakeLock = acquireSaveWakeLock()

        return appScope.launch {
            try {
                val recorded = awaitClip(pendingSession)
                if (recorded == null) {
                    _statusMessage.value = "Speak briefly before finishing the recording."
                    restoreRedoneTake()
                    return@launch
                }
                if (ShortRecordingPolicy.shouldDiscard(recorded.durationMs)) {
                    runCatching { discardShortClip(recorded.file) }
                    _statusMessage.value = ShortRecordingPolicy.DISCARDED_MESSAGE
                    restoreRedoneTake()
                    return@launch
                }
                val clip = if (source.isHandsFree && cutMs != null) {
                    try {
                        trimKeywordTail(recorded, cutMs)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Throwable) {
                        recorded
                    }
                } else {
                    recorded
                }
                val stopEvent = CaptureStopEvent(stopSequence.incrementAndGet(), source)
                _lastStopEvent.value = stopEvent

                val now = nowProvider()
                val settings = currentSettings()
                val isVoiceStop = source == CaptureStopSource.VOICE_KEYWORD
                val transcription = try {
                    val process = if (isVoiceStop) processKeywordStoppedAudio ?: processAudio else processAudio
                    process(clip.file, settings, now).let { result ->
                        if (isVoiceStop) result.withTrailingNudgeRemoved() else result
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Throwable) {
                    TranscriptionResult(
                        rawTranscript = "",
                        reminderTitle = "Voice reminder (audio saved)",
                        scheduledDate = null,
                        scheduledTime = null,
                        hasExplicitDate = false,
                        engineLabel = "Audio Fallback",
                        usedNetwork = false,
                        warningMessage = "Transcription error (${error.message?.take(120) ?: "unknown"}); voice audio saved."
                    )
                }

                val saved = saveReminder(clip.file, clip.durationMs, transcription, now)
                _lastCaptured.value = CaptureBannerState(
                    reminder = saved,
                    warningMessage = transcription.warningMessage
                )
                _lastSavedStopEvent.value = stopEvent
                archiveRedoneTake()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                _statusMessage.value = "Could not save recording: ${error.message ?: "unknown error"}"
                restoreRedoneTake()
            } finally {
                _isProcessing.value = false
                stopInFlight.set(false)
                releaseWakeLock()
            }
        }
    }

    /**
     * Ensures the microphone never stays active when the user backgrounds the app, taps close,
     * or turns off the screen mid-recording: claims and saves valid speech asynchronously.
     */
    fun stopRecordingIfActiveOnBackground(): Job? {
        if (isVoiceEditActive()) return null
        return if (hasActiveCapture()) {
            stopAndProcessRecording(CaptureStopSource.LIFECYCLE)
        } else {
            null
        }
    }

    /**
     * Releases any still-unclaimed hardware capture without ever disturbing a recording
     * already claimed and being saved by [stopAndProcessRecording] or an active voice-edit session.
     */
    fun releaseMicrophoneIfAbandoned() {
        if (!isVoiceEditActive() && !stopInFlight.get()) {
            runCatching { stopKeywordStop() }
            runCatching { stopSilenceStop() }
            releaseHardwareImmediate()
            restoreRedoneTake()
        }
    }

    fun clearLastCaptured() {
        _lastCaptured.value = null
    }

    fun onReminderBinned(reminderId: Long) {
        if (_lastCaptured.value?.reminder?.id == reminderId) {
            _lastCaptured.value = null
        }
    }

    fun onRemindersBinned(reminderIds: Set<Long>) {
        val currentId = _lastCaptured.value?.reminder?.id ?: return
        if (currentId in reminderIds) {
            _lastCaptured.value = null
        }
    }

    fun onReminderUpdated(updated: ReminderEntity) {
        if (_lastCaptured.value?.reminder?.id == updated.id) {
            _lastCaptured.value = _lastCaptured.value?.copy(reminder = updated)
        }
    }

    fun emitStatusMessage(message: String) {
        _statusMessage.value = message
    }

    fun consumeStatusMessage() {
        _statusMessage.value = null
    }

    // region Audio file import (spec 009)

    private val importInFlight = AtomicBoolean(false)

    private val _isImporting = MutableStateFlow(false)

    /** True while an imported file is being decoded, transcribed and saved ([isProcessing] is also true). */
    val isImporting: StateFlow<Boolean> = _isImporting.asStateFlow()

    /**
     * Imports one audio file through the same transcription → reminder → scheduling pipeline used
     * for live recordings. [decodeToWav] converts the user's document into a 16 kHz mono WAV in the
     * recordings directory (throwing [AudioImportException] on failure) and runs inside [appScope],
     * so processing continues across tab switches.
     *
     * Single-flight (REQ-09): a request while another import, a recording, or a save is in progress is
     * rejected with a status message and returns null.
     */
    fun importAudio(decodeToWav: suspend () -> RecordedAudioClip): Job? {
        val rejection = when {
            importInFlight.get() -> ImportError.ALREADY_IMPORTING
            isRecordingNow() || hasActiveCapture() -> ImportError.RECORDING_ACTIVE
            isVoiceEditActive() || _isProcessing.value || stopInFlight.get() -> ImportError.CAPTURE_BUSY
            else -> null
        }
        if (rejection != null || !importInFlight.compareAndSet(false, true)) {
            _statusMessage.value = (rejection ?: ImportError.ALREADY_IMPORTING).message
            return null
        }

        _isImporting.value = true
        _isProcessing.value = true
        _lastCaptured.value = null
        val releaseWakeLock = acquireSaveWakeLock()

        return appScope.launch {
            var unsavedFile: File? = null
            try {
                val clip = try {
                    decodeToWav()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Throwable) {
                    _statusMessage.value = AudioImportPolicy.mapFailure(error).message
                    return@launch
                }
                unsavedFile = clip.file

                // Relative dates resolve against the moment of import, not the file's timestamp.
                val now = nowProvider()
                val settings = currentSettings()
                val transcription = try {
                    processAudio(clip.file, settings, now)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Throwable) {
                    audioSavedFallbackTranscription(error)
                }

                val saved = saveReminder(clip.file, clip.durationMs, transcription, now)
                unsavedFile = null
                _lastCaptured.value = CaptureBannerState(
                    reminder = saved,
                    warningMessage = transcription.warningMessage
                )
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                _statusMessage.value = "Could not save imported audio: ${error.message ?: "unknown error"}"
            } finally {
                // Never leave an orphan WAV without a reminder.
                unsavedFile?.let { runCatching { Files.deleteIfExists(it.toPath()) } }
                _isProcessing.value = false
                _isImporting.value = false
                importInFlight.set(false)
                releaseWakeLock()
            }
        }
    }

    /** Same "audio saved" fallback a failed live-recording transcription produces. */
    private fun audioSavedFallbackTranscription(error: Throwable) = TranscriptionResult(
        rawTranscript = "",
        reminderTitle = "Voice reminder (audio saved)",
        scheduledDate = null,
        scheduledTime = null,
        hasExplicitDate = false,
        engineLabel = "Audio Fallback",
        usedNetwork = false,
        warningMessage = "Transcription error (${error.message?.take(120) ?: "unknown"}); voice audio saved."
    )

    // endregion
}
