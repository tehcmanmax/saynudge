package dev.tehcmanmax.saynudge.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import androidx.core.content.ContextCompat
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.ui.screens.CaptureScreen
import dev.tehcmanmax.saynudge.ui.screens.EditReminderDialog
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeTheme
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeThemeDefaults

/**
 * Single-screen, distraction-free voice capture activity designed to launch
 * directly over the Android lock screen without requiring full device unlock.
 */
class LockScreenCaptureActivity : ComponentActivity() {

    companion object {
        const val ACTION_QUICK_CAPTURE = "dev.tehcmanmax.saynudge.action.QUICK_CAPTURE"
        const val EXTRA_FROM_HARDWARE_SHORTCUT = "extra_from_hardware_shortcut"
    }

    private val viewModel: SaynudgeViewModel by viewModels()
    private var hasMicPermissionState by mutableStateOf(false)
    private var handsFreeModeState by mutableStateOf(false)

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermissionState = granted
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        configureLockScreenWindow()
        super.onCreate(savedInstanceState)
        applySystemBars(isLight = false)

        hasMicPermissionState = checkMicPermission()
        val fromHardwareShortcut = intent?.getBooleanExtra(EXTRA_FROM_HARDWARE_SHORTCUT, false) == true

        setContent {
            val settings by viewModel.settings.collectAsState()

            LaunchedEffect(settings.themePreset) {
                applySystemBars(isLight = settings.themePreset.isLight)
            }

            SaynudgeTheme(preset = settings.themePreset) {
                val palette = SaynudgeThemeDefaults.palette
                val isRecording by viewModel.recorder.isRecording.collectAsState()
                val amplitudes by viewModel.recorder.amplitudes.collectAsState()
                val currentLevel by viewModel.recorder.currentLevel.collectAsState()
                val elapsedMs by viewModel.recorder.elapsedMs.collectAsState()
                val isProcessing by viewModel.isProcessing.collectAsState()
                val lastCaptured by viewModel.lastCaptured.collectAsState()
                val playingId by viewModel.playingReminderId.collectAsState()
                val statusMsg by viewModel.statusMessage.collectAsState()

                val snackbarHostState = remember { SnackbarHostState() }
                var editingReminder by remember { mutableStateOf<ReminderEntity?>(null) }

                LaunchedEffect(statusMsg) {
                    statusMsg?.let {
                        snackbarHostState.showSnackbar(it)
                        viewModel.consumeStatusMessage()
                    }
                }

                LaunchedEffect(hasMicPermissionState, settings.autoStartRecordingOnLockScreen) {
                    val shouldAutoStart = fromHardwareShortcut || settings.autoStartRecordingOnLockScreen
                    if (shouldAutoStart && hasMicPermissionState && !isRecording && lastCaptured == null) {
                        if (viewModel.startRecording()) {
                            handsFreeModeState = true
                        }
                    }
                }

                Scaffold(
                    containerColor = palette.background,
                    snackbarHost = { SnackbarHost(snackbarHostState) }
                ) { innerPadding ->
                    CaptureScreen(
                        settings = settings,
                        isRecording = isRecording,
                        isProcessing = isProcessing,
                        handsFreeActive = handsFreeModeState,
                        amplitudes = amplitudes,
                        currentLevel = currentLevel,
                        elapsedMs = elapsedMs,
                        lastCaptured = lastCaptured,
                        playingReminderId = playingId,
                        isLockScreenMode = true,
                        hasMicPermission = hasMicPermissionState,
                        onRequestMicPermission = {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        onToggleOfflineMode = viewModel::setOfflineMode,
                        onPressStartRecording = {
                            handsFreeModeState = false
                            viewModel.startRecording()
                        },
                        onPressReleaseRecording = {
                            viewModel.stopAndProcessRecording()
                        },
                        onTapStopHandsFree = {
                            handsFreeModeState = false
                            viewModel.stopAndProcessRecording()
                        },
                        onPlayReminder = viewModel::togglePlayback,
                        onEditReminder = { editingReminder = it },
                        onUndoToBin = viewModel::moveToBin,
                        onDismissBanner = viewModel::clearLastCaptured,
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

    private fun applySystemBars(isLight: Boolean) {
        val style = if (isLight) {
            SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        } else {
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        }
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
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

    private fun checkMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
}
