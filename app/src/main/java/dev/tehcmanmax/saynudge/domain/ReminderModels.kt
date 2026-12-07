package dev.tehcmanmax.saynudge.domain

import java.time.LocalDate
import java.time.LocalTime

enum class ReminderStatus {
    ACTIVE,
    BINNED
}

enum class AiProviderType(
    val displayName: String,
    val subtitle: String,
    val defaultSttModel: String,
    val defaultLlmModel: String
) {
    GROQ_FREE(
        displayName = "Groq Free Tier (Recommended)",
        subtitle = "Whisper Large v3 Turbo + Llama 3.3 • 8 hrs audio/day free, no credit card",
        defaultSttModel = "whisper-large-v3-turbo",
        defaultLlmModel = "llama-3.3-70b-versatile"
    ),
    GEMINI_FREE(
        displayName = "Google AI Studio (Gemini Free)",
        subtitle = "Gemini 2.5 Flash • Single-pass multimodal audio + date parsing",
        defaultSttModel = "gemini-2.5-flash",
        defaultLlmModel = "gemini-2.5-flash"
    ),
    CUSTOM_OPENAI(
        displayName = "Self-Hosted / Custom OpenAI API",
        subtitle = "Connect your own Whisper / Ollama / LocalAI server",
        defaultSttModel = "whisper-1",
        defaultLlmModel = "llama3.2"
    ),
    OFFLINE_ONLY(
        displayName = "On-Device Offline Engine",
        subtitle = "Android on-device speech recognition + local date parser • 0 bytes sent",
        defaultSttModel = "on-device",
        defaultLlmModel = "local-nlp"
    )
}

data class TranscriptionResult(
    val rawTranscript: String,
    val reminderTitle: String,
    val scheduledDate: LocalDate?,
    val scheduledTime: LocalTime?,
    val hasExplicitDate: Boolean,
    val engineLabel: String,
    val usedNetwork: Boolean,
    val warningMessage: String? = null
)

data class AppSettings(
    val offlineMode: Boolean = false,
    val aiProvider: AiProviderType = AiProviderType.GROQ_FREE,
    val groqApiKey: String = "",
    val geminiApiKey: String = "",
    val customBaseUrl: String = "",
    val customApiKey: String = "",
    val customSttModel: String = "whisper-1",
    val customLlmModel: String = "llama3.2",
    val lockScreenNotificationEnabled: Boolean = false,
    val autoStartRecordingOnLockScreen: Boolean = false,
    val calendarSyncEnabled: Boolean = false,
    val selectedCalendarId: Long? = null,
    val selectedCalendarName: String = "",
    val selectedCalendarAccount: String = ""
)

data class DeviceCalendar(
    val id: Long,
    val displayName: String,
    val accountName: String,
    val accountType: String,
    val isDavx5: Boolean,
    val color: Int
)
