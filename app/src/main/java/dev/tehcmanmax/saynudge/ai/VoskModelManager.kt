package dev.tehcmanmax.saynudge.ai

import android.content.Context
import androidx.compose.runtime.Immutable
import dev.tehcmanmax.saynudge.domain.OfflineModelOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

@Immutable
data class OfflineModelDownloadState(
    val downloadingModelId: String? = null,
    val progressPercent: Int = 0,
    val errorMessage: String? = null
)

data class LocalSttResult(
    val transcript: String,
    val engineLabel: String
)

/**
 * Manages downloadable local neural speech models (Moonshine v2, NVIDIA Parakeet, OpenAI Whisper,
 * and SenseVoice) stored privately under `filesDir/sherpa_models/<id>`.
 *
 * Automatically unloads native ONNX recognizer memory after 20s of idle time so Saynudge holds
 * zero native STT RAM when not transcribing.
 */
class VoskModelManager internal constructor(
    private val filesDirProvider: () -> File,
    private val cacheDirProvider: () -> File,
    private val httpClient: OkHttpClient,
    private val scope: CoroutineScope,
    private val sherpaEngine: SherpaOnnxRecognizerEngine
) {
    constructor(
        context: Context,
        httpClient: OkHttpClient,
        scope: CoroutineScope
    ) : this(
        filesDirProvider = { context.filesDir },
        cacheDirProvider = { context.cacheDir },
        httpClient = httpClient,
        scope = scope,
        sherpaEngine = SherpaOnnxRecognizerEngine(context.assets)
    )

    companion object {
        private const val WAV_HEADER_BYTES = 44
        private const val IDLE_UNLOAD_MS = 20_000L

        /** `filesDir/<dir>` holding downloaded offline speech models (and v0.3.0's keyword model). */
        const val SHERPA_MODELS_DIR = "sherpa_models"
    }

    private val sherpaRoot: File
        get() = File(filesDirProvider(), SHERPA_MODELS_DIR).apply { mkdirs() }

    private val downloadInFlight = AtomicBoolean(false)

    private val _downloadState = MutableStateFlow(OfflineModelDownloadState())
    val downloadState: StateFlow<OfflineModelDownloadState> = _downloadState.asStateFlow()

    private val _installedModelIds = MutableStateFlow<Set<String>>(emptySet())
    val installedModelIds: StateFlow<Set<String>> = _installedModelIds.asStateFlow()

    @Volatile
    private var unloadJob: Job? = null

    init {
        scope.launch(Dispatchers.IO) {
            refreshInstalledModels()
        }
    }

    fun refreshInstalledModels(): Set<String> {
        val installed = OfflineModelOption.entries
            .filter { isModelInstalled(it) }
            .map { it.id }
            .toSet()
        _installedModelIds.value = installed
        return installed
    }

    fun isModelInstalled(option: OfflineModelOption): Boolean {
        val dir = modelDirectory(option)
        return sherpaEngine.isValidModelDirectory(dir, option.architecture)
    }

    fun modelDirectory(option: OfflineModelOption): File = File(sherpaRoot, option.id)

    fun releaseCachedModel() {
        unloadJob?.cancel()
        unloadJob = null
        sherpaEngine.releaseCachedRecognizer()
    }

    suspend fun downloadModel(option: OfflineModelOption): Result<Unit> = downloadAndExtract(
        modelId = option.id,
        downloadUrl = option.downloadUrl,
        targetDir = modelDirectory(option),
        validateExtractedDir = { dir -> sherpaEngine.isValidModelDirectory(dir, option.architecture) },
        invalidArchiveMessage = "Downloaded archive did not contain a valid offline speech model.",
        onInstalled = { refreshInstalledModels() }
    )

    internal suspend fun downloadAndExtract(
        modelId: String,
        downloadUrl: String,
        targetDir: File,
        validateExtractedDir: (File) -> Boolean,
        invalidArchiveMessage: String,
        onInstalled: () -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!downloadInFlight.compareAndSet(false, true)) {
            return@withContext Result.failure(IOException("Another offline model download is in progress."))
        }

        val tempArchive = File(cacheDirProvider(), "$modelId.tar.bz2.part")
        val parentDir = (targetDir.parentFile ?: sherpaRoot).apply { mkdirs() }
        val stagingDir = File(parentDir, ".${targetDir.name}.staging.${UUID.randomUUID()}")
        val backupDir = File(parentDir, ".${targetDir.name}.backup.${UUID.randomUUID()}")

        try {
            currentCoroutineContext().ensureActive()
            _downloadState.value = OfflineModelDownloadState(
                downloadingModelId = modelId,
                progressPercent = 1
            )

            val request = Request.Builder().url(downloadUrl).get().build()
            val call = httpClient.newCall(request)
            val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
                if (cause is CancellationException) {
                    call.cancel()
                }
            }
            try {
                currentCoroutineContext().ensureActive()
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("Download failed (HTTP ${response.code})")
                    }
                    val body = response.body ?: throw IOException("Empty download body")
                    val totalBytes = body.contentLength()
                    var downloaded = 0L

                    FileOutputStream(tempArchive).use { output ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(32_768)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer)
                                if (read <= 0) break
                                output.write(buffer, 0, read)
                                downloaded += read
                                if (totalBytes > 0L) {
                                    val pct = ((downloaded * 85L) / totalBytes).toInt().coerceIn(1, 85)
                                    if (pct != _downloadState.value.progressPercent) {
                                        _downloadState.value = OfflineModelDownloadState(
                                            downloadingModelId = modelId,
                                            progressPercent = pct
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } finally {
                cancelHandle?.dispose()
            }

            currentCoroutineContext().ensureActive()
            _downloadState.value = OfflineModelDownloadState(
                downloadingModelId = modelId,
                progressPercent = 90
            )

            stagingDir.mkdirs()
            extractTarBz2(tempArchive, stagingDir)
            currentCoroutineContext().ensureActive()

            if (!validateExtractedDir(stagingDir)) {
                throw IOException(invalidArchiveMessage)
            }

            currentCoroutineContext().ensureActive()
            sherpaEngine.releaseIfModelMatches(modelId)
            swapStagingIntoTarget(
                stagingDir = stagingDir,
                targetDir = targetDir,
                backupDir = backupDir
            )

            onInstalled()
            _downloadState.value = OfflineModelDownloadState()
            Result.success(Unit)
        } catch (ce: CancellationException) {
            _downloadState.value = OfflineModelDownloadState()
            throw ce
        } catch (error: Exception) {
            if (!currentCoroutineContext().isActive) {
                _downloadState.value = OfflineModelDownloadState()
                currentCoroutineContext().ensureActive()
            }
            _downloadState.value = OfflineModelDownloadState(
                errorMessage = error.message ?: "Offline model download failed"
            )
            Result.failure(error)
        } finally {
            runCatching { tempArchive.delete() }
            runCatching { if (stagingDir.exists()) stagingDir.deleteRecursively() }
            downloadInFlight.set(false)
        }
    }

    private fun swapStagingIntoTarget(stagingDir: File, targetDir: File, backupDir: File) {
        val hadExisting = targetDir.exists()
        if (hadExisting && !targetDir.renameTo(backupDir)) {
            throw IOException("Could not prepare existing model directory for update.")
        }
        if (!stagingDir.renameTo(targetDir)) {
            val restored = !hadExisting || !backupDir.exists() || backupDir.renameTo(targetDir)
            if (!restored) {
                throw IOException("Could not move extracted model into place or restore previous model.")
            }
            throw IOException("Could not move extracted model into place.")
        }
        if (hadExisting && backupDir.exists()) {
            runCatching { backupDir.deleteRecursively() }
        }
    }

    suspend fun deleteModel(modelId: String) = withContext(Dispatchers.IO) {
        val option = OfflineModelOption.entries.firstOrNull { it.id == modelId } ?: return@withContext
        sherpaEngine.releaseIfModelMatches(modelId)
        runCatching { modelDirectory(option).deleteRecursively() }
        refreshInstalledModels()
    }

    suspend fun transcribeWav(wavFile: File, preferredModelId: String): LocalSttResult? =
        withContext(Dispatchers.IO) {
            if (!wavFile.exists() || wavFile.length() <= WAV_HEADER_BYTES) return@withContext null

            val preferredOption = OfflineModelOption.entries.firstOrNull { it.id == preferredModelId }
            val optionToUse = when {
                preferredOption != null && isModelInstalled(preferredOption) -> preferredOption
                else -> {
                    val installed = refreshInstalledModels()
                    OfflineModelOption.entries.firstOrNull { it.id in installed }
                }
            } ?: return@withContext null

            unloadJob?.cancel()
            try {
                val transcript = sherpaEngine.transcribeWav(
                    modelDir = modelDirectory(optionToUse),
                    option = optionToUse,
                    wavFile = wavFile
                )
                transcript?.let {
                    LocalSttResult(
                        transcript = it,
                        engineLabel = "Offline ${optionToUse.shortEngineLabel}"
                    )
                }
            } finally {
                scheduleIdleUnload()
            }
        }

    private fun scheduleIdleUnload() {
        unloadJob?.cancel()
        unloadJob = scope.launch(Dispatchers.IO) {
            delay(IDLE_UNLOAD_MS)
            releaseCachedModel()
        }
    }

    private suspend fun extractTarBz2(archiveFile: File, destDir: File) {
        val canonicalDest = destDir.canonicalFile
        FileInputStream(archiveFile).use { fis ->
            BufferedInputStream(fis, 32_768).use { bis ->
                BZip2CompressorInputStream(bis).use { bzis ->
                    TarArchiveInputStream(bzis).use { tis ->
                        extractAllTarEntries(tis, canonicalDest)
                    }
                }
            }
        }
    }

    private suspend fun extractAllTarEntries(tis: TarArchiveInputStream, canonicalDest: File) {
        var entry = tis.nextEntry
        while (entry != null) {
            currentCoroutineContext().ensureActive()
            val outFile = safeStrippedEntryFile(canonicalDest, entry.name)
            if (outFile != null) {
                writeTarEntry(tis, entry.isDirectory, entry.isFile, outFile)
            }
            entry = tis.nextEntry
        }
    }

    private suspend fun writeTarEntry(
        tis: TarArchiveInputStream,
        isDirectory: Boolean,
        isFile: Boolean,
        outFile: File
    ) {
        if (isDirectory) {
            outFile.mkdirs()
        } else if (isFile) {
            outFile.parentFile?.mkdirs()
            FileOutputStream(outFile).use { fos ->
                val buffer = ByteArray(32_768)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = tis.read(buffer)
                    if (read <= 0) break
                    fos.write(buffer, 0, read)
                }
            }
        }
    }

    private fun safeStrippedEntryFile(canonicalDest: File, entryName: String): File? {
        val rawName = entryName.trimStart('/').removePrefix("./")
        val slashIdx = rawName.indexOf('/')
        val relativePath = if (slashIdx >= 0) rawName.substring(slashIdx + 1) else rawName
        if (relativePath.isBlank()) return null
        val outFile = File(canonicalDest, relativePath)
        if (!outFile.canonicalPath.startsWith(canonicalDest.path + File.separator)) {
            throw IOException("Blocked unsafe archive entry path: $rawName")
        }
        return outFile
    }
}
