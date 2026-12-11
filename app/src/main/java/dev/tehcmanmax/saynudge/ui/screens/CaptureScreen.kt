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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Card
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.ui.CaptureBannerState
import dev.tehcmanmax.saynudge.ui.components.FinishRecordingCrossButton
import dev.tehcmanmax.saynudge.ui.components.LiveWaveformCanvas
import dev.tehcmanmax.saynudge.ui.components.VolumeTriggerStatusIndicator
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeThemeDefaults
import java.time.Instant
import java.time.LocalDate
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
    onStartRecording: () -> Unit,
    onPlayReminder: (ReminderEntity) -> Unit,
    onEditReminder: (ReminderEntity) -> Unit,
    onShareReminder: (ReminderEntity) -> Unit,
    onUndoToBin: (Long) -> Unit,
    onDismissBanner: () -> Unit,
    onCloseLockScreen: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    isImporting: Boolean = false,
    onImportAudio: (() -> Unit)? = null,
    isVoiceStopAvailable: Boolean = false,
    onRedoRecording: (() -> Unit)? = null,
    onDeleteForever: ((Long) -> Unit)? = null
) {
    val palette = SaynudgeThemeDefaults.palette
    val headerSubtitle = captureHeaderSubtitle(isLockScreenMode)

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
                if (headerSubtitle != null) {
                    Text(
                        text = headerSubtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.textSecondary
                    )
                }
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
                        color = if (isRecording) palette.accent.copy(alpha = 0.65f) else palette.border.copy(alpha = 0.45f),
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

            if (!hasMicPermission) {
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Microphone access is required to record voice reminders.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary,
                    textAlign = TextAlign.Center
                )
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
                    onShare = { onShareReminder(banner.reminder) },
                    onMoveToBin = { onUndoToBin(banner.reminder.id) },
                    onDismiss = onDismissBanner,
                    onRedo = onRedoRecording,
                    onDeleteForever = onDeleteForever?.let { delete -> { delete(banner.reminder.id) } }
                )
            }
        }

        // On-screen mic start button + Volume Up + Volume Down indicator
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = if (isLockScreenMode) 18.dp else 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            VolumeTriggerStatusIndicator(
                isRecording = isRecording,
                isProcessing = isProcessing,
                onStartRecording = onStartRecording,
                isImporting = isImporting,
                isVoiceStopAvailable = isVoiceStopAvailable,
                isSilenceStopEnabled = settings.autoStopOnSilence
            )

            val importState = importAudioButtonState(
                isLockScreenMode = isLockScreenMode,
                isRecording = isRecording,
                isProcessing = isProcessing,
                hasImportAction = onImportAudio != null
            )
            if (importState != ImportAudioButtonState.HIDDEN && onImportAudio != null) {
                val enabled = importState == ImportAudioButtonState.ENABLED
                val tint = if (enabled) palette.accent else palette.textSecondary.copy(alpha = 0.6f)
                Spacer(modifier = Modifier.height(4.dp))
                TextButton(onClick = onImportAudio, enabled = enabled) {
                    Icon(
                        imageVector = Icons.Rounded.AudioFile,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = IMPORT_AUDIO_LABEL,
                        style = MaterialTheme.typography.labelLarge,
                        color = tint
                    )
                }
            }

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

internal const val IMPORT_AUDIO_LABEL = "Import audio"

internal enum class ImportAudioButtonState { HIDDEN, ENABLED, DISABLED }

/**
 * "Import audio" is hidden in lock-screen mode (picking files needs an unlocked device) and while
 * recording, and disabled (not hidden) while a capture or import is processing.
 */
internal fun importAudioButtonState(
    isLockScreenMode: Boolean,
    isRecording: Boolean,
    isProcessing: Boolean,
    hasImportAction: Boolean
): ImportAudioButtonState = when {
    !hasImportAction || isLockScreenMode || isRecording -> ImportAudioButtonState.HIDDEN
    isProcessing -> ImportAudioButtonState.DISABLED
    else -> ImportAudioButtonState.ENABLED
}

@Composable
private fun CapturedConfirmationCard(
    banner: CaptureBannerState,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    onEdit: () -> Unit,
    onShare: () -> Unit,
    onMoveToBin: () -> Unit,
    onDismiss: () -> Unit,
    onRedo: (() -> Unit)? = null,
    onDeleteForever: (() -> Unit)? = null
) {
    val palette = SaynudgeThemeDefaults.palette
    val reminder = banner.reminder
    val copyTranscript = rememberCopyTranscriptAction()
    var confirmDelete by remember(reminder.id) { mutableStateOf(false) }
    if (confirmDelete && onDeleteForever != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = palette.surface,
            title = { Text(DELETE_FOREVER_DIALOG_TITLE, color = palette.textPrimary) },
            text = { Text(deleteForeverDialogMessage(reminder), color = palette.textSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDeleteForever()
                }) {
                    Text(DELETE_FOREVER_CONFIRM_LABEL, color = palette.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text("Cancel", color = palette.textSecondary)
                }
            }
        )
    }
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
                    text = "Saved ✓",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.success
                )
                Spacer(modifier = Modifier.weight(1f))
                TextButton(
                    onClick = { copyTranscript(reminder) },
                    contentPadding = COMPACT_ACTION_PADDING,
                    modifier = Modifier.semantics { contentDescription = COPY_TRANSCRIPT_CONTENT_DESCRIPTION }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(text = COPY_TRANSCRIPT_ACTION_LABEL, color = palette.accent)
                }
                if (onRedo != null) {
                    TextButton(onClick = onRedo, contentPadding = COMPACT_ACTION_PADDING) {
                        Icon(
                            imageVector = Icons.Rounded.Replay,
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = CAPTURE_REDO_ACTION_LABEL, color = palette.accent)
                    }
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Dismiss",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            var titleExpanded by remember(reminder.id) { mutableStateOf(false) }
            Text(
                text = reminder.title,
                style = MaterialTheme.typography.titleMedium,
                color = palette.textPrimary,
                maxLines = if (titleExpanded) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis,
                // A long note is cut at three lines; tap it to read the rest.
                modifier = Modifier.clickable(
                    onClickLabel = if (titleExpanded) HIDE_FULL_NOTE_LABEL else SHOW_FULL_NOTE_LABEL
                ) { titleExpanded = !titleExpanded }
            )

            // When it is due, then when it was said: both dates of the fleeting note at a glance.
            Spacer(modifier = Modifier.height(6.dp))
            CapturedDateLine(
                icon = Icons.Rounded.Schedule,
                text = formatScheduledFor(reminder)?.let { "$SCHEDULED_FOR_PREFIX $it" } ?: NOT_SCHEDULED_LABEL,
                tint = palette.secondary
            )
            Spacer(modifier = Modifier.height(3.dp))
            CapturedDateLine(
                icon = Icons.Rounded.Mic,
                text = "$CAPTURED_AT_PREFIX ${formatRecordedAt(reminder.createdAtMillis)}",
                tint = palette.textSecondary
            )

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
            // Compact Play/Stop · Share · Edit · Archive row: tight padding keeps all actions on one line
            // on narrow 360dp screens. Archive never shrinks, so it always reads in full; the other
            // labels ellipsize first if space still runs out.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CompactCardAction(
                    icon = if (isPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                    label = if (isPlaying) "Stop" else "Play",
                    onClick = onPlay
                )
                CompactCardAction(icon = Icons.Rounded.Share, label = CAPTURE_SHARE_ACTION_LABEL, onClick = onShare)
                CompactCardAction(icon = Icons.Rounded.Edit, label = "Edit", onClick = onEdit)
                CompactCardAction(
                    icon = Icons.Rounded.DeleteOutline,
                    label = CAPTURE_ARCHIVE_ACTION_LABEL,
                    onClick = onMoveToBin,
                    tint = palette.danger,
                    shrinkable = CAPTURE_ARCHIVE_ACTION_SHRINKABLE
                )
                if (onDeleteForever != null) {
                    IconButton(onClick = { confirmDelete = true }, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteForever,
                            contentDescription = DELETE_FOREVER_CONTENT_DESCRIPTION,
                            tint = palette.danger,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CapturedDateLine(icon: ImageVector, text: String, tint: Color) {
    val palette = SaynudgeThemeDefaults.palette
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(14.dp)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = palette.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

internal const val SCHEDULED_FOR_PREFIX = "Scheduled for"
internal const val NOT_SCHEDULED_LABEL = "No date set"
internal const val CAPTURED_AT_PREFIX = "Captured"

internal const val CAPTURE_SHARE_ACTION_LABEL = "Share"
internal const val CAPTURE_ARCHIVE_ACTION_LABEL = "Archive"

/** The Archive action keeps its full label on the Capture card; only the other actions may ellipsize. */
internal const val CAPTURE_ARCHIVE_ACTION_SHRINKABLE = false

/** Discards (archives) the just-saved take and starts recording it again. */
internal const val CAPTURE_REDO_ACTION_LABEL = "Redo"

internal fun captureHeaderSubtitle(isLockScreenMode: Boolean): String? =
    if (isLockScreenMode) "Lock screen" else null
private val COMPACT_ACTION_PADDING = PaddingValues(horizontal = 6.dp, vertical = 4.dp)

@Composable
private fun RowScope.CompactCardAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = Color.Unspecified,
    shrinkable: Boolean = true
) {
    TextButton(
        onClick = onClick,
        contentPadding = COMPACT_ACTION_PADDING,
        modifier = if (shrinkable) Modifier.weight(1f, fill = false) else Modifier
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (tint == Color.Unspecified) LocalContentColor.current else tint,
            modifier = Modifier.size(15.dp)
        )
        Spacer(modifier = Modifier.width(3.dp))
        Text(
            text = label,
            color = tint,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private val SHORT_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
private val SHORT_DAY_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.getDefault())

/** Compact exact recording timestamp, e.g. "10 Dec 14:32"; adds the year only for other years. */
fun formatRecordedAt(
    createdAtMillis: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone),
    locale: Locale = Locale.getDefault()
): String {
    val recorded = Instant.ofEpochMilli(createdAtMillis).atZone(zone)
    val pattern = if (recorded.year == today.year) "d MMM HH:mm" else "d MMM yyyy HH:mm"
    return DateTimeFormatter.ofPattern(pattern, locale).format(recorded)
}

fun formatDuration(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val mins = totalSeconds / 60L
    val secs = totalSeconds % 60L
    return String.format(Locale.US, "%02d:%02d", mins, secs)
}

/**
 * Full due date of a reminder for the Capture card: "Fri 12 Dec, 20:00" (time when a
 * notification is set, date only otherwise, year only when it is not this year). Null when the
 * reminder has no date at all.
 */
fun formatScheduledFor(
    reminder: ReminderEntity,
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone),
    locale: Locale = Locale.getDefault()
): String? {
    reminder.notifyAtMillis?.let { millis ->
        val due = Instant.ofEpochMilli(millis).atZone(zone)
        val pattern = if (due.year == today.year) "EEE d MMM, HH:mm" else "EEE d MMM yyyy, HH:mm"
        return DateTimeFormatter.ofPattern(pattern, locale).format(due)
    }
    val date = reminder.scheduledDateIso
        ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        ?: return null
    val pattern = if (date.year == today.year) "EEE d MMM" else "EEE d MMM yyyy"
    return DateTimeFormatter.ofPattern(pattern, locale).format(date)
}

fun formatCompactReminderTiming(
    reminder: ReminderEntity,
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone)
): String? {
    val notifyMillis = reminder.notifyAtMillis ?: return null
    val notifyZoned = Instant.ofEpochMilli(notifyMillis).atZone(zone)
    return if (notifyZoned.toLocalDate() == today) {
        SHORT_TIME_FMT.format(notifyZoned)
    } else {
        SHORT_DAY_TIME_FMT.format(notifyZoned)
    }
}
