package dev.tehcmanmax.saynudge.ui.screens

import android.content.ClipData
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.BorderStroke
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.ReminderLifecyclePolicy
import dev.tehcmanmax.saynudge.domain.ReminderSortOrder
import dev.tehcmanmax.saynudge.domain.sectionReminders
import dev.tehcmanmax.saynudge.domain.todaySectionEndMillis
import dev.tehcmanmax.saynudge.domain.VoiceEditApplyResult
import dev.tehcmanmax.saynudge.domain.VoiceEditDraft
import dev.tehcmanmax.saynudge.domain.VoiceEditTarget
import dev.tehcmanmax.saynudge.ui.VoiceEditUiState
import dev.tehcmanmax.saynudge.ui.buzzHardwareConfirmation
import dev.tehcmanmax.saynudge.ui.theme.SaynudgePalette
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeThemeDefaults
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlinx.coroutines.launch

private val EDIT_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val CARD_SHAPE = RoundedCornerShape(18.dp)
private const val SWIPE_DISMISS_THRESHOLD_FRACTION = 0.35f
private const val SWIPE_FADE_START_FRACTION = 0.65f
internal const val CLEAR_ALL_BUTTON_LABEL = "Clear All"
internal const val SHARE_AUDIO_AND_TEXT_CONTENT_DESCRIPTION = "Share audio and text"
internal const val EXPORT_ICS_CONTENT_DESCRIPTION = "Export .ics"
internal const val COPY_TRANSCRIPT_CONTENT_DESCRIPTION = "Copy transcript"
internal const val COPY_TRANSCRIPT_ACTION_LABEL = "Copy"
internal const val TRANSCRIPT_COPIED_NOTICE = "Transcript copied"
private const val TRANSCRIPT_CLIP_LABEL = "Saynudge transcript"
internal const val DELETE_FOREVER_CONTENT_DESCRIPTION = "Delete forever"
internal const val DELETE_FOREVER_DIALOG_TITLE = "Delete forever?"
internal const val DELETE_FOREVER_CONFIRM_LABEL = "Delete"

/** Confirmation body for permanently deleting one active reminder (skips the Archive). */
internal fun deleteForeverDialogMessage(reminder: ReminderEntity): String =
    "\"${reminder.title.trim().ifEmpty { "This reminder" }}\" and its voice audio will be deleted " +
        "permanently. It won't go to the Archive and can't be undone."

/** Full transcribed text; falls back to the title when no raw transcript was stored. Empty means nothing to copy. */
internal fun resolveTranscriptCopyText(reminder: ReminderEntity): String =
    reminder.rawTranscript.trim().ifEmpty { reminder.title.trim() }

internal const val SHOW_FULL_NOTE_LABEL = "Show full note"
internal const val HIDE_FULL_NOTE_LABEL = "Hide full note"
internal const val FULL_NOTE_HEADING = "Full note"

/**
 * The whole note as it was said, for the tap-to-expand Reminders card. Null when it would only
 * repeat the reminder text (same words, ignoring case, spacing and punctuation), so a tap
 * only expands cards that hide something.
 */
internal fun fullNoteTextOrNull(reminder: ReminderEntity): String? {
    val full = reminder.rawTranscript.trim().takeIf { it.isNotEmpty() } ?: return null
    fun key(text: String) = text.lowercase().filter { it.isLetterOrDigit() }
    return full.takeIf { key(it) != key(reminder.title) }
}

/** Copies a reminder's transcript to the clipboard. Android 13+ shows its own confirmation, so toast only below. */
@Composable
internal fun rememberCopyTranscriptAction(): (ReminderEntity) -> Unit {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    return remember(context, clipboard, scope) {
        { reminder ->
            val text = resolveTranscriptCopyText(reminder)
            if (text.isNotEmpty()) {
                scope.launch {
                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(TRANSCRIPT_CLIP_LABEL, text)))
                }
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    Toast.makeText(context, TRANSCRIPT_COPIED_NOTICE, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

internal fun shouldShowClearAllAction(reminders: List<ReminderEntity>): Boolean =
    reminders.isNotEmpty()

internal fun clearAllButtonContentColor(palette: SaynudgePalette): Color =
    palette.accent

internal fun isSwipeToFinishValue(value: SwipeToDismissBoxValue): Boolean =
    value == SwipeToDismissBoxValue.EndToStart

internal fun swipeCardAlpha(swipeFraction: Float): Float {
    val clamped = swipeFraction.coerceIn(0f, 1f)
    return if (clamped > SWIPE_FADE_START_FRACTION) {
        ((1f - clamped) / (1f - SWIPE_FADE_START_FRACTION)).coerceIn(0f, 1f)
    } else {
        1f
    }
}

@Composable
fun RemindersScreen(
    reminders: List<ReminderEntity>,
    resetTime: LocalTime,
    sortOrder: ReminderSortOrder,
    onSortOrderChange: (ReminderSortOrder) -> Unit,
    playingReminderId: Long?,
    onPlayToggle: (ReminderEntity) -> Unit,
    onEdit: (ReminderEntity) -> Unit,
    onShareReminder: (ReminderEntity) -> Unit,
    onShareIcs: (ReminderEntity) -> Unit,
    onMoveToBin: (Long) -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier,
    onDeleteForever: (Long) -> Unit = {}
) {
    val palette = SaynudgeThemeDefaults.palette
    var pendingDelete by remember { mutableStateOf<ReminderEntity?>(null) }
    val sections = sectionReminders(reminders, sortOrder, todaySectionEndMillis(resetTime))
    val todayItems = sections.today
    val upcomingItems = sections.upcoming

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background)
            .padding(vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Active Reminders",
                style = MaterialTheme.typography.headlineMedium,
                color = palette.textPrimary,
                modifier = Modifier.weight(1f)
            )

            if (reminders.size > 1) {
                ReminderSortMenu(
                    selected = sortOrder,
                    onSelect = onSortOrderChange
                )
            }

            if (shouldShowClearAllAction(reminders)) {
                val clearAllColor = clearAllButtonContentColor(palette)
                TextButton(
                    onClick = onClearAll,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = clearAllColor
                    )
                ) {
                    Text(
                        text = CLEAR_ALL_BUTTON_LABEL,
                        color = clearAllColor,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        if (reminders.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 42.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Rounded.NotificationsActive,
                    contentDescription = null,
                    tint = palette.border,
                    modifier = Modifier.size(48.dp)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "All clear",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.textPrimary
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Press Vol+ & Vol− to capture a fleeting thought.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textSecondary
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (todayItems.isNotEmpty()) {
                    item(key = "section_today") {
                        SectionLabel(title = "Today (${todayItems.size})")
                    }
                    items(todayItems, key = { it.id }) { reminder ->
                        ActiveReminderCard(
                            reminder = reminder,
                            isPlaying = playingReminderId == reminder.id,
                            onPlayToggle = { onPlayToggle(reminder) },
                            onEdit = { onEdit(reminder) },
                            onShareReminder = { onShareReminder(reminder) },
                            onShareIcs = { onShareIcs(reminder) },
                            onComplete = { onMoveToBin(reminder.id) },
                            onDeleteForever = { pendingDelete = reminder },
                            modifier = Modifier.animateItem()
                        )
                    }
                }

                if (upcomingItems.isNotEmpty()) {
                    item(key = "section_upcoming") {
                        Spacer(modifier = Modifier.height(4.dp))
                        SectionLabel(title = "Upcoming (${upcomingItems.size})")
                    }
                    items(upcomingItems, key = { it.id }) { reminder ->
                        ActiveReminderCard(
                            reminder = reminder,
                            isPlaying = playingReminderId == reminder.id,
                            onPlayToggle = { onPlayToggle(reminder) },
                            onEdit = { onEdit(reminder) },
                            onShareReminder = { onShareReminder(reminder) },
                            onShareIcs = { onShareIcs(reminder) },
                            onComplete = { onMoveToBin(reminder.id) },
                            onDeleteForever = { pendingDelete = reminder },
                            modifier = Modifier.animateItem()
                        )
                    }
                }
            }
        }
    }

    // Hide the dialog if the reminder disappears meanwhile (swiped done, expired, cleared).
    val deleteTarget = pendingDelete?.takeIf { target -> reminders.any { it.id == target.id } }
    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = palette.surface,
            title = { Text(DELETE_FOREVER_DIALOG_TITLE, color = palette.textPrimary) },
            text = { Text(deleteForeverDialogMessage(target), color = palette.textSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    onDeleteForever(target.id)
                }) {
                    Text(DELETE_FOREVER_CONFIRM_LABEL, color = palette.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun ReminderSortMenu(
    selected: ReminderSortOrder,
    onSelect: (ReminderSortOrder) -> Unit
) {
    val palette = SaynudgeThemeDefaults.palette
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Sort,
                contentDescription = "Sort reminders: ${selected.displayName}",
                tint = palette.accent
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            ReminderSortOrder.entries.forEach { order ->
                DropdownMenuItem(
                    text = {
                        Text(
                            text = order.displayName,
                            fontWeight = if (order == selected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    },
                    trailingIcon = if (order == selected) {
                        { Icon(Icons.Rounded.Check, contentDescription = null, tint = palette.accent) }
                    } else {
                        null
                    },
                    onClick = {
                        expanded = false
                        onSelect(order)
                    }
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(title: String) {
    val palette = SaynudgeThemeDefaults.palette
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = palette.accent,
        modifier = Modifier.padding(vertical = 2.dp)
    )
}

@Composable
private fun ActiveReminderCard(
    reminder: ReminderEntity,
    isPlaying: Boolean,
    onPlayToggle: () -> Unit,
    onEdit: () -> Unit,
    onShareReminder: () -> Unit,
    onShareIcs: () -> Unit,
    onComplete: () -> Unit,
    onDeleteForever: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = SaynudgeThemeDefaults.palette
    val context = LocalContext.current
    val density = LocalDensity.current
    val copyTranscript = rememberCopyTranscriptAction()
    val currentOnComplete by rememberUpdatedState(onComplete)
    val timingText = formatCompactReminderTiming(reminder)
    val fullNote = fullNoteTextOrNull(reminder)
    var showFullNote by remember(reminder.id) { mutableStateOf(false) }

    var hasCompleted by remember(reminder.id) { mutableStateOf(false) }
    val dismissState = remember(reminder.id, density) {
        SwipeToDismissBoxState(
            initialValue = SwipeToDismissBoxValue.Settled,
            density = density,
            confirmValueChange = ::isSwipeToFinishValue,
            positionalThreshold = { totalDistance -> totalDistance * SWIPE_DISMISS_THRESHOLD_FRACTION }
        )
    }

    LaunchedEffect(dismissState.currentValue) {
        if (isSwipeToFinishValue(dismissState.currentValue) && !hasCompleted) {
            hasCompleted = true
            context.buzzHardwareConfirmation()
            currentOnComplete()
        }
    }

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = true,
        gesturesEnabled = !hasCompleted,
        modifier = modifier.fillMaxWidth(),
        backgroundContent = {
            SwipeDoneBackground(dismissState = dismissState)
        }
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = palette.surface),
            shape = CARD_SHAPE,
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    alpha = when {
                        isSwipeToFinishValue(dismissState.currentValue) -> 0f
                        isSwipeToFinishValue(dismissState.dismissDirection) && size.width > 0f -> {
                            val fraction = (abs(dismissState.requireOffset()) / size.width).coerceIn(0f, 1f)
                            swipeCardAlpha(fraction)
                        }
                        else -> 1f
                    }
                }
                .border(1.dp, palette.border.copy(alpha = 0.65f), CARD_SHAPE)
                .clip(CARD_SHAPE)
                // Tap the card to read the whole note inline; tap again to fold it.
                .clickable(
                    enabled = fullNote != null,
                    onClickLabel = if (showFullNote) HIDE_FULL_NOTE_LABEL else SHOW_FULL_NOTE_LABEL
                ) { showFullNote = !showFullNote }
                .semantics {
                    customActions = listOf(
                        CustomAccessibilityAction(label = "Mark done") {
                            if (!hasCompleted) {
                                hasCompleted = true
                                context.buzzHardwareConfirmation()
                                currentOnComplete()
                            }
                            true
                        }
                    )
                }
        ) {
            Column(
                modifier = Modifier
                    .animateContentSize()
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top
                ) {
                    Text(
                        text = reminder.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary,
                        modifier = Modifier.weight(1f)
                    )

                    if (fullNote != null) {
                        Icon(
                            imageVector = if (showFullNote) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = palette.textSecondary,
                            modifier = Modifier
                                .padding(start = 4.dp, top = 2.dp)
                                .size(18.dp)
                        )
                    }

                    if (timingText != null) {
                        Spacer(modifier = Modifier.width(8.dp))

                        Text(
                            text = timingText,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = palette.accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.accentSoft)
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                if (showFullNote && fullNote != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.surfaceVariant)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = FULL_NOTE_HEADING,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.accent
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = fullNote,
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textPrimary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (isPlaying) palette.accentSoft else palette.surfaceVariant)
                            .clickable(onClick = onPlayToggle)
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                            contentDescription = if (isPlaying) "Stop voice audio" else "Play voice audio",
                            tint = if (isPlaying) palette.accent else palette.textSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = formatDuration(reminder.audioDurationMs),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isPlaying) palette.accent else palette.textSecondary
                        )
                        if (reminder.calendarEventId != null) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Rounded.CalendarMonth,
                                contentDescription = "Synced to Calendar",
                                tint = palette.success,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = formatRecordedAt(reminder.createdAtMillis),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .semantics { contentDescription = "Recorded ${formatRecordedAt(reminder.createdAtMillis)}" }
                    )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { copyTranscript(reminder) }, modifier = Modifier.size(32.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.ContentCopy,
                                contentDescription = COPY_TRANSCRIPT_CONTENT_DESCRIPTION,
                                tint = palette.textSecondary,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                        IconButton(onClick = onShareReminder, modifier = Modifier.size(32.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.Share,
                                contentDescription = SHARE_AUDIO_AND_TEXT_CONTENT_DESCRIPTION,
                                tint = palette.textSecondary,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                        IconButton(onClick = onShareIcs, modifier = Modifier.size(32.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.Event,
                                contentDescription = EXPORT_ICS_CONTENT_DESCRIPTION,
                                tint = palette.textSecondary,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                        IconButton(onClick = onEdit, modifier = Modifier.size(32.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = "Edit reminder",
                                tint = palette.textSecondary,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                        IconButton(onClick = onDeleteForever, modifier = Modifier.size(32.dp)) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteForever,
                                contentDescription = DELETE_FOREVER_CONTENT_DESCRIPTION,
                                tint = palette.danger,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SwipeDoneBackground(dismissState: SwipeToDismissBoxState) {
    val palette = SaynudgeThemeDefaults.palette
    val isSwipingLeft = isSwipeToFinishValue(dismissState.dismissDirection) ||
        isSwipeToFinishValue(dismissState.currentValue)
    val isPastThreshold = isSwipeToFinishValue(dismissState.targetValue) ||
        isSwipeToFinishValue(dismissState.currentValue)

    val backgroundColor by animateColorAsState(
        targetValue = when {
            !isSwipingLeft -> Color.Transparent
            isPastThreshold -> palette.accent
            else -> palette.accentSoft
        },
        animationSpec = tween(durationMillis = 160),
        label = "swipeDoneBg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (isPastThreshold) palette.onAccent else palette.accent,
        animationSpec = tween(durationMillis = 160),
        label = "swipeDoneFg"
    )
    val checkScale by animateFloatAsState(
        targetValue = if (isPastThreshold) 1.15f else 0.92f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "swipeDoneCheckScale"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(CARD_SHAPE)
            .background(backgroundColor)
            .padding(horizontal = 20.dp),
        contentAlignment = Alignment.CenterEnd
    ) {
        if (isSwipingLeft) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Done",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = contentColor
                )
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier
                        .size(20.dp)
                        .scale(checkScale)
                )
            }
        }
    }
}

internal const val DICTATE_ALL_BUTTON_LABEL = "Dictate all"

@Composable
fun EditReminderDialog(
    reminder: ReminderEntity,
    onDismiss: () -> Unit,
    onSave: (title: String, date: LocalDate?, time: LocalTime?) -> Unit,
    voiceEditState: VoiceEditUiState = VoiceEditUiState(),
    hasMicPermission: Boolean = true,
    onRequestMicPermission: () -> Unit = {},
    onToggleVoiceEdit: (VoiceEditTarget, VoiceEditDraft, (VoiceEditApplyResult) -> Unit) -> Unit = { _, _, _ -> },
    onCancelVoiceEdit: () -> Unit = {},
    onClearVoiceEditError: () -> Unit = {}
) {
    val palette = SaynudgeThemeDefaults.palette
    val zone = ZoneId.systemDefault()
    val existingTime = reminder.notifyAtMillis?.let {
        Instant.ofEpochMilli(it).atZone(zone).toLocalTime().format(EDIT_TIME_FMT)
    } ?: ""

    var title by remember(reminder.id) { mutableStateOf(reminder.title) }
    var dateInput by remember(reminder.id) { mutableStateOf(reminder.scheduledDateIso ?: "") }
    var timeInput by remember(reminder.id) { mutableStateOf(existingTime) }
    var errorText by remember(reminder.id) { mutableStateOf<String?>(null) }
    val currentCancelVoiceEdit by rememberUpdatedState(onCancelVoiceEdit)

    DisposableEffect(reminder.id) {
        onDispose {
            currentCancelVoiceEdit()
        }
    }

    fun dismissAndCancel() {
        onCancelVoiceEdit()
        onDismiss()
    }

    fun handleVoiceTap(target: VoiceEditTarget) {
        if (voiceEditState.isTranscribing) return
        if (voiceEditState.isRecording && voiceEditState.activeTarget != target) return
        if (!voiceEditState.isRecording && !hasMicPermission) {
            errorText = "Microphone permission is required for voice editing."
            onRequestMicPermission()
            return
        }
        errorText = null
        onClearVoiceEditError()
        val draft = VoiceEditDraft(title = title, dateInput = dateInput, timeInput = timeInput)
        onToggleVoiceEdit(target, draft) { applied ->
            title = applied.draft.title
            dateInput = applied.draft.dateInput
            timeInput = applied.draft.timeInput
            errorText = applied.errorMessage
        }
    }

    val displayedError = errorText ?: voiceEditState.errorMessage

    AlertDialog(
        onDismissRequest = ::dismissAndCancel,
        containerColor = palette.surface,
        title = { Text("Edit Reminder", color = palette.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DictateAllButton(
                    voiceEditState = voiceEditState,
                    onClick = { handleVoiceTap(VoiceEditTarget.ALL) }
                )
                VoiceEditStatusBanner(voiceEditState = voiceEditState)
                OutlinedTextField(
                    value = title,
                    onValueChange = {
                        title = it
                        errorText = null
                        onClearVoiceEditError()
                    },
                    label = { Text("Task") },
                    singleLine = false,
                    maxLines = 3,
                    trailingIcon = {
                        FieldVoiceMicButton(
                            target = VoiceEditTarget.TASK,
                            voiceEditState = voiceEditState,
                            onClick = { handleVoiceTap(VoiceEditTarget.TASK) }
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = dateInput,
                    onValueChange = {
                        dateInput = it
                        errorText = null
                        onClearVoiceEditError()
                    },
                    label = { Text("Date (YYYY-MM-DD, blank = today)") },
                    singleLine = true,
                    trailingIcon = {
                        FieldVoiceMicButton(
                            target = VoiceEditTarget.DATE,
                            voiceEditState = voiceEditState,
                            onClick = { handleVoiceTap(VoiceEditTarget.DATE) }
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = timeInput,
                    onValueChange = {
                        timeInput = it
                        errorText = null
                        onClearVoiceEditError()
                    },
                    label = { Text("Time (HH:mm 24h, optional)") },
                    singleLine = true,
                    trailingIcon = {
                        FieldVoiceMicButton(
                            target = VoiceEditTarget.TIME,
                            voiceEditState = voiceEditState,
                            onClick = { handleVoiceTap(VoiceEditTarget.TIME) }
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                displayedError?.let { err ->
                    Text(err, color = palette.danger, style = MaterialTheme.typography.labelMedium)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !voiceEditState.isBusy,
                onClick = {
                    val validationError = validateEditInputs(dateInput, timeInput) { parsedDate, parsedTime ->
                        onCancelVoiceEdit()
                        onSave(title, parsedDate, parsedTime)
                        onDismiss()
                    }
                    if (validationError != null) errorText = validationError
                }
            ) {
                Text(
                    text = "Save",
                    color = if (voiceEditState.isBusy) palette.textSecondary else palette.accent
                )
            }
        },
        dismissButton = {
            TextButton(onClick = ::dismissAndCancel) {
                Text("Cancel")
            }
        }
    )
}

private fun validateEditInputs(
    dateInput: String,
    timeInput: String,
    onValid: (LocalDate?, LocalTime?) -> Unit
): String? {
    val parsedDate = dateInput.trim().takeIf { it.isNotEmpty() }?.let {
        ReminderLifecyclePolicy.parseLocalDateOrNull(it) ?: return "Use YYYY-MM-DD format for date."
    }
    val parsedTime = timeInput.trim().takeIf { it.isNotEmpty() }?.let {
        ReminderLifecyclePolicy.parseLocalTimeOrNull(it) ?: return "Use HH:mm (24h) format for time."
    }
    onValid(parsedDate, parsedTime)
    return null
}

@Composable
private fun DictateAllButton(
    voiceEditState: VoiceEditUiState,
    onClick: () -> Unit
) {
    val palette = SaynudgeThemeDefaults.palette
    val isRecordingAll = voiceEditState.isRecording && voiceEditState.activeTarget == VoiceEditTarget.ALL
    val canTapAll = !voiceEditState.isTranscribing && (!voiceEditState.isRecording || isRecordingAll)
    OutlinedButton(
        onClick = onClick,
        enabled = canTapAll,
        border = BorderStroke(
            width = if (isRecordingAll) 1.5.dp else 1.dp,
            color = if (isRecordingAll) palette.accent else palette.border
        ),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (isRecordingAll) palette.accentSoft else Color.Transparent,
            contentColor = if (isRecordingAll) palette.accent else palette.textPrimary
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Icon(
            imageVector = if (isRecordingAll) Icons.Rounded.Stop else Icons.Rounded.Mic,
            contentDescription = if (isRecordingAll) "Stop dictating all fields" else DICTATE_ALL_BUTTON_LABEL,
            tint = if (canTapAll) palette.accent else palette.border,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = if (isRecordingAll) "Stop dictating" else DICTATE_ALL_BUTTON_LABEL,
            fontWeight = if (isRecordingAll) FontWeight.SemiBold else FontWeight.Medium
        )
    }
}

@Composable
private fun VoiceEditStatusBanner(voiceEditState: VoiceEditUiState) {
    val palette = SaynudgeThemeDefaults.palette
    if (voiceEditState.isRecording) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(palette.accentSoft)
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(palette.accent)
            )
            Text(
                text = "Listening for ${voiceEditState.activeTarget?.displayLabel ?: "speech"}…",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = palette.accent
            )
        }
    } else if (voiceEditState.isTranscribing) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(palette.surfaceVariant)
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
                color = palette.accent
            )
            Text(
                text = "Transcribing…",
                style = MaterialTheme.typography.labelMedium,
                color = palette.textSecondary
            )
        }
    }
}

@Composable
private fun FieldVoiceMicButton(
    target: VoiceEditTarget,
    voiceEditState: VoiceEditUiState,
    onClick: () -> Unit
) {
    val palette = SaynudgeThemeDefaults.palette
    val isActiveRecording = voiceEditState.isRecording && voiceEditState.activeTarget == target
    val enabled = !voiceEditState.isTranscribing && (!voiceEditState.isRecording || isActiveRecording)

    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(if (isActiveRecording) palette.accentSoft else Color.Transparent)
    ) {
        Icon(
            imageVector = if (isActiveRecording) Icons.Rounded.Stop else Icons.Rounded.Mic,
            contentDescription = if (isActiveRecording) {
                "Stop dictating ${target.displayLabel}"
            } else {
                "Dictate ${target.displayLabel}"
            },
            tint = when {
                isActiveRecording -> palette.accent
                enabled -> palette.textSecondary
                else -> palette.border
            },
            modifier = Modifier.size(20.dp)
        )
    }
}
