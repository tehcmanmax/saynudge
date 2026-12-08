package dev.tehcmanmax.saynudge.ui

import dev.tehcmanmax.saynudge.ai.SpeechTranscriptionEngine
import dev.tehcmanmax.saynudge.ai.TranscriptionRouter
import dev.tehcmanmax.saynudge.audio.PendingStopSession
import dev.tehcmanmax.saynudge.audio.RecordedAudioClip
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.AiProviderType
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.TranscriptionResult
import dev.tehcmanmax.saynudge.domain.VoiceEditApplyResult
import dev.tehcmanmax.saynudge.domain.VoiceEditDraft
import dev.tehcmanmax.saynudge.domain.VoiceEditTarget
import dev.tehcmanmax.saynudge.network.OfflineGuardInterceptor
import dev.tehcmanmax.saynudge.network.OfflineModeGate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceEditCoordinatorTest {

    private val fixedNow = ZonedDateTime.of(2026, 12, 7, 15, 0, 0, 0, ZoneId.of("Europe/Zurich"))

    @Test
    fun recordsToTempFileAppliesParsedFieldDeletesTempFileAndPreservesOriginalAudio() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val originalAudio = File.createTempFile("saynudge_original_reminder", ".wav").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4))
        }
        val tempAudio = File.createTempFile("saynudge_voice_edit_tmp", ".wav").apply {
            writeBytes(byteArrayOf(9, 8, 7, 6))
        }

        try {
            var activeFile: File? = null
            var applied: VoiceEditApplyResult? = null
            val clipGate = CompletableDeferred<Unit>()

            val coordinator = VoiceEditCoordinator(
                scope = scope,
                isMainCaptureBusy = { false },
                createTempAudioFile = { tempAudio },
                startHardwareRecording = { file ->
                    activeFile = file
                    true
                },
                beginStopForSave = {
                    val f = activeFile ?: return@VoiceEditCoordinator null
                    activeFile = null
                    PendingStopSession(job = null, file = f, durationMs = 1_100L)
                },
                awaitClip = { session ->
                    clipGate.await()
                    RecordedAudioClip(session.file, session.durationMs)
                },
                releaseHardwareImmediate = {},
                stopAudioPlayback = {},
                currentSettings = { AppSettings(offlineMode = true) },
                processAudio = { file, _, _ ->
                    assertEquals("Voice edit must transcribe temp file, never original", tempAudio, file)
                    TranscriptionResult(
                        rawTranscript = "at seventeen",
                        reminderTitle = "At seventeen",
                        scheduledDate = null,
                        scheduledTime = LocalTime.of(17, 0),
                        hasExplicitDate = false,
                        engineLabel = "Offline",
                        usedNetwork = false
                    )
                },
                nowProvider = { fixedNow }
            )

            val draft = VoiceEditDraft("Call John", "2026-12-07", "09:00")
            coordinator.toggleRecording(VoiceEditTarget.TIME, draft) { applied = it }

            assertEquals(VoiceEditPhase.RECORDING, coordinator.state.value.phase)
            assertEquals(VoiceEditTarget.TIME, coordinator.state.value.activeTarget)
            assertTrue(coordinator.isActive())

            // Tapping another field while recording must not overlap or switch targets
            coordinator.toggleRecording(VoiceEditTarget.DATE, draft) { applied = it }
            assertEquals(VoiceEditTarget.TIME, coordinator.state.value.activeTarget)

            // Tapping the active field stops recording and transitions to TRANSCRIBING
            coordinator.toggleRecording(VoiceEditTarget.TIME, draft) { applied = it }
            assertEquals(VoiceEditPhase.TRANSCRIBING, coordinator.state.value.phase)

            clipGate.complete(Unit)
            testScheduler.advanceUntilIdle()

            assertEquals(VoiceEditPhase.IDLE, coordinator.state.value.phase)
            assertNull(coordinator.state.value.activeTarget)
            val appliedResult = applied
            assertNotNull(appliedResult)
            assertEquals("17:00", appliedResult!!.draft.timeInput)
            assertEquals("Call John", appliedResult.draft.title)
            assertFalse("Temp audio file must be deleted after transcription", tempAudio.exists())
            assertTrue("Original reminder audio file must remain untouched", originalAudio.exists())
            assertEquals(4L, originalAudio.length())
        } finally {
            originalAudio.delete()
            tempAudio.delete()
        }
    }

    @Test
    fun cancelDuringRecordingAndTranscribingReleasesMicDeletesTempFileAndIgnoresStaleResult() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val temp1 = File.createTempFile("saynudge_cancel_rec", ".wav").apply { writeBytes(ByteArray(32)) }
        val temp2 = File.createTempFile("saynudge_cancel_tx", ".wav").apply { writeBytes(ByteArray(32)) }

        try {
            var releaseCalls = 0
            var activeFile: File? = null
            var attempt = 0
            val transcribeGate = CompletableDeferred<Unit>()
            var appliedCount = 0

            val coordinator = VoiceEditCoordinator(
                scope = scope,
                isMainCaptureBusy = { false },
                createTempAudioFile = { if (attempt == 0) temp1 else temp2 },
                startHardwareRecording = { file ->
                    activeFile = file
                    true
                },
                beginStopForSave = {
                    val f = activeFile ?: return@VoiceEditCoordinator null
                    activeFile = null
                    PendingStopSession(job = null, file = f, durationMs = 1_000L)
                },
                awaitClip = { session -> RecordedAudioClip(session.file, session.durationMs) },
                releaseHardwareImmediate = {
                    releaseCalls++
                    activeFile = null
                },
                stopAudioPlayback = {},
                currentSettings = { AppSettings(offlineMode = true) },
                processAudio = { _, _, _ ->
                    transcribeGate.await()
                    TranscriptionResult(
                        rawTranscript = "Stale edit",
                        reminderTitle = "Stale edit",
                        scheduledDate = null,
                        scheduledTime = null,
                        hasExplicitDate = false,
                        engineLabel = "Offline",
                        usedNetwork = false
                    )
                },
                nowProvider = { fixedNow }
            )

            val draft = VoiceEditDraft("Original task", "", "")

            // Case 1: cancel mid-recording
            coordinator.toggleRecording(VoiceEditTarget.TASK, draft) { appliedCount++ }
            assertEquals(VoiceEditPhase.RECORDING, coordinator.state.value.phase)
            coordinator.cancel()

            assertEquals(VoiceEditPhase.IDLE, coordinator.state.value.phase)
            assertEquals(1, releaseCalls)
            assertFalse("Temp recording file must be deleted on cancel", temp1.exists())

            // Case 2: cancel mid-transcription
            attempt = 1
            coordinator.toggleRecording(VoiceEditTarget.TASK, draft) { appliedCount++ }
            coordinator.toggleRecording(VoiceEditTarget.TASK, draft) { appliedCount++ }
            assertEquals(VoiceEditPhase.TRANSCRIBING, coordinator.state.value.phase)

            coordinator.cancel()
            transcribeGate.complete(Unit)
            testScheduler.advanceUntilIdle()

            assertEquals(VoiceEditPhase.IDLE, coordinator.state.value.phase)
            assertEquals("Stale transcription must never apply after cancel", 0, appliedCount)
            assertFalse("Temp transcription file must be deleted on cancel", temp2.exists())
        } finally {
            temp1.delete()
            temp2.delete()
        }
    }

    @Test
    fun hardwareCaptureTriggerIsBlockedWhileVoiceEditIsActiveAndLastCapturedUntouched() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        var mainCaptureStartCalls = 0
        var voiceEditBusy = true

        val captureCoordinator = VoiceCaptureCoordinator(
            appScope = scope,
            isRecordingNow = { false },
            hasActiveCapture = { false },
            startHardwareRecording = {
                mainCaptureStartCalls++
                true
            },
            beginStopForSave = { null },
            awaitClip = { null },
            releaseHardwareImmediate = {},
            stopAudioPlayback = {},
            currentSettings = { AppSettings(offlineMode = true) },
            processAudio = { _, _, _ -> error("Should not run") },
            saveReminder = { _, _, _, _ ->
                ReminderEntity(
                    id = 1L,
                    title = "Never",
                    rawTranscript = "",
                    audioFilePath = "",
                    audioDurationMs = 0L,
                    createdAtMillis = 0L,
                    expiresAtMillis = 0L
                )
            },
            isVoiceEditActive = { voiceEditBusy }
        )

        captureCoordinator.toggleRecordingFromHardwareTrigger()
        assertFalse(captureCoordinator.startRecording())
        assertEquals(0, mainCaptureStartCalls)
        assertNull(captureCoordinator.lastCaptured.value)

        // Once voice edit finishes, hardware capture works normally again
        voiceEditBusy = false
        assertTrue(captureCoordinator.startRecording())
        assertEquals(1, mainCaptureStartCalls)
    }

    @Test
    fun voiceEditHonorsOfflineModeWithZeroOutboundNetworkBytes() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val server = MockWebServer()
        server.start()
        val tempAudio = File.createTempFile("saynudge_offline_edit", ".wav").apply {
            writeBytes(ByteArray(64) { 1 })
        }

        try {
            server.enqueue(MockResponse().setBody("should never be hit"))
            val gate = OfflineModeGate(initialOffline = false)
            val httpClient = OkHttpClient.Builder()
                .addInterceptor(OfflineGuardInterceptor(gate))
                .build()
            val fakeOfflineEngine = object : SpeechTranscriptionEngine {
                override suspend fun transcribeAndParse(
                    audioFile: File,
                    now: ZonedDateTime,
                    resetTime: LocalTime
                ) = TranscriptionResult(
                    rawTranscript = "tomorrow at 17",
                    reminderTitle = "Tomorrow at 17",
                    scheduledDate = now.toLocalDate().plusDays(1),
                    scheduledTime = LocalTime.of(17, 0),
                    hasExplicitDate = true,
                    engineLabel = "Offline Sherpa",
                    usedNetwork = false
                )
            }
            val router = TranscriptionRouter(httpClient, gate, fakeOfflineEngine)
            val offlineSettings = AppSettings(
                offlineMode = true,
                aiProvider = AiProviderType.CUSTOM_OPENAI,
                customBaseUrl = server.url("/v1").toString(),
                customApiKey = "secret"
            )

            var activeFile: File? = null
            var applied: VoiceEditApplyResult? = null
            val coordinator = VoiceEditCoordinator(
                scope = scope,
                isMainCaptureBusy = { false },
                createTempAudioFile = { tempAudio },
                startHardwareRecording = { file -> activeFile = file; true },
                beginStopForSave = {
                    val f = activeFile ?: return@VoiceEditCoordinator null
                    activeFile = null
                    PendingStopSession(job = null, file = f, durationMs = 1_000L)
                },
                awaitClip = { session -> RecordedAudioClip(session.file, session.durationMs) },
                releaseHardwareImmediate = {},
                stopAudioPlayback = {},
                currentSettings = { offlineSettings },
                processAudio = { file, settings, now -> router.processAudio(file, settings, now) },
                nowProvider = { fixedNow }
            )

            val draft = VoiceEditDraft("Call dentist", "", "")
            coordinator.toggleRecording(VoiceEditTarget.ALL, draft) { applied = it }
            coordinator.toggleRecording(VoiceEditTarget.ALL, draft) { applied = it }
            testScheduler.advanceUntilIdle()

            assertEquals("Zero network requests allowed in Offline Mode", 0, server.requestCount)
            assertTrue(gate.isOffline())
            val appliedResult = applied
            assertNotNull(appliedResult)
            assertEquals("2026-12-08", appliedResult!!.draft.dateInput)
            assertEquals("17:00", appliedResult.draft.timeInput)
            assertFalse("Temp audio must be deleted after offline transcription", tempAudio.exists())
        } finally {
            tempAudio.delete()
            server.shutdown()
        }
    }
}
