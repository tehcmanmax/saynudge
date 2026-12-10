package dev.tehcmanmax.saynudge.ui

import dev.tehcmanmax.saynudge.audio.PendingStopSession
import dev.tehcmanmax.saynudge.audio.RecordedAudioClip
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.TranscriptionResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

@OptIn(ExperimentalCoroutinesApi::class)
class ShortRecordingDiscardTest {

    private val fixedNow = ZonedDateTime.of(2026, 12, 10, 18, 10, 0, 0, ZoneId.of("Europe/Zurich"))

    @Test
    fun policyThresholdIsTwoSeconds() {
        assertEquals(2_000L, ShortRecordingPolicy.MIN_SAVED_RECORDING_MS)
        assertTrue(ShortRecordingPolicy.shouldDiscard(0L))
        assertTrue(ShortRecordingPolicy.shouldDiscard(1_999L))
        assertFalse(ShortRecordingPolicy.shouldDiscard(2_000L))
        assertFalse(ShortRecordingPolicy.shouldDiscard(30_000L))
    }

    @Test
    fun recordingShorterThanTwoSecondsIsDeletedAndCreatesNoReminder() = runTest {
        val h = harness(durationMs = 1_999L)
        try {
            h.coordinator.stopAndProcessRecording()
            testScheduler.advanceUntilIdle()

            assertTrue(h.saved.isEmpty())
            assertEquals(0, h.transcriptions)
            assertFalse("Short audio must be deleted", h.file.exists())
            assertEquals(ShortRecordingPolicy.DISCARDED_MESSAGE, h.coordinator.statusMessage.value)
            assertNull(h.coordinator.lastCaptured.value)
            assertFalse(h.coordinator.isProcessing.value)
            assertEquals(1, h.wakeLockReleased)
        } finally {
            h.file.delete()
        }
    }

    @Test
    fun recordingOfExactlyTwoSecondsIsSaved() = runTest {
        val h = harness(durationMs = 2_000L)
        try {
            h.coordinator.stopAndProcessRecording()
            testScheduler.advanceUntilIdle()

            assertEquals(1, h.saved.size)
            assertTrue(h.file.exists())
            assertNull(h.coordinator.statusMessage.value)
        } finally {
            h.file.delete()
        }
    }

    @Test
    fun shortRedoTakeKeepsPreviousTake() = runTest {
        var duration = 3_000L
        val h = harness(durationProvider = { duration })
        try {
            h.coordinator.stopAndProcessRecording()
            testScheduler.advanceUntilIdle()
            val first = h.coordinator.lastCaptured.value
            assertEquals(1, h.saved.size)

            duration = 800L
            h.file.writeBytes(ByteArray(64))
            assertTrue(h.coordinator.redoLastCapture())
            h.coordinator.stopAndProcessRecording()
            testScheduler.advanceUntilIdle()

            assertEquals(1, h.saved.size)
            assertTrue("Previous take must not be archived", h.archived.isEmpty())
            assertEquals(first, h.coordinator.lastCaptured.value)
            assertEquals(ShortRecordingPolicy.DISCARDED_MESSAGE, h.coordinator.statusMessage.value)
        } finally {
            h.file.delete()
        }
    }

    private class Harness(
        val coordinator: VoiceCaptureCoordinator,
        val file: File,
        val saved: MutableList<ReminderEntity>,
        val archived: MutableList<Long>,
        private val transcriptionCount: () -> Int,
        private val wakeLockReleaseCount: () -> Int
    ) {
        val transcriptions: Int get() = transcriptionCount()
        val wakeLockReleased: Int get() = wakeLockReleaseCount()
    }

    private fun kotlinx.coroutines.test.TestScope.harness(
        durationMs: Long = 2_000L,
        durationProvider: () -> Long = { durationMs }
    ): Harness {
        val appScope = TestScope(StandardTestDispatcher(testScheduler))
        val file = File.createTempFile("saynudge_short_", ".wav").apply { writeBytes(ByteArray(64)) }
        var recording = true
        var transcriptions = 0
        var wakeLockReleased = 0
        val saved = mutableListOf<ReminderEntity>()
        val archived = mutableListOf<Long>()
        val coordinator = VoiceCaptureCoordinator(
            appScope = appScope,
            isRecordingNow = { recording },
            hasActiveCapture = { recording },
            startHardwareRecording = { recording = true; true },
            beginStopForSave = {
                if (!recording) null else {
                    recording = false
                    PendingStopSession(job = null, file = file, durationMs = durationProvider())
                }
            },
            awaitClip = { s -> RecordedAudioClip(s.file, s.durationMs) },
            releaseHardwareImmediate = {},
            stopAudioPlayback = {},
            currentSettings = { AppSettings(offlineMode = true) },
            processAudio = { _, _, _ ->
                transcriptions++
                TranscriptionResult(
                    rawTranscript = "Buy milk",
                    reminderTitle = "Buy milk",
                    scheduledDate = null,
                    scheduledTime = null,
                    hasExplicitDate = false,
                    engineLabel = "Offline Test",
                    usedNetwork = false
                )
            },
            saveReminder = { f, d, t, createdAt ->
                ReminderEntity(
                    id = saved.size + 1L,
                    title = t.reminderTitle,
                    rawTranscript = t.rawTranscript,
                    audioFilePath = f.absolutePath,
                    audioDurationMs = d,
                    createdAtMillis = createdAt.toInstant().toEpochMilli(),
                    expiresAtMillis = createdAt.plusHours(3).toInstant().toEpochMilli()
                ).also { saved.add(it) }
            },
            acquireSaveWakeLock = { { wakeLockReleased++ } },
            nowProvider = { fixedNow },
            archiveReminder = { archived.add(it) },
            discardShortClip = { it.delete() }
        )
        return Harness(coordinator, file, saved, archived, { transcriptions }, { wakeLockReleased })
    }
}
