package dev.tehcmanmax.saynudge.domain

import java.time.LocalDate
import java.time.LocalTime

enum class ReminderStatus {
    ACTIVE,
    BINNED
}

enum class AppThemePreset(
    val displayName: String,
    val subtitle: String,
    val isLight: Boolean = false
) {
    AMETHYST(
        displayName = "Amethyst Purple",
        subtitle = "Signature deep violet & electric purple"
    ),
    MIDNIGHT_INDIGO(
        displayName = "Midnight Indigo",
        subtitle = "Deep navy slate & crisp indigo"
    ),
    EMERALD_NOIR(
        displayName = "Emerald Noir",
        subtitle = "Dark privacy pine & bright emerald"
    ),
    CRIMSON_VELVET(
        displayName = "Crimson Velvet",
        subtitle = "Rich plum night & vivid rose-magenta"
    ),
    OLED_MONO(
        displayName = "OLED Monochrome",
        subtitle = "Pure black & crisp silver contrast"
    ),
    DAYLIGHT_LAVENDER(
        displayName = "Daylight Lavender",
        subtitle = "Clean light surface & royal purple",
        isLight = true
    )
}

enum class OfflineModelOption(
    val id: String,
    val displayName: String,
    val sizeLabel: String,
    val downloadUrl: String
) {
    EN_US(
        id = "vosk-model-small-en-us-0.15",
        displayName = "English (US)",
        sizeLabel = "~40 MB",
        downloadUrl = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
    ),
    DE(
        id = "vosk-model-small-de-0.15",
        displayName = "Deutsch (German)",
        sizeLabel = "~45 MB",
        downloadUrl = "https://alphacephei.com/vosk/models/vosk-model-small-de-0.15.zip"
    ),
    PL(
        id = "vosk-model-small-pl-0.22",
        displayName = "Polski (Polish)",
        sizeLabel = "~50 MB",
        downloadUrl = "https://alphacephei.com/vosk/models/vosk-model-small-pl-0.22.zip"
    ),
    UK(
        id = "vosk-model-small-uk-v3-small",
        displayName = "Українська (Ukrainian)",
        sizeLabel = "~133 MB",
        downloadUrl = "https://alphacephei.com/vosk/models/vosk-model-small-uk-v3-small.zip"
    ),
    RU(
        id = "vosk-model-small-ru-0.22",
        displayName = "Русский (Russian)",
        sizeLabel = "~45 MB",
        downloadUrl = "https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip"
    ),
    ES(
        id = "vosk-model-small-es-0.42",
        displayName = "Español (Spanish)",
        sizeLabel = "~39 MB",
        downloadUrl = "https://alphacephei.com/vosk/models/vosk-model-small-es-0.42.zip"
    ),
    FR(
        id = "vosk-model-small-fr-0.22",
        displayName = "Français (French)",
        sizeLabel = "~41 MB",
        downloadUrl = "https://alphacephei.com/vosk/models/vosk-model-small-fr-0.22.zip"
    );

    companion object {
        fun fromId(id: String?): OfflineModelOption =
            entries.firstOrNull { it.id == id } ?: EN_US
    }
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
        subtitle = "Auto-detects best available Flash model for your key • Single-pass audio + date parsing",
        defaultSttModel = "auto",
        defaultLlmModel = "auto"
    ),
    CUSTOM_OPENAI(
        displayName = "Self-Hosted / Custom OpenAI API",
        subtitle = "Connect your own Whisper / Ollama / LocalAI server",
        defaultSttModel = "whisper-1",
        defaultLlmModel = "llama3.2"
    ),
    OFFLINE_ONLY(
        displayName = "On-Device Offline Engine",
        subtitle = "Local Vosk offline model + Android on-device recognizer + local date parser • 0 bytes sent",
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
    val themePreset: AppThemePreset = AppThemePreset.AMETHYST,
    val resetHour: Int = ReminderLifecyclePolicy.RESET_HOUR,
    val resetMinute: Int = ReminderLifecyclePolicy.RESET_MINUTE,
    val aiProvider: AiProviderType = AiProviderType.GROQ_FREE,
    val groqApiKey: String = "",
    val geminiApiKey: String = "",
    val geminiModel: String = "",
    val customBaseUrl: String = "",
    val customApiKey: String = "",
    val customSttModel: String = "whisper-1",
    val customLlmModel: String = "llama3.2",
    val offlineVoskModelId: String = OfflineModelOption.EN_US.id,
    val lockScreenNotificationEnabled: Boolean = false,
    val autoStartRecordingOnLockScreen: Boolean = false,
    val calendarSyncEnabled: Boolean = false,
    val selectedCalendarId: Long? = null,
    val selectedCalendarName: String = "",
    val selectedCalendarAccount: String = ""
) {
    val resetTime: LocalTime
        get() = LocalTime.of(resetHour.coerceIn(0, 23), resetMinute.coerceIn(0, 59))
}

data class DeviceCalendar(
    val id: Long,
    val displayName: String,
    val accountName: String,
    val accountType: String,
    val isDavx5: Boolean,
    val color: Int
)
