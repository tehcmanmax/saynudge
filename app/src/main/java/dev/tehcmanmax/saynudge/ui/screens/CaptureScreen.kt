package dev.tehcmanmax.saynudge.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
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
import dev.tehcmanmax.saynudge.ui.components.HoldToRecordButton
import dev.tehcmanmax.saynudge.ui.components.LiveWaveformCanvas
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun CaptureScreen(
    settings: AppSettings,
    isRecording: Boolean,
    isProcessing: Boolean,
    handsFreeActive: Boolean,
    amplitudes: List<Float>,
    elapsedMs: Long,
    lastCaptured: CaptureBannerState?,
    playingReminderId: Long?,
    isLockScreenMode: Boolean,
    hasMicPermission: Boolean,
    onRequestMicPermission: () -> Unit,
    onToggleOfflineMode: (Boolean) -> Unit,
    onPressStartRecording: () -> Unit,
    onPressReleaseRecording: () -> Unit,
    onTapStopHandsFree: () -> Unit,
    onPlayReminder: (ReminderEntity) -> Unit,
    onEditReminder: (ReminderEntity) -> Unit,
    onUndoToBin: (Long) -> Unit,
    onDismissBanner: () -> Unit,
    onCloseLockScreen: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val resetCountdownLabel = formatNextResetSummary()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(SaynudgeColors.Background)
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
                    color = SaynudgeColors.TextPrimary
                )
                Text(
                    text = if (isLockScreenMode) "Lock-screen voice capture" else resetCountdownLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = SaynudgeColors.TextSecondary
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                PrivacyModePill(
                    offlineMode = settings.offlineMode,
                    onClick = { onToggleOfflineMode(!settings.offlineMode) }
                )
                if (isLockScreenMode && onCloseLockScreen != null) {
                    Spacer(modifier = Modifier.width(6.dp))
                    IconButton(onClick = onCloseLockScreen) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close capture screen",
                            tint = SaynudgeColors.TextSecondary
                        )
                    }
                }
            }
        }

        // Centerpiece: Real-time audio visualizer & timer
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = if (isRecording) formatDuration(elapsedMs) else "00:00",
                style = MaterialTheme.typography.headlineMedium,
                color = if (isRecording) SaynudgeColors.Amber else SaynudgeColors.TextSecondary
            )

            Spacer(modifier = Modifier.height(14.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(SaynudgeColors.Surface)
                    .border(1.dp, SaynudgeColors.Border, RoundedCornerShape(24.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                LiveWaveformCanvas(
                    amplitudes = amplitudes,
                    isRecording = isRecording
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = if (hasMicPermission) {
                    "Say a task & optional date — e.g. \"Call dentist Friday at 3 PM\".\nDefault reminders reset to Bin at 4:00 AM."
                } else {
                    "Microphone access is needed to capture voice reminders."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = SaynudgeColors.TextSecondary,
                textAlign = TextAlign.Center
            )

            if (!hasMicPermission) {
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = onRequestMicPermission) {
                    Text("Grant Microphone Permission", color = SaynudgeColors.Amber)
                }
            }
        }

        // Captured confirmation card (appears right after lifting finger)
        AnimatedVisibility(visible = lastCaptured != null) {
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

        // Tactile Hold-to-Record button
        HoldToRecordButton(
            isRecording = isRecording,
            isProcessing = isProcessing,
            handsFreeActive = handsFreeActive,
            onPressStart = {
                if (hasMicPermission) onPressStartRecording() else onRequestMicPermission()
            },
            onPressRelease = onPressReleaseRecording,
            onTapStopHandsFree = onTapStopHandsFree,
            modifier = Modifier.padding(bottom = if (isLockScreenMode) 22.dp else 8.dp)
        )
    }
}

@Composable
private fun PrivacyModePill(
    offlineMode: Boolean,
    onClick: () -> Unit
) {
    val bg = if (offlineMode) SaynudgeColors.Emerald.copy(alpha = 0.16f) else SaynudgeColors.SurfaceVariant
    val fg = if (offlineMode) SaynudgeColors.Emerald else SaynudgeColors.Sky
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(1.dp, fg.copy(alpha = 0.45f), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (offlineMode) Icons.Rounded.WifiOff else Icons.Rounded.Wifi,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(15.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = if (offlineMode) "Offline" else "AI Online",
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            fontWeight = FontWeight.SemiBold
        )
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
    val reminder = banner.reminder
    Card(
        colors = CardDefaults.cardColors(containerColor = SaynudgeColors.Surface),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, SaynudgeColors.Amber.copy(alpha = 0.5f), RoundedCornerShape(20.dp))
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
                    color = SaynudgeColors.Amber
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Dismiss",
                        tint = SaynudgeColors.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Text(
                text = reminder.title,
                style = MaterialTheme.typography.titleMedium,
                color = SaynudgeColors.TextPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(6.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Schedule,
                    contentDescription = null,
                    tint = SaynudgeColors.Sky,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = buildExpiryCaption(reminder),
                    style = MaterialTheme.typography.labelMedium,
                    color = SaynudgeColors.TextSecondary
                )
            }

            if (reminder.calendarEventId != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.CalendarMonth,
                        contentDescription = null,
                        tint = SaynudgeColors.Emerald,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "Synced to Calendar / DAVx5",
                        style = MaterialTheme.typography.labelMedium,
                        color = SaynudgeColors.Emerald
                    )
                }
            }

            banner.warningMessage?.let { warning ->
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = warning,
                    style = MaterialTheme.typography.labelMedium,
                    color = SaynudgeColors.Amber.copy(alpha = 0.85f)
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
                        tint = SaynudgeColors.Rose,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Bin", color = SaynudgeColors.Rose)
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

private fun formatNextResetSummary(): String {
    val next = ReminderLifecyclePolicy.nextDailyResetAfter(ReminderLifecyclePolicy.zonedNow())
    val fmt = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.getDefault())
    return "Day resets at 04:00 (next: ${fmt.format(next)})"
}
