package dev.tehcmanmax.saynudge.ui

import androidx.compose.runtime.Immutable
import dev.tehcmanmax.saynudge.audio.PendingStopSession
import dev.tehcmanmax.saynudge.audio.RecordedAudioClip
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.TranscriptionResult
import dev.tehcmanmax.saynudge.domain.VoiceEditApplyResult
import dev.tehcmanmax.saynudge.domain.VoiceEditDraft
import dev.tehcmanmax.saynudge.domain.VoiceEditFieldParser
import dev.tehcmanmax.saynudge.domain.VoiceEditTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicLong

enum class VoiceEditPhase {
    IDLE,
    RECORDING,
    TRANSCRIBING
}

@Immutable
data class VoiceEditUiState(
    val phase: VoiceEditPhase = VoiceEditPhase.IDLE,
    val activeTarget: VoiceEditTarget? = null,
    val errorMessage: String? = null
) {
    val isRecording: Boolean get() = phase == VoiceEditPhase.RECORDING
    val isTranscribing: Boolean get() = phase == VoiceEditPhase.TRANSCRIBING
    val isBusy: Boolean get() = phase != VoiceEditPhase.IDLE
}

/**
 * Pure, JVM-testable coordinator managing temporary voice-edit dictation inside
 * [dev.tehcmanmax.saynudge.ui.screens.EditReminderDialog].
 *
 * Guarantees:
 * 1. Always records to a temporary `.wav` file deleted immediately after transcription or cancel.
 * 2. Never modifies or overwrites the reminder's original saved voice `.wav` or `lastCaptured`.
 * 3. Prevents overlapping recordings and yields cleanly if main capture is currently busy.
 * 4. Routes transcription strictly through the shared [processAudio] pipeline (honoring Offline Mode).
 * 5. Synchronously stops/releases the microphone and cancels in-flight transcription on [cancel].
 */
class VoiceEditCoordinator(
    private val scope: CoroutineScope,
    private val isMainCaptureBusy: () -> Boolean,
    private val createTempAudioFile: () -> File,
    private val startHardwareRecording: (File) -> Boolean,
    private val beginStopForSave: () -> PendingStopSession?,
    private val awaitClip: suspend (PendingStopSession) -> RecordedAudioClip?,
    private val releaseHardwareImmediate: () -> Unit,
    private val stopAudioPlayback: () -> Unit,
    private val currentSettings: suspend () -> AppSettings,
    private val processAudio: suspend (File, AppSettings, ZonedDateTime) -> TranscriptionResult,
    private val nowProvider: () -> ZonedDateTime = { ZonedDateTime.now() },
    private val deleteFile: (File) -> Unit = { file -> runCatching { Files.deleteIfExists(file.toPath()) } },
    private val callbackDispatcher: CoroutineDispatcher? = null
) {
    private val stateLock = Any()
    private val sessionGenerator = AtomicLong(0L)

    @Volatile
    private var activeSessionId: Long = 0L

    @Volatile
    private var activeTempFile: File? = null

    @Volatile
    private var transcribeJob: Job? = null

    private val _state = MutableStateFlow(VoiceEditUiState())
    val state: StateFlow<VoiceEditUiState> = _state.asStateFlow()

    fun isActive(): Boolean = _state.value.isBusy

    fun toggleRecording(
        target: VoiceEditTarget,
        currentDraft: VoiceEditDraft,
        onApplied: (VoiceEditApplyResult) -> Unit
    ) {
        val currentState = _state.value
        when (currentState.phase) {
            VoiceEditPhase.IDLE -> startRecording(target)
            VoiceEditPhase.RECORDING -> {
                if (currentState.activeTarget == target) {
                    stopAndTranscribe(target, currentDraft, onApplied)
                }
            }
            VoiceEditPhase.TRANSCRIBING -> Unit
        }
    }

    private fun startRecording(target: VoiceEditTarget) {
        synchronized(stateLock) {
            if (_state.value.isBusy) return
            if (isMainCaptureBusy()) {
                _state.value = VoiceEditUiState(
                    phase = VoiceEditPhase.IDLE,
                    activeTarget = null,
                    errorMessage = "Wait for the active capture to finish first."
                )
                return
            }

            stopAudioPlayback()
            val tempFile = createTempAudioFile()
            val started = startHardwareRecording(tempFile)
            if (!started) {
                deleteFile(tempFile)
                _state.value = VoiceEditUiState(
                    phase = VoiceEditPhase.IDLE,
                    activeTarget = null,
                    errorMessage = "Microphone permission is required for voice editing."
                )
                return
            }

            activeSessionId = sessionGenerator.incrementAndGet()
            activeTempFile = tempFile
            _state.value = VoiceEditUiState(
                phase = VoiceEditPhase.RECORDING,
                activeTarget = target,
                errorMessage = null
            )
        }
    }

    private data class ClaimedVoiceEditSession(
        val sessionId: Long,
        val tempFile: File?,
        val pendingSession: PendingStopSession
    )

    private fun claimRecordingForTranscribe(target: VoiceEditTarget): ClaimedVoiceEditSession? {
        synchronized(stateLock) {
            if (_state.value.phase != VoiceEditPhase.RECORDING || _state.value.activeTarget != target) {
                return null
            }
            val sessionId = activeSessionId
            val tempFile = activeTempFile
            val pending = beginStopForSave()
            if (pending == null) {
                activeTempFile = null
                tempFile?.let(deleteFile)
                setIdleError("Speak briefly before stopping.")
                return null
            }
            _state.value = VoiceEditUiState(
                phase = VoiceEditPhase.TRANSCRIBING,
                activeTarget = target,
                errorMessage = null
            )
            return ClaimedVoiceEditSession(sessionId, tempFile, pending)
        }
    }

    private fun stopAndTranscribe(
        target: VoiceEditTarget,
        currentDraft: VoiceEditDraft,
        onApplied: (VoiceEditApplyResult) -> Unit
    ) {
        val claimed = claimRecordingForTranscribe(target) ?: return
        val job = scope.launch {
            runVoiceEditTranscription(claimed, target, currentDraft, onApplied)
        }
        synchronized(stateLock) {
            if (activeSessionId == claimed.sessionId) {
                transcribeJob = job
            } else {
                job.cancel()
            }
        }
    }

    private suspend fun runVoiceEditTranscription(
        claimed: ClaimedVoiceEditSession,
        target: VoiceEditTarget,
        currentDraft: VoiceEditDraft,
        onApplied: (VoiceEditApplyResult) -> Unit
    ) {
        var clipFile: File? = claimed.pendingSession.file
        try {
            val clip = awaitClip(claimed.pendingSession)
            if (clip != null) clipFile = clip.file
            if (!currentCoroutineContext().isActive || activeSessionId != claimed.sessionId) return
            if (clip == null) {
                setIdleError("Speak briefly before stopping.")
                return
            }

            val now = nowProvider()
            val settings = currentSettings()
            val transcription = processAudio(clip.file, settings, now)
            if (!currentCoroutineContext().isActive || activeSessionId != claimed.sessionId) return

            val applied = VoiceEditFieldParser.apply(
                target = target,
                current = currentDraft,
                transcription = transcription,
                now = now,
                resetTime = settings.resetTime
            )
            deliverAppliedResult(claimed.sessionId, applied, onApplied)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Throwable) {
            if (activeSessionId == claimed.sessionId) {
                setIdleError("Voice edit failed: ${error.message?.take(100) ?: "unknown error"}")
            }
        } finally {
            cleanupTranscriptionResources(claimed.sessionId, claimed.tempFile, clipFile)
        }
    }

    private suspend fun deliverAppliedResult(
        sessionId: Long,
        applied: VoiceEditApplyResult,
        onApplied: (VoiceEditApplyResult) -> Unit
    ) {
        if (activeSessionId != sessionId) return
        _state.value = VoiceEditUiState(
            phase = VoiceEditPhase.IDLE,
            activeTarget = null,
            errorMessage = applied.errorMessage
        )
        if (callbackDispatcher != null) {
            withContext(callbackDispatcher) {
                if (activeSessionId == sessionId) onApplied(applied)
            }
        } else {
            onApplied(applied)
        }
    }

    private suspend fun cleanupTranscriptionResources(
        sessionId: Long,
        tempFile: File?,
        clipFile: File?
    ) = withContext(NonCancellable) {
        tempFile?.let(deleteFile)
        if (clipFile != null && clipFile != tempFile) {
            deleteFile(clipFile)
        }
        synchronized(stateLock) {
            if (activeSessionId == sessionId) {
                activeTempFile = null
                transcribeJob = null
            }
        }
    }

    private fun setIdleError(message: String) {
        _state.value = VoiceEditUiState(
            phase = VoiceEditPhase.IDLE,
            activeTarget = null,
            errorMessage = message
        )
    }

    /**
     * Synchronously cancels any active voice-edit recording or in-flight transcription,
     * releases hardware microphone immediately, and removes the temporary `.wav` file.
     */
    fun cancel() {
        val jobToCancel: Job?
        val tempToDelete: File?
        val wasRecording: Boolean

        synchronized(stateLock) {
            if (!_state.value.isBusy && activeTempFile == null && transcribeJob == null) {
                _state.value = VoiceEditUiState()
                return
            }
            wasRecording = _state.value.phase == VoiceEditPhase.RECORDING
            activeSessionId = sessionGenerator.incrementAndGet()
            jobToCancel = transcribeJob
            transcribeJob = null
            tempToDelete = activeTempFile
            activeTempFile = null
            _state.value = VoiceEditUiState()
        }

        jobToCancel?.cancel()
        if (wasRecording) {
            releaseHardwareImmediate()
        }
        tempToDelete?.let(deleteFile)
    }

    fun clearError() {
        synchronized(stateLock) {
            if (!_state.value.isBusy && _state.value.errorMessage != null) {
                _state.value = _state.value.copy(errorMessage = null)
            }
        }
    }
}
