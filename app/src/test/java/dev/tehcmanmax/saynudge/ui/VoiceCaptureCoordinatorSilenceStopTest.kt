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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceCaptureCoordinatorSilenceStopTest {

    private val fixedNow = ZonedDateTime.of(2026, 12, 10, 9, 0, 0, 0, ZoneId.of("Europe/Zurich"))
    private val audioFile: File = File.createTempFile("saynudge_silence_stop", ".wav")

    @After
    fun cleanup() {
        audioFile.delete()
    }

    private class Harness {
        var recording = false
        var claims = 0
        var silenceStarts = 0
        var silenceStops = 0
        var haptics = 0
        var plainProcessCalls = 0
        var keywordProcessCalls = 0
        var onSilence: ((Long) -> Unit)? = null
        val trims = mutableListOf<Long>()
        val saved = mutableListOf<ReminderEntity>()
    }

    private fun TestScope.coordinator(h: Harness) = VoiceCaptureCoordinator(
        appScope = TestScope(StandardTestDispatcher(testScheduler)),
        isRecordingNow = { h.recording },
        hasActiveCapture = { h.recording },
        startHardwareRecording = { h.recording = true; true },
        beginStopForSave = {
            if (!h.recording) null else {
                h.recording = false
                h.claims++
                PendingStopSession(job = null, file = audioFile, durationMs = 8_000L)
            }
        },
        awaitClip = { s -> RecordedAudioClip(s.file, s.durationMs) },
        releaseHardwareImmediate = { h.recording = false },
        stopAudioPlayback = {},
        currentSettings = { AppSettings(offlineMode = true, autoStopOnSilence = true) },
        processAudio = { _, _, _ ->
            h.plainProcessCalls++
            TranscriptionResult(
                rawTranscript = "Call mum, nudge her about Sunday",
                reminderTitle = "Call mum, nudge her about Sunday",
                scheduledDate = null,
                scheduledTime = null,
                hasExplicitDate = false,
                engineLabel = "Test",
                usedNetwork = false
            )
        },
        saveReminder = { file, durationMs, t, createdAt ->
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
        processKeywordStoppedAudio = { _, _, _ -> error("pause stops never strip the keyword") },
        confirmVoiceStopHaptic = { h.haptics++ },
        trimKeywordTail = { clip, cutMs -> h.trims += cutMs; clip.copy(durationMs = cutMs) },
        startSilenceStop = { onSilence -> h.silenceStarts++; h.onSilence = onSilence },
        stopSilenceStop = { h.silenceStops++ }
    )

    @Test
    fun startArmsSilenceStop() = runTest {
        val h = Harness()
        val c = coordinator(h)
        assertTrue(c.startRecording())
        assertEquals(1, h.silenceStarts)
        assertNotNull(h.onSilence)
    }

    @Test
    fun pauseFinishesLikeTheCrossKeepsTheWordsAndCutsTheSilentTail() = runTest {
        val h = Harness()
        val c = coordinator(h)
        c.startRecording()

        h.onSilence!!.invoke(4_000L)
        assertTrue("processing flips synchronously like ×", c.isProcessing.value)
        assertEquals(1, h.haptics)
        assertEquals(1, h.silenceStops)
        testScheduler.advanceUntilIdle()

        assertEquals(1, h.claims)
        assertEquals(listOf(4_000L + VoiceCaptureCoordinator.SILENCE_STOP_TAIL_MS), h.trims)
        assertEquals(1, h.plainProcessCalls)
        assertEquals("a pause never strips the word nudge", "Call mum, nudge her about Sunday", h.saved.single().title)
        assertEquals(4_600L, h.saved.single().audioDurationMs)
        assertEquals(CaptureStopSource.SILENCE, c.lastStopEvent.value?.source)
    }

    @Test
    fun buttonStopDisarmsAndALatePauseIsIgnored() = runTest {
        val h = Harness()
        val c = coordinator(h)
        c.startRecording()
        val late = h.onSilence!!

        assertNotNull(c.stopAndProcessRecording(CaptureStopSource.BUTTON))
        assertEquals(1, h.silenceStops)
        late.invoke(3_000L)
        assertNull(c.stopFromSilence(3_000L))
        testScheduler.advanceUntilIdle()

        assertEquals(1, h.claims)
        assertEquals(0, h.haptics)
        assertTrue("× stops are never trimmed", h.trims.isEmpty())
        assertEquals(CaptureStopSource.BUTTON, c.lastStopEvent.value?.source)
    }

    @Test
    fun releasingAnAbandonedRecordingDisarmsSilenceStop() = runTest {
        val h = Harness()
        val c = coordinator(h)
        c.startRecording()
        c.releaseMicrophoneIfAbandoned()
        assertEquals(1, h.silenceStops)
    }
}
