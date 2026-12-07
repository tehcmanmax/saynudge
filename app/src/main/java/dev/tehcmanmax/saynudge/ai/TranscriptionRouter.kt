package dev.tehcmanmax.saynudge.ai

import dev.tehcmanmax.saynudge.domain.AiProviderType
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.TranscriptionResult
import dev.tehcmanmax.saynudge.network.OfflineModeBlockedException
import dev.tehcmanmax.saynudge.network.OfflineModeGate
import okhttp3.OkHttpClient
import java.io.File
import java.time.ZonedDateTime

/**
 * Selects the active speech-to-reminder engine while strictly enforcing Offline Mode.
 * If [AppSettings.offlineMode] is true (or [OfflineModeGate] is closed), zero network calls
 * are ever initiated and all recordings go straight to [offlineEngine].
 */
class TranscriptionRouter(
    private val httpClient: OkHttpClient,
    private val offlineModeGate: OfflineModeGate,
    private val offlineEngine: SpeechTranscriptionEngine
) {
    suspend fun processAudio(
        audioFile: File,
        settings: AppSettings,
        now: ZonedDateTime
    ): TranscriptionResult {
        offlineModeGate.setOffline(settings.offlineMode)
        if (offlineEngine is OnDeviceOfflineEngine) {
            offlineEngine.preferredVoskModelId = settings.offlineVoskModelId
        }
        val resetTime = settings.resetTime

        if (settings.offlineMode || settings.aiProvider == AiProviderType.OFFLINE_ONLY) {
            return offlineEngine.transcribeAndParse(audioFile, now, resetTime)
        }

        val onlineEngine = buildOnlineEngine(settings)
            ?: return offlineEngine.transcribeAndParse(audioFile, now, resetTime).copy(
                warningMessage = "Add a free ${settings.aiProvider.displayName} API key in Settings for cloud AI, or download an offline Vosk model."
            )

        return try {
            onlineEngine.transcribeAndParse(audioFile, now, resetTime)
        } catch (blocked: OfflineModeBlockedException) {
            offlineEngine.transcribeAndParse(audioFile, now, resetTime)
        } catch (error: Exception) {
            val fallback = offlineEngine.transcribeAndParse(audioFile, now, resetTime)
            fallback.copy(
                warningMessage = "Cloud AI failed (${error.message?.take(120) ?: "network error"}); saved via offline fallback."
            )
        }
    }

    suspend fun testOnlineProvider(settings: AppSettings): Result<String> {
        if (settings.offlineMode) {
            return Result.failure(IllegalStateException("Turn OFF Offline Mode first to test cloud AI keys."))
        }
        offlineModeGate.setOffline(false)
        return when (settings.aiProvider) {
            AiProviderType.GROQ_FREE -> {
                if (settings.groqApiKey.isBlank()) {
                    Result.failure(IllegalArgumentException("Enter your Groq API key first."))
                } else {
                    OpenAiCompatibleTranscriptionEngine(
                        httpClient = httpClient,
                        baseUrl = OpenAiCompatibleTranscriptionEngine.GROQ_BASE_URL,
                        apiKey = settings.groqApiKey,
                        sttModel = AiProviderType.GROQ_FREE.defaultSttModel,
                        llmModel = AiProviderType.GROQ_FREE.defaultLlmModel
                    ).testConnection()
                }
            }
            AiProviderType.GEMINI_FREE -> {
                if (settings.geminiApiKey.isBlank()) {
                    Result.failure(IllegalArgumentException("Enter your Google AI Studio API key first."))
                } else {
                    GeminiFreeTranscriptionEngine(
                        httpClient = httpClient,
                        apiKey = settings.geminiApiKey,
                        preferredModel = settings.geminiModel
                    ).testConnection()
                }
            }
            AiProviderType.CUSTOM_OPENAI -> {
                if (settings.customBaseUrl.isBlank()) {
                    Result.failure(IllegalArgumentException("Enter your custom Base URL first."))
                } else {
                    OpenAiCompatibleTranscriptionEngine(
                        httpClient = httpClient,
                        baseUrl = settings.customBaseUrl,
                        apiKey = settings.customApiKey,
                        sttModel = settings.customSttModel,
                        llmModel = settings.customLlmModel
                    ).testConnection()
                }
            }
            AiProviderType.OFFLINE_ONLY -> Result.success("On-Device Offline")
        }
    }

    private fun buildOnlineEngine(settings: AppSettings): SpeechTranscriptionEngine? =
        when (settings.aiProvider) {
            AiProviderType.GROQ_FREE -> {
                if (settings.groqApiKey.isBlank()) null
                else OpenAiCompatibleTranscriptionEngine(
                    httpClient = httpClient,
                    baseUrl = OpenAiCompatibleTranscriptionEngine.GROQ_BASE_URL,
                    apiKey = settings.groqApiKey,
                    sttModel = AiProviderType.GROQ_FREE.defaultSttModel,
                    llmModel = AiProviderType.GROQ_FREE.defaultLlmModel,
                    label = "Groq Whisper v3 Turbo"
                )
            }
            AiProviderType.GEMINI_FREE -> {
                if (settings.geminiApiKey.isBlank()) null
                else GeminiFreeTranscriptionEngine(
                    httpClient = httpClient,
                    apiKey = settings.geminiApiKey,
                    preferredModel = settings.geminiModel
                )
            }
            AiProviderType.CUSTOM_OPENAI -> {
                if (settings.customBaseUrl.isBlank()) null
                else OpenAiCompatibleTranscriptionEngine(
                    httpClient = httpClient,
                    baseUrl = settings.customBaseUrl,
                    apiKey = settings.customApiKey,
                    sttModel = settings.customSttModel,
                    llmModel = settings.customLlmModel,
                    label = "Custom AI (${settings.customSttModel})"
                )
            }
            AiProviderType.OFFLINE_ONLY -> null
        }
}
