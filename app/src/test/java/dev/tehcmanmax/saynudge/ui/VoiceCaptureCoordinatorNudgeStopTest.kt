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
import org.junit.After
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
class VoiceCaptureCoordinatorNudgeStopTest {

    private val fixedNow = ZonedDateTime.of(2026, 12, 9, 9, 0, 0, 0, ZoneId.of("Europe/Zurich"))
    private val audioFile: File = File.createTempFile("saynudge_nudge_stop", ".wav")

    @After
    fun cleanup() {
        audioFile.delete()
    }

    private class Harness {
        var recording = false
        var claims = 0
        var keywordStarts = 0
        var keywordStops = 0
        var haptics = 0
        var plainProcessCalls = 0
        var keywordProcessCalls = 0
        var onKeywordStop: ((Long?) -> Unit)? = null
        val trims = mutableListOf<Long>()
        val archived = mutableListOf<Long>()
        var micAllowed = true
        var failSave = false
        val saved = mutableListOf<ReminderEntity>()
    }

    private fun transcription(raw: String, title: String) = TranscriptionResult(
        rawTranscript = raw,
        reminderTitle = title,
        scheduledDate = null,
        scheduledTime = null,
        hasExplicitDate = false,
        engineLabel = "Test",
        usedNetwork = false
    )

    private fun TestScope.coordinator(
        h: Harness,
        engineTranscript: String = "Buy milk tomorrow at five. Nudge.",
        engineTitle: String = "Buy milk tomorrow at five nudge"
    ): VoiceCaptureCoordinator = VoiceCaptureCoordinator(
        appScope = TestScope(StandardTestDispatcher(testScheduler)),
        isRecordingNow = { h.recording },
        hasActiveCapture = { h.recording },
        startHardwareRecording = { if (h.micAllowed) { h.recording = true; true } else false },
        beginStopForSave = {
            if (!h.recording) null else {
                h.recording = false
                h.claims++
                PendingStopSession(job = null, file = audioFile, durationMs = 3_000L)
            }
        },
        awaitClip = { s -> RecordedAudioClip(s.file, s.durationMs) },
        releaseHardwareImmediate = { h.recording = false },
        stopAudioPlayback = {},
        currentSettings = { AppSettings(offlineMode = true) },
        processAudio = { _, _, _ ->
            h.plainProcessCalls++
            transcription(engineTranscript, engineTitle)
        },
        saveReminder = { file, durationMs, t, createdAt ->
            if (h.failSave) error("disk full")
            ReminderEntity(
                id = h.saved.size + 1L,
                title = t.reminderTitle,
                rawTranscript = t.rawTranscript,
                audioFilePath = file.absolutePath,
                audioDurationMs = durationMs,
                createdAtMillis = createdAt.toInstant().toEpochMilli(),
                notifyAtMillis = null,
                expiresAtMillis = createdAt.plusHours(3).toInstant().toEpochMilli()
            ).also { h.saved += it }
        },
        nowProvider = { fixedNow },
        processKeywordStoppedAudio = { _, _, _ ->
            h.keywordProcessCalls++
            // Router strips the transcript before extraction; title may still carry the word.
            transcription("Buy milk tomorrow at five.", engineTitle)
        },
        startKeywordStop = { onStop -> h.keywordStarts++; h.onKeywordStop = onStop },
        stopKeywordStop = { h.keywordStops++ },
        confirmVoiceStopHaptic = { h.haptics++ },
        trimKeywordTail = { clip, cutMs -> h.trims += cutMs; clip.copy(durationMs = cutMs) },
        archiveReminder = { id -> h.archived += id }
    )

    @Test
    fun startArmsKeywordDetectionOnlyAfterSuccessfulStart() = runTest {
        val h = Harness()
        val c = coordinator(h)
        assertTrue(c.startRecording())
        assertEquals(1, h.keywordStarts)
        assertNotNull(h.onKeywordStop)
    }

    @Test
    fun voiceStopUsesSameFinishPathStripsKeywordAndBuzzes() = runTest {
        val h = Harness()
        val c = coordinator(h)
        c.startRecording()

        h.onKeywordStop!!.invoke(null)
        assertTrue("processing flips synchronously like ×", c.isProcessing.value)
        assertEquals(1, h.haptics)
        assertEquals(1, h.keywordStops)
        testScheduler.advanceUntilIdle()

        assertEquals(1, h.claims)
        assertEquals(1, h.keywordProcessCalls)
        assertEquals(0, h.plainProcessCalls)
        assertEquals(1, h.saved.size)
        assertEquals("Buy milk tomorrow at five.", h.saved.single().rawTranscript)
        assertEquals("Buy milk tomorrow at five", h.saved.single().title)
        assertEquals("Buy milk tomorrow at five", c.lastCaptured.value?.reminder?.title)
        assertEquals(CaptureStopSource.VOICE_KEYWORD, c.lastStopEvent.value?.source)
        assertFalse(c.isProcessing.value)
    }

    @Test
    fun buttonStopNeverStripsAndPublishesButtonSource() = runTest {
        val h = Harness()
        val c = coordinator(h, engineTranscript = "remind me to nudge", engineTitle = "Remind me to nudge")
        c.startRecording()
        c.stopAndProcessRecording()
        testScheduler.advanceUntilIdle()

        assertEquals(1, h.plainProcessCalls)
        assertEquals(0, h.keywordProcessCalls)
        assertEquals(0, h.haptics)
        assertEquals("Remind me to nudge", h.saved.single().title)
        assertEquals("remind me to nudge", h.saved.single().rawTranscript)
        assertEquals(CaptureStopSource.BUTTON, c.lastStopEvent.value?.source)
    }

    @Test
    fun chordStopPublishesChordSource() = runTest {
        val h = Harness()
        val c = coordinator(h)
        c.startRecording()
        c.toggleRecordingFromHardwareTrigger()
        testScheduler.advanceUntilIdle()
        assertEquals(CaptureStopSource.HARDWARE_CHORD, c.lastStopEvent.value?.source)
        assertEquals(1, h.saved.size)
    }

    @Test
    fun voiceStopAfterButtonStopIsIgnored() = runTest {
        val h = Harness()
        val c = coordinator(h)
        c.startRecording()
        val keywordCallback = h.onKeywordStop!!

        assertNotNull(c.stopAndProcessRecording(CaptureStopSource.BUTTON))
        keywordCallback.invoke(null) // late voice decision while saving: no second stop
        assertNull("late voice decision while saving", c.stopFromVoiceKeyword())
        testScheduler.advanceUntilIdle()
        assertNull("late voice decision after saving", c.stopFromVoiceKeyword())
        testScheduler.advanceUntilIdle()

        assertEquals(1, h.claims)
        assertEquals(1, h.saved.size)
        assertEquals(0, h.haptics)
        assertEquals(0, h.keywordProcessCalls)
        assertEquals(CaptureStopSource.BUTTON, c.lastStopEvent.value?.source)
    }

    @Test
    fun buttonOrChordAfterVoiceStopIsIgnored() = runTest {
        val h = Harness()
        val c = coordinator(h)
        c.startRecording()

        assertNotNull(c.stopFromVoiceKeyword())
        assertNull(c.stopAndProcessRecording(CaptureStopSource.BUTTON))
        c.toggleRecordingFromHardwareTrigger() // chord while processing: ignored
        testScheduler.advanceUntilIdle()

        assertEquals(1, h.claims)
        assertEquals(1, h.saved.size)
        assertEquals(1, h.haptics)
        assertFalse(h.recording)
        assertEquals(CaptureStopSource.VOICE_KEYWORD, c.lastStopEvent.value?.source)
    }

    @Test
    fun voiceStopWhenIdleDoesNothing() = runTest {
        val h = Harness()
        val c = coordinator(h)
        assertNull(c.stopFromVoiceKeyword())
        testScheduler.advanceUntilIdle()
        assertEquals(0, h.claims)
        assertNull(c.lastStopEvent.value)
        assertEquals(0, h.haptics)
    }

    @Test
    fun lifecycleStopAndAbandonReleaseDisarmDetection() = runTest {
        val h = Harness()
        val c = coordinator(h)
        c.startRecording()
        c.stopRecordingIfActiveOnBackground()
        testScheduler.advanceUntilIdle()
        assertEquals(CaptureStopSource.LIFECYCLE, c.lastStopEvent.value?.source)
        assertEquals(1, h.keywordStops)

        c.startRecording()
        c.releaseMicrophoneIfAbandoned()
        assertEquals(2, h.keywordStops)
    }

    @Test
    fun voiceStopOfKeywordOnlyRecordingFallsBackLikeEmptyRecording() = runTest {
        val h = Harness()
        val c = VoiceCaptureCoordinator(
            appScope = TestScope(StandardTestDispatcher(testScheduler)),
            isRecordingNow = { h.recording },
            hasActiveCapture = { h.recording },
            startHardwareRecording = { if (h.micAllowed) { h.recording = true; true } else false },
            beginStopForSave = {
                if (!h.recording) null else {
                    h.recording = false
                    PendingStopSession(job = null, file = audioFile, durationMs = 2_000L)
                }
            },
            awaitClip = { s -> RecordedAudioClip(s.file, s.durationMs) },
            releaseHardwareImmediate = {},
            stopAudioPlayback = {},
            currentSettings = { AppSettings() },
            processAudio = { _, _, _ -> error("plain path must not run for a voice stop") },
            saveReminder = { file, durationMs, t, createdAt ->
                ReminderEntity(
                    id = 7L,
                    title = t.reminderTitle,
                    rawTranscript = t.rawTranscript,
                    audioFilePath = file.absolutePath,
                    audioDurationMs = durationMs,
                    createdAtMillis = createdAt.toInstant().toEpochMilli(),
                    notifyAtMillis = null,
                    expiresAtMillis = createdAt.plusHours(3).toInstant().toEpochMilli()
                ).also { h.saved += it }
            },
            nowProvider = { fixedNow },
            // Engine behaviour for an empty transcript after stripping (unchanged empty-recording result).
            processKeywordStoppedAudio = { _, _, _ ->
                transcription("", "Voice reminder (offline audio saved)")
            }
        )
        c.startRecording()
        c.stopFromVoiceKeyword()
        testScheduler.advanceUntilIdle()
        assertEquals("Voice reminder (offline audio saved)", h.saved.single().title)
        assertEquals("", h.saved.single().rawTranscript)
    }

    @Test
    fun savedStopEventIsPublishedOnlyAfterReminderIsSaved() = runTest {
        listOf(CaptureStopSource.BUTTON, CaptureStopSource.HARDWARE_CHORD, CaptureStopSource.VOICE_KEYWORD)
            .forEach { source ->
                val h = Harness()
                val c = coordinator(h)
                c.startRecording()
                when (source) {
                    CaptureStopSource.VOICE_KEYWORD -> c.stopFromVoiceKeyword()
                    CaptureStopSource.HARDWARE_CHORD -> c.toggleRecordingFromHardwareTrigger()
                    else -> c.stopAndProcessRecording(source)
                }
                assertNull("No saved event while transcribing", c.lastSavedStopEvent.value)
                testScheduler.advanceUntilIdle()

                assertEquals(1, h.saved.size)
                assertNotNull(c.lastCaptured.value)
                assertEquals(source, c.lastSavedStopEvent.value?.source)
                assertEquals(c.lastStopEvent.value, c.lastSavedStopEvent.value)
            }
    }

    @Test
    fun failedSaveNeverPublishesSavedStopEvent() = runTest {
        val h = Harness().apply { failSave = true }
        val c = coordinator(h)
        c.startRecording()
        c.stopAndProcessRecording()
        testScheduler.advanceUntilIdle()

        assertNotNull(c.lastStopEvent.value)
        assertNull(c.lastSavedStopEvent.value)
        assertFalse(c.isProcessing.value)
    }

    @Test
    fun voiceStopCutsRecordingWhereKeywordStarts() = runTest {
        val h = Harness()
        val c = coordinator(h)
        c.startRecording()
        h.onKeywordStop!!.invoke(2_400L)
        testScheduler.advanceUntilIdle()

        assertEquals(listOf(2_400L), h.trims)
        assertEquals(2_400L, h.saved.single().audioDurationMs)
    }

    @Test
    fun buttonAndChordStopsNeverCutTheRecording() = runTest {
        val h = Harness()
        val c = coordinator(h)
        c.startRecording()
        c.stopAndProcessRecording(CaptureStopSource.BUTTON, keywordStartMs = 1_000L)
        testScheduler.advanceUntilIdle()
        c.startRecording()
        c.toggleRecordingFromHardwareTrigger()
        testScheduler.advanceUntilIdle()

        assertTrue(h.trims.isEmpty())
        assertEquals(listOf(3_000L, 3_000L), h.saved.map { it.audioDurationMs })
    }

    @Test
    fun redoStartsNewRecordingAndArchivesPreviousTake() = runTest {
        val h = Harness()
        val c = coordinator(h)
        c.startRecording()
        c.stopAndProcessRecording()
        testScheduler.advanceUntilIdle()
        val first = c.lastCaptured.value!!.reminder

        assertTrue(c.redoLastCapture())
        assertTrue("recording restarts immediately", h.recording)
        assertNull("card hides while re-recording", c.lastCaptured.value)
        assertEquals(2, h.keywordStarts)
        assertFalse("cannot redo while already recording", c.redoLastCapture())
        testScheduler.advanceUntilIdle()
        assertTrue("old take kept until the new one is saved", h.archived.isEmpty())

        c.stopAndProcessRecording()
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(first.id), h.archived)
        assertEquals(2L, c.lastCaptured.value?.reminder?.id)
    }

    @Test
    fun failedRedoRestoresPreviousTakeAndArchivesNothing() = runTest {
        val h = Harness()
        val c = coordinator(h)
        c.startRecording()
        c.stopAndProcessRecording()
        testScheduler.advanceUntilIdle()
        val first = c.lastCaptured.value!!

        assertTrue(c.redoLastCapture())
        h.failSave = true
        c.stopAndProcessRecording()
        testScheduler.advanceUntilIdle()

        assertTrue(h.archived.isEmpty())
        assertEquals(first, c.lastCaptured.value)
    }

    @Test
    fun abandonedRedoRestoresPreviousTake() = runTest {
        val h = Harness()
        val c = coordinator(h)
        c.startRecording()
        c.stopAndProcessRecording()
        testScheduler.advanceUntilIdle()
        val first = c.lastCaptured.value!!

        assertTrue(c.redoLastCapture())
        c.releaseMicrophoneIfAbandoned()
        testScheduler.advanceUntilIdle()

        assertTrue(h.archived.isEmpty())
        assertEquals(first, c.lastCaptured.value)
    }

    @Test
    fun redoKeepsPreviousTakeWhenRecordingCannotStart() = runTest {
        val h = Harness()
        val c = coordinator(h)
        c.startRecording()
        c.stopAndProcessRecording()
        testScheduler.advanceUntilIdle()

        h.micAllowed = false
        assertFalse(c.redoLastCapture())
        testScheduler.advanceUntilIdle()
        assertTrue(h.archived.isEmpty())
    }

    @Test
    fun redoWithoutSavedTakeDoesNothing() = runTest {
        val h = Harness()
        val c = coordinator(h)
        assertFalse(c.redoLastCapture())
        assertFalse(h.recording)
    }
}
