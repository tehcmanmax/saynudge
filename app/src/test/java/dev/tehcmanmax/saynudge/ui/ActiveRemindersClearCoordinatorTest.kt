package dev.tehcmanmax.saynudge.ui

import dev.tehcmanmax.saynudge.audio.PendingStopSession
import dev.tehcmanmax.saynudge.audio.RecordedAudioClip
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.data.repository.ClearedReminderSnapshot
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.TranscriptionResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

@OptIn(ExperimentalCoroutinesApi::class)
class ActiveRemindersClearCoordinatorTest {

    private val fixedNow = ZonedDateTime.of(2026, 12, 8, 16, 0, 0, 0, ZoneId.of("Europe/Zurich"))

    @Test
    fun singleActiveReminderEmitsSingularSnackbarCopyWithUndoAction() = runTest {
        val coordinator = ActiveRemindersClearCoordinator(
            moveAllActiveToBin = { listOf(ClearedReminderSnapshot(reminderId = 1L, hadSyncedCalendarEvent = false)) },
            restoreBatchFromBin = { batch, _ -> batch.size },
            currentPlayingReminderId = { null },
            stopAudioPlayback = {},
            onRemindersBinned = {},
            nowProvider = { fixedNow }
        )

        val event = coordinator.clearAllActiveReminders()

        assertNotNull(event)
        assertEquals(1, event?.clearedCount)
        assertEquals("Moved 1 reminder to Archive.", event?.message)
        assertEquals("Undo", event?.actionLabel)
        assertEquals(event, coordinator.snackbarEvent.value)
        assertTrue(coordinator.hasPendingUndoBatch())
    }

    @Test
    fun multipleActiveRemindersEmitPluralSnackbarCopyWithUndoAction() = runTest {
        val batch = listOf(
            ClearedReminderSnapshot(reminderId = 1L, hadSyncedCalendarEvent = true),
            ClearedReminderSnapshot(reminderId = 2L, hadSyncedCalendarEvent = false),
            ClearedReminderSnapshot(reminderId = 3L, hadSyncedCalendarEvent = false)
        )
        val coordinator = ActiveRemindersClearCoordinator(
            moveAllActiveToBin = { batch },
            restoreBatchFromBin = { items, _ -> items.size },
            currentPlayingReminderId = { null },
            stopAudioPlayback = {},
            onRemindersBinned = {},
            nowProvider = { fixedNow }
        )

        val event = coordinator.clearAllActiveReminders()

        assertNotNull(event)
        assertEquals(3, event?.clearedCount)
        assertEquals("Moved 3 reminders to Archive.", event?.message)
        assertEquals("Undo", event?.actionLabel)
        assertEquals(event, coordinator.snackbarEvent.value)
    }

    @Test
    fun clearingZeroActiveRemindersEmitsNothingAndPreservesExistingUndoState() = runTest {
        var activeBatch = emptyList<ClearedReminderSnapshot>()
        val restoredBatches = mutableListOf<List<ClearedReminderSnapshot>>()

        val coordinator = ActiveRemindersClearCoordinator(
            moveAllActiveToBin = {
                val result = activeBatch
                activeBatch = emptyList()
                result
            },
            restoreBatchFromBin = { items, _ ->
                restoredBatches.add(items)
                items.size
            },
            currentPlayingReminderId = { null },
            stopAudioPlayback = {},
            onRemindersBinned = {},
            nowProvider = { fixedNow }
        )

        // Initially empty -> no-op
        assertNull(coordinator.clearAllActiveReminders())
        assertNull(coordinator.snackbarEvent.value)
        assertFalse(coordinator.hasPendingUndoBatch())

        // Clear 2 items -> emits snackbar and saves pending undo batch
        activeBatch = listOf(
            ClearedReminderSnapshot(1L, false),
            ClearedReminderSnapshot(2L, true)
        )
        val firstEvent = coordinator.clearAllActiveReminders()
        assertNotNull(firstEvent)
        assertEquals("Moved 2 reminders to Archive.", firstEvent?.message)

        // Calling clear again when 0 active items exist must NOT overwrite pending undo or snackbar
        assertNull(coordinator.clearAllActiveReminders())
        assertEquals(firstEvent, coordinator.snackbarEvent.value)
        assertTrue(coordinator.hasPendingUndoBatch())

        val restoredCount = coordinator.undoClearAllActiveReminders(firstEvent!!.eventId)
        assertEquals(2, restoredCount)
        assertEquals(1, restoredBatches.size)
        assertEquals(listOf(1L, 2L), restoredBatches.single().map { it.reminderId })
    }

    @Test
    fun stopsAudioPlaybackOnlyWhenPlayingReminderBelongsToClearedBatch() = runTest {
        var playingId: Long? = 2L
        var stopCalls = 0
        var nextBatch = listOf(
            ClearedReminderSnapshot(1L, false),
            ClearedReminderSnapshot(2L, false)
        )

        val coordinator = ActiveRemindersClearCoordinator(
            moveAllActiveToBin = { nextBatch },
            restoreBatchFromBin = { _, _ -> 0 },
            currentPlayingReminderId = { playingId },
            stopAudioPlayback = {
                stopCalls++
                playingId = null
            },
            onRemindersBinned = {},
            nowProvider = { fixedNow }
        )

        // Playing reminder 2L IS in cleared batch -> must stop immediately
        coordinator.clearAllActiveReminders()
        assertEquals(1, stopCalls)
        assertNull(playingId)

        // Playing reminder 99L (e.g. a binned item) is NOT in cleared batch -> must NOT stop
        playingId = 99L
        nextBatch = listOf(ClearedReminderSnapshot(3L, false))
        coordinator.clearAllActiveReminders()
        assertEquals(1, stopCalls)
        assertEquals(99L, playingId)

        // Nothing playing -> stop NOT called
        playingId = null
        nextBatch = listOf(ClearedReminderSnapshot(4L, false))
        coordinator.clearAllActiveReminders()
        assertEquals(1, stopCalls)
    }

    @Test
    fun clearsCaptureCoordinatorLastCapturedBannerOnlyWhenInClearedBatch() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val appScope = TestScope(dispatcher)
        val audioFile = File.createTempFile("saynudge_banner_clear", ".wav")
        try {
            var claimed = false
            val captureCoordinator = VoiceCaptureCoordinator(
                appScope = appScope,
                isRecordingNow = { !claimed },
                hasActiveCapture = { !claimed },
                startHardwareRecording = { true },
                beginStopForSave = {
                    if (claimed) null else {
                        claimed = true
                        PendingStopSession(job = null, file = audioFile, durationMs = 1_200L)
                    }
                },
                awaitClip = { session -> RecordedAudioClip(session.file, session.durationMs) },
                releaseHardwareImmediate = {},
                stopAudioPlayback = {},
                currentSettings = { AppSettings(offlineMode = true) },
                processAudio = { _, _, _ ->
                    TranscriptionResult(
                        rawTranscript = "Water plants",
                        reminderTitle = "Water plants",
                        scheduledDate = null,
                        scheduledTime = null,
                        hasExplicitDate = false,
                        engineLabel = "Offline",
                        usedNetwork = false
                    )
                },
                saveReminder = { file, durationMs, transcription, createdAt ->
                    ReminderEntity(
                        id = 10L,
                        title = transcription.reminderTitle,
                        rawTranscript = transcription.rawTranscript,
                        audioFilePath = file.absolutePath,
                        audioDurationMs = durationMs,
                        createdAtMillis = createdAt.toInstant().toEpochMilli(),
                        expiresAtMillis = createdAt.plusHours(5).toInstant().toEpochMilli()
                    )
                },
                nowProvider = { fixedNow }
            )

            captureCoordinator.stopAndProcessRecording()
            testScheduler.advanceUntilIdle()
            assertEquals(10L, captureCoordinator.lastCaptured.value?.reminder?.id)

            var batchToClear = listOf(ClearedReminderSnapshot(11L, false))
            val clearCoordinator = ActiveRemindersClearCoordinator(
                moveAllActiveToBin = { batchToClear },
                restoreBatchFromBin = { _, _ -> 0 },
                currentPlayingReminderId = { null },
                stopAudioPlayback = {},
                onRemindersBinned = { ids -> captureCoordinator.onRemindersBinned(ids) },
                nowProvider = { fixedNow }
            )

            // Batch without 10L keeps banner visible
            clearCoordinator.clearAllActiveReminders()
            assertEquals(10L, captureCoordinator.lastCaptured.value?.reminder?.id)

            // Batch containing 10L clears stale banner immediately
            batchToClear = listOf(ClearedReminderSnapshot(10L, false), ClearedReminderSnapshot(12L, false))
            clearCoordinator.clearAllActiveReminders()
            assertNull(captureCoordinator.lastCaptured.value)
        } finally {
            audioFile.delete()
        }
    }

    @Test
    fun rapidConcurrentDoubleTapIsIgnoredWithoutDoubleProcessingOrClobberingUndoBatch() = runTest {
        val gate = CompletableDeferred<Unit>()
        var repoClearCalls = 0
        val restoredBatches = mutableListOf<List<ClearedReminderSnapshot>>()

        val coordinator = ActiveRemindersClearCoordinator(
            moveAllActiveToBin = {
                repoClearCalls++
                gate.await()
                listOf(
                    ClearedReminderSnapshot(1L, true),
                    ClearedReminderSnapshot(2L, false)
                )
            },
            restoreBatchFromBin = { batch, _ ->
                restoredBatches.add(batch)
                batch.size
            },
            currentPlayingReminderId = { null },
            stopAudioPlayback = {},
            onRemindersBinned = {},
            nowProvider = { fixedNow }
        )

        val firstTap = async { coordinator.clearAllActiveReminders() }
        testScheduler.runCurrent()

        // Second tap arrives while first clear is still executing
        val secondTap = async { coordinator.clearAllActiveReminders() }
        testScheduler.runCurrent()

        assertNull("Re-entrant tap must be ignored immediately", secondTap.await())
        assertEquals(1, repoClearCalls)

        gate.complete(Unit)
        val firstEvent = firstTap.await()

        assertNotNull(firstEvent)
        assertEquals(2, firstEvent?.clearedCount)
        assertEquals("Moved 2 reminders to Archive.", firstEvent?.message)
        assertEquals(1, repoClearCalls)
        assertTrue(coordinator.hasPendingUndoBatch())

        val restored = coordinator.undoClearAllActiveReminders(firstEvent!!.eventId)
        assertEquals(2, restored)
        assertEquals(listOf(1L, 2L), restoredBatches.single().map { it.reminderId })
    }

    @Test
    fun repeatedClearAllReplacesPendingUndoBatchAndIgnoresStaleEventId() = runTest {
        var nextBatch = listOf(
            ClearedReminderSnapshot(1L, false),
            ClearedReminderSnapshot(2L, false)
        )
        val restoredBatches = mutableListOf<List<ClearedReminderSnapshot>>()

        val coordinator = ActiveRemindersClearCoordinator(
            moveAllActiveToBin = { nextBatch },
            restoreBatchFromBin = { batch, _ ->
                restoredBatches.add(batch)
                batch.size
            },
            currentPlayingReminderId = { null },
            stopAudioPlayback = {},
            onRemindersBinned = {},
            nowProvider = { fixedNow }
        )

        val firstEvent = coordinator.clearAllActiveReminders()!!
        assertEquals("Moved 2 reminders to Archive.", firstEvent.message)

        // New active reminder added, then Clear All tapped again
        nextBatch = listOf(ClearedReminderSnapshot(3L, true))
        val secondEvent = coordinator.clearAllActiveReminders()!!
        assertTrue(secondEvent.eventId > firstEvent.eventId)
        assertEquals("Moved 1 reminder to Archive.", secondEvent.message)
        assertEquals(secondEvent, coordinator.snackbarEvent.value)

        // Stale dismissal or stale undo from firstEvent must NOT affect secondEvent
        coordinator.dismissClearAllSnackbar(firstEvent.eventId)
        assertEquals(secondEvent, coordinator.snackbarEvent.value)
        assertEquals(0, coordinator.undoClearAllActiveReminders(firstEvent.eventId))
        assertTrue(restoredBatches.isEmpty())
        assertTrue(coordinator.hasPendingUndoBatch())

        // Undo for secondEvent restores ONLY reminder 3L
        assertEquals(1, coordinator.undoClearAllActiveReminders(secondEvent.eventId))
        assertEquals(listOf(3L), restoredBatches.single().map { it.reminderId })
    }

    @Test
    fun undoConsumesBatchAtomicallySoDuplicateOrConcurrentUndoCannotReplay() = runTest {
        val restoreGate = CompletableDeferred<Unit>()
        var restoreCalls = 0

        val coordinator = ActiveRemindersClearCoordinator(
            moveAllActiveToBin = {
                listOf(ClearedReminderSnapshot(1L, false), ClearedReminderSnapshot(2L, false))
            },
            restoreBatchFromBin = { batch, _ ->
                restoreCalls++
                restoreGate.await()
                batch.size
            },
            currentPlayingReminderId = { null },
            stopAudioPlayback = {},
            onRemindersBinned = {},
            nowProvider = { fixedNow }
        )

        val event = coordinator.clearAllActiveReminders()!!

        val undo1 = async { coordinator.undoClearAllActiveReminders(event.eventId) }
        val undo2 = async { coordinator.undoClearAllActiveReminders(event.eventId) }
        testScheduler.runCurrent()

        restoreGate.complete(Unit)
        val firstResult = undo1.await()
        val secondResult = undo2.await()

        assertEquals(2, firstResult)
        assertEquals(0, secondResult)
        assertEquals(1, restoreCalls)
        assertNull(coordinator.snackbarEvent.value)
        assertFalse(coordinator.hasPendingUndoBatch())

        // Subsequent non-eventId undo call also cannot replay
        assertEquals(0, coordinator.undoClearAllActiveReminders())
        assertEquals(1, restoreCalls)
    }

    @Test
    fun dismissClearAllSnackbarClearsMatchingEventAndPreventsStaleUndo() = runTest {
        var restoreCalls = 0
        val coordinator = ActiveRemindersClearCoordinator(
            moveAllActiveToBin = { listOf(ClearedReminderSnapshot(1L, false)) },
            restoreBatchFromBin = { batch, _ ->
                restoreCalls++
                batch.size
            },
            currentPlayingReminderId = { null },
            stopAudioPlayback = {},
            onRemindersBinned = {},
            nowProvider = { fixedNow }
        )

        val event = coordinator.clearAllActiveReminders()!!
        coordinator.dismissClearAllSnackbar(event.eventId)

        assertNull(coordinator.snackbarEvent.value)
        assertFalse(coordinator.hasPendingUndoBatch())
        assertEquals(0, coordinator.undoClearAllActiveReminders(event.eventId))
        assertEquals(0, restoreCalls)
    }
}
