package dev.tehcmanmax.saynudge.network

import dev.tehcmanmax.saynudge.ai.ExtractionJsonHelper
import dev.tehcmanmax.saynudge.ai.GeminiFreeTranscriptionEngine
import dev.tehcmanmax.saynudge.ai.OpenAiCompatibleTranscriptionEngine
import dev.tehcmanmax.saynudge.ai.SpeechTranscriptionEngine
import dev.tehcmanmax.saynudge.ai.TranscriptionRouter
import dev.tehcmanmax.saynudge.calendar.CalendarSyncManager
import dev.tehcmanmax.saynudge.domain.AiProviderType
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.TranscriptionResult
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class OfflineModeGateAndAiClientsTest {

    private lateinit var server: MockWebServer
    private lateinit var tempWav: File
    private val now = ZonedDateTime.of(2026, 12, 7, 14, 0, 0, 0, ZoneId.of("Europe/Zurich"))

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        tempWav = File.createTempFile("saynudge_test", ".wav").apply {
            writeBytes(ByteArray(64) { 1 })
        }
    }

    @After
    fun tearDown() {
        tempWav.delete()
        server.shutdown()
    }

    @Test
    fun offlineGuardInterceptorBlocksEveryOutboundRequest() {
        val gate = OfflineModeGate(initialOffline = true)
        val client = OkHttpClient.Builder()
            .addInterceptor(OfflineGuardInterceptor(gate))
            .build()

        server.enqueue(MockResponse().setBody("should never be reached"))

        try {
            client.newCall(Request.Builder().url(server.url("/test")).build()).execute()
            fail("Expected OfflineModeBlockedException when offline mode is enabled")
        } catch (_: OfflineModeBlockedException) {
            // Expected
        }

        assertEquals(0, server.requestCount)
        assertEquals(1, gate.blockedCount())
    }

    @Test
    fun groqEngineTranscribesAndExtractsStructuredDate() = runTest {
        val gate = OfflineModeGate(initialOffline = false)
        val client = OkHttpClient.Builder()
            .addInterceptor(OfflineGuardInterceptor(gate))
            .build()

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"text":"Remind me to submit tax forms on December 18 at 11:00"}""")
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "choices": [
                        {
                          "message": {
                            "role": "assistant",
                            "content": "{\"rawTranscript\":\"Remind me to submit tax forms on December 18 at 11:00\",\"reminderText\":\"Submit tax forms\",\"scheduledDate\":\"2026-12-18\",\"scheduledTime\":\"11:00\",\"hasExplicitDate\":true}"
                          }
                        }
                      ]
                    }
                    """.trimIndent()
                )
        )

        val engine = OpenAiCompatibleTranscriptionEngine(
            httpClient = client,
            baseUrl = server.url("/openai/v1").toString(),
            apiKey = "test_key"
        )

        val result = engine.transcribeAndParse(tempWav, now)
        assertEquals("Submit tax forms", result.reminderTitle)
        assertEquals(LocalDate.of(2026, 12, 18), result.scheduledDate)
        assertEquals(LocalTime.of(11, 0), result.scheduledTime)
        assertTrue(result.hasExplicitDate)
        assertTrue(result.usedNetwork)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun geminiEngineDiscoversModelsAndCascadesPast404() = runTest {
        val gate = OfflineModeGate(initialOffline = false)
        val client = OkHttpClient.Builder()
            .addInterceptor(OfflineGuardInterceptor(gate))
            .build()

        // 1. GET /v1beta/models returns two Flash models + an excluded embedding model
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "models": [
                        {"name": "models/text-embedding-004", "supportedGenerationMethods": ["embedContent"]},
                        {"name": "models/gemini-3.5-flash", "supportedGenerationMethods": ["generateContent"]},
                        {"name": "models/gemini-flash-latest", "supportedGenerationMethods": ["generateContent"]}
                      ]
                    }
                    """.trimIndent()
                )
        )
        // 2. First candidate returns HTTP 404 (deprecated/unentitled alias)
        server.enqueue(
            MockResponse()
                .setResponseCode(404)
                .setBody("""{"error":{"code":404,"message":"Model not found"}}""")
        )
        // 3. Second discovered candidate succeeds!
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "candidates": [
                        {
                          "content": {
                            "parts": [
                              {
                                "text": "{\"rawTranscript\":\"Water the plants tomorrow at 8am\",\"reminderText\":\"Water the plants\",\"scheduledDate\":\"2026-12-08\",\"scheduledTime\":\"08:00\",\"hasExplicitDate\":true}"
                              }
                            ]
                          }
                        }
                      ]
                    }
                    """.trimIndent()
                )
        )

        val engine = GeminiFreeTranscriptionEngine(
            httpClient = client,
            apiKey = "test_gemini_cascade_key",
            preferredModel = "gemini-deprecated-model",
            baseUrl = server.url("/v1beta").toString()
        )

        val result = engine.transcribeAndParse(tempWav, now)
        assertEquals("Water the plants", result.reminderTitle)
        assertEquals(LocalDate.of(2026, 12, 8), result.scheduledDate)
        assertEquals(LocalTime.of(8, 0), result.scheduledTime)
        assertTrue(result.hasExplicitDate)
        assertEquals("Gemini (gemini-3.5-flash)", result.engineLabel)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun geminiTestConnectionDetectsWorkingModel() = runTest {
        val gate = OfflineModeGate(initialOffline = false)
        val client = OkHttpClient.Builder()
            .addInterceptor(OfflineGuardInterceptor(gate))
            .build()

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "models": [
                        {"name": "models/gemini-2.5-flash", "supportedGenerationMethods": ["generateContent"]}
                      ]
                    }
                    """.trimIndent()
                )
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"candidates":[{"content":{"parts":[{"text":"OK"}]}}]}""")
        )

        val engine = GeminiFreeTranscriptionEngine(
            httpClient = client,
            apiKey = "test_gemini_probe_key",
            baseUrl = server.url("/v1beta").toString()
        )
        val probe = engine.testConnection()
        assertTrue(probe.isSuccess)
        assertEquals("gemini-2.5-flash", probe.getOrNull())
    }

    @Test
    fun transcriptionRouterNeverHitsNetworkWhenOfflineModeIsOn() = runTest {
        val gate = OfflineModeGate(initialOffline = false)
        val client = OkHttpClient.Builder()
            .addInterceptor(OfflineGuardInterceptor(gate))
            .build()

        val fakeOffline = object : SpeechTranscriptionEngine {
            override suspend fun transcribeAndParse(
                audioFile: File,
                now: ZonedDateTime,
                resetTime: LocalTime
            ) = TranscriptionResult(
                rawTranscript = "Buy coffee beans",
                reminderTitle = "Buy coffee beans",
                scheduledDate = null,
                scheduledTime = null,
                hasExplicitDate = false,
                engineLabel = "Offline Vosk",
                usedNetwork = false
            )
        }

        val router = TranscriptionRouter(client, gate, fakeOffline)
        val settings = AppSettings(
            offlineMode = true,
            aiProvider = AiProviderType.CUSTOM_OPENAI,
            customBaseUrl = server.url("/v1").toString(),
            customApiKey = "secret"
        )

        val result = router.processAudio(tempWav, settings, now)
        assertFalse(result.usedNetwork)
        assertEquals("Offline Vosk", result.engineLabel)
        assertEquals(0, server.requestCount)
        assertTrue(gate.isOffline())
    }

    @Test
    fun detectsDavx5AccountTypesAccurately() {
        assertTrue(CalendarSyncManager.isDavx5AccountType("bitfire.at.davdroid"))
        assertTrue(CalendarSyncManager.isDavx5AccountType("at.bitfire.davdroid.address_book"))
        assertTrue(CalendarSyncManager.isDavx5AccountType("org.example.caldav"))
        assertFalse(CalendarSyncManager.isDavx5AccountType("com.google"))
    }

    @Test
    fun extractionHelperCorrectsTimezoneShiftedLlmTimeForExplicitSpokenClockTime() {
        val shiftedJson =
            """{"rawTranscript":"Schedule a task today at 5 p.m. to ask how to set","reminderText":"Ask how to set","scheduledDate":"2026-12-07","scheduledTime":"18:00","hasExplicitDate":true}"""

        val result = ExtractionJsonHelper.parsePayloadToResult(
            jsonBody = shiftedJson,
            fallbackTranscript = null,
            now = now,
            engineLabel = "Gemini",
            usedNetwork = true
        )

        assertEquals(LocalDate.of(2026, 12, 7), result.scheduledDate)
        assertEquals(LocalTime.of(17, 0), result.scheduledTime)
        assertTrue(result.hasExplicitDate)
    }

    @Test
    fun extractionHelperParses12HourAndOffsetTimesAndPreservesRelativeLlmMath() {
        val twelveHourJson =
            """{"rawTranscript":"Erinnere mich heute um 17 Uhr","reminderText":"Erinnere mich","scheduledDate":"2026-12-07","scheduledTime":"5:00 PM","hasExplicitDate":true}"""
        val twelveHourResult = ExtractionJsonHelper.parsePayloadToResult(
            jsonBody = twelveHourJson,
            fallbackTranscript = null,
            now = now,
            engineLabel = "Groq",
            usedNetwork = true
        )
        assertEquals(LocalTime.of(17, 0), twelveHourResult.scheduledTime)

        val utcOffsetJson =
            """{"rawTranscript":"Erinnere mich heute um 17 Uhr","reminderText":"Erinnere mich","scheduledDate":"2026-12-07","scheduledTime":"16:00:00Z","hasExplicitDate":true}"""
        val utcOffsetResult = ExtractionJsonHelper.parsePayloadToResult(
            jsonBody = utcOffsetJson,
            fallbackTranscript = null,
            now = now,
            engineLabel = "Groq",
            usedNetwork = true
        )
        assertEquals(LocalTime.of(17, 0), utcOffsetResult.scheduledTime)

        val relativeAnchorJson =
            """{"rawTranscript":"Remind me 30 minutes before the 5 p.m. meeting","reminderText":"5 p.m. meeting","scheduledDate":"2026-12-07","scheduledTime":"16:30","hasExplicitDate":true}"""
        val relativeResult = ExtractionJsonHelper.parsePayloadToResult(
            jsonBody = relativeAnchorJson,
            fallbackTranscript = null,
            now = now,
            engineLabel = "Groq",
            usedNetwork = true
        )
        assertEquals(LocalTime.of(16, 30), relativeResult.scheduledTime)

        val prompt = ExtractionJsonHelper.buildExtractionPrompt(now)
        assertTrue(prompt.contains("NEVER convert to UTC or add/subtract any timezone offset"))
    }

    @Test
    fun extractionHelperOverridesDriftedLlmTimeForUnambiguous24hAndEuExpressions() {
        val cases = listOf(
            "Today at 17 remind me to call John" to LocalTime.of(17, 0),
            "Today at seventeen remind me to call John" to LocalTime.of(17, 0),
            "Call John today 17.00" to LocalTime.of(17, 0),
            "Call John today 17h30" to LocalTime.of(17, 30),
            "Call John at 17 hours" to LocalTime.of(17, 0),
            "Call John 1700" to LocalTime.of(17, 0),
            "Erinnere mich um 17 Uhr" to LocalTime.of(17, 0),
            "Call John seventeen o'clock" to LocalTime.of(17, 0)
        )

        cases.forEach { (transcript, expectedTime) ->
            val driftedJson =
                """{"rawTranscript":"$transcript","reminderText":"Call John","scheduledDate":"2026-12-07","scheduledTime":"16:00","hasExplicitDate":true}"""
            val result = ExtractionJsonHelper.parsePayloadToResult(
                jsonBody = driftedJson,
                fallbackTranscript = null,
                now = now,
                engineLabel = "Groq",
                usedNetwork = true
            )
            assertEquals("Expected exact spoken time override for: $transcript", expectedTime, result.scheduledTime)
        }
    }
}
