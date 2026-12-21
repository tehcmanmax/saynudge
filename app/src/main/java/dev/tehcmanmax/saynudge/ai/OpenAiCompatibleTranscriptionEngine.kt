package dev.tehcmanmax.saynudge.ai

import dev.tehcmanmax.saynudge.domain.NaturalDateParser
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
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.time.LocalTime
import java.time.ZonedDateTime

/**
 * OpenAI-compatible speech-to-text + structured reminder extraction client.
 * Defaults to Groq's generous free tier (Whisper Large v3 Turbo + Llama 3.3 70B),
 * and also works with self-hosted Whisper / Ollama / LocalAI endpoints.
 */
class OpenAiCompatibleTranscriptionEngine(
    private val httpClient: OkHttpClient,
    private val baseUrl: String = GROQ_BASE_URL,
    private val apiKey: String,
    private val sttModel: String = "whisper-large-v3-turbo",
    private val llmModel: String = "llama-3.3-70b-versatile",
    private val label: String = "Groq Whisper v3 Turbo"
) : SpeechTranscriptionEngine {

    companion object {
        const val GROQ_BASE_URL = "https://api.groq.com/openai/v1"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val AUDIO_WAV_MEDIA_TYPE = "audio/wav".toMediaType()
    }

    @Serializable
    private data class WhisperResponse(val text: String = "")

    @Serializable
    private data class ChatMessage(val role: String, val content: String)

    @Serializable
    private data class ResponseFormat(val type: String = "json_object")

    @Serializable
    private data class ChatRequest(
        val model: String,
        val messages: List<ChatMessage>,
        val temperature: Double = 0.0,
        val response_format: ResponseFormat = ResponseFormat()
    )

    @Serializable
    private data class ChatChoice(val message: ChatMessage)

    @Serializable
    private data class ChatResponse(val choices: List<ChatChoice> = emptyList())

    override suspend fun transcribeAndParse(
        audioFile: File,
        now: ZonedDateTime,
        resetTime: LocalTime
    ): TranscriptionResult = transcribeAndParse(audioFile, now, resetTime) { it }

    override suspend fun transcribeAndParse(
        audioFile: File,
        now: ZonedDateTime,
        resetTime: LocalTime,
        transcriptCleaner: (String) -> String
    ): TranscriptionResult = withContext(Dispatchers.IO) {
        val transcript = transcriptCleaner(requestAudioTranscription(audioFile).trim()).trim()
        if (transcript.isEmpty()) {
            return@withContext TranscriptionResult(
                rawTranscript = "",
                reminderTitle = "Voice reminder",
                scheduledDate = null,
                scheduledTime = null,
                hasExplicitDate = false,
                engineLabel = label,
                usedNetwork = true,
                warningMessage = "No speech was detected in the recording."
            )
        }

        val llmExtraction = try {
            requestDateExtraction(transcript, now, resetTime)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            if (!currentCoroutineContext().isActive) {
                currentCoroutineContext().ensureActive()
            }
            null
        }
        if (llmExtraction != null) {
            ExtractionJsonHelper.parsePayloadToResult(
                jsonBody = llmExtraction,
                fallbackTranscript = transcript,
                now = now,
                engineLabel = label,
                usedNetwork = true,
                resetTime = resetTime
            )
        } else {
            val localParsed = NaturalDateParser.parse(transcript, now, resetTime)
            TranscriptionResult(
                rawTranscript = transcript,
                reminderTitle = localParsed.cleanedText,
                scheduledDate = localParsed.scheduledDate,
                scheduledTime = localParsed.scheduledTime,
                hasExplicitDate = localParsed.hasExplicitDate,
                engineLabel = "$label + Local Date Parser",
                usedNetwork = true
            )
        }
    }

    suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        try {
            val cleanKey = apiKey.trim()
            val reqBuilder = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/models")
                .get()
            if (cleanKey.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer $cleanKey")
            }
            executeCancellable(reqBuilder.build()) { response ->
                if (!response.isSuccessful) {
                    throw IOException("HTTP ${response.code}: check your API key or endpoint URL.")
                }
                Result.success(sttModel)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            if (!currentCoroutineContext().isActive) {
                currentCoroutineContext().ensureActive()
            }
            Result.failure(error)
        }
    }

    private suspend fun requestAudioTranscription(audioFile: File): String {
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                name = "file",
                filename = audioFile.name.ifBlank { "voice.wav" },
                body = audioFile.asRequestBody(AUDIO_WAV_MEDIA_TYPE)
            )
            .addFormDataPart("model", sttModel)
            .addFormDataPart("response_format", "json")
            .build()

        val requestBuilder = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/audio/transcriptions")
            .post(multipart)
        if (apiKey.isNotBlank()) {
            requestBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
        }

        return executeCancellable(requestBuilder.build()) { response ->
            val bodyString = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("Transcription HTTP ${response.code}: ${bodyString.take(240)}")
            }
            ExtractionJsonHelper.json
                .decodeFromString(WhisperResponse.serializer(), bodyString)
                .text
        }
    }

    private suspend fun requestDateExtraction(
        transcript: String,
        now: ZonedDateTime,
        resetTime: LocalTime
    ): String? {
        if (llmModel.isBlank()) return null
        val payload = ChatRequest(
            model = llmModel,
            messages = listOf(
                ChatMessage(
                    role = "system",
                    content = "You are a precise JSON-only reminder extractor."
                ),
                ChatMessage(
                    role = "user",
                    content = ExtractionJsonHelper.buildExtractionPrompt(now, transcript, resetTime)
                )
            )
        )
        val bodyJson = ExtractionJsonHelper.json.encodeToString(payload)
        val requestBuilder = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/chat/completions")
            .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
        if (apiKey.isNotBlank()) {
            requestBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
        }

        return executeCancellable(requestBuilder.build()) { response ->
            val bodyString = response.body?.string().orEmpty()
            if (!response.isSuccessful) return@executeCancellable null
            val parsed = ExtractionJsonHelper.json
                .decodeFromString(ChatResponse.serializer(), bodyString)
            parsed.choices.firstOrNull()?.message?.content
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
}
