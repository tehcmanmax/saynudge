package dev.tehcmanmax.saynudge.ui.screens

import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReminderFocusRequestTest {

    private fun reminder(id: Long, transcript: String = "Reminder $id") = ReminderEntity(
        id = id,
        title = "Reminder $id",
        rawTranscript = transcript,
        audioFilePath = "/tmp/r_$id.wav",
        audioDurationMs = 1_000L,
        createdAtMillis = 1_000L,
        expiresAtMillis = 10_000L
    )

    /**
     * Mirrors the screen: the activity owns the pending request, and every key change cancels
     * the running effect and starts a new one, like Compose's LaunchedEffect does.
     */
    private class ScreenHarness(private val scope: CoroutineScope) {
        var pending: Long? = null
        val scrolledTo = mutableListOf<Int>()
        val focused = mutableListOf<Long>()
        val consumed = mutableListOf<Long>()
        var scrollGate: CompletableDeferred<Unit>? = null
        private var job: Job? = null

        fun compose(loaded: Boolean, today: List<ReminderEntity>, upcoming: List<ReminderEntity> = emptyList()) {
            job?.cancel()
            val action = resolveReminderFocusAction(pending, loaded, today, upcoming)
            job = scope.launch {
                runReminderFocusAction(
                    action = action,
                    scrollToIndex = { index ->
                        scrolledTo += index
                        scrollGate?.await()
                    },
                    onFocus = { focused += it.reminderId },
                    onConsumed = { id ->
                        consumed += id
                        pending = pendingFocusAfterConsume(pending, id)
                    }
                )
            }
        }
    }

    private fun TestScope.harness() = ScreenHarness(backgroundScope)

    @Test
    fun resolvesNothingWithoutRequestAndWaitsWhileLoading() {
        val today = listOf(reminder(1L))
        assertEquals(ReminderFocusAction.None, resolveReminderFocusAction(null, true, today, emptyList()))
        assertEquals(ReminderFocusAction.AwaitLoad, resolveReminderFocusAction(1L, false, emptyList(), emptyList()))
    }

    @Test
    fun resolvesScrollTargetIncludingSectionHeadersAndNoteExpansion() {
        val today = listOf(reminder(1L))
        val upcoming = listOf(reminder(2L), reminder(3L, transcript = "Call mum about the train tickets on Friday"))

        assertEquals(
            ReminderFocusAction.ScrollTo(reminderId = 3L, index = 4, expandNote = true),
            resolveReminderFocusAction(3L, true, today, upcoming)
        )
        assertEquals(
            ReminderFocusAction.ScrollTo(reminderId = 2L, index = 3, expandNote = false),
            resolveReminderFocusAction(2L, true, today, upcoming)
        )
    }

    @Test
    fun consumesRequestOnlyAfterScrollFinishes() = runTest {
        val screen = harness()
        screen.pending = 2L
        screen.scrollGate = CompletableDeferred()

        screen.compose(loaded = true, today = listOf(reminder(1L), reminder(2L)))
        runCurrent()
        assertEquals(listOf(2), screen.scrolledTo)
        assertEquals(listOf(2L), screen.focused)
        assertEquals(2L, screen.pending)

        screen.scrollGate!!.complete(Unit)
        runCurrent()
        assertEquals(listOf(2L), screen.consumed)
        assertNull(screen.pending)
    }

    @Test
    fun listUpdateMidScrollKeepsRequestAndScrollsToNewPosition() = runTest {
        val screen = harness()
        screen.pending = 2L
        screen.scrollGate = CompletableDeferred()

        screen.compose(loaded = true, today = listOf(reminder(1L), reminder(2L)))
        runCurrent()

        // A new reminder lands above the target while the scroll animation runs.
        screen.compose(loaded = true, today = listOf(reminder(9L), reminder(1L), reminder(2L)))
        runCurrent()
        assertEquals("cancelled scroll must not consume", emptyList<Long>(), screen.consumed)
        assertEquals(2L, screen.pending)

        screen.scrollGate!!.complete(Unit)
        runCurrent()
        assertEquals(listOf(2, 3), screen.scrolledTo)
        assertEquals(listOf(2L), screen.consumed)
        assertNull(screen.pending)
    }

    @Test
    fun newerRequestCancelsOlderScrollAndWins() = runTest {
        val today = listOf(reminder(1L), reminder(2L), reminder(3L))
        val screen = harness()
        screen.pending = 1L
        screen.scrollGate = CompletableDeferred()
        screen.compose(loaded = true, today = today)
        runCurrent()

        screen.pending = 3L
        screen.compose(loaded = true, today = today)
        screen.scrollGate!!.complete(Unit)
        runCurrent()

        assertEquals(listOf(1, 3), screen.scrolledTo)
        assertEquals(listOf(3L), screen.consumed)
        assertNull(screen.pending)
    }

    @Test
    fun lateFinishOfOlderRequestDoesNotEraseNewerOne() {
        // The older scroll can finish in the same frame the user taps a second notification,
        // before Compose restarts the effect.
        assertEquals(3L, pendingFocusAfterConsume(pending = 3L, consumedId = 1L))
        assertNull(pendingFocusAfterConsume(pending = 3L, consumedId = 3L))
        assertNull(pendingFocusAfterConsume(pending = null, consumedId = 3L))
    }

    @Test
    fun missingReminderIsDroppedAfterGraceOnceLoaded() = runTest {
        val screen = harness()
        screen.pending = 42L

        screen.compose(loaded = true, today = listOf(reminder(1L)))
        advanceTimeBy(FOCUS_MISSING_GRACE_MS - 1)
        runCurrent()
        assertEquals(42L, screen.pending)

        advanceTimeBy(2)
        runCurrent()
        assertEquals(listOf(42L), screen.consumed)
        assertEquals(emptyList<Int>(), screen.scrolledTo)
        assertNull(screen.pending)
    }

    @Test
    fun missingReminderIsKeptWhileLoadingAndFoundWhenFreshListArrives() = runTest {
        val screen = harness()
        screen.pending = 42L

        screen.compose(loaded = false, today = emptyList())
        advanceTimeBy(FOCUS_MISSING_GRACE_MS * 5)
        runCurrent()
        assertEquals(42L, screen.pending)

        // A stale cached list first, then Room's fresh emission within the grace period.
        screen.compose(loaded = true, today = listOf(reminder(1L)))
        advanceTimeBy(FOCUS_MISSING_GRACE_MS / 2)
        screen.compose(loaded = true, today = listOf(reminder(1L), reminder(42L)))
        advanceTimeBy(FOCUS_MISSING_GRACE_MS * 2)
        runCurrent()

        assertEquals(listOf(2), screen.scrolledTo)
        assertEquals(listOf(42L), screen.consumed)
        assertNull(screen.pending)
    }

    @Test
    fun manualDragCancellationConsumesRequestSoSameReminderCanRetrigger() = runTest {
        val focused = mutableListOf<Long>()
        val consumed = mutableListOf<Long>()
        val action = ReminderFocusAction.ScrollTo(reminderId = 7L, index = 4, expandNote = true)

        runReminderFocusAction(
            action = action,
            scrollToIndex = { throw kotlinx.coroutines.CancellationException("User drag interrupted scroll") },
            onFocus = { focused += it.reminderId },
            onConsumed = { consumed += it }
        )

        assertEquals(listOf(7L), focused)
        assertEquals(listOf(7L), consumed)
    }
}
