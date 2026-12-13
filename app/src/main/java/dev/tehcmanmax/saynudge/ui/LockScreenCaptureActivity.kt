package dev.tehcmanmax.saynudge.ui

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.share.shareReminderAudioAndText
import dev.tehcmanmax.saynudge.triggers.HardwareTriggerBus
import dev.tehcmanmax.saynudge.triggers.VolumeChordDetector
import dev.tehcmanmax.saynudge.triggers.VolumeShortcutAccessibilityService
import dev.tehcmanmax.saynudge.ui.screens.EditReminderDialog
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeTheme
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeThemeDefaults
import kotlinx.coroutines.delay

/**
 * Single-screen, distraction-free voice capture activity launched when pressing Volume Up +
 * Volume Down together while Saynudge is not already foreground (unlocked screen or lock screen),
 * or by tapping the one-tap Record home-screen widget.
 * Pressing Volume Up + Volume Down again (or tapping the center finish button) stops recording
 * immediately (releasing the mic), transcribes, schedules and clears keep-screen-on once idle.
 * The confirmation card is shown for 3 seconds after the reminder is saved and the overlay then
 * closes ([PostCaptureAutoClosePolicy]): back to the keyguard while locked, or back to the app in
 * use while unlocked. Once the user touches the screen, it stays open until explicitly closed.
 */
class LockScreenCaptureActivity : ComponentActivity() {

    companion object {
        const val ACTION_QUICK_CAPTURE = "dev.tehcmanmax.saynudge.action.QUICK_CAPTURE"
        const val EXTRA_FROM_HARDWARE_SHORTCUT = "extra_from_hardware_shortcut"

        /**
         * Opens this capture screen and starts recording right away. Shared by the Volume Up +
         * Volume Down chord and the one-tap Record home-screen widget so both behave identically
         * (auto-record, then auto-close 3 s after the reminder is saved).
         */
        fun quickCaptureIntent(context: Context): Intent =
            Intent(context, LockScreenCaptureActivity::class.java).apply {
                action = ACTION_QUICK_CAPTURE
                putExtra(EXTRA_FROM_HARDWARE_SHORTCUT, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
    }

    private val viewModel: SaynudgeViewModel by viewModels()
    private val chordDetector = VolumeChordDetector()
    private val hostToken: String by lazy { "lockscreen_${System.identityHashCode(this)}" }

    private var hasMicPermissionState by mutableStateOf(false)
    private var isVolumeShortcutEnabledState by mutableStateOf(false)
    private var hardwareLaunchNonce by mutableIntStateOf(0)
    private var awaitingPermissionResult = false
    private var awaitingKeyguardDismiss = false

    /** Saves that happened before this overlay existed are never acted upon. */
    private var handledSaveSequence = 0L
    private var screenOffRequested = false

    /** Elapsed-realtime of the user's latest touch / edit / share / playback / new recording. */
    private var lastUserInteractionAtMs = 0L

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        awaitingPermissionResult = false
        hasMicPermissionState = granted
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        configureLockScreenWindow()
        super.onCreate(savedInstanceState)
        applySaynudgeSystemBars(isLight = false)

        hasMicPermissionState = hasRecordAudioPermission()
        isVolumeShortcutEnabledState = HardwareTriggerBus.isVolumeAccessibilityServiceEnabled(this)
        handledSaveSequence = viewModel.lastSavedStopEvent.value?.sequence ?: 0L
        val fromHardwareShortcut = intent?.getBooleanExtra(EXTRA_FROM_HARDWARE_SHORTCUT, false) == true
        if (
            CaptureOverlayLifecyclePolicy.shouldConsumeInitialHardwareLaunchIntent(
                hasSavedInstanceState = savedInstanceState != null,
                fromHardwareShortcut = fromHardwareShortcut
            )
        ) {
            triggerHardwareLaunchIfIdle()
        }

        setContent {
            LockScreenCaptureContent()
        }
    }

    @androidx.compose.runtime.Composable
    private fun LockScreenCaptureContent() {
        val settings by viewModel.settings.collectAsStateWithLifecycle()
        val statusMsg by viewModel.statusMessage.collectAsStateWithLifecycle()
        val undoEvent by viewModel.undoEvent.collectAsStateWithLifecycle()
        val isRecording by viewModel.recorder.isRecording.collectAsStateWithLifecycle()
        val isProcessing by viewModel.isProcessing.collectAsStateWithLifecycle()
        val voiceEditState by viewModel.voiceEditState.collectAsStateWithLifecycle()
        val playingId by viewModel.playingReminderId.collectAsStateWithLifecycle()
        val lastSavedStopEvent by viewModel.lastSavedStopEvent.collectAsStateWithLifecycle()
        val snackbarHostState = remember { SnackbarHostState() }
        var editingReminder by remember { mutableStateOf<ReminderEntity?>(null) }

        LaunchedEffect(settings.themePreset) {
            applySaynudgeSystemBars(isLight = settings.themePreset.isLight)
        }
        // Keep screen awake ONLY while actively recording, transcribing/saving, or playing audio.
        LaunchedEffect(isRecording, isProcessing, playingId) {
            syncKeepScreenOn(isRecording, isProcessing, voiceEditState, playingId != null)
        }
        LaunchedEffect(voiceEditState.phase) {
            syncKeepScreenOn(isRecording, isProcessing, voiceEditState, playingId != null)
        }
        LaunchedEffect(isRecording, playingId) {
            if (isRecording || playingId != null) markUserInteraction()
        }
        LaunchedEffect(lastSavedStopEvent) {
            val event = lastSavedStopEvent ?: return@LaunchedEffect
            if (event.sequence <= handledSaveSequence) return@LaunchedEffect
            handledSaveSequence = event.sequence
            val savedAtMs = SystemClock.elapsedRealtime()
            delay(PostCaptureAutoClosePolicy.AUTO_CLOSE_DELAY_MS)
            autoCloseAfterSave(event, savedAtMs)
        }
        LaunchedEffect(undoEvent?.eventId) {
            undoEvent?.let { event ->
                snackbarHostState.currentSnackbarData?.dismiss()
                val result = snackbarHostState.showSnackbar(
                    message = event.message,
                    actionLabel = event.actionLabel,
                    duration = SnackbarDuration.Short
                )
                if (result == SnackbarResult.ActionPerformed) {
                    viewModel.undo(event)
                }
                viewModel.consumeUndoEvent(event.eventId)
            }
        }
        LaunchedEffect(statusMsg) {
            statusMsg?.let {
                snackbarHostState.showSnackbar(it)
                viewModel.consumeStatusMessage()
            }
        }
        CollectForegroundHardwareTrigger(hostToken = hostToken) {
            if (viewModel.voiceEditState.value.isBusy) return@CollectForegroundHardwareTrigger
            if (hasMicPermissionState) {
                buzzHardwareConfirmation()
                viewModel.toggleRecordingFromHardwareTrigger()
            } else {
                awaitingPermissionResult = true
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        var lastAutoStartedNonce by remember { mutableIntStateOf(0) }
        LaunchedEffect(hardwareLaunchNonce, hasMicPermissionState) {
            if (
                hardwareLaunchNonce > lastAutoStartedNonce &&
                hasMicPermissionState &&
                !viewModel.recorder.isRecording.value &&
                !viewModel.isProcessing.value
            ) {
                lastAutoStartedNonce = hardwareLaunchNonce
                buzzHardwareConfirmation()
                viewModel.startRecording()
            }
        }

        SaynudgeTheme(preset = settings.themePreset) {
            Scaffold(
                containerColor = SaynudgeThemeDefaults.palette.background,
                snackbarHost = { SnackbarHost(snackbarHostState) }
            ) { innerPadding ->
                SaynudgeCaptureHost(
                    viewModel = viewModel,
                    settings = settings,
                    isLockScreenMode = true,
                    hasMicPermission = hasMicPermissionState,
                    isVolumeShortcutEnabled = isVolumeShortcutEnabledState,
                    onRequestMicPermission = {
                        awaitingPermissionResult = true
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onOpenVolumeShortcutSettings = { openAccessibilitySettingsSafely() },
                    onEditReminder = {
                        markUserInteraction()
                        editingReminder = it
                    },
                    onShareReminder = {
                        markUserInteraction()
                        shareReminderFromLockScreen(it)
                    },
                    onCloseLockScreen = {
                        viewModel.stopRecordingIfActiveOnBackground()
                        dismissLockScreenCleanly()
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                )
            }

            editingReminder?.let { item ->
                EditReminderDialog(
                    reminder = item,
                    onDismiss = { editingReminder = null },
                    onSave = { title, date, time ->
                        viewModel.updateReminder(item.id, title, date, time)
                    },
                    voiceEditState = voiceEditState,
                    hasMicPermission = hasMicPermissionState,
                    onRequestMicPermission = {
                        awaitingPermissionResult = true
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onToggleVoiceEdit = viewModel::toggleVoiceEdit,
                    onCancelVoiceEdit = viewModel::cancelVoiceEdit,
                    onClearVoiceEditError = viewModel::clearVoiceEditError
                )
            }
        }
    }

    private fun markUserInteraction() {
        lastUserInteractionAtMs = SystemClock.elapsedRealtime()
    }

    /**
     * Runs [PostCaptureAutoClosePolicy.AUTO_CLOSE_DELAY_MS] after a ×, chord or "nudge" stop was
     * transcribed and its reminder scheduled: closes the overlay back to the keyguard (a "nudge"
     * stop also turns the display off) or, when unlocked, back to the app in use — unless the user
     * touched the screen, edited, shared, played audio or started another recording meanwhile.
     */
    private fun autoCloseAfterSave(event: CaptureStopEvent, savedAtMs: Long) {
        if (isFinishing || isDestroyed) return
        val voiceEdit = viewModel.voiceEditState.value
        val busy = viewModel.recorder.isRecording.value ||
            viewModel.isProcessing.value ||
            viewModel.playingReminderId.value != null ||
            voiceEdit.isBusy ||
            awaitingKeyguardDismiss ||
            awaitingPermissionResult
        val action = PostCaptureAutoClosePolicy.decide(
            stopSource = event.source,
            isLockScreenCapture = true,
            isKeyguardLocked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true,
            userInteractedSinceSave = busy || lastUserInteractionAtMs >= savedAtMs,
            isAccessibilityServiceConnected = VolumeShortcutAccessibilityService.isConnected(),
            sdkInt = Build.VERSION.SDK_INT
        )
        when (action) {
            PostCaptureCloseAction.STAY_OPEN -> Unit
            PostCaptureCloseAction.LOCK_VIA_ACCESSIBILITY -> {
                screenOffRequested = true
                setKeepScreenOn(false)
                if (!VolumeShortcutAccessibilityService.lockScreenNow()) {
                    finishBackToKeyguard()
                }
            }
            PostCaptureCloseAction.FINISH_TO_KEYGUARD -> finishBackToKeyguard()
            PostCaptureCloseAction.CLOSE_TO_PREVIOUS_APP -> dismissLockScreenCleanly()
        }
    }

    private fun finishBackToKeyguard() {
        screenOffRequested = true
        setKeepScreenOn(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setTurnScreenOn(false)
        } else {
            @Suppress("DEPRECATION")
            window.clearFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        dismissLockScreenCleanly()
    }

    private fun syncKeepScreenOn(
        isRecording: Boolean,
        isProcessing: Boolean,
        voiceEditState: VoiceEditUiState,
        isPlayingAudio: Boolean
    ) {
        if (screenOffRequested) {
            setKeepScreenOn(false)
            return
        }
        setKeepScreenOn(
            CaptureOverlayLifecyclePolicy.shouldKeepScreenOn(
                isRecording = isRecording || voiceEditState.isRecording,
                isProcessing = isProcessing || voiceEditState.isTranscribing,
                isPlayingAudio = isPlayingAudio
            )
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_FROM_HARDWARE_SHORTCUT, false)) {
            triggerHardwareLaunchIfIdle()
        }
    }

    override fun onResume() {
        super.onResume()
        awaitingKeyguardDismiss = false
        HardwareTriggerBus.onHostResumed(hostToken)
        hasMicPermissionState = hasRecordAudioPermission()
        isVolumeShortcutEnabledState = HardwareTriggerBus.isVolumeAccessibilityServiceEnabled(this)
        val voiceEdit = viewModel.voiceEditState.value
        if (screenOffRequested) return
        setKeepScreenOn(
            CaptureOverlayLifecyclePolicy.shouldKeepScreenOn(
                isRecording = viewModel.recorder.isRecording.value || voiceEdit.isRecording,
                isProcessing = viewModel.isProcessing.value || voiceEdit.isTranscribing,
                isPlayingAudio = viewModel.playingReminderId.value != null
            )
        )
    }

    override fun onPause() {
        HardwareTriggerBus.onHostPaused(hostToken)
        chordDetector.reset()
        super.onPause()
    }

    override fun onStop() {
        // Release the microphone synchronously if user turns off screen or navigates away mid-capture.
        viewModel.cancelVoiceEdit()
        viewModel.stopRecordingIfActiveOnBackground()
        setKeepScreenOn(false)
        super.onStop()
        // Never leave the lock-screen overlay sitting idle in the background/Recents;
        // any in-flight transcription continues safely on appScope.
        if (
            CaptureOverlayLifecyclePolicy.shouldDismissOverlayOnStop(
                isChangingConfigurations = isChangingConfigurations,
                awaitingPermissionResult = awaitingPermissionResult,
                awaitingKeyguardDismiss = awaitingKeyguardDismiss
            )
        ) {
            dismissLockScreenCleanly()
        }
    }

    override fun onDestroy() {
        HardwareTriggerBus.onHostPaused(hostToken)
        if (!isChangingConfigurations && viewModel.recorder.isRecording.value) {
            viewModel.releaseMicrophoneImmediate()
        }
        super.onDestroy()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) markUserInteraction()
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (chordDetector.onKeyEvent(event.keyCode, event.action, event.repeatCount, now)) {
            HardwareTriggerBus.tryEmitToggle(now)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun triggerHardwareLaunchIfIdle() {
        if (!viewModel.recorder.isRecording.value && !viewModel.isProcessing.value) {
            hardwareLaunchNonce++
        }
    }

    /**
     * Shares from the capture overlay: when locked, asks the keyguard to dismiss first (so the
     * chooser is visible) while holding [awaitingKeyguardDismiss] so an OEM unlock transition
     * cannot tear down this overlay via [onStop] before the callback runs, then launches the
     * chooser in its own task so [finishAndRemoveTask] on [onStop] can never tear down the
     * chooser or the chosen share target.
     */
    private fun shareReminderFromLockScreen(reminder: ReminderEntity) {
        val launchShare: () -> Unit = {
            shareReminderAudioAndText(
                reminder = reminder,
                onStatusMessage = viewModel::showStatusMessage,
                launchInNewTask = true
            )
        }
        val keyguardManager = getSystemService(KeyguardManager::class.java)
        if (keyguardManager?.isKeyguardLocked == true) {
            awaitingKeyguardDismiss = true
            keyguardManager.requestDismissKeyguard(
                this,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        awaitingKeyguardDismiss = false
                        launchShare()
                    }

                    override fun onDismissError() {
                        awaitingKeyguardDismiss = false
                        launchShare()
                    }

                    override fun onDismissCancelled() {
                        awaitingKeyguardDismiss = false
                    }
                }
            )
        } else {
            launchShare()
        }
    }

    private fun dismissLockScreenCleanly() {
        setKeepScreenOn(false)
        if (!isFinishing && !isDestroyed) {
            finishAndRemoveTask()
        }
    }

    private fun configureLockScreenWindow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
    }
}
