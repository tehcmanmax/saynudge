package dev.tehcmanmax.saynudge.ui

import androidx.compose.runtime.Immutable
import dev.tehcmanmax.saynudge.data.repository.ClearedReminderSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

@Immutable
data class ClearAllSnackbarEvent(
    val eventId: Long,
    val clearedCount: Int,
    val message: String,
    val actionLabel: String = UNDO_ACTION_LABEL
) {
    companion object {
        const val UNDO_ACTION_LABEL = "Undo"

        fun formatMessage(clearedCount: Int): String =
            if (clearedCount == 1) {
                "Moved 1 reminder to Archive."
            } else {
                "Moved $clearedCount reminders to Archive."
            }
    }
}

/**
 * Coordinates bulk clearing of all active reminders into the Bin and one-shot scoped Undo.
 *
 * Guarantees:
 * 1. Concurrent / rapid double-tap calls to [clearAllActiveReminders] are ignored cleanly so the
 *    database is never double-processed and a valid pending Undo batch is never clobbered.
 * 2. Active audio playback stops immediately when the playing reminder is part of the cleared batch.
 * 3. The Capture banner is cleared when it displays a reminder included in the cleared batch.
 * 4. Clearing 0 reminders is a clean no-op (no snackbar emitted, prior Undo state preserved).
 * 5. [undoClearAllActiveReminders] consumes the pending batch atomically so duplicate or stale
 *    invocations cannot replay a restore.
 */
class ActiveRemindersClearCoordinator(
    private val moveAllActiveToBin: suspend (ZonedDateTime) -> List<ClearedReminderSnapshot>,
    private val restoreBatchFromBin: suspend (List<ClearedReminderSnapshot>, ZonedDateTime) -> Int,
    private val currentPlayingReminderId: () -> Long?,
    private val stopAudioPlayback: () -> Unit,
    private val onRemindersBinned: (Set<Long>) -> Unit,
    private val nowProvider: () -> ZonedDateTime = { ZonedDateTime.now() }
) {
    private data class PendingUndoBatch(
        val eventId: Long,
        val items: List<ClearedReminderSnapshot>
    )

    private val clearInFlight = AtomicBoolean(false)
    private val operationMutex = Mutex()
    private val eventIdGenerator = AtomicLong(0L)
    private val pendingUndoBatch = AtomicReference<PendingUndoBatch?>(null)

    private val _snackbarEvent = MutableStateFlow<ClearAllSnackbarEvent?>(null)
    val snackbarEvent: StateFlow<ClearAllSnackbarEvent?> = _snackbarEvent.asStateFlow()

    suspend fun clearAllActiveReminders(): ClearAllSnackbarEvent? {
        if (!clearInFlight.compareAndSet(false, true)) return null
        return try {
            operationMutex.withLock {
                val cleared = moveAllActiveToBin(nowProvider())
                if (cleared.isEmpty()) {
                    return@withLock null
                }

                val clearedIds = cleared.mapTo(HashSet(cleared.size)) { it.reminderId }
                val playingId = currentPlayingReminderId()
                if (playingId != null && playingId in clearedIds) {
                    stopAudioPlayback()
                }
                onRemindersBinned(clearedIds)

                val eventId = eventIdGenerator.incrementAndGet()
                val event = ClearAllSnackbarEvent(
                    eventId = eventId,
                    clearedCount = cleared.size,
                    message = ClearAllSnackbarEvent.formatMessage(cleared.size)
                )
                pendingUndoBatch.set(PendingUndoBatch(eventId = eventId, items = cleared))
                _snackbarEvent.value = event
                event
            }
        } finally {
            clearInFlight.set(false)
        }
    }

    suspend fun undoClearAllActiveReminders(eventId: Long? = null): Int {
        return operationMutex.withLock {
            val pending = pendingUndoBatch.get() ?: return@withLock 0
            if (eventId != null && pending.eventId != eventId) {
                return@withLock 0
            }
            if (!pendingUndoBatch.compareAndSet(pending, null)) {
                return@withLock 0
            }
            if (_snackbarEvent.value?.eventId == pending.eventId) {
                _snackbarEvent.value = null
            }
            restoreBatchFromBin(pending.items, nowProvider())
        }
    }

    fun dismissClearAllSnackbar(eventId: Long) {
        val pending = pendingUndoBatch.get()
        if (pending != null && pending.eventId == eventId) {
            pendingUndoBatch.compareAndSet(pending, null)
        }
        if (_snackbarEvent.value?.eventId == eventId) {
            _snackbarEvent.value = null
        }
    }

    internal fun hasPendingUndoBatch(): Boolean = pendingUndoBatch.get() != null
}
