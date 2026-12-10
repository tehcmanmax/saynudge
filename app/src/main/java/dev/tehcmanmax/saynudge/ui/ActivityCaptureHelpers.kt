package dev.tehcmanmax.saynudge.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.triggers.HardwareTriggerBus
import dev.tehcmanmax.saynudge.ui.screens.CaptureScreen

fun ComponentActivity.applySaynudgeSystemBars(isLight: Boolean) {
    val style = if (isLight) {
        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
    } else {
        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
    }
    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
}

fun ComponentActivity.setKeepScreenOn(enabled: Boolean) {
    if (enabled) {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    } else {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}

fun Context.hasRecordAudioPermission(): Boolean =
    ContextCompat.checkSelfPermission(
        this,
        Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

fun Context.openAccessibilitySettingsSafely() {
    runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
}

fun Context.openNotificationSettingsSafely() {
    runCatching {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        }
        startActivity(intent)
    }.onFailure {
        runCatching {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
            )
        }
    }
}

fun Context.openExactAlarmSettingsSafely() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        runCatching {
            startActivity(
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName"))
            )
            return
        }
    }
    runCatching {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        )
    }
}

@SuppressLint("BatteryLife")
fun Context.requestIgnoreBatteryOptimizationsSafely() {
    runCatching {
        startActivity(
            Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:$packageName")
            )
        )
    }.onFailure {
        runCatching {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }
}

fun Context.buzzHardwareConfirmation() {
    runCatching {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        vibrator?.vibrate(VibrationEffect.createOneShot(45L, VibrationEffect.DEFAULT_AMPLITUDE))
    }
}

/**
 * Collects [HardwareTriggerBus.toggleEvents] strictly while the hosting Activity is RESUMED
 * and matches [hostToken], ensuring a backgrounded Activity can never receive a chord event
 * or accidentally start microphone capture.
 */
@Composable
fun CollectForegroundHardwareTrigger(
    hostToken: String,
    onTriggered: () -> Unit
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnTriggered by rememberUpdatedState(onTriggered)
    LaunchedEffect(lifecycleOwner, hostToken) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            HardwareTriggerBus.toggleEvents.collect { event ->
                if (event.targetHostToken == hostToken) {
                    currentOnTriggered()
                }
            }
        }
    }
}

@Composable
fun SaynudgeCaptureHost(
    viewModel: SaynudgeViewModel,
    settings: AppSettings,
    isLockScreenMode: Boolean,
    hasMicPermission: Boolean,
    isVolumeShortcutEnabled: Boolean,
    onRequestMicPermission: () -> Unit,
    onOpenVolumeShortcutSettings: () -> Unit,
    onEditReminder: (ReminderEntity) -> Unit,
    onShareReminder: (ReminderEntity) -> Unit,
    onCloseLockScreen: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    onImportAudio: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val isRecording by viewModel.recorder.isRecording.collectAsStateWithLifecycle()
    val amplitudes by viewModel.recorder.amplitudes.collectAsStateWithLifecycle()
    val currentLevel by viewModel.recorder.currentLevel.collectAsStateWithLifecycle()
    val elapsedMs by viewModel.recorder.elapsedMs.collectAsStateWithLifecycle()
    val isProcessing by viewModel.isProcessing.collectAsStateWithLifecycle()
    val isImporting by viewModel.isImporting.collectAsStateWithLifecycle()
    val lastCaptured by viewModel.lastCaptured.collectAsStateWithLifecycle()
    val playingId by viewModel.playingReminderId.collectAsStateWithLifecycle()
    val keywordModelReady by viewModel.keywordModelReady.collectAsStateWithLifecycle()

    CaptureScreen(
        settings = settings,
        isRecording = isRecording,
        isProcessing = isProcessing,
        amplitudes = amplitudes,
        currentLevel = currentLevel,
        elapsedMs = elapsedMs,
        lastCaptured = lastCaptured,
        playingReminderId = playingId,
        isLockScreenMode = isLockScreenMode,
        hasMicPermission = hasMicPermission,
        isVolumeShortcutEnabled = isVolumeShortcutEnabled,
        onRequestMicPermission = onRequestMicPermission,
        onOpenVolumeShortcutSettings = onOpenVolumeShortcutSettings,
        onFinishRecording = {
            context.buzzHardwareConfirmation()
            viewModel.stopAndProcessRecording()
        },
        onStartRecording = {
            if (hasMicPermission) {
                if (viewModel.startRecording()) context.buzzHardwareConfirmation()
            } else {
                onRequestMicPermission()
            }
        },
        onPlayReminder = viewModel::togglePlayback,
        onEditReminder = onEditReminder,
        onShareReminder = onShareReminder,
        onUndoToBin = viewModel::moveToBin,
        onDeleteForever = viewModel::deleteForever,
        onDismissBanner = viewModel::clearLastCaptured,
        onCloseLockScreen = onCloseLockScreen,
        modifier = modifier,
        isImporting = isImporting,
        onImportAudio = if (isLockScreenMode) null else onImportAudio,
        isVoiceStopAvailable = keywordModelReady,
        onRedoRecording = {
            if (hasMicPermission) {
                if (viewModel.redoLastCapture()) context.buzzHardwareConfirmation()
            } else {
                onRequestMicPermission()
            }
        }
    )
}
