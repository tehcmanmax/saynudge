package dev.tehcmanmax.saynudge.ai

import dev.tehcmanmax.saynudge.domain.AiProviderType
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.TranscriptionResult
import dev.tehcmanmax.saynudge.domain.stripTrailingNudge
import dev.tehcmanmax.saynudge.domain.withLowercaseMeridiem
import dev.tehcmanmax.saynudge.network.OfflineModeBlockedException
import dev.tehcmanmax.saynudge.network.OfflineModeGate
import kotlinx.coroutines.CancellationException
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
    /**
     * @param stripTrailingKeyword true when the recording was finished by saying "nudge":
     * the trailing keyword is removed from the transcript before title/date extraction.
     */
    suspend fun processAudio(
        audioFile: File,
        settings: AppSettings,
        now: ZonedDateTime,
        stripTrailingKeyword: Boolean = false
    ): TranscriptionResult =
        // Every engine's text is shown the same way: "8 p.m.", never "8 P.M." / "8 PM".
        processAudioWithEngine(audioFile, settings, now, stripTrailingKeyword).withLowercaseMeridiem()

    private suspend fun processAudioWithEngine(
        audioFile: File,
        settings: AppSettings,
        now: ZonedDateTime,
        stripTrailingKeyword: Boolean
    ): TranscriptionResult {
        if (offlineEngine is OnDeviceOfflineEngine) {
            offlineEngine.preferredVoskModelId = settings.offlineVoskModelId
            offlineEngine.useParakeetype = settings.useParakeetype
        }
        val resetTime = settings.resetTime
        suspend fun transcribeWith(engine: SpeechTranscriptionEngine): TranscriptionResult =
            if (stripTrailingKeyword) {
                engine.transcribeAndParse(audioFile, now, resetTime, ::stripTrailingNudge)
            } else {
                engine.transcribeAndParse(audioFile, now, resetTime)
            }

        if (settings.offlineMode || offlineModeGate.isOffline() || settings.aiProvider == AiProviderType.OFFLINE_ONLY) {
            return transcribeWith(offlineEngine)
        }

        val onlineEngine = buildOnlineEngine(settings)
            ?: return transcribeWith(offlineEngine).copy(
                warningMessage = "Add a free ${settings.aiProvider.displayName} API key in Settings for cloud AI, or download an offline Vosk model."
            )

        return try {
            transcribeWith(onlineEngine)
        } catch (ce: CancellationException) {
            throw ce
        } catch (blocked: OfflineModeBlockedException) {
            transcribeWith(offlineEngine)
        } catch (error: Exception) {
            val fallback = transcribeWith(offlineEngine)
            fallback.copy(
                warningMessage = "Cloud AI failed (${error.message?.take(120) ?: "network error"}); saved via offline fallback."
            )
        }
    }

    suspend fun testOnlineProvider(settings: AppSettings): Result<String> {
        if (settings.offlineMode || offlineModeGate.isOffline()) {
            return Result.failure(IllegalStateException("Turn OFF Offline Mode first to test cloud AI keys."))
        }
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
