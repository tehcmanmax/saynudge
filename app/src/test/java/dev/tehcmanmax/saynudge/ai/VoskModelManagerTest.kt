package dev.tehcmanmax.saynudge.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class VoskModelManagerTest {

    private lateinit var server: MockWebServer
    private lateinit var filesDir: File
    private lateinit var cacheDir: File
    private lateinit var managerScope: CoroutineScope
    private lateinit var manager: VoskModelManager

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        filesDir = Files.createTempDirectory("vosk_files").toFile()
        cacheDir = Files.createTempDirectory("vosk_cache").toFile()
        managerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        manager = VoskModelManager(
            filesDirProvider = { filesDir },
            cacheDirProvider = { cacheDir },
            httpClient = OkHttpClient.Builder().build(),
            scope = managerScope,
            sherpaEngine = SherpaOnnxRecognizerEngine(assets = null)
        )
    }

    @After
    fun tearDown() {
        managerScope.cancel()
        server.shutdown()
        filesDir.deleteRecursively()
        cacheDir.deleteRecursively()
    }

    private fun buildTarBz2(entries: Map<String, ByteArray>): ByteArray {
        val tarOut = ByteArrayOutputStream()
        for ((name, bytes) in entries) {
            val header = ByteArray(512)
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            System.arraycopy(nameBytes, 0, header, 0, nameBytes.size)
            "0000644\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 100)
            "0000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 108)
            "0000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 116)
            String.format("%011o\u0000", bytes.size).toByteArray(Charsets.US_ASCII).copyInto(header, 124)
            "00000000000\u0000".toByteArray(Charsets.US_ASCII).copyInto(header, 136)
            for (i in 148 until 156) header[i] = ' '.code.toByte()
            header[156] = '0'.code.toByte()
            "ustar\u000000".toByteArray(Charsets.US_ASCII).copyInto(header, 257)
            val checksum = header.sumOf { it.toInt() and 0xFF }
            String.format("%06o\u0000 ", checksum).toByteArray(Charsets.US_ASCII).copyInto(header, 148)

            tarOut.write(header)
            tarOut.write(bytes)
            val rem = bytes.size % 512
            if (rem != 0) tarOut.write(ByteArray(512 - rem))
        }
        tarOut.write(ByteArray(1024))

        val bzOut = ByteArrayOutputStream()
        BZip2CompressorOutputStream(bzOut).use { it.write(tarOut.toByteArray()) }
        return bzOut.toByteArray()
    }

    @Test
    fun concurrentDownloadIsRejectedByAtomicSingleFlightGuard() = runBlocking {
        val archiveBytes = buildTarBz2(
            mapOf(
                "model-root/tokens.txt" to "a 1\n".toByteArray(),
                "model-root/model.onnx" to "weights".toByteArray()
            )
        )
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                firstStarted.countDown()
                releaseFirst.await(5, TimeUnit.SECONDS)
                return MockResponse()
                    .setResponseCode(200)
                    .setBody(Buffer().write(archiveBytes))
            }
        }

        val targetDir = File(filesDir, "${VoskModelManager.SHERPA_MODELS_DIR}/test-model")

        val first = async(Dispatchers.Default) {
            manager.downloadAndExtract(
                modelId = "test-model",
                downloadUrl = server.url("/model.tar.bz2").toString(),
                targetDir = targetDir,
                validateExtractedDir = { dir -> File(dir, "tokens.txt").exists() },
                invalidArchiveMessage = "invalid",
                onInstalled = {}
            )
        }

        try {
            assertTrue("Expected first download request to start", firstStarted.await(5, TimeUnit.SECONDS))

            val secondResult = manager.downloadAndExtract(
                modelId = "other-model",
                downloadUrl = server.url("/other.tar.bz2").toString(),
                targetDir = File(filesDir, "${VoskModelManager.SHERPA_MODELS_DIR}/other-model"),
                validateExtractedDir = { true },
                invalidArchiveMessage = "invalid",
                onInstalled = {}
            )

            assertTrue("Second concurrent download must fail", secondResult.isFailure)
            assertTrue(
                secondResult.exceptionOrNull()?.message?.contains("in progress", ignoreCase = true) == true
            )
            assertEquals("Only the first download should hit the server", 1, server.requestCount)
        } finally {
            releaseFirst.countDown()
        }

        val firstResult = first.await()
        assertTrue("First download should succeed: ${firstResult.exceptionOrNull()}", firstResult.isSuccess)
        assertTrue(File(targetDir, "tokens.txt").exists())
        assertEquals("weights", File(targetDir, "model.onnx").readText())
        assertNull(manager.downloadState.value.downloadingModelId)
        assertNull(manager.downloadState.value.errorMessage)
    }

    @Test
    fun failedOrInvalidDownloadPreservesExistingInstalledModel() = runBlocking {
        val targetDir = File(filesDir, "${VoskModelManager.SHERPA_MODELS_DIR}/existing-model").apply {
            mkdirs()
        }
        File(targetDir, "tokens.txt").writeText("existing-tokens")
        File(targetDir, "model.onnx").writeText("existing-weights")

        // 1. HTTP 500 failure must leave existing model intact
        server.enqueue(MockResponse().setResponseCode(500).setBody("server error"))
        val httpFail = manager.downloadAndExtract(
            modelId = "existing-model",
            downloadUrl = server.url("/fail.tar.bz2").toString(),
            targetDir = targetDir,
            validateExtractedDir = { true },
            invalidArchiveMessage = "invalid",
            onInstalled = {}
        )
        assertTrue(httpFail.isFailure)
        assertEquals("existing-tokens", File(targetDir, "tokens.txt").readText())
        assertEquals("existing-weights", File(targetDir, "model.onnx").readText())

        // 2. Valid tar.bz2 that fails model validation must also leave existing model intact
        val invalidArchive = buildTarBz2(mapOf("model-root/readme.txt" to "not a model".toByteArray()))
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(invalidArchive)))
        val validationFail = manager.downloadAndExtract(
            modelId = "existing-model",
            downloadUrl = server.url("/invalid.tar.bz2").toString(),
            targetDir = targetDir,
            validateExtractedDir = { dir -> File(dir, "tokens.txt").exists() },
            invalidArchiveMessage = "invalid model archive",
            onInstalled = {}
        )
        assertTrue(validationFail.isFailure)
        assertEquals("existing-tokens", File(targetDir, "tokens.txt").readText())
        assertEquals("existing-weights", File(targetDir, "model.onnx").readText())
    }

    @Test
    fun cancelledDownloadResetsStatePropagatesCancellationAndPreservesExistingModel() = runBlocking {
        val targetDir = File(filesDir, "${VoskModelManager.SHERPA_MODELS_DIR}/cancel-model").apply {
            mkdirs()
        }
        File(targetDir, "tokens.txt").writeText("keep-me")

        val requestStarted = CountDownLatch(1)
        val releaseServer = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requestStarted.countDown()
                releaseServer.await(5, TimeUnit.SECONDS)
                return MockResponse().setResponseCode(200).setBody("too late")
            }
        }

        val sawCancellation = AtomicBoolean(false)
        val job = launch(Dispatchers.Default) {
            try {
                manager.downloadAndExtract(
                    modelId = "cancel-model",
                    downloadUrl = server.url("/slow.tar.bz2").toString(),
                    targetDir = targetDir,
                    validateExtractedDir = { true },
                    invalidArchiveMessage = "invalid",
                    onInstalled = {}
                )
                fail("Expected CancellationException on cancel")
            } catch (ce: CancellationException) {
                sawCancellation.set(true)
                throw ce
            }
        }

        try {
            assertTrue("Expected download request to start", requestStarted.await(5, TimeUnit.SECONDS))
            job.cancelAndJoin()
            assertTrue("Expected CancellationException to propagate", sawCancellation.get())
            assertEquals(OfflineModelDownloadState(), manager.downloadState.value)
            assertEquals("keep-me", File(targetDir, "tokens.txt").readText())
        } finally {
            releaseServer.countDown()
        }
    }
}
