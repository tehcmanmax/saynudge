package dev.tehcmanmax.saynudge.ui

import dev.tehcmanmax.saynudge.audio.RecordedAudioClip
import dev.tehcmanmax.saynudge.audio.importer.AudioImportException
import dev.tehcmanmax.saynudge.audio.importer.ImportError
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
class AudioImportCoordinatorTest {

    private val importMoment = ZonedDateTime.of(2026, 12, 9, 10, 0, 0, 0, ZoneId.of("Europe/Zurich"))

    private class Harness(scope: TestScope, now: ZonedDateTime) {
        var recording = false
        var processCalls = mutableListOf<Pair<File, ZonedDateTime>>()
        var processResult: () -> TranscriptionResult = {
            TranscriptionResult(
                rawTranscript = "Dentist appointment Friday at 3 pm",
                reminderTitle = "Dentist appointment",
                scheduledDate = LocalDate.of(2026, 12, 11),
                scheduledTime = LocalTime.of(15, 0),
                hasExplicitDate = true,
                engineLabel = "Offline Test",
                usedNetwork = false
            )
        }
        var saveFailure: Throwable? = null
        val saved = mutableListOf<ReminderEntity>()
        var wakeAcquired = 0
        var wakeReleased = 0
        var playbackStops = 0

        val coordinator = VoiceCaptureCoordinator(
            appScope = scope,
            isRecordingNow = { recording },
            hasActiveCapture = { recording },
            startHardwareRecording = { recording = true; true },
            beginStopForSave = { null },
            awaitClip = { null },
            releaseHardwareImmediate = {},
            stopAudioPlayback = { playbackStops++ },
            currentSettings = { AppSettings(offlineMode = true) },
            processAudio = { file, _, at -> processCalls += file to at; processResult() },
            saveReminder = { file, durationMs, transcription, createdAt ->
                saveFailure?.let { throw it }
                ReminderEntity(
                    id = saved.size + 1L,
                    title = transcription.reminderTitle,
                    rawTranscript = transcription.rawTranscript,
                    audioFilePath = file.absolutePath,
                    audioDurationMs = durationMs,
                    createdAtMillis = createdAt.toInstant().toEpochMilli(),
                    notifyAtMillis = createdAt.plusDays(2).toInstant().toEpochMilli(),
                    expiresAtMillis = createdAt.plusDays(3).toInstant().toEpochMilli()
                ).also { saved += it }
            },
            acquireSaveWakeLock = { wakeAcquired++; { wakeReleased++ } },
            nowProvider = { now }
        )
    }

    private fun wav(): File = File.createTempFile("imported_", ".wav").apply { writeBytes(ByteArray(64_044)) }

    @Test
    fun importedClip_runsSamePipelineAndShowsSavedCard() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val h = Harness(scope, importMoment)
        val file = wav()
        val decodeGate = CompletableDeferred<Unit>()
        try {
            val job = h.coordinator.importAudio {
                decodeGate.await()
                RecordedAudioClip(file, 30_000L)
            }
            assertNotNull(job)
            // Progress state is synchronous: "Importing & transcribing…" with Import disabled.
            assertTrue(h.coordinator.isProcessing.value)
            assertTrue(h.coordinator.isImporting.value)
            assertEquals(1, h.wakeAcquired)

            // Hardware/on-screen record triggers during import behave like capture processing: ignored.
            h.coordinator.toggleRecordingFromHardwareTrigger()
            assertFalse(h.coordinator.startRecording())
            assertFalse(h.recording)

            decodeGate.complete(Unit)
            testScheduler.advanceUntilIdle()

            assertFalse(h.coordinator.isProcessing.value)
            assertFalse(h.coordinator.isImporting.value)
            assertEquals(1, h.wakeReleased)
            assertEquals(listOf(file to importMoment), h.processCalls)
            val reminder = h.saved.single()
            assertEquals("Dentist appointment", reminder.title)
            assertEquals(file.absolutePath, reminder.audioFilePath)
            assertEquals(30_000L, reminder.audioDurationMs)
            assertEquals(importMoment.toInstant().toEpochMilli(), reminder.createdAtMillis)
            assertEquals("Dentist appointment", h.coordinator.lastCaptured.value?.reminder?.title)
            assertNull(h.coordinator.statusMessage.value)
            assertTrue(file.exists())
        } finally {
            file.delete()
        }
    }

    @Test
    fun decodeErrors_surfaceSpecMessagesAndCreateNoReminder() = runTest {
        for (error in listOf(ImportError.UNREADABLE, ImportError.TOO_LONG, ImportError.EMPTY)) {
            val scope = TestScope(StandardTestDispatcher(testScheduler))
            val h = Harness(scope, importMoment)
            h.coordinator.importAudio { throw AudioImportException(error) }
            testScheduler.advanceUntilIdle()
            assertEquals(error.message, h.coordinator.statusMessage.value)
            assertTrue(h.saved.isEmpty())
            assertTrue(h.processCalls.isEmpty())
            assertNull(h.coordinator.lastCaptured.value)
            assertFalse(h.coordinator.isProcessing.value)
            assertFalse(h.coordinator.isImporting.value)
            assertEquals(1, h.wakeReleased)
        }
    }

    @Test
    fun unexpectedDecodeCrash_mapsToReadError() = runTest {
        val h = Harness(TestScope(StandardTestDispatcher(testScheduler)), importMoment)
        h.coordinator.importAudio { throw SecurityException("grant revoked") }
        testScheduler.advanceUntilIdle()
        assertEquals("Couldn't read this audio file. Try another format.", h.coordinator.statusMessage.value)
        assertFalse(h.coordinator.isProcessing.value)
    }

    @Test
    fun transcriptionFailure_behavesLikeLiveCapture_keepsAudioAsFallbackReminder() = runTest {
        val h = Harness(TestScope(StandardTestDispatcher(testScheduler)), importMoment)
        h.processResult = { throw IllegalStateException("model missing") }
        val file = wav()
        try {
            h.coordinator.importAudio { RecordedAudioClip(file, 5_000L) }
            testScheduler.advanceUntilIdle()
            val reminder = h.saved.single()
            assertEquals("Voice reminder (audio saved)", reminder.title)
            assertEquals(
                "Transcription error (model missing); voice audio saved.",
                h.coordinator.lastCaptured.value?.warningMessage
            )
            assertTrue(file.exists())
        } finally {
            file.delete()
        }
    }

    @Test
    fun persistenceFailure_deletesImportedWav() = runTest {
        val h = Harness(TestScope(StandardTestDispatcher(testScheduler)), importMoment)
        h.saveFailure = IllegalStateException("disk full")
        val file = wav()
        h.coordinator.importAudio { RecordedAudioClip(file, 5_000L) }
        testScheduler.advanceUntilIdle()
        assertFalse("no orphan WAV without a reminder", file.exists())
        assertEquals("Could not save imported audio: disk full", h.coordinator.statusMessage.value)
        assertFalse(h.coordinator.isProcessing.value)
    }

    @Test
    fun secondImportWhileRunning_isRejected_thenAllowedAfterCompletion() = runTest {
        val h = Harness(TestScope(StandardTestDispatcher(testScheduler)), importMoment)
        val gate = CompletableDeferred<Unit>()
        val file = wav()
        try {
            var secondDecodeCalled = false
            assertNotNull(h.coordinator.importAudio { gate.await(); RecordedAudioClip(file, 5_000L) })
            assertNull(h.coordinator.importAudio { secondDecodeCalled = true; RecordedAudioClip(file, 1L) })
            assertEquals("An import is already in progress.", h.coordinator.statusMessage.value)
            gate.complete(Unit)
            testScheduler.advanceUntilIdle()
            assertFalse(secondDecodeCalled)
            assertEquals(1, h.saved.size)

            h.coordinator.consumeStatusMessage()
            assertNotNull(h.coordinator.importAudio { RecordedAudioClip(file, 5_000L) })
            testScheduler.advanceUntilIdle()
            assertEquals(2, h.saved.size)
        } finally {
            file.delete()
        }
    }

    @Test
    fun importWhileRecording_isRejected() = runTest {
        val h = Harness(TestScope(StandardTestDispatcher(testScheduler)), importMoment)
        h.recording = true
        var decodeCalled = false
        assertNull(h.coordinator.importAudio { decodeCalled = true; RecordedAudioClip(File("x"), 1L) })
        testScheduler.advanceUntilIdle()
        assertFalse(decodeCalled)
        assertFalse(h.coordinator.isProcessing.value)
        assertEquals(ImportError.RECORDING_ACTIVE.message, h.coordinator.statusMessage.value)
        assertEquals(0, h.wakeAcquired)
    }
}
