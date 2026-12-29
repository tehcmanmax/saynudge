package dev.tehcmanmax.saynudge.ui.screens

import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * How long a loaded list may miss the requested reminder before the request is dropped.
 * The ViewModel keeps the last list while the app sits in the background, so right after a
 * notification tap the screen can briefly show a stale list that lacks a reminder captured in
 * the background. Room re-emits within milliseconds, which restarts the wait with fresh data.
 */
internal const val FOCUS_MISSING_GRACE_MS = 1_000L

/**
 * What the Reminders list does with a pending "open this reminder" request from a notification
 * or the Tasks widget. Kept pure so the race-prone decisions run in JVM tests.
 */
internal sealed interface ReminderFocusAction {
    /** No request is pending. */
    data object None : ReminderFocusAction

    /** Room has not delivered its first list yet, so absence means nothing. Keep the request. */
    data object AwaitLoad : ReminderFocusAction

    /** Scroll to [index], highlight the card, and open its full note when [expandNote]. */
    data class ScrollTo(val reminderId: Long, val index: Int, val expandNote: Boolean) : ReminderFocusAction

    /** The loaded list lacks the reminder (settled, binned or deleted), so the request can never land. */
    data class Drop(val reminderId: Long) : ReminderFocusAction
}

internal fun resolveReminderFocusAction(
    focusReminderId: Long?,
    remindersLoaded: Boolean,
    todayItems: List<ReminderEntity>,
    upcomingItems: List<ReminderEntity>
): ReminderFocusAction {
    val targetId = focusReminderId ?: return ReminderFocusAction.None
    if (!remindersLoaded) return ReminderFocusAction.AwaitLoad
    val index = findReminderListIndex(todayItems, upcomingItems, targetId)
        ?: return ReminderFocusAction.Drop(targetId)
    val reminder = todayItems.firstOrNull { it.id == targetId }
        ?: upcomingItems.first { it.id == targetId }
    return ReminderFocusAction.ScrollTo(
        reminderId = targetId,
        index = index,
        expandNote = fullNoteTextOrNull(reminder) != null
    )
}

/**
 * Runs one [action] inside the screen's effect. The request is consumed only after the scroll
 * finishes or the grace period for a missing reminder runs out. When a list update or a newer
 * request cancels this coroutine, nothing is consumed and the next run picks the request up again.
 */
internal suspend fun runReminderFocusAction(
    action: ReminderFocusAction,
    scrollToIndex: suspend (Int) -> Unit,
    onFocus: (ReminderFocusAction.ScrollTo) -> Unit,
    onConsumed: (Long) -> Unit,
    missingGraceMs: Long = FOCUS_MISSING_GRACE_MS
) {
    when (action) {
        ReminderFocusAction.None, ReminderFocusAction.AwaitLoad -> Unit
        is ReminderFocusAction.ScrollTo -> {
            onFocus(action)
            try {
                scrollToIndex(action.index)
            } catch (cancel: CancellationException) {
                if (!currentCoroutineContext().isActive) throw cancel
                // User drag interrupted animateScrollToItem while the effect stayed active;
                // consume the request so manual scrolling wins and tapping the same reminder
                // again later can restart the effect.
            }
            onConsumed(action.reminderId)
        }
        is ReminderFocusAction.Drop -> {
            delay(missingGraceMs)
            onConsumed(action.reminderId)
        }
    }
}

/**
 * The pending request after [consumedId] finished. Clears it only when it still matches, so an
 * older request that finishes late cannot erase a newer tap.
 */
internal fun pendingFocusAfterConsume(pending: Long?, consumedId: Long): Long? =
    pending.takeUnless { it == consumedId }
