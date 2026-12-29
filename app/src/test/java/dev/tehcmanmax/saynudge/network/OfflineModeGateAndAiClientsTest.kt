package dev.tehcmanmax.saynudge.network

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import dev.tehcmanmax.saynudge.ai.ExtractionJsonHelper
import dev.tehcmanmax.saynudge.ai.GeminiFreeTranscriptionEngine
import dev.tehcmanmax.saynudge.ai.OpenAiCompatibleTranscriptionEngine
import dev.tehcmanmax.saynudge.ai.SpeechTranscriptionEngine
import dev.tehcmanmax.saynudge.ai.TranscriptionRouter
import dev.tehcmanmax.saynudge.calendar.CalendarSyncManager
import dev.tehcmanmax.saynudge.data.prefs.SettingsRepository
import dev.tehcmanmax.saynudge.domain.AiProviderType
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.TranscriptionResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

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
    fun offlineModeGateDefaultsFailClosedAndHydratesFromSettingsRepository() = runTest {
        val gate = OfflineModeGate()
        assertTrue("OfflineModeGate must fail closed before DataStore hydrates", gate.isOffline())

        val client = OkHttpClient.Builder()
            .addInterceptor(OfflineGuardInterceptor(gate))
            .build()
        server.enqueue(MockResponse().setBody("blocked before hydration"))

        try {
            client.newCall(Request.Builder().url(server.url("/early")).build()).execute()
            fail("Expected early outbound request to be blocked before hydration")
        } catch (_: OfflineModeBlockedException) {
            // Expected
        }
        assertEquals(0, server.requestCount)
        assertEquals(1, gate.blockedCount())

        val tempDir = Files.createTempDirectory("saynudge_prefs_test").toFile()
        val dsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val dataStore = PreferenceDataStoreFactory.create(
                scope = dsScope,
                produceFile = { File(tempDir, "settings.preferences_pb") }
            )
            val repo = SettingsRepository(dataStore, gate)

            // Default stored preference is offlineMode = false; hydrating opens the gate.
            val hydrated = repo.currentSettings()
            assertFalse(hydrated.offlineMode)
            assertFalse(gate.isOffline())

            // Turning Offline Mode on closes the gate immediately.
            repo.setOfflineMode(true)
            assertTrue(gate.isOffline())
            assertTrue(repo.currentSettings().offlineMode)
        } finally {
            dsScope.cancel()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun staleSettingsSnapshotCannotFlipOfflineModeGateOff() = runTest {
        val gate = OfflineModeGate(initialOffline = true)
        val client = OkHttpClient.Builder()
            .addInterceptor(OfflineGuardInterceptor(gate))
            .build()
        server.enqueue(MockResponse().setBody("should never be reached"))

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
        val staleOnlineSettings = AppSettings(
            offlineMode = false,
            aiProvider = AiProviderType.CUSTOM_OPENAI,
            customBaseUrl = server.url("/v1").toString(),
            customApiKey = "secret"
        )

        val result = router.processAudio(tempWav, staleOnlineSettings, now)
        assertFalse(result.usedNetwork)
        assertEquals("Offline Vosk", result.engineLabel)
        assertTrue("Router must never flip OfflineModeGate off", gate.isOffline())
        assertEquals(0, server.requestCount)

        val testResult = router.testOnlineProvider(staleOnlineSettings)
        assertTrue(testResult.isFailure)
        assertTrue("testOnlineProvider must never flip OfflineModeGate off", gate.isOffline())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun transcriptionRouterNeverHitsNetworkWhenOfflineModeIsOn() = runTest {
        val gate = OfflineModeGate(initialOffline = true)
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
    fun transcriptionRouterPropagatesCancellationWithoutOfflineFallback() = runBlocking {
        val gate = OfflineModeGate(initialOffline = false)
        val client = OkHttpClient.Builder()
            .addInterceptor(OfflineGuardInterceptor(gate))
            .build()

        // The server accepts the request and never answers, so only a real call cancel
        // can unblock the router.
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))

        val offlineFallbackInvocations = AtomicInteger(0)
        val fakeOffline = object : SpeechTranscriptionEngine {
            override suspend fun transcribeAndParse(
                audioFile: File,
                now: ZonedDateTime,
                resetTime: LocalTime
            ): TranscriptionResult {
                offlineFallbackInvocations.incrementAndGet()
                return TranscriptionResult(
                    rawTranscript = "fallback",
                    reminderTitle = "fallback",
                    scheduledDate = null,
                    scheduledTime = null,
                    hasExplicitDate = false,
                    engineLabel = "Offline",
                    usedNetwork = false
                )
            }
        }

        val router = TranscriptionRouter(client, gate, fakeOffline)
        val settings = AppSettings(
            offlineMode = false,
            aiProvider = AiProviderType.CUSTOM_OPENAI,
            customBaseUrl = server.url("/v1").toString(),
            customApiKey = "secret"
        )

        val sawCancellation = AtomicBoolean(false)
        val job = launch(Dispatchers.Default) {
            try {
                router.processAudio(tempWav, settings, now)
                fail("Expected CancellationException to propagate")
            } catch (ce: CancellationException) {
                sawCancellation.set(true)
                throw ce
            }
        }

        assertTrue("Expected outbound request to start", server.takeRequest(5, TimeUnit.SECONDS) != null)
        val start = System.nanoTime()
        job.cancelAndJoin()
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
        assertTrue("Cancel took $elapsedMs ms with the server stalled", elapsedMs < 500)
        assertTrue("Expected CancellationException to be propagated", sawCancellation.get())
        assertEquals("Cancelled transcription must not fall back to offline engine", 0, offlineFallbackInvocations.get())
    }

    @Test
    fun concurrentSettingsReadDoesNotReopenGateWhileSetOfflineModePersists() = runBlocking {
        val gate = OfflineModeGate(initialOffline = false)
        val writeEntered = CompletableDeferred<Unit>()
        val allowWriteFinish = CompletableDeferred<Unit>()
        val prefsFlow = MutableStateFlow<Preferences>(emptyPreferences())
        val slowDataStore = object : DataStore<Preferences> {
            override val data = prefsFlow
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                writeEntered.complete(Unit)
                allowWriteFinish.await()
                val updated = transform(prefsFlow.value)
                prefsFlow.value = updated
                return updated
            }
        }
        val repo = SettingsRepository(slowDataStore, gate)
        assertFalse(repo.currentSettings().offlineMode)
        assertFalse(gate.isOffline())

        val writeJob = launch(Dispatchers.Default) {
            repo.setOfflineMode(true)
        }
        writeEntered.await()
        assertTrue("Gate must close immediately when setOfflineMode(true) starts", gate.isOffline())

        // Concurrent reader sees the pre-edit false value in DataStore, but must not reopen the gate.
        assertFalse(repo.currentSettings().offlineMode)
        assertTrue("Concurrent settings read must not reopen OfflineModeGate during toggle", gate.isOffline())

        allowWriteFinish.complete(Unit)
        writeJob.join()
        assertTrue(repo.currentSettings().offlineMode)
        assertTrue(gate.isOffline())
    }

    @Test
    fun delayedStaleSettingsReadDoesNotReopenGateAfterSetOfflineModeCompletes() = runBlocking {
        val gate = OfflineModeGate(initialOffline = true)
        val stalePrefs = emptyPreferences()
        val staleFlowGate = CompletableDeferred<Unit>()
        val prefsFlow = MutableStateFlow<Preferences>(stalePrefs)
        val slowDataStore = object : DataStore<Preferences> {
            override val data = kotlinx.coroutines.flow.flow {
                emit(stalePrefs)
                staleFlowGate.await()
                emit(stalePrefs)
            }

            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                val updated = transform(prefsFlow.value)
                prefsFlow.value = updated
                return updated
            }
        }
        val repo = SettingsRepository(slowDataStore, gate)

        val collected = java.util.Collections.synchronizedList(mutableListOf<AppSettings>())
        val collector = launch(Dispatchers.Default) {
            repo.settingsFlow.collect { settings ->
                collected.add(settings)
            }
        }
        // Wait for initial hydration (offline = false).
        kotlinx.coroutines.withTimeout(5_000) {
            while (collected.isEmpty()) kotlinx.coroutines.delay(5)
        }
        assertFalse(gate.isOffline())

        // Toggle offline mode ON and complete persistence.
        repo.setOfflineMode(true)
        assertTrue(gate.isOffline())

        // Release a delayed stale emission carrying offline = false after persistence completed.
        staleFlowGate.complete(Unit)
        kotlinx.coroutines.withTimeout(5_000) {
            while (collected.size < 2) kotlinx.coroutines.delay(5)
        }
        collector.cancelAndJoin()

        assertTrue("Delayed stale emission must never reopen OfflineModeGate", gate.isOffline())
    }

    @Test
    fun failedDisableOfflineModePersistenceKeepsGateClosed() = runBlocking {
        val gate = OfflineModeGate(initialOffline = true)
        val offlinePrefs = emptyPreferences().toMutablePreferences().apply {
            this[androidx.datastore.preferences.core.booleanPreferencesKey("offline_mode")] = true
        }
        val failingDataStore = object : DataStore<Preferences> {
            override val data = MutableStateFlow<Preferences>(offlinePrefs)
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                throw java.io.IOException("Simulated disk full")
            }
        }
        val repo = SettingsRepository(failingDataStore, gate)

        assertTrue(repo.currentSettings().offlineMode)
        assertTrue(gate.isOffline())

        val failure = runCatching { repo.setOfflineMode(false) }.exceptionOrNull()
        assertTrue("Expected IOException from failing DataStore", failure is java.io.IOException)
        assertTrue(
            "OfflineModeGate must remain closed when disabling offline mode fails to persist",
            gate.isOffline()
        )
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
