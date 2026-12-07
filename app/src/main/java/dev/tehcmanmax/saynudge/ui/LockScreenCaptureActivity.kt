package dev.tehcmanmax.saynudge.ui

import android.Manifest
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.triggers.HardwareTriggerBus
import dev.tehcmanmax.saynudge.triggers.VolumeChordDetector
import dev.tehcmanmax.saynudge.ui.screens.EditReminderDialog
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeTheme
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeThemeDefaults

/**
 * Single-screen, distraction-free voice capture activity launched directly over
 * the Android lock screen when pressing Volume Up + Volume Down together.
 * Pressing Volume Up + Volume Down again stops recording and transcribes immediately.
 */
class LockScreenCaptureActivity : ComponentActivity() {

    companion object {
        const val ACTION_QUICK_CAPTURE = "dev.tehcmanmax.saynudge.action.QUICK_CAPTURE"
        const val EXTRA_FROM_HARDWARE_SHORTCUT = "extra_from_hardware_shortcut"
    }

    private val viewModel: SaynudgeViewModel by viewModels()
    private val chordDetector = VolumeChordDetector()
    private var hasMicPermissionState by mutableStateOf(false)
    private var isVolumeShortcutEnabledState by mutableStateOf(false)
    private var autoStartedThisLaunch = false

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasMicPermissionState = granted }

    override fun onCreate(savedInstanceState: Bundle?) {
        configureLockScreenWindow()
        super.onCreate(savedInstanceState)
        applySaynudgeSystemBars(isLight = false)

        hasMicPermissionState = hasRecordAudioPermission()
        isVolumeShortcutEnabledState = HardwareTriggerBus.isVolumeAccessibilityServiceEnabled(this)
        val fromHardwareShortcut = intent?.getBooleanExtra(EXTRA_FROM_HARDWARE_SHORTCUT, false) == true

        setContent {
            val settings by viewModel.settings.collectAsState()
            val statusMsg by viewModel.statusMessage.collectAsState()
            val snackbarHostState = remember { SnackbarHostState() }
            var editingReminder by remember { mutableStateOf<ReminderEntity?>(null) }

            LaunchedEffect(settings.themePreset) {
                applySaynudgeSystemBars(isLight = settings.themePreset.isLight)
            }
            LaunchedEffect(statusMsg) {
                statusMsg?.let {
                    snackbarHostState.showSnackbar(it)
                    viewModel.consumeStatusMessage()
                }
            }
            LaunchedEffect(Unit) {
                HardwareTriggerBus.toggleEvents.collect {
                    if (hasMicPermissionState) {
                        buzzHardwareConfirmation()
                        viewModel.toggleRecordingFromHardwareTrigger()
                    } else {
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }
            }
            LaunchedEffect(hasMicPermissionState) {
                if (fromHardwareShortcut && !autoStartedThisLaunch && hasMicPermissionState && !viewModel.recorder.isRecording.value) {
                    autoStartedThisLaunch = true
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
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        onOpenVolumeShortcutSettings = { openAccessibilitySettingsSafely() },
                        onEditReminder = { editingReminder = it },
                        onCloseLockScreen = { finish() },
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
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        HardwareTriggerBus.setCaptureForeground(true)
        hasMicPermissionState = hasRecordAudioPermission()
        isVolumeShortcutEnabledState = HardwareTriggerBus.isVolumeAccessibilityServiceEnabled(this)
    }

    override fun onPause() {
        HardwareTriggerBus.setCaptureForeground(false)
        chordDetector.reset()
        super.onPause()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (chordDetector.onKeyEvent(event.keyCode, event.action, event.repeatCount, now)) {
            HardwareTriggerBus.tryEmitToggle(now)
            return true
        }
        return super.dispatchKeyEvent(event)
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
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
