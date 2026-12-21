package dev.tehcmanmax.saynudge.ai

import dev.tehcmanmax.saynudge.domain.ReminderLifecyclePolicy
import dev.tehcmanmax.saynudge.domain.TranscriptionResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * Google AI Studio (Gemini Free Tier) single-pass multimodal audio transcription + date extraction.
 *
 * Automatically discovers active `generateContent`-capable Flash models from `/v1beta/models`
 * for the user's API key and cascades past HTTP 404 retired/unentitled model aliases so newly
 * created Google AI Studio keys never stall on a stale hardcoded model string.
 */
class GeminiFreeTranscriptionEngine(
    private val httpClient: OkHttpClient,
    private val apiKey: String,
    private val preferredModel: String = "",
    private val baseUrl: String = GEMINI_BASE_URL
) : SpeechTranscriptionEngine {

    companion object {
        const val GEMINI_BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val lastWorkingModelByKeyHash = ConcurrentHashMap<Int, String>()

        private val STATIC_FALLBACK_MODELS = listOf(
            "gemini-flash-latest",
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
            "gemini-2.0-flash",
            "gemini-2.0-flash-lite",
            "gemini-1.5-flash"
        )

        private val EXCLUDED_MODEL_KEYWORDS = listOf(
            "embedding",
            "aqa",
            "imagen",
            "veo",
            "tts",
            "robotics",
            "computer-use",
            "deep-research",
            "live",
            "native-audio"
        )

        internal fun rankDiscoveredModels(models: List<ListedModel>): List<String> {
            return models
                .filter { m ->
                    m.supportedGenerationMethods.any { it.equals("generateContent", ignoreCase = true) }
                }
                .map { it.name.removePrefix("models/").trim() }
                .filter { id ->
                    id.startsWith("gemini", ignoreCase = true) &&
                        EXCLUDED_MODEL_KEYWORDS.none { kw -> id.contains(kw, ignoreCase = true) }
                }
                .distinct()
                .sortedWith(
                    compareByDescending<String> { scoreModelPriority(it) }
                        .thenByDescending { extractVersionNumber(it) }
                        .thenBy { it.length }
                )
        }

        private fun scoreModelPriority(id: String): Int {
            val lower = id.lowercase()
            return when {
                lower == "gemini-flash-latest" -> 95
                lower.contains("flash") && !lower.contains("lite") && !lower.contains("exp") && !lower.contains("preview") && !lower.contains("thinking") -> 100
                lower.contains("flash") && !lower.contains("lite") -> 90
                lower.contains("flash-lite") && !lower.contains("preview") -> 85
                lower.contains("flash") -> 80
                lower.contains("pro") && !lower.contains("exp") -> 60
                else -> 40
            }
        }

        private fun extractVersionNumber(id: String): Double {
            val match = Regex("""gemini-(\d+(?:\.\d+)?)""").find(id.lowercase())
            return match?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: 0.0
        }
    }

    @Serializable
    internal data class ListedModel(
        val name: String = "",
        val supportedGenerationMethods: List<String> = emptyList()
    )

    @Serializable
    private data class ListModelsResponse(
        val models: List<ListedModel> = emptyList()
    )

    @Serializable
    private data class InlineAudio(
        val mimeType: String,
        val data: String
    )

    @Serializable
    private data class ContentPart(
        val text: String? = null,
        val inlineData: InlineAudio? = null
    )

    @Serializable
    private data class ContentBlock(
        val parts: List<ContentPart>
    )

    @Serializable
    private data class GenerationConfig(
        val temperature: Double = 0.0,
        val responseMimeType: String? = "application/json"
    )

    @Serializable
    private data class GeminiRequest(
        val contents: List<ContentBlock>,
        val generationConfig: GenerationConfig = GenerationConfig()
    )

    @Serializable
    private data class ResponsePart(val text: String? = null)

    @Serializable
    private data class ResponseContent(val parts: List<ResponsePart> = emptyList())

    @Serializable
    private data class ResponseCandidate(val content: ResponseContent? = null)

    @Serializable
    private data class GeminiResponse(val candidates: List<ResponseCandidate> = emptyList())

    override suspend fun transcribeAndParse(
        audioFile: File,
        now: ZonedDateTime,
        resetTime: LocalTime
    ): TranscriptionResult = transcribeAudio(audioFile, now, resetTime, transcriptCleaner = null)

    override suspend fun transcribeAndParse(
        audioFile: File,
        now: ZonedDateTime,
        resetTime: LocalTime,
        transcriptCleaner: (String) -> String
    ): TranscriptionResult = transcribeAudio(audioFile, now, resetTime, transcriptCleaner)

    private suspend fun transcribeAudio(
        audioFile: File,
        now: ZonedDateTime,
        resetTime: LocalTime,
        transcriptCleaner: ((String) -> String)?
    ): TranscriptionResult = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        val audioBytes = audioFile.readBytes()
        val encodedAudio = Base64.getEncoder().encodeToString(audioBytes)
        val prompt = ExtractionJsonHelper.buildExtractionPrompt(
            now,
            transcript = null,
            resetTime = resetTime,
            endsWithStopKeyword = transcriptCleaner != null
        )

        val requestBodyObj = GeminiRequest(
            contents = listOf(
                ContentBlock(
                    parts = listOf(
                        ContentPart(text = prompt),
                        ContentPart(
                            inlineData = InlineAudio(
                                mimeType = "audio/wav",
                                data = encodedAudio
                            )
                        )
                    )
                )
            )
        )

        val candidates = resolveCandidateModels(cleanKey)
        var lastError: IOException? = null

        for (modelId in candidates) {
            currentCoroutineContext().ensureActive()
            val attempt = callGenerateContent(modelId, cleanKey, requestBodyObj)
            when {
                attempt.successBody != null -> {
                    lastWorkingModelByKeyHash[cleanKey.hashCode()] = modelId
                    val parsed = ExtractionJsonHelper.json
                        .decodeFromString(GeminiResponse.serializer(), attempt.successBody)
                    val outputJson = parsed.candidates.firstOrNull()
                        ?.content?.parts?.firstOrNull()?.text.orEmpty()
                    return@withContext ExtractionJsonHelper.parsePayloadToResult(
                        jsonBody = outputJson,
                        fallbackTranscript = null,
                        now = now,
                        engineLabel = "Gemini ($modelId)",
                        usedNetwork = true,
                        resetTime = resetTime,
                        transcriptCleaner = transcriptCleaner
                    )
                }
                attempt.shouldTryNextModel -> {
                    lastError = IOException("Gemini HTTP ${attempt.statusCode} on $modelId: ${attempt.errorSnippet}")
                    continue
                }
                else -> {
                    throw IOException(formatFriendlyError(attempt.statusCode, modelId, attempt.errorSnippet))
                }
            }
        }

        throw lastError ?: IOException("No compatible Gemini Flash model responded for this API key.")
    }

    /**
     * Validates the user's Google AI Studio API key and returns the detected working model ID.
     */
    suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        try {
            val cleanKey = apiKey.trim()
            if (cleanKey.isBlank()) throw IOException("Enter a Google AI Studio API key first.")

            val candidates = resolveCandidateModels(cleanKey)
            val probeRequest = GeminiRequest(
                contents = listOf(ContentBlock(parts = listOf(ContentPart(text = "Reply OK")))),
                generationConfig = GenerationConfig(temperature = 0.0, responseMimeType = null)
            )
            var lastErr: IOException? = null

            for (modelId in candidates.take(6)) {
                currentCoroutineContext().ensureActive()
                val attempt = callGenerateContent(modelId, cleanKey, probeRequest)
                when {
                    attempt.successBody != null -> {
                        lastWorkingModelByKeyHash[cleanKey.hashCode()] = modelId
                        return@withContext Result.success(modelId)
                    }
                    attempt.shouldTryNextModel -> {
                        lastErr = IOException("HTTP ${attempt.statusCode} on $modelId")
                    }
                    else -> {
                        throw IOException(formatFriendlyError(attempt.statusCode, modelId, attempt.errorSnippet))
                    }
                }
            }
            throw lastErr ?: IOException("Could not find a working Gemini model for this key.")
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            if (!currentCoroutineContext().isActive) {
                currentCoroutineContext().ensureActive()
            }
            Result.failure(error)
        }
    }

    private suspend fun resolveCandidateModels(cleanKey: String): List<String> {
        val ordered = LinkedHashSet<String>()
        val normalizedPreferred = preferredModel.trim().removePrefix("models/")
        if (normalizedPreferred.isNotBlank() && !normalizedPreferred.equals("auto", ignoreCase = true)) {
            ordered.add(normalizedPreferred)
        }
        lastWorkingModelByKeyHash[cleanKey.hashCode()]?.let { ordered.add(it) }

        val discovered = try {
            fetchAvailableModels(cleanKey)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            if (!currentCoroutineContext().isActive) {
                currentCoroutineContext().ensureActive()
            }
            emptyList()
        }
        ordered.addAll(discovered)
        ordered.addAll(STATIC_FALLBACK_MODELS)
        return ordered.toList()
    }

    private suspend fun fetchAvailableModels(cleanKey: String): List<String> {
        val endpoint = "${baseUrl.trimEnd('/')}/models?pageSize=100"
        val request = Request.Builder()
            .url(endpoint)
            .header("x-goog-api-key", cleanKey)
            .get()
            .build()

        return executeCancellable(request) { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) return@executeCancellable emptyList()
            val list = ExtractionJsonHelper.json.decodeFromString(ListModelsResponse.serializer(), raw)
            rankDiscoveredModels(list.models)
        }
    }

    private data class CallAttempt(
        val statusCode: Int,
        val successBody: String? = null,
        val errorSnippet: String = "",
        val shouldTryNextModel: Boolean = false
    )

    private suspend fun callGenerateContent(
        modelId: String,
        cleanKey: String,
        body: GeminiRequest
    ): CallAttempt {
        val jsonPayload = ExtractionJsonHelper.json.encodeToString(body)
        val endpoint = "${baseUrl.trimEnd('/')}/models/$modelId:generateContent"
        val request = Request.Builder()
            .url(endpoint)
            .header("x-goog-api-key", cleanKey)
            .post(jsonPayload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return executeCancellable(request) { response ->
            val rawBody = response.body?.string().orEmpty()
            if (response.isSuccessful) {
                return@executeCancellable CallAttempt(statusCode = response.code, successBody = rawBody)
            }
            val snippet = rawBody.take(260)
            val isModelUnavailable = response.code == 404 ||
                (response.code == 400 && (snippet.contains("not found", ignoreCase = true) ||
                    snippet.contains("not supported", ignoreCase = true) ||
                    snippet.contains("deprecated", ignoreCase = true)))
            CallAttempt(
                statusCode = response.code,
                errorSnippet = snippet,
                shouldTryNextModel = isModelUnavailable
            )
        }
    }

    private suspend inline fun <T> executeCancellable(
        request: Request,
        block: (okhttp3.Response) -> T
    ): T {
        currentCoroutineContext().ensureActive()
        val call = httpClient.newCall(request)
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                call.cancel()
            }
        }
        return try {
            call.execute().use(block)
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            if (!currentCoroutineContext().isActive) {
                currentCoroutineContext().ensureActive()
            }
            throw error
        } finally {
            cancelHandle?.dispose()
        }
    }

    private fun formatFriendlyError(code: Int, modelId: String, snippet: String): String = when (code) {
        400 -> "Gemini rejected the request ($modelId): check your API key or model settings."
        401, 403 -> "Invalid or unauthorized Google AI Studio API key (HTTP $code)."
        429 -> "Gemini free-tier rate limit reached (HTTP 429). Wait a moment or try Groq Free."
        else -> "Gemini HTTP $code ($modelId): ${snippet.take(160)}"
    }
}
