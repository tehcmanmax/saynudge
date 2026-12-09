package dev.tehcmanmax.saynudge.ai

import android.content.Context
import androidx.compose.runtime.Immutable
import dev.tehcmanmax.saynudge.domain.OfflineModelOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
class VoskModelManager(
    private val context: Context,
    private val httpClient: OkHttpClient,
    private val scope: CoroutineScope
) {
    companion object {
        private const val WAV_HEADER_BYTES = 44
        private const val IDLE_UNLOAD_MS = 20_000L
    }

    private val sherpaEngine = SherpaOnnxRecognizerEngine()

    private val sherpaRoot: File
        get() = File(context.filesDir, "sherpa_models").apply { mkdirs() }

    private val _downloadState = MutableStateFlow(OfflineModelDownloadState())
    val downloadState: StateFlow<OfflineModelDownloadState> = _downloadState.asStateFlow()

    private val _installedModelIds = MutableStateFlow<Set<String>>(emptySet())
    val installedModelIds: StateFlow<Set<String>> = _installedModelIds.asStateFlow()

    private val _keywordModelInstalled = MutableStateFlow(false)

    /** Spec 008: whether the "nudge" keyword-spotting model is downloaded and usable. */
    val keywordModelInstalled: StateFlow<Boolean> = _keywordModelInstalled.asStateFlow()

    @Volatile
    private var unloadJob: Job? = null

    init {
        scope.launch(Dispatchers.IO) {
            refreshInstalledModels()
            refreshKeywordModel()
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

    fun keywordModelDirectory(): File = File(sherpaRoot, NudgeKeywordModel.MODEL_ID)

    fun isKeywordModelInstalled(): Boolean = NudgeKeywordModel.hasRequiredFiles(keywordModelDirectory())

    fun refreshKeywordModel(): Boolean {
        val installed = isKeywordModelInstalled()
        _keywordModelInstalled.value = installed
        return installed
    }

    fun releaseCachedModel() {
        unloadJob?.cancel()
        unloadJob = null
        sherpaEngine.releaseCachedRecognizer()
    }

    suspend fun downloadModel(option: OfflineModelOption): Result<Unit> = downloadAndExtract(
        modelId = option.id,
        downloadUrl = option.downloadUrl,
        targetDir = modelDirectory(option),
        finalizeAndValidate = { isModelInstalled(option) },
        invalidArchiveMessage = "Downloaded archive did not contain a valid offline speech model.",
        onInstalled = { refreshInstalledModels() }
    )

    /**
     * Downloads the "nudge" keyword-spotting model through the same download, tar-slip-safe
     * extraction and storage root as the offline speech models, then keeps only runtime files.
     */
    suspend fun downloadKeywordModel(): Result<Unit> = downloadAndExtract(
        modelId = NudgeKeywordModel.MODEL_ID,
        downloadUrl = NudgeKeywordModel.DOWNLOAD_URL,
        targetDir = keywordModelDirectory(),
        finalizeAndValidate = {
            NudgeKeywordModel.pruneToRuntimeFiles(keywordModelDirectory())
            isKeywordModelInstalled()
        },
        invalidArchiveMessage = "Downloaded archive did not contain the keyword model.",
        onInstalled = { refreshKeywordModel() }
    )

    suspend fun deleteKeywordModel() = withContext(Dispatchers.IO) {
        runCatching { keywordModelDirectory().deleteRecursively() }
        refreshKeywordModel()
    }

    private suspend fun downloadAndExtract(
        modelId: String,
        downloadUrl: String,
        targetDir: File,
        finalizeAndValidate: () -> Boolean,
        invalidArchiveMessage: String,
        onInstalled: () -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (_downloadState.value.downloadingModelId != null) {
            return@withContext Result.failure(IOException("Another offline model download is in progress."))
        }
        _downloadState.value = OfflineModelDownloadState(
            downloadingModelId = modelId,
            progressPercent = 1
        )

        val tempArchive = File(context.cacheDir, "$modelId.tar.bz2.part")

        try {
            val request = Request.Builder().url(downloadUrl).get().build()
            httpClient.newCall(request).execute().use { response ->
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

            _downloadState.value = OfflineModelDownloadState(
                downloadingModelId = modelId,
                progressPercent = 90
            )

            if (targetDir.exists()) targetDir.deleteRecursively()
            targetDir.mkdirs()
            extractTarBz2(tempArchive, targetDir)

            if (!finalizeAndValidate()) {
                targetDir.deleteRecursively()
                throw IOException(invalidArchiveMessage)
            }

            onInstalled()
            _downloadState.value = OfflineModelDownloadState()
            Result.success(Unit)
        } catch (error: Exception) {
            runCatching { targetDir.deleteRecursively() }
            _downloadState.value = OfflineModelDownloadState(
                errorMessage = error.message ?: "Offline model download failed"
            )
            Result.failure(error)
        } finally {
            runCatching { tempArchive.delete() }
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

    private fun extractTarBz2(archiveFile: File, destDir: File) {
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

    private fun extractAllTarEntries(tis: TarArchiveInputStream, canonicalDest: File) {
        var entry = tis.nextEntry
        while (entry != null) {
            val outFile = safeStrippedEntryFile(canonicalDest, entry.name)
            if (outFile != null) {
                writeTarEntry(tis, entry.isDirectory, entry.isFile, outFile)
            }
            entry = tis.nextEntry
        }
    }

    private fun writeTarEntry(
        tis: TarArchiveInputStream,
        isDirectory: Boolean,
        isFile: Boolean,
        outFile: File
    ) {
        if (isDirectory) {
            outFile.mkdirs()
        } else if (isFile) {
            outFile.parentFile?.mkdirs()
            FileOutputStream(outFile).use { fos -> tis.copyTo(fos) }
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
