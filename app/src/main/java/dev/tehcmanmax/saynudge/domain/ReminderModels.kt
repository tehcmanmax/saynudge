package dev.tehcmanmax.saynudge.domain

import androidx.compose.runtime.Immutable
import java.time.LocalDate
import java.time.LocalTime

enum class ReminderStatus {
    ACTIVE,
    BINNED
}

enum class WidgetSizePreset(
    val displayName: String,
    val titleSp: Float,
    val metaSp: Float,
    val rowVerticalPaddingDp: Int
) {
    COMPACT("Compact", titleSp = 12f, metaSp = 10f, rowVerticalPaddingDp = 4),
    NORMAL("Normal", titleSp = 14f, metaSp = 11f, rowVerticalPaddingDp = 7),
    LARGE("Large", titleSp = 16f, metaSp = 12.5f, rowVerticalPaddingDp = 10)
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
    ),
    OCEAN_DEPTHS(
        displayName = "Ocean Depths",
        subtitle = "Abyssal navy & glowing aqua"
    ),
    SUNSET_EMBER(
        displayName = "Sunset Ember",
        subtitle = "Warm charcoal & glowing amber"
    ),
    CYBER_LIME(
        displayName = "Cyber Lime",
        subtitle = "Graphite night & electric lime"
    ),
    ARCTIC_DAY(
        displayName = "Arctic Day",
        subtitle = "Crisp frost white & glacier blue",
        isLight = true
    ),
    SAKURA_BLUSH(
        displayName = "Sakura Blush",
        subtitle = "Soft petal pink & deep rose",
        isLight = true
    ),
    MINT_BREEZE(
        displayName = "Mint Breeze",
        subtitle = "Airy mint cream & deep teal",
        isLight = true
    )
}

enum class SherpaArchitecture {
    MOONSHINE_V2,
    PARAKEET_CTC,
    PARAKEET_TDT,
    WHISPER,
    SENSE_VOICE
}

/**
 * Curated offline neural speech-to-text models powered by `sherpa-onnx` (zero Google Services,
 * zero internet after download, modern accuracy & punctuation).
 */
enum class OfflineModelOption(
    val id: String,
    val displayName: String,
    val sizeLabel: String,
    val qualityTag: String,
    val shortEngineLabel: String,
    val architecture: SherpaArchitecture,
    val downloadUrl: String
) {
    MOONSHINE_V2_TINY_EN(
        id = "sherpa-moonshine-v2-tiny-en",
        displayName = "Moonshine v2 Tiny (English)",
        sizeLabel = "~29 MB",
        qualityTag = "Ultra-Light & Instant • Recommended EN",
        shortEngineLabel = "Moonshine Tiny",
        architecture = SherpaArchitecture.MOONSHINE_V2,
        downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-moonshine-tiny-en-quantized-2026-02-27.tar.bz2"
    ),
    PARAKEET_110M_EN(
        id = "sherpa-parakeet-110m-en",
        displayName = "NVIDIA Parakeet 110M (English)",
        sizeLabel = "~100 MB",
        qualityTag = "High Accuracy • Fast English",
        shortEngineLabel = "Parakeet 110M",
        architecture = SherpaArchitecture.PARAKEET_CTC,
        downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8.tar.bz2"
    ),
    MOONSHINE_V2_BASE_EN(
        id = "sherpa-moonshine-v2-base-en",
        displayName = "Moonshine v2 Base (English)",
        sizeLabel = "~106 MB",
        qualityTag = "High Accuracy • Punctuation",
        shortEngineLabel = "Moonshine Base",
        architecture = SherpaArchitecture.MOONSHINE_V2,
        downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-moonshine-base-en-quantized-2026-02-27.tar.bz2"
    ),
    WHISPER_TINY_MULTI(
        id = "sherpa-whisper-tiny",
        displayName = "OpenAI Whisper Tiny (99 Languages)",
        sizeLabel = "~111 MB",
        qualityTag = "Compact Multilingual • EN/DE/PL/UK/RU/ES/FR",
        shortEngineLabel = "Whisper Tiny",
        architecture = SherpaArchitecture.WHISPER,
        downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-tiny.tar.bz2"
    ),
    WHISPER_BASE_MULTI(
        id = "sherpa-whisper-base",
        displayName = "OpenAI Whisper Base (99 Languages)",
        sizeLabel = "~198 MB",
        qualityTag = "Higher-Accuracy Multilingual",
        shortEngineLabel = "Whisper Base",
        architecture = SherpaArchitecture.WHISPER,
        downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-base.tar.bz2"
    ),
    SENSE_VOICE_MULTI(
        id = "sherpa-sense-voice-small",
        displayName = "SenseVoice Small (EN / ZH / JA / KO)",
        sizeLabel = "~158 MB",
        qualityTag = "Ultra-Fast • Punctuation",
        shortEngineLabel = "SenseVoice",
        architecture = SherpaArchitecture.SENSE_VOICE,
        downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09.tar.bz2"
    ),
    MOONSHINE_V2_BASE_ES(
        id = "sherpa-moonshine-v2-base-es",
        displayName = "Moonshine v2 Base (Español)",
        sizeLabel = "~49 MB",
        qualityTag = "Compact & Accurate Spanish",
        shortEngineLabel = "Moonshine ES",
        architecture = SherpaArchitecture.MOONSHINE_V2,
        downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-moonshine-base-es-quantized-2026-02-27.tar.bz2"
    ),
    MOONSHINE_V2_BASE_UK(
        id = "sherpa-moonshine-v2-base-uk",
        displayName = "Moonshine v2 Base (Українська)",
        sizeLabel = "~106 MB",
        qualityTag = "High Accuracy Ukrainian",
        shortEngineLabel = "Moonshine UK",
        architecture = SherpaArchitecture.MOONSHINE_V2,
        downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-moonshine-base-uk-quantized-2026-02-27.tar.bz2"
    ),
    PARAKEET_V3_EU(
        id = "sherpa-parakeet-tdt-0.6b-v3",
        displayName = "NVIDIA Parakeet TDT v3 (25 EU Languages)",
        sizeLabel = "~465 MB",
        qualityTag = "High Accuracy • EN/DE/PL/UK/RU/ES/FR",
        shortEngineLabel = "Parakeet v3",
        architecture = SherpaArchitecture.PARAKEET_TDT,
        downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2"
    ),
    /** Moondream's further-trained Parakeet TDT v3 (CC BY 4.0), repacked from mldecode/parakeet-ultra-onnx-int8. */
    PARAKEET_ULTRA_EU(
        id = "sherpa-parakeet-ultra-int8",
        displayName = "Parakeet Ultra (25 EU Languages)",
        sizeLabel = "~450 MB",
        qualityTag = "Best Offline Accuracy • Noise-Robust • EN/DE/PL/UK/RU/ES/FR",
        shortEngineLabel = "Parakeet Ultra",
        architecture = SherpaArchitecture.PARAKEET_TDT,
        downloadUrl = "https://github.com/tehcmanmax/saynudge/releases/download/models-parakeet-ultra/sherpa-onnx-parakeet-ultra-int8.tar.bz2"
    );

    companion object {
        fun fromId(id: String?): OfflineModelOption =
            entries.firstOrNull { it.id == id } ?: MOONSHINE_V2_TINY_EN
    }
}

/** Speech engines in the order Settings lists them: the private on-device engine comes first. */
enum class AiProviderType(
    val displayName: String,
    val subtitle: String,
    val defaultSttModel: String,
    val defaultLlmModel: String
) {
    OFFLINE_ONLY(
        displayName = "On-Device Offline (Default)",
        subtitle = "Moonshine v2, Parakeet, Whisper or SenseVoice on your phone • 0 bytes sent",
        defaultSttModel = "on-device",
        defaultLlmModel = "local-nlp"
    ),
    GROQ_FREE(
        displayName = "Groq Free Tier",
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
    );

    companion object {
        val DEFAULT: AiProviderType = OFFLINE_ONLY

        /**
         * Engine for a stored preference. Nothing stored means the user never picked one: they get
         * the on-device default, unless they already saved a Groq key back when Groq was the
         * implicit default, so an update never silently drops their working cloud setup.
         */
        fun resolveStored(storedName: String?, hasGroqKey: Boolean): AiProviderType =
            storedName?.let { name -> entries.firstOrNull { it.name == name } }
                ?: if (hasGroqKey) GROQ_FREE else DEFAULT
    }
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

@Immutable
data class AppSettings(
    val offlineMode: Boolean = false,
    val themePreset: AppThemePreset = AppThemePreset.AMETHYST,
    val widgetSizePreset: WidgetSizePreset = WidgetSizePreset.NORMAL,
    val resetHour: Int = ReminderLifecyclePolicy.RESET_HOUR,
    val resetMinute: Int = ReminderLifecyclePolicy.RESET_MINUTE,
    val aiProvider: AiProviderType = AiProviderType.DEFAULT,
    val groqApiKey: String = "",
    val geminiApiKey: String = "",
    val geminiModel: String = "",
    val customBaseUrl: String = "",
    val customApiKey: String = "",
    val customSttModel: String = "whisper-1",
    val customLlmModel: String = "llama3.2",
    val offlineVoskModelId: String = OfflineModelOption.MOONSHINE_V2_TINY_EN.id,
    val calendarSyncEnabled: Boolean = false,
    val useParakeetype: Boolean = false,
    val selectedCalendarId: Long? = null,
    val selectedCalendarName: String = "",
    val selectedCalendarAccount: String = "",
    val reminderSortOrder: ReminderSortOrder = ReminderSortOrder.DEFAULT,
    /** Opt-in: finish a capture recording on its own once the user pauses after speaking. */
    val autoStopOnSilence: Boolean = false,
    /** Pause that finishes the recording when [autoStopOnSilence] is on. */
    val autoStopSilenceMs: Long = AutoStopSilence.DEFAULT_MS
) {
    val resetTime: LocalTime
        get() = LocalTime.of(resetHour.coerceIn(0, 23), resetMinute.coerceIn(0, 59))
}

@Immutable
data class DeviceCalendar(
    val id: Long,
    val displayName: String,
    val accountName: String,
    val accountType: String,
    val isDavx5: Boolean,
    val color: Int
)

/** Pause lengths offered for the opt-in silence auto-stop (Parakeetype's instant mode uses 2 s). */
object AutoStopSilence {
    const val DEFAULT_MS = 2_000L
    val OPTIONS_MS: List<Long> = listOf(1_500L, 2_000L, 3_000L, 5_000L)

    /** Snaps a stored value to the nearest offered option, so a bad value can never disable stopping. */
    fun sanitize(ms: Long?): Long =
        if (ms == null) DEFAULT_MS else OPTIONS_MS.minBy { kotlin.math.abs(it - ms) }

    fun label(ms: Long): String =
        if (ms % 1_000L == 0L) "${ms / 1_000L} s" else "${ms / 1_000L}.${(ms % 1_000L) / 100L} s"
}
