package dev.tehcmanmax.saynudge.ui

import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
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

/**
 * Single-screen, distraction-free voice capture activity launched when pressing Volume Up +
 * Volume Down together while Saynudge is not already foreground (unlocked screen or lock screen).
 * Pressing Volume Up + Volume Down again (or tapping the center finish button) stops recording
 * immediately (releasing the mic), transcribes, schedules, clears keep-screen-on once idle, and
 * stays open displaying the confirmation card until the user explicitly closes it or leaves /
 * turns off the screen.
 */
class LockScreenCaptureActivity : ComponentActivity() {

    companion object {
        const val ACTION_QUICK_CAPTURE = "dev.tehcmanmax.saynudge.action.QUICK_CAPTURE"
        const val EXTRA_FROM_HARDWARE_SHORTCUT = "extra_from_hardware_shortcut"
    }

    private val viewModel: SaynudgeViewModel by viewModels()
    private val chordDetector = VolumeChordDetector()
    private val hostToken: String by lazy { "lockscreen_${System.identityHashCode(this)}" }

    private var hasMicPermissionState by mutableStateOf(false)
    private var isVolumeShortcutEnabledState by mutableStateOf(false)
    private var hardwareLaunchNonce by mutableIntStateOf(0)
    private var awaitingPermissionResult = false
    private var awaitingKeyguardDismiss = false

    /** Stops that happened before this overlay existed are never acted upon. */
    private var handledStopSequence = 0L
    private var screenOffRequested = false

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
        handledStopSequence = viewModel.lastStopEvent.value?.sequence ?: 0L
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
        val isRecording by viewModel.recorder.isRecording.collectAsStateWithLifecycle()
        val isProcessing by viewModel.isProcessing.collectAsStateWithLifecycle()
        val voiceEditState by viewModel.voiceEditState.collectAsStateWithLifecycle()
        val playingId by viewModel.playingReminderId.collectAsStateWithLifecycle()
        val lastStopEvent by viewModel.lastStopEvent.collectAsStateWithLifecycle()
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
        LaunchedEffect(lastStopEvent) {
            lastStopEvent?.let(::applyScreenPolicyAfterStop)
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
                    onEditReminder = { editingReminder = it },
                    onShareReminder = ::shareReminderFromLockScreen,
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

    /**
     * Spec 008 REQ-08: a "nudge" voice stop while shown over the locked keyguard turns the
     * display off (accessibility global lock, else finish back to the keyguard). Processing
     * continues on the application scope under the coordinator's partial wake lock.
     */
    private fun applyScreenPolicyAfterStop(event: CaptureStopEvent) {
        if (event.sequence <= handledStopSequence) return
        handledStopSequence = event.sequence
        val action = VoiceStopScreenPolicy.decide(
            stopSource = event.source,
            isLockScreenCapture = true,
            isKeyguardLocked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true,
            isAccessibilityServiceConnected = VolumeShortcutAccessibilityService.isConnected(),
            sdkInt = Build.VERSION.SDK_INT
        )
        when (action) {
            VoiceStopScreenAction.STAY_ON -> Unit
            VoiceStopScreenAction.LOCK_VIA_ACCESSIBILITY -> {
                screenOffRequested = true
                setKeepScreenOn(false)
                if (!VolumeShortcutAccessibilityService.lockScreenNow()) {
                    finishBackToKeyguard()
                }
            }
            VoiceStopScreenAction.FINISH_TO_KEYGUARD -> finishBackToKeyguard()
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
