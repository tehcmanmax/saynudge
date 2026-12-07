package dev.tehcmanmax.saynudge.network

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
    fun geminiEngineExtractsSinglePassMultimodalJson() = runTest {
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
            apiKey = "test_gemini_key",
            baseUrl = server.url("/v1beta").toString()
        )

        val result = engine.transcribeAndParse(tempWav, now)
        assertEquals("Water the plants", result.reminderTitle)
        assertEquals(LocalDate.of(2026, 12, 8), result.scheduledDate)
        assertEquals(LocalTime.of(8, 0), result.scheduledTime)
        assertTrue(result.hasExplicitDate)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun transcriptionRouterNeverHitsNetworkWhenOfflineModeIsOn() = runTest {
        val gate = OfflineModeGate(initialOffline = false)
        val client = OkHttpClient.Builder()
            .addInterceptor(OfflineGuardInterceptor(gate))
            .build()

        val fakeOffline = object : SpeechTranscriptionEngine {
            override suspend fun transcribeAndParse(audioFile: File, now: ZonedDateTime) =
                TranscriptionResult(
                    rawTranscript = "Buy coffee beans",
                    reminderTitle = "Buy coffee beans",
                    scheduledDate = null,
                    scheduledTime = null,
                    hasExplicitDate = false,
                    engineLabel = "On-Device Offline",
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
        assertEquals("On-Device Offline", result.engineLabel)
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
}
