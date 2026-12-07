package dev.tehcmanmax.saynudge.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.ui.screens.CaptureScreen

fun ComponentActivity.applySaynudgeSystemBars(isLight: Boolean) {
    val style = if (isLight) {
        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
    } else {
        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
    }
    enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
}

fun Context.hasRecordAudioPermission(): Boolean =
    ContextCompat.checkSelfPermission(
        this,
        Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

fun Context.openAccessibilitySettingsSafely() {
    runCatching { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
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
    onCloseLockScreen: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val isRecording by viewModel.recorder.isRecording.collectAsState()
    val amplitudes by viewModel.recorder.amplitudes.collectAsState()
    val currentLevel by viewModel.recorder.currentLevel.collectAsState()
    val elapsedMs by viewModel.recorder.elapsedMs.collectAsState()
    val isProcessing by viewModel.isProcessing.collectAsState()
    val lastCaptured by viewModel.lastCaptured.collectAsState()
    val playingId by viewModel.playingReminderId.collectAsState()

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
        onToggleOfflineMode = viewModel::setOfflineMode,
        onPlayReminder = viewModel::togglePlayback,
        onEditReminder = onEditReminder,
        onUndoToBin = viewModel::moveToBin,
        onDismissBanner = viewModel::clearLastCaptured,
        onCloseLockScreen = onCloseLockScreen,
        modifier = modifier
    )
}
