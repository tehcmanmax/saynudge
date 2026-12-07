package dev.tehcmanmax.saynudge.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.ReminderLifecyclePolicy
import dev.tehcmanmax.saynudge.ui.CaptureBannerState
import dev.tehcmanmax.saynudge.ui.components.FinishRecordingCrossButton
import dev.tehcmanmax.saynudge.ui.components.LiveWaveformCanvas
import dev.tehcmanmax.saynudge.ui.components.VolumeTriggerStatusIndicator
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeThemeDefaults
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun CaptureScreen(
    settings: AppSettings,
    isRecording: Boolean,
    isProcessing: Boolean,
    amplitudes: List<Float>,
    currentLevel: Float,
    elapsedMs: Long,
    lastCaptured: CaptureBannerState?,
    playingReminderId: Long?,
    isLockScreenMode: Boolean,
    hasMicPermission: Boolean,
    isVolumeShortcutEnabled: Boolean,
    onRequestMicPermission: () -> Unit,
    onOpenVolumeShortcutSettings: () -> Unit,
    onFinishRecording: () -> Unit,
    onPlayReminder: (ReminderEntity) -> Unit,
    onEditReminder: (ReminderEntity) -> Unit,
    onUndoToBin: (Long) -> Unit,
    onDismissBanner: () -> Unit,
    onCloseLockScreen: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val palette = SaynudgeThemeDefaults.palette
    val resetTime = settings.resetTime
    val resetLabel = ReminderLifecyclePolicy.formatResetTime(resetTime)
    val resetCountdownLabel = formatNextResetSummary(resetTime)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
            .padding(horizontal = 22.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Top minimal status bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "Saynudge",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.textPrimary
                )
                Text(
                    text = if (isLockScreenMode) "Lock-screen voice capture" else resetCountdownLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (settings.offlineMode) "Offline" else "Online",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (settings.offlineMode) palette.textPrimary else palette.textSecondary,
                    fontWeight = if (settings.offlineMode) FontWeight.SemiBold else FontWeight.Normal
                )
                if (isLockScreenMode && onCloseLockScreen != null) {
                    Spacer(modifier = Modifier.width(6.dp))
                    IconButton(onClick = onCloseLockScreen) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close capture screen",
                            tint = palette.textSecondary
                        )
                    }
                }
            }
        }

        // Centerpiece: Real-time moving voice waveform & timer
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = if (isRecording) formatDuration(elapsedMs) else "00:00",
                style = MaterialTheme.typography.headlineMedium,
                color = if (isRecording) palette.accent else palette.textSecondary
            )

            Spacer(modifier = Modifier.height(14.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(palette.surface)
                    .border(
                        width = 1.dp,
                        color = if (isRecording) palette.accent.copy(alpha = 0.65f) else palette.border,
                        shape = RoundedCornerShape(24.dp)
                    )
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                LiveWaveformCanvas(
                    amplitudes = amplitudes,
                    currentLevel = currentLevel,
                    isRecording = isRecording
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = if (hasMicPermission) {
                    "Say a task & optional date — e.g. \"Call dentist Friday at 3 PM\".\nDefault reminders reset to Bin at $resetLabel."
                } else {
                    "Microphone access is required to record voice reminders."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textSecondary,
                textAlign = TextAlign.Center
            )

            if (!hasMicPermission) {
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = onRequestMicPermission) {
                    Text("Grant Microphone Permission", color = palette.accent)
                }
            }
        }

        // Centered cross (×) button shown only while recording to finish & save immediately
        AnimatedVisibility(
            visible = isRecording,
            enter = fadeIn(tween(180, easing = FastOutSlowInEasing)) +
                scaleIn(initialScale = 0.82f, animationSpec = tween(220, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(140, easing = FastOutSlowInEasing)) +
                scaleOut(targetScale = 0.85f, animationSpec = tween(160, easing = FastOutSlowInEasing))
        ) {
            FinishRecordingCrossButton(onFinishRecording = onFinishRecording)
        }

        // Captured confirmation card (appears right after stopping via × or Vol+ & Vol-)
        AnimatedVisibility(visible = lastCaptured != null && !isRecording) {
            lastCaptured?.let { banner ->
                CapturedConfirmationCard(
                    banner = banner,
                    isPlaying = playingReminderId == banner.reminder.id,
                    onPlay = { onPlayReminder(banner.reminder) },
                    onEdit = { onEditReminder(banner.reminder) },
                    onMoveToBin = { onUndoToBin(banner.reminder.id) },
                    onDismiss = onDismissBanner
                )
            }
        }

        // Hardware-only Volume Up + Volume Down indicator (no on-screen record button)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = if (isLockScreenMode) 18.dp else 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            VolumeTriggerStatusIndicator(
                isRecording = isRecording,
                isProcessing = isProcessing
            )

            if (!isVolumeShortcutEnabled && !isLockScreenMode) {
                Spacer(modifier = Modifier.height(6.dp))
                TextButton(onClick = onOpenVolumeShortcutSettings) {
                    Text(
                        text = "Enable Lock-Screen Vol+ & Vol− Shortcut in Accessibility",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.accent
                    )
                }
            }
        }
    }
}

@Composable
private fun CapturedConfirmationCard(
    banner: CaptureBannerState,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    onEdit: () -> Unit,
    onMoveToBin: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = SaynudgeThemeDefaults.palette
    val reminder = banner.reminder
    Card(
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, palette.accent.copy(alpha = 0.55f), RoundedCornerShape(20.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Saved • ${reminder.transcriptionEngine}",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.accent
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Dismiss",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Text(
                text = reminder.title,
                style = MaterialTheme.typography.titleMedium,
                color = palette.textPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(6.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Schedule,
                    contentDescription = null,
                    tint = palette.secondary,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = buildExpiryCaption(reminder),
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.textSecondary
                )
            }

            if (reminder.calendarEventId != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.CalendarMonth,
                        contentDescription = null,
                        tint = palette.success,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "Synced to Calendar / DAVx5",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.success
                    )
                }
            }

            banner.warningMessage?.let { warning ->
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = warning,
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.secondary
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onPlay) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(if (isPlaying) "Stop" else "Play")
                }
                TextButton(onClick = onEdit) {
                    Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Edit")
                }
                TextButton(onClick = onMoveToBin) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        tint = palette.danger,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Bin", color = palette.danger)
                }
            }
        }
    }
}

fun formatDuration(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSeconds / 60L
    val secs = totalSeconds % 60L
    return String.format(Locale.US, "%02d:%02d", mins, secs)
}

fun buildExpiryCaption(reminder: ReminderEntity): String {
    val zone = ZoneId.systemDefault()
    val dateFmt = DateTimeFormatter.ofPattern("EEE, MMM d • HH:mm", Locale.getDefault())
    val notifyPart = reminder.notifyAtMillis?.let {
        "Nudge ${dateFmt.format(Instant.ofEpochMilli(it).atZone(zone))} • "
    } ?: ""
    val expiry = Instant.ofEpochMilli(reminder.expiresAtMillis).atZone(zone)
    return "${notifyPart}Resets ${dateFmt.format(expiry)}"
}

private fun formatNextResetSummary(resetTime: LocalTime): String {
    val next = ReminderLifecyclePolicy.nextDailyResetAfter(ReminderLifecyclePolicy.zonedNow(), resetTime)
    val fmt = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.getDefault())
    val label = ReminderLifecyclePolicy.formatResetTime(resetTime)
    return "Day resets at $label (next: ${fmt.format(next)})"
}
