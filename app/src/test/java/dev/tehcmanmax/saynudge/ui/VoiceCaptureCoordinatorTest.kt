package dev.tehcmanmax.saynudge.ui

import dev.tehcmanmax.saynudge.audio.PendingStopSession
import dev.tehcmanmax.saynudge.audio.RecordedAudioClip
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.TranscriptionResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceCaptureCoordinatorTest {

    private val fixedNow = ZonedDateTime.of(2026, 12, 8, 1, 26, 0, 0, ZoneId.of("Europe/Zurich"))

    @Test
    fun finishAndImmediateActivityTeardownStillSavesAndSchedulesReminder() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val appScope = TestScope(dispatcher)
        val clipReady = CompletableDeferred<Unit>()
        val audioFile = File.createTempFile("saynudge_coord_test", ".wav")
        try {
            var recording = true
            var claimed = false
            var releaseImmediateCalls = 0
            var wakeLockAcquired = 0
            var wakeLockReleased = 0
            val savedItems = mutableListOf<ReminderEntity>()

            val coordinator = VoiceCaptureCoordinator(
                appScope = appScope,
                isRecordingNow = { recording },
                hasActiveCapture = { recording || !claimed },
                startHardwareRecording = { recording = true; true },
                beginStopForSave = {
                    if (claimed) null else {
                        claimed = true
                        recording = false
                        PendingStopSession(job = null, file = audioFile, durationMs = 2_400L)
                    }
                },
                awaitClip = { session ->
                    clipReady.await()
                    RecordedAudioClip(file = session.file, durationMs = session.durationMs)
                },
                releaseHardwareImmediate = { releaseImmediateCalls++ },
                stopAudioPlayback = {},
                currentSettings = { AppSettings(offlineMode = true) },
                processAudio = { _, _, _ ->
                    TranscriptionResult(
                        rawTranscript = "Call Alex in 5 minutes",
                        reminderTitle = "Call Alex",
                        scheduledDate = LocalDate.of(2026, 12, 8),
                        scheduledTime = LocalTime.of(1, 31),
                        hasExplicitDate = true,
                        engineLabel = "Offline Test",
                        usedNetwork = false
                    )
                },
                saveReminder = { file, durationMs, transcription, createdAt ->
                    ReminderEntity(
                        id = 1L,
                        title = transcription.reminderTitle,
                        rawTranscript = transcription.rawTranscript,
                        audioFilePath = file.absolutePath,
                        audioDurationMs = durationMs,
                        createdAtMillis = createdAt.toInstant().toEpochMilli(),
                        notifyAtMillis = createdAt.plusMinutes(5).toInstant().toEpochMilli(),
                        expiresAtMillis = createdAt.plusHours(3).toInstant().toEpochMilli()
                    ).also { savedItems.add(it) }
                },
                acquireSaveWakeLock = {
                    wakeLockAcquired++
                    { wakeLockReleased++ }
                },
                nowProvider = { fixedNow }
            )

            // Finish recording via center × or Vol+ & Vol−
            val saveJob = coordinator.stopAndProcessRecording()
            assertNotNull(saveJob)

            // Processing must be synchronously true immediately (no idle flash)
            assertTrue(coordinator.isProcessing.value)
            assertEquals(1, wakeLockAcquired)
            assertEquals(0, wakeLockReleased)

            // Simulate LockScreenCaptureActivity / MainActivity immediately running onStop/onDestroy/onCleared
            coordinator.stopRecordingIfActiveOnBackground()
            coordinator.releaseMicrophoneIfAbandoned()
            assertEquals("Active save must never be destroyed by teardown release", 0, releaseImmediateCalls)

            // Duplicate finish trigger must be ignored cleanly
            assertEquals(null, coordinator.stopAndProcessRecording())

            // Allow WAV flush to complete and advance coroutines
            clipReady.complete(Unit)
            testScheduler.advanceUntilIdle()

            assertFalse(coordinator.isProcessing.value)
            assertEquals(1, wakeLockReleased)
            assertEquals(1, savedItems.size)
            assertEquals("Call Alex", savedItems.single().title)
            assertNotNull(savedItems.single().notifyAtMillis)
            assertEquals("Call Alex", coordinator.lastCaptured.value?.reminder?.title)
        } finally {
            audioFile.delete()
        }
    }

    @Test
    fun transcriptionFailureStillPersistsFallbackVoiceReminder() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val appScope = TestScope(dispatcher)
        val audioFile = File.createTempFile("saynudge_fallback_test", ".wav")
        try {
            var claimed = false
            var wakeLockReleased = 0
            val savedItems = mutableListOf<ReminderEntity>()

            val coordinator = VoiceCaptureCoordinator(
                appScope = appScope,
                isRecordingNow = { !claimed },
                hasActiveCapture = { !claimed },
                startHardwareRecording = { true },
                beginStopForSave = {
                    if (claimed) null else {
                        claimed = true
                        PendingStopSession(job = null, file = audioFile, durationMs = 1_500L)
                    }
                },
                awaitClip = { session ->
                    RecordedAudioClip(file = session.file, durationMs = session.durationMs)
                },
                releaseHardwareImmediate = {},
                stopAudioPlayback = {},
                currentSettings = { AppSettings() },
                processAudio = { _, _, _ -> throw AssertionError("Simulated native JNI linkage failure") },
                saveReminder = { file, durationMs, transcription, createdAt ->
                    ReminderEntity(
                        id = 2L,
                        title = transcription.reminderTitle,
                        rawTranscript = transcription.rawTranscript,
                        audioFilePath = file.absolutePath,
                        audioDurationMs = durationMs,
                        createdAtMillis = createdAt.toInstant().toEpochMilli(),
                        expiresAtMillis = createdAt.plusHours(3).toInstant().toEpochMilli()
                    ).also { savedItems.add(it) }
                },
                acquireSaveWakeLock = { { wakeLockReleased++ } },
                nowProvider = { fixedNow }
            )

            coordinator.stopAndProcessRecording()
            testScheduler.advanceUntilIdle()

            assertFalse(coordinator.isProcessing.value)
            assertEquals(1, wakeLockReleased)
            assertEquals(1, savedItems.size)
            assertEquals("Voice reminder (audio saved)", savedItems.single().title)
            assertTrue(
                coordinator.lastCaptured.value?.warningMessage?.contains("Simulated native JNI linkage failure") == true
            )
        } finally {
            audioFile.delete()
        }
    }
}
