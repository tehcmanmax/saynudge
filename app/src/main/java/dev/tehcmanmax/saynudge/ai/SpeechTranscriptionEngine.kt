package dev.tehcmanmax.saynudge.ai

import dev.tehcmanmax.saynudge.domain.NaturalDateParser
import dev.tehcmanmax.saynudge.domain.ReminderLifecyclePolicy
import dev.tehcmanmax.saynudge.domain.TranscriptionResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalTime
import java.time.ZonedDateTime

interface SpeechTranscriptionEngine {
    suspend fun transcribeAndParse(
        audioFile: File,
        now: ZonedDateTime,
        resetTime: LocalTime = ReminderLifecyclePolicy.DEFAULT_RESET_TIME
    ): TranscriptionResult
}

@Serializable
data class ExtractedReminderPayload(
    val rawTranscript: String? = null,
    val reminderText: String? = null,
    val scheduledDate: String? = null,
    val scheduledTime: String? = null,
    val hasExplicitDate: Boolean? = null
)

object ExtractionJsonHelper {
    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    fun buildExtractionPrompt(
        now: ZonedDateTime,
        transcript: String? = null,
        resetTime: LocalTime = ReminderLifecyclePolicy.DEFAULT_RESET_TIME
    ): String {
        val logicalToday = ReminderLifecyclePolicy.logicalDayOf(now, resetTime)
        val resetLabel = ReminderLifecyclePolicy.formatResetTime(resetTime)
        val header = buildString {
            appendLine("You extract concise reminder details from voice recordings.")
            appendLine("Current local timestamp: ${now.toLocalDate()} ${now.toLocalTime().withSecond(0).withNano(0)} (${now.dayOfWeek}, timezone ${now.zone}).")
            appendLine("Logical day resets at $resetLabel, so logical today is $logicalToday.")
            appendLine("Return ONLY valid JSON with these exact keys:")
            appendLine("""{"rawTranscript":"verbatim speech","reminderText":"clean actionable task","scheduledDate":"YYYY-MM-DD or null","scheduledTime":"HH:mm (24h) or null","hasExplicitDate":true or false}""")
            appendLine("Rules:")
            appendLine("- Set hasExplicitDate=true ONLY when the speaker mentions a specific date, weekday, relative day (today/tomorrow), or duration (in 2 hours).")
            appendLine("- scheduledDate must always be the actual future calendar date (YYYY-MM-DD) when the reminder fires (e.g., if current local timestamp is ${now.toLocalDate()} before $resetLabel and the user says 'in 10 minutes' or 'at 02:00', use ${now.toLocalDate()}, not $logicalToday).")
            appendLine("- If no date is mentioned, set scheduledDate=null and hasExplicitDate=false.")
            appendLine("- Preserve the speaker's original language in rawTranscript and reminderText.")
        }
        return if (transcript != null) {
            "$header\nTranscript:\n$transcript"
        } else {
            "$header\nTranscribe the attached audio verbatim into rawTranscript and extract the reminder fields."
        }
    }

    fun parsePayloadToResult(
        jsonBody: String,
        fallbackTranscript: String?,
        now: ZonedDateTime,
        engineLabel: String,
        usedNetwork: Boolean,
        resetTime: LocalTime = ReminderLifecyclePolicy.DEFAULT_RESET_TIME
    ): TranscriptionResult {
        val cleanedJson = stripCodeFences(jsonBody)
        val payload = runCatching {
            json.decodeFromString(ExtractedReminderPayload.serializer(), cleanedJson)
        }.getOrNull()

        val raw = payload?.rawTranscript?.takeIf { it.isNotBlank() }
            ?: fallbackTranscript?.takeIf { it.isNotBlank() }
            ?: ""

        val localFallback = NaturalDateParser.parse(raw, now, resetTime)
        val parsedDate = ReminderLifecyclePolicy.parseLocalDateOrNull(payload?.scheduledDate)
            ?: localFallback.scheduledDate
        val parsedTime = ReminderLifecyclePolicy.parseLocalTimeOrNull(payload?.scheduledTime)
            ?: localFallback.scheduledTime
        val explicitDate = payload?.hasExplicitDate ?: (parsedDate != null || localFallback.hasExplicitDate)
        val title = payload?.reminderText?.takeIf { it.isNotBlank() }
            ?: localFallback.cleanedText.ifBlank { raw }

        return TranscriptionResult(
            rawTranscript = raw,
            reminderTitle = title,
            scheduledDate = parsedDate,
            scheduledTime = parsedTime,
            hasExplicitDate = explicitDate && parsedDate != null,
            engineLabel = engineLabel,
            usedNetwork = usedNetwork
        )
    }

    fun stripCodeFences(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return trimmed
        val firstNewline = trimmed.indexOf('\n')
        val withoutStart = if (firstNewline >= 0) trimmed.substring(firstNewline + 1) else trimmed.removePrefix("```")
        return withoutStart.removeSuffix("```").trim()
    }
}
