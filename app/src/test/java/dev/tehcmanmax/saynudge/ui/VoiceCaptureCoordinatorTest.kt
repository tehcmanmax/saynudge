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
import org.junit.Assert.assertNull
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
                        PendingStopSession(job = null, file = audioFile, durationMs = 2_500L)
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

    @Test
    fun consecutiveHardwareToggleCaptureCyclesUpdateBannerWithoutStrayMicRelease() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val appScope = TestScope(dispatcher)
        val audioFile1 = File.createTempFile("saynudge_cycle1", ".wav")
        val audioFile2 = File.createTempFile("saynudge_cycle2", ".wav")
        try {
            var recording = false
            var activeFile: File? = null
            var cycleIndex = 0
            var stopPlaybackCalls = 0
            var releaseImmediateCalls = 0
            var wakeLockAcquired = 0
            var wakeLockReleased = 0
            val savedItems = mutableListOf<ReminderEntity>()
            val clipGates = listOf(CompletableDeferred<Unit>(), CompletableDeferred<Unit>())

            val coordinator = VoiceCaptureCoordinator(
                appScope = appScope,
                isRecordingNow = { recording },
                hasActiveCapture = { recording || activeFile != null },
                startHardwareRecording = {
                    val file = if (cycleIndex == 0) audioFile1 else audioFile2
                    activeFile = file
                    recording = true
                    true
                },
                beginStopForSave = {
                    val file = activeFile ?: return@VoiceCaptureCoordinator null
                    activeFile = null
                    recording = false
                    PendingStopSession(job = null, file = file, durationMs = 2_800L)
                },
                awaitClip = { session ->
                    val gate = clipGates[cycleIndex]
                    gate.await()
                    RecordedAudioClip(file = session.file, durationMs = session.durationMs)
                },
                releaseHardwareImmediate = { releaseImmediateCalls++ },
                stopAudioPlayback = { stopPlaybackCalls++ },
                currentSettings = { AppSettings(offlineMode = true) },
                processAudio = { _, _, _ ->
                    val title = if (cycleIndex == 0) "Buy milk" else "Email dentist"
                    TranscriptionResult(
                        rawTranscript = title,
                        reminderTitle = title,
                        scheduledDate = null,
                        scheduledTime = null,
                        hasExplicitDate = false,
                        engineLabel = "Offline Test",
                        usedNetwork = false
                    )
                },
                saveReminder = { file, durationMs, transcription, createdAt ->
                    val id = 101L + cycleIndex
                    ReminderEntity(
                        id = id,
                        title = transcription.reminderTitle,
                        rawTranscript = transcription.rawTranscript,
                        audioFilePath = file.absolutePath,
                        audioDurationMs = durationMs,
                        createdAtMillis = createdAt.toInstant().toEpochMilli(),
                        expiresAtMillis = createdAt.plusHours(3).toInstant().toEpochMilli()
                    ).also { savedItems.add(it) }
                },
                acquireSaveWakeLock = {
                    wakeLockAcquired++
                    { wakeLockReleased++ }
                },
                nowProvider = { fixedNow }
            )

            // Cycle 1: start via Vol+ & Vol-, stop via Vol+ & Vol-
            coordinator.toggleRecordingFromHardwareTrigger()
            assertTrue(recording)
            assertEquals(1, stopPlaybackCalls)
            assertNull(coordinator.lastCaptured.value)

            coordinator.toggleRecordingFromHardwareTrigger()
            assertFalse(recording)
            assertTrue(coordinator.isProcessing.value)
            assertEquals(1, wakeLockAcquired)
            assertEquals(0, wakeLockReleased)

            // Duplicate toggle while processing must not start a competing recording
            coordinator.toggleRecordingFromHardwareTrigger()
            assertFalse(recording)
            assertEquals(1, stopPlaybackCalls)

            clipGates[0].complete(Unit)
            testScheduler.advanceUntilIdle()

            assertFalse(coordinator.isProcessing.value)
            assertEquals(1, wakeLockReleased)
            assertEquals(101L, coordinator.lastCaptured.value?.reminder?.id)
            assertEquals("Buy milk", coordinator.lastCaptured.value?.reminder?.title)

            // Editing while staying open updates the visible banner cleanly
            val editedFirst = savedItems.first().copy(title = "Buy oat milk")
            coordinator.onReminderUpdated(editedFirst)
            assertEquals("Buy oat milk", coordinator.lastCaptured.value?.reminder?.title)

            // Cycle 2 on the same open capture screen: start & finish second reminder
            cycleIndex = 1
            coordinator.toggleRecordingFromHardwareTrigger()
            assertTrue(recording)
            assertEquals(2, stopPlaybackCalls)
            assertNull(coordinator.lastCaptured.value)

            coordinator.toggleRecordingFromHardwareTrigger()
            assertFalse(recording)
            assertTrue(coordinator.isProcessing.value)
            assertEquals(2, wakeLockAcquired)
            assertEquals(1, wakeLockReleased)

            clipGates[1].complete(Unit)
            testScheduler.advanceUntilIdle()

            assertFalse(coordinator.isProcessing.value)
            assertEquals(2, wakeLockReleased)
            assertEquals(2, savedItems.size)
            assertEquals(102L, coordinator.lastCaptured.value?.reminder?.id)
            assertEquals("Email dentist", coordinator.lastCaptured.value?.reminder?.title)
            assertEquals(0, releaseImmediateCalls)
        } finally {
            audioFile1.delete()
            audioFile2.delete()
        }
    }

    @Test
    fun shortSilentClipShowsWarningAndAllowsImmediateNextCapture() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val appScope = TestScope(dispatcher)
        val audioFile1 = File.createTempFile("saynudge_short", ".wav")
        val audioFile2 = File.createTempFile("saynudge_valid", ".wav")
        try {
            var recording = false
            var activeFile: File? = null
            var attempt = 0
            var releaseImmediateCalls = 0
            var wakeLockAcquired = 0
            var wakeLockReleased = 0

            val coordinator = VoiceCaptureCoordinator(
                appScope = appScope,
                isRecordingNow = { recording },
                hasActiveCapture = { recording || activeFile != null },
                startHardwareRecording = {
                    activeFile = if (attempt == 0) audioFile1 else audioFile2
                    recording = true
                    true
                },
                beginStopForSave = {
                    val file = activeFile ?: return@VoiceCaptureCoordinator null
                    activeFile = null
                    recording = false
                    PendingStopSession(job = null, file = file, durationMs = if (attempt == 0) 120L else 2_600L)
                },
                awaitClip = { session ->
                    if (attempt == 0) null else RecordedAudioClip(file = session.file, durationMs = session.durationMs)
                },
                releaseHardwareImmediate = { releaseImmediateCalls++ },
                stopAudioPlayback = {},
                currentSettings = { AppSettings(offlineMode = true) },
                processAudio = { _, _, _ ->
                    TranscriptionResult(
                        rawTranscript = "Call Sam",
                        reminderTitle = "Call Sam",
                        scheduledDate = null,
                        scheduledTime = null,
                        hasExplicitDate = false,
                        engineLabel = "Offline Test",
                        usedNetwork = false
                    )
                },
                saveReminder = { file, durationMs, transcription, createdAt ->
                    ReminderEntity(
                        id = 202L,
                        title = transcription.reminderTitle,
                        rawTranscript = transcription.rawTranscript,
                        audioFilePath = file.absolutePath,
                        audioDurationMs = durationMs,
                        createdAtMillis = createdAt.toInstant().toEpochMilli(),
                        expiresAtMillis = createdAt.plusHours(3).toInstant().toEpochMilli()
                    )
                },
                acquireSaveWakeLock = {
                    wakeLockAcquired++
                    { wakeLockReleased++ }
                },
                nowProvider = { fixedNow }
            )

            // Attempt 1: too-short clip warns and leaves coordinator idle/ready
            assertTrue(coordinator.startRecording())
            assertNotNull(coordinator.stopAndProcessRecording())
            testScheduler.advanceUntilIdle()

            assertFalse(coordinator.isProcessing.value)
            assertNull(coordinator.lastCaptured.value)
            assertEquals("Speak briefly before finishing the recording.", coordinator.statusMessage.value)
            assertEquals(1, wakeLockAcquired)
            assertEquals(1, wakeLockReleased)

            coordinator.consumeStatusMessage()
            assertNull(coordinator.statusMessage.value)

            // Attempt 2: immediate follow-up recording succeeds cleanly
            attempt = 1
            coordinator.toggleRecordingFromHardwareTrigger()
            coordinator.toggleRecordingFromHardwareTrigger()
            testScheduler.advanceUntilIdle()

            assertFalse(coordinator.isProcessing.value)
            assertEquals(202L, coordinator.lastCaptured.value?.reminder?.id)
            assertEquals("Call Sam", coordinator.lastCaptured.value?.reminder?.title)
            assertEquals(2, wakeLockAcquired)
            assertEquals(2, wakeLockReleased)
            assertEquals(0, releaseImmediateCalls)
        } finally {
            audioFile1.delete()
            audioFile2.delete()
        }
    }
}
