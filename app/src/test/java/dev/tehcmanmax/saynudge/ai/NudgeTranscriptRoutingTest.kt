package dev.tehcmanmax.saynudge.ai

import dev.tehcmanmax.saynudge.domain.AiProviderType
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.TranscriptionResult
import dev.tehcmanmax.saynudge.domain.stripTrailingNudge
import dev.tehcmanmax.saynudge.network.OfflineGuardInterceptor
import dev.tehcmanmax.saynudge.network.OfflineModeGate
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Spec 008 REQ-07: the keyword is removed before title/date extraction, only for voice stops. */
class NudgeTranscriptRoutingTest {

    private val now = ZonedDateTime.of(2026, 12, 9, 9, 0, 0, 0, ZoneId.of("Europe/Zurich"))
    private lateinit var server: MockWebServer
    private lateinit var tempWav: File

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        tempWav = File.createTempFile("saynudge_nudge_route", ".wav").apply {
            writeBytes(ByteArray(64) { 1 })
        }
    }

    @After
    fun tearDown() {
        tempWav.delete()
        server.shutdown()
    }

    private fun client(gate: OfflineModeGate) =
        OkHttpClient.Builder().addInterceptor(OfflineGuardInterceptor(gate)).build()

    private fun enqueueWhisperAndLlm(transcript: String) {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"text":"$transcript"}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"choices":[{"message":{"role":"assistant","content":"{\"reminderText\":\"Buy milk\",\"scheduledDate\":null,\"scheduledTime\":null,\"hasExplicitDate\":false}"}}]}"""
            )
        )
    }

    @Test
    fun openAiEngineSendsStrippedTranscriptToExtraction() = runTest {
        enqueueWhisperAndLlm("Buy milk tomorrow at five. Nudge.")
        val engine = OpenAiCompatibleTranscriptionEngine(
            httpClient = client(OfflineModeGate(initialOffline = false)),
            baseUrl = server.url("/v1").toString(),
            apiKey = "k"
        )

        val result = engine.transcribeAndParse(tempWav, now, LocalTime.of(4, 0), ::stripTrailingNudge)

        server.takeRequest() // whisper upload
        val extractionBody = server.takeRequest().body.readUtf8()
        assertTrue(extractionBody.contains("Buy milk tomorrow at five."))
        assertFalse(extractionBody.contains("Nudge"))
        assertEquals("Buy milk tomorrow at five.", result.rawTranscript)
        assertEquals("Buy milk", result.reminderTitle)
    }

    @Test
    fun openAiEngineKeepsKeywordWithoutCleaner() = runTest {
        enqueueWhisperAndLlm("Buy milk. Nudge.")
        val engine = OpenAiCompatibleTranscriptionEngine(
            httpClient = client(OfflineModeGate(initialOffline = false)),
            baseUrl = server.url("/v1").toString(),
            apiKey = "k"
        )
        val result = engine.transcribeAndParse(tempWav, now)
        assertEquals("Buy milk. Nudge.", result.rawTranscript)
    }

    @Test
    fun openAiEngineKeywordOnlyTranscriptBehavesLikeEmptyRecording() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"text":"Nudge."}"""))
        val engine = OpenAiCompatibleTranscriptionEngine(
            httpClient = client(OfflineModeGate(initialOffline = false)),
            baseUrl = server.url("/v1").toString(),
            apiKey = "k"
        )
        val result = engine.transcribeAndParse(tempWav, now, LocalTime.of(4, 0), ::stripTrailingNudge)
        assertEquals("", result.rawTranscript)
        assertEquals("Voice reminder", result.reminderTitle)
        assertEquals("No speech was detected in the recording.", result.warningMessage)
        assertEquals(1, server.requestCount) // no extraction call for an empty transcript
    }

    @Test
    fun routerStripsOnlyWhenRequested() = runTest {
        val gate = OfflineModeGate(initialOffline = true)
        val fakeOffline = object : SpeechTranscriptionEngine {
            override suspend fun transcribeAndParse(
                audioFile: File,
                now: ZonedDateTime,
                resetTime: LocalTime
            ) = TranscriptionResult(
                rawTranscript = "call mom nudge",
                reminderTitle = "call mom nudge",
                scheduledDate = null,
                scheduledTime = null,
                hasExplicitDate = false,
                engineLabel = "Offline",
                usedNetwork = false
            )
        }
        val router = TranscriptionRouter(client(gate), gate, fakeOffline)
        val settings = AppSettings(offlineMode = true, aiProvider = AiProviderType.OFFLINE_ONLY)

        val voice = router.processAudio(tempWav, settings, now, stripTrailingKeyword = true)
        assertEquals("call mom", voice.rawTranscript)
        assertEquals("call mom", voice.reminderTitle)

        val button = router.processAudio(tempWav, settings, now)
        assertEquals("call mom nudge", button.rawTranscript)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun singlePassExtractionCleansPayloadBeforeDateFallback() {
        val json = """{"rawTranscript":"Water the plants tonight. Nudge.","reminderText":"Water the plants nudge","scheduledDate":null,"scheduledTime":null,"hasExplicitDate":false}"""
        val result = ExtractionJsonHelper.parsePayloadToResult(
            jsonBody = json,
            fallbackTranscript = null,
            now = now,
            engineLabel = "Gemini",
            usedNetwork = true,
            transcriptCleaner = ::stripTrailingNudge
        )
        assertEquals("Water the plants tonight.", result.rawTranscript)
        assertEquals("Water the plants", result.reminderTitle)
    }

    @Test
    fun singlePassPromptMentionsStopWordOnlyForVoiceStops() {
        val voice = ExtractionJsonHelper.buildExtractionPrompt(now, endsWithStopKeyword = true)
        val plain = ExtractionJsonHelper.buildExtractionPrompt(now)
        assertTrue(voice.contains("\"nudge\""))
        assertFalse(plain.contains("nudge"))
    }
}
