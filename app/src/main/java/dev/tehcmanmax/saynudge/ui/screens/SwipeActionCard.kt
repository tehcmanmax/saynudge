package dev.tehcmanmax.saynudge.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.ui.buzzHardwareConfirmation
import dev.tehcmanmax.saynudge.ui.theme.SaynudgeThemeDefaults
import kotlin.math.abs
import kotlinx.coroutines.launch

private const val SWIPE_DISMISS_THRESHOLD_FRACTION = 0.35f
private const val SWIPE_FADE_START_FRACTION = 0.65f

internal const val SWIPE_ARCHIVE_LABEL = "Archive"
internal const val SWIPE_RESTORE_LABEL = "Restore"
internal const val SWIPE_DELETE_FOREVER_LABEL = "Delete forever"

/** What a card swipe does. There are no per-card Archive / Restore / Delete buttons any more. */
internal enum class CardSwipeAction { ARCHIVE, RESTORE, DELETE_FOREVER }

/**
 * Right-to-left archives a note, or restores it when it is already in the Archive.
 * Left-to-right deletes it forever (after a confirmation). Same rule on every tab.
 */
internal fun swipeActionFor(value: SwipeToDismissBoxValue, isArchived: Boolean): CardSwipeAction? =
    when (value) {
        SwipeToDismissBoxValue.EndToStart -> if (isArchived) CardSwipeAction.RESTORE else CardSwipeAction.ARCHIVE
        SwipeToDismissBoxValue.StartToEnd -> CardSwipeAction.DELETE_FOREVER
        SwipeToDismissBoxValue.Settled -> null
    }

internal fun swipeActionLabel(action: CardSwipeAction): String = when (action) {
    CardSwipeAction.ARCHIVE -> SWIPE_ARCHIVE_LABEL
    CardSwipeAction.RESTORE -> SWIPE_RESTORE_LABEL
    CardSwipeAction.DELETE_FOREVER -> SWIPE_DELETE_FOREVER_LABEL
}

internal fun swipeCardAlpha(swipeFraction: Float): Float {
    val clamped = swipeFraction.coerceIn(0f, 1f)
    return if (clamped > SWIPE_FADE_START_FRACTION) {
        ((1f - clamped) / (1f - SWIPE_FADE_START_FRACTION)).coerceIn(0f, 1f)
    } else {
        1f
    }
}

/**
 * Wraps a reminder card with the app-wide swipe gestures (see [swipeActionFor]). Archive and
 * restore fire as soon as the swipe lands; delete forever first asks for confirmation and
 * slides the card back if cancelled. TalkBack gets the same actions as custom actions.
 *
 * [onDeleteForever] null disables the left-to-right swipe.
 */
@Composable
internal fun SwipeActionCard(
    reminder: ReminderEntity,
    isArchived: Boolean,
    shape: Shape,
    onArchiveOrRestore: () -> Unit,
    onDeleteForever: (() -> Unit)?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val currentArchiveOrRestore by rememberUpdatedState(onArchiveOrRestore)
    val currentDeleteForever by rememberUpdatedState(onDeleteForever)
    var hasActed by remember(reminder.id) { mutableStateOf(false) }
    var confirmDelete by remember(reminder.id) { mutableStateOf(false) }

    val dismissState = remember(reminder.id, density) {
        SwipeToDismissBoxState(
            initialValue = SwipeToDismissBoxValue.Settled,
            density = density,
            positionalThreshold = { totalDistance -> totalDistance * SWIPE_DISMISS_THRESHOLD_FRACTION }
        )
    }

    fun archiveOrRestore() {
        if (hasActed) return
        hasActed = true
        context.buzzHardwareConfirmation()
        currentArchiveOrRestore()
    }

    LaunchedEffect(dismissState.currentValue) {
        when (swipeActionFor(dismissState.currentValue, isArchived)) {
            CardSwipeAction.ARCHIVE, CardSwipeAction.RESTORE -> archiveOrRestore()
            CardSwipeAction.DELETE_FOREVER -> if (!hasActed) confirmDelete = true
            null -> Unit
        }
    }

    if (confirmDelete && onDeleteForever != null) {
        val palette = SaynudgeThemeDefaults.palette
        val cancel = {
            confirmDelete = false
            scope.launch { dismissState.reset() }
            Unit
        }
        AlertDialog(
            onDismissRequest = cancel,
            containerColor = palette.surface,
            title = { Text(DELETE_FOREVER_DIALOG_TITLE, color = palette.textPrimary) },
            text = { Text(deleteForeverDialogMessage(reminder, isArchived), color = palette.textSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    hasActed = true
                    currentDeleteForever?.invoke()
                }) {
                    Text(DELETE_FOREVER_CONFIRM_LABEL, color = palette.danger)
                }
            },
            dismissButton = {
                TextButton(onClick = cancel) {
                    Text("Cancel", color = palette.textSecondary)
                }
            }
        )
    }

    val primaryLabel = swipeActionLabel(
        swipeActionFor(SwipeToDismissBoxValue.EndToStart, isArchived) ?: CardSwipeAction.ARCHIVE
    )

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = onDeleteForever != null,
        enableDismissFromEndToStart = true,
        gesturesEnabled = !hasActed && !confirmDelete,
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                customActions = buildList {
                    add(CustomAccessibilityAction(label = primaryLabel) { archiveOrRestore(); true })
                    if (onDeleteForever != null) {
                        add(CustomAccessibilityAction(label = SWIPE_DELETE_FOREVER_LABEL) {
                            if (!hasActed) confirmDelete = true
                            true
                        })
                    }
                }
            },
        backgroundContent = {
            SwipeActionBackground(dismissState = dismissState, isArchived = isArchived, shape = shape)
        }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    alpha = when {
                        dismissState.currentValue != SwipeToDismissBoxValue.Settled -> 0f
                        dismissState.dismissDirection != SwipeToDismissBoxValue.Settled && size.width > 0f -> {
                            val fraction = (abs(dismissState.requireOffset()) / size.width).coerceIn(0f, 1f)
                            swipeCardAlpha(fraction)
                        }
                        else -> 1f
                    }
                }
        ) {
            content()
        }
    }
}

@Composable
private fun SwipeActionBackground(
    dismissState: SwipeToDismissBoxState,
    isArchived: Boolean,
    shape: Shape
) {
    val palette = SaynudgeThemeDefaults.palette
    val direction = dismissState.currentValue.takeIf { it != SwipeToDismissBoxValue.Settled }
        ?: dismissState.dismissDirection
    val action = swipeActionFor(direction, isArchived)
    val isPastThreshold = dismissState.targetValue == direction && direction != SwipeToDismissBoxValue.Settled ||
        dismissState.currentValue != SwipeToDismissBoxValue.Settled

    val (strong, soft, onStrong) = when (action) {
        CardSwipeAction.ARCHIVE -> Triple(palette.accent, palette.accentSoft, palette.onAccent)
        CardSwipeAction.RESTORE -> Triple(palette.success, palette.success.copy(alpha = 0.18f), palette.background)
        CardSwipeAction.DELETE_FOREVER -> Triple(palette.danger, palette.danger.copy(alpha = 0.18f), palette.background)
        null -> Triple(Color.Transparent, Color.Transparent, Color.Transparent)
    }
    val backgroundColor by animateColorAsState(
        targetValue = when {
            action == null -> Color.Transparent
            isPastThreshold -> strong
            else -> soft
        },
        animationSpec = tween(durationMillis = 160),
        label = "swipeActionBg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (isPastThreshold) onStrong else strong,
        animationSpec = tween(durationMillis = 160),
        label = "swipeActionFg"
    )
    val iconScale by animateFloatAsState(
        targetValue = if (isPastThreshold) 1.15f else 0.92f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "swipeActionIconScale"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(shape)
            .background(backgroundColor)
            .padding(horizontal = 20.dp),
        contentAlignment = if (action == CardSwipeAction.DELETE_FOREVER) Alignment.CenterStart else Alignment.CenterEnd
    ) {
        if (action != null) {
            val icon = when (action) {
                CardSwipeAction.ARCHIVE -> Icons.Rounded.Archive
                CardSwipeAction.RESTORE -> Icons.Rounded.Restore
                CardSwipeAction.DELETE_FOREVER -> Icons.Rounded.DeleteForever
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val iconView = @Composable {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier
                            .size(20.dp)
                            .scale(iconScale)
                    )
                }
                // Icon sits on the outer edge the card is moving away from.
                if (action == CardSwipeAction.DELETE_FOREVER) iconView()
                Text(
                    text = swipeActionLabel(action),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = contentColor
                )
                if (action != CardSwipeAction.DELETE_FOREVER) iconView()
            }
        }
    }
}
