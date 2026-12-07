package dev.tehcmanmax.saynudge.ai

import android.content.Context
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
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request
import org.vosk.Model
import org.vosk.Recognizer
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipInputStream

data class OfflineModelDownloadState(
    val downloadingModelId: String? = null,
    val progressPercent: Int = 0,
    val errorMessage: String? = null
)

/**
 * Manages self-contained offline Vosk speech recognition models stored locally in app-private
 * storage (`filesDir/vosk_models/<id>`). Automatically unloads native model memory after
 * idle periods so Saynudge stays ultra-lightweight in RAM when not transcribing.
 */
class VoskModelManager(
    private val context: Context,
    private val httpClient: OkHttpClient,
    private val scope: CoroutineScope
) {
    companion object {
        private const val WAV_HEADER_BYTES = 44
        private const val SAMPLE_RATE_HZ = 16_000f
        private const val IDLE_UNLOAD_MS = 20_000L
    }

    @Serializable
    private data class VoskFinalResult(val text: String = "")

    private val modelsRoot: File
        get() = File(context.filesDir, "vosk_models").apply { mkdirs() }

    private val _downloadState = MutableStateFlow(OfflineModelDownloadState())
    val downloadState: StateFlow<OfflineModelDownloadState> = _downloadState.asStateFlow()

    private val _installedModelIds = MutableStateFlow<Set<String>>(emptySet())
    val installedModelIds: StateFlow<Set<String>> = _installedModelIds.asStateFlow()

    @Volatile
    private var cachedModelId: String? = null

    @Volatile
    private var cachedModel: Model? = null

    @Volatile
    private var unloadJob: Job? = null

    init {
        scope.launch(Dispatchers.IO) {
            refreshInstalledModels()
        }
    }

    fun refreshInstalledModels(): Set<String> {
        val installed = OfflineModelOption.entries
            .filter { isModelInstalled(it.id) }
            .map { it.id }
            .toSet()
        _installedModelIds.value = installed
        return installed
    }

    fun isModelInstalled(modelId: String): Boolean {
        val dir = modelDirectory(modelId)
        if (!dir.isDirectory) return false
        return File(dir, "conf").isDirectory ||
            File(dir, "am").isDirectory ||
            File(dir, "model.conf").isFile
    }

    fun modelDirectory(modelId: String): File = File(modelsRoot, modelId)

    fun releaseCachedModel() {
        unloadJob?.cancel()
        unloadJob = null
        synchronized(this) {
            runCatching { cachedModel?.close() }
            cachedModel = null
            cachedModelId = null
        }
    }

    suspend fun downloadModel(option: OfflineModelOption): Result<Unit> = withContext(Dispatchers.IO) {
        if (_downloadState.value.downloadingModelId != null) {
            return@withContext Result.failure(IOException("Another offline model download is in progress."))
        }
        _downloadState.value = OfflineModelDownloadState(
            downloadingModelId = option.id,
            progressPercent = 1
        )

        val tempZip = File(context.cacheDir, "${option.id}.zip.part")
        val targetDir = modelDirectory(option.id)

        try {
            val request = Request.Builder().url(option.downloadUrl).get().build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Download failed (HTTP ${response.code})")
                }
                val body = response.body ?: throw IOException("Empty download body")
                val totalBytes = body.contentLength()
                var downloaded = 0L

                FileOutputStream(tempZip).use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(16_384)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (totalBytes > 0L) {
                                val pct = ((downloaded * 85L) / totalBytes).toInt().coerceIn(1, 85)
                                _downloadState.value = OfflineModelDownloadState(
                                    downloadingModelId = option.id,
                                    progressPercent = pct
                                )
                            }
                        }
                    }
                }
            }

            _downloadState.value = OfflineModelDownloadState(
                downloadingModelId = option.id,
                progressPercent = 90
            )

            if (targetDir.exists()) targetDir.deleteRecursively()
            targetDir.mkdirs()
            extractModelZip(tempZip, targetDir)

            if (!isModelInstalled(option.id)) {
                targetDir.deleteRecursively()
                throw IOException("Downloaded archive did not contain a valid Vosk model.")
            }

            refreshInstalledModels()
            _downloadState.value = OfflineModelDownloadState()
            Result.success(Unit)
        } catch (error: Exception) {
            runCatching { targetDir.deleteRecursively() }
            _downloadState.value = OfflineModelDownloadState(
                errorMessage = error.message ?: "Offline model download failed"
            )
            Result.failure(error)
        } finally {
            runCatching { tempZip.delete() }
        }
    }

    suspend fun deleteModel(modelId: String) = withContext(Dispatchers.IO) {
        synchronized(this) {
            if (cachedModelId == modelId) {
                runCatching { cachedModel?.close() }
                cachedModel = null
                cachedModelId = null
            }
        }
        runCatching { modelDirectory(modelId).deleteRecursively() }
        refreshInstalledModels()
    }

    /**
     * Transcribes a 16 kHz mono 16-bit PCM WAV file completely offline using the installed Vosk model.
     */
    suspend fun transcribeWav(wavFile: File, preferredModelId: String): String? = withContext(Dispatchers.IO) {
        val modelIdToUse = when {
            isModelInstalled(preferredModelId) -> preferredModelId
            else -> refreshInstalledModels().firstOrNull()
        } ?: return@withContext null

        if (!wavFile.exists() || wavFile.length() <= WAV_HEADER_BYTES) return@withContext null

        unloadJob?.cancel()
        val model = getOrLoadModel(modelIdToUse) ?: return@withContext null
        try {
            Recognizer(model, SAMPLE_RATE_HZ).use { recognizer ->
                FileInputStream(wavFile).use { fis ->
                    var skipped = 0L
                    while (skipped < WAV_HEADER_BYTES) {
                        val s = fis.skip(WAV_HEADER_BYTES - skipped)
                        if (s <= 0) break
                        skipped += s
                    }
                    val buffer = ByteArray(4096)
                    while (true) {
                        val read = fis.read(buffer)
                        if (read <= 0) break
                        recognizer.acceptWaveForm(buffer, read)
                    }
                }
                val finalJson = recognizer.finalResult.orEmpty()
                val text = runCatching {
                    ExtractionJsonHelper.json
                        .decodeFromString(VoskFinalResult.serializer(), finalJson)
                        .text
                }.getOrDefault("")
                text.trim().ifBlank { null }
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

    private fun getOrLoadModel(modelId: String): Model? = synchronized(this) {
        if (cachedModelId == modelId && cachedModel != null) {
            return cachedModel
        }
        runCatching { cachedModel?.close() }
        cachedModel = null
        cachedModelId = null

        val dir = modelDirectory(modelId)
        if (!dir.isDirectory) return null
        val loaded = runCatching { Model(dir.absolutePath) }.getOrNull() ?: return null
        cachedModel = loaded
        cachedModelId = modelId
        loaded
    }

    private fun extractModelZip(zipFile: File, destDir: File) {
        val canonicalDest = destDir.canonicalFile
        ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val rawName = entry.name.trimStart('/')
                val slashIdx = rawName.indexOf('/')
                val relativePath = if (slashIdx >= 0) rawName.substring(slashIdx + 1) else rawName
                if (relativePath.isNotBlank()) {
                    val outFile = File(canonicalDest, relativePath)
                    if (!outFile.canonicalPath.startsWith(canonicalDest.path + File.separator)) {
                        throw IOException("Blocked unsafe zip entry path: $rawName")
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            zis.copyTo(fos)
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }
}
