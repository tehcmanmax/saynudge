package dev.tehcmanmax.saynudge.ai

import dev.tehcmanmax.saynudge.domain.TranscriptionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.time.ZonedDateTime
import java.util.Base64

/**
 * Google AI Studio (Gemini Free Tier) single-pass multimodal audio transcription + date extraction.
 */
class GeminiFreeTranscriptionEngine(
    private val httpClient: OkHttpClient,
    private val apiKey: String,
    private val model: String = "gemini-2.5-flash",
    private val baseUrl: String = GEMINI_BASE_URL
) : SpeechTranscriptionEngine {

    companion object {
        const val GEMINI_BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }

    @Serializable
    private data class InlineAudio(
        val mime_type: String,
        val data: String
    )

    @Serializable
    private data class ContentPart(
        val text: String? = null,
        val inline_data: InlineAudio? = null
    )

    @Serializable
    private data class ContentBlock(
        val parts: List<ContentPart>
    )

    @Serializable
    private data class GenerationConfig(
        val temperature: Double = 0.0,
        val responseMimeType: String = "application/json"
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

    override suspend fun transcribeAndParse(audioFile: File, now: ZonedDateTime): TranscriptionResult =
        withContext(Dispatchers.IO) {
            val audioBytes = audioFile.readBytes()
            val encodedAudio = Base64.getEncoder().encodeToString(audioBytes)
            val prompt = ExtractionJsonHelper.buildExtractionPrompt(now, transcript = null)

            val body = GeminiRequest(
                contents = listOf(
                    ContentBlock(
                        parts = listOf(
                            ContentPart(text = prompt),
                            ContentPart(
                                inline_data = InlineAudio(
                                    mime_type = "audio/wav",
                                    data = encodedAudio
                                )
                            )
                        )
                    )
                )
            )
            val jsonPayload = ExtractionJsonHelper.json.encodeToString(body)
            val endpoint = "${baseUrl.trimEnd('/')}/models/$model:generateContent"
            val request = Request.Builder()
                .url(endpoint)
                .header("x-goog-api-key", apiKey)
                .post(jsonPayload.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            httpClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IOException("Gemini HTTP ${response.code}: ${rawBody.take(240)}")
                }
                val parsed = ExtractionJsonHelper.json
                    .decodeFromString(GeminiResponse.serializer(), rawBody)
                val outputJson = parsed.candidates.firstOrNull()
                    ?.content?.parts?.firstOrNull()?.text.orEmpty()
                ExtractionJsonHelper.parsePayloadToResult(
                    jsonBody = outputJson,
                    fallbackTranscript = null,
                    now = now,
                    engineLabel = "Gemini Free ($model)",
                    usedNetwork = true
                )
            }
        }
}
