package dev.tehcmanmax.saynudge.ai

import dev.tehcmanmax.saynudge.domain.NaturalDateParser
import dev.tehcmanmax.saynudge.domain.ReminderLifecyclePolicy
import dev.tehcmanmax.saynudge.domain.TranscriptionResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.OffsetTime
import java.time.ZonedDateTime

interface SpeechTranscriptionEngine {
    suspend fun transcribeAndParse(
        audioFile: File,
        now: ZonedDateTime,
        resetTime: LocalTime = ReminderLifecyclePolicy.DEFAULT_RESET_TIME
    ): TranscriptionResult

    /**
     * Same as [transcribeAndParse], but [transcriptCleaner] (e.g. removing the spoken "nudge"
     * stop keyword) is applied to the transcript BEFORE title/date extraction. Engines that
     * cannot intercept their transcript fall back to cleaning the finished result.
     */
    suspend fun transcribeAndParse(
        audioFile: File,
        now: ZonedDateTime,
        resetTime: LocalTime,
        transcriptCleaner: (String) -> String
    ): TranscriptionResult {
        val result = transcribeAndParse(audioFile, now, resetTime)
        return result.copy(
            rawTranscript = transcriptCleaner(result.rawTranscript),
            reminderTitle = transcriptCleaner(result.reminderTitle).ifBlank { result.reminderTitle }
        )
    }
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
        resetTime: LocalTime = ReminderLifecyclePolicy.DEFAULT_RESET_TIME,
        endsWithStopKeyword: Boolean = false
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
            appendLine("- 'today' and 'tonight' always mean the current calendar date ${now.toLocalDate()}, even between midnight and $resetLabel; never resolve them to $logicalToday.")
            appendLine("- scheduledTime must always be the speaker's exact local wall-clock time in 24-hour HH:mm format (e.g., '5 p.m.' -> '17:00', '9:30 a.m.' -> '09:30'); NEVER convert to UTC or add/subtract any timezone offset.")
            appendLine("- If no date is mentioned, set scheduledDate=null and hasExplicitDate=false.")
            appendLine("- Preserve the speaker's original language in rawTranscript and reminderText.")
            appendLine("- reminderText is only the task: leave out the date and time words (e.g. 'tomorrow at 8 p.m.'), they belong in scheduledDate and scheduledTime.")
            appendLine("- Write times with a lowercase 'a.m.' / 'p.m.' (e.g. '8 p.m.'), never 'P.M.' or 'PM'.")
            if (endsWithStopKeyword) {
                appendLine("- The speaker ended the recording by saying the stop word \"nudge\" as the very last word; it is a command, not part of the reminder, so leave it out of rawTranscript and reminderText.")
            }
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
        resetTime: LocalTime = ReminderLifecyclePolicy.DEFAULT_RESET_TIME,
        transcriptCleaner: ((String) -> String)? = null
    ): TranscriptionResult {
        val cleanedJson = stripCodeFences(jsonBody)
        val decoded = runCatching {
            json.decodeFromString(ExtractedReminderPayload.serializer(), cleanedJson)
        }.getOrNull()
        val payload = if (decoded != null && transcriptCleaner != null) {
            decoded.copy(
                rawTranscript = decoded.rawTranscript?.let(transcriptCleaner),
                reminderText = decoded.reminderText?.let(transcriptCleaner)
            )
        } else {
            decoded
        }

        val raw = payload?.rawTranscript?.takeIf { it.isNotBlank() }
            ?: fallbackTranscript?.takeIf { it.isNotBlank() }
            ?: ""

        val localFallback = NaturalDateParser.parse(raw, now, resetTime)
        val parsedDate = parseExtractedDate(payload?.scheduledDate, now)
            ?: localFallback.scheduledDate
        val referenceDate = parsedDate ?: now.toLocalDate()
        val llmTime = parseExtractedTime(payload?.scheduledTime, now, referenceDate)
        val unambiguousSpokenTime = NaturalDateParser.extractSingleUnambiguousClockTime(raw)
        val parsedTime = unambiguousSpokenTime ?: llmTime ?: localFallback.scheduledTime
        val explicitDate = when {
            payload?.hasExplicitDate == true -> true
            payload?.scheduledDate == null && localFallback.hasExplicitDate -> true
            else -> payload?.hasExplicitDate ?: (parsedDate != null || localFallback.hasExplicitDate)
        }
        val llmTitle = payload?.reminderText?.takeIf { it.isNotBlank() }
        val title = when {
            // The model may still echo the date in its task text; the schedule has its own fields.
            llmTitle != null && (parsedDate != null || parsedTime != null) ->
                NaturalDateParser.parse(llmTitle, now, resetTime).cleanedText.ifBlank { llmTitle }
            llmTitle != null -> llmTitle
            else -> localFallback.cleanedText.ifBlank { raw }
        }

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

    internal fun parseExtractedDate(rawDate: String?, now: ZonedDateTime): LocalDate? {
        val clean = rawDate?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        ReminderLifecyclePolicy.parseLocalDateOrNull(clean)?.let { return it }
        runCatching { OffsetDateTime.parse(clean).atZoneSameInstant(now.zone).toLocalDate() }
            .getOrNull()?.let { return it }
        runCatching { ZonedDateTime.parse(clean).withZoneSameInstant(now.zone).toLocalDate() }
            .getOrNull()?.let { return it }
        runCatching { LocalDateTime.parse(clean).toLocalDate() }
            .getOrNull()?.let { return it }
        return null
    }

    internal fun parseExtractedTime(
        rawTime: String?,
        now: ZonedDateTime,
        referenceDate: LocalDate = now.toLocalDate()
    ): LocalTime? {
        val clean = rawTime?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        ReminderLifecyclePolicy.parseLocalTimeOrNull(clean)?.let { return it }
        runCatching {
            OffsetTime.parse(clean).atDate(referenceDate).atZoneSameInstant(now.zone).toLocalTime()
        }.getOrNull()?.let { return it }
        runCatching { OffsetDateTime.parse(clean).atZoneSameInstant(now.zone).toLocalTime() }
            .getOrNull()?.let { return it }
        runCatching { ZonedDateTime.parse(clean).withZoneSameInstant(now.zone).toLocalTime() }
            .getOrNull()?.let { return it }
        runCatching { LocalDateTime.parse(clean).toLocalTime() }
            .getOrNull()?.let { return it }
        return NaturalDateParser.parseExplicitClockTimeOrNull(clean)
    }

    fun stripCodeFences(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return trimmed
        val firstNewline = trimmed.indexOf('\n')
        val withoutStart = if (firstNewline >= 0) trimmed.substring(firstNewline + 1) else trimmed.removePrefix("```")
        return withoutStart.removeSuffix("```").trim()
    }
}
