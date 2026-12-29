package dev.tehcmanmax.saynudge.domain

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class VoiceEditTarget(val displayLabel: String) {
    TASK("Task"),
    DATE("Date"),
    TIME("Time"),
    ALL("All fields")
}

data class VoiceEditDraft(
    val title: String,
    val dateInput: String,
    val timeInput: String
)

data class VoiceEditApplyResult(
    val draft: VoiceEditDraft,
    val errorMessage: String? = null
)

/**
 * Pure, JVM-testable parser that applies a spoken [TranscriptionResult] to an
 * [EditReminderDialog] draft for a specific [VoiceEditTarget] without auto-saving.
 */
object VoiceEditFieldParser {

    private val FALLBACK_PLACEHOLDER_TITLES = setOf(
        "voice reminder",
        "voice reminder (audio saved)",
        "voice reminder (offline audio saved)",
        "no speech heard"
    )
    private val TIME_24H_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

    private val CLEAR_DATE_PHRASES = setOf(
        "clear",
        "clear date",
        "clear the date",
        "none",
        "no date",
        "remove",
        "remove date",
        "remove the date",
        "delete date",
        "reset date"
    )

    private val CLEAR_TIME_PHRASES = setOf(
        "clear",
        "clear time",
        "clear the time",
        "none",
        "no time",
        "remove",
        "remove time",
        "remove the time",
        "delete time",
        "reset time"
    )

    fun apply(
        target: VoiceEditTarget,
        current: VoiceEditDraft,
        transcription: TranscriptionResult,
        now: ZonedDateTime,
        resetTime: LocalTime = ReminderLifecyclePolicy.DEFAULT_RESET_TIME
    ): VoiceEditApplyResult {
        val raw = transcription.rawTranscript.trim()
        val usableTitle = transcription.reminderTitle
            .trim()
            .takeIf { it.isNotBlank() && it.lowercase(Locale.US) !in FALLBACK_PLACEHOLDER_TITLES }

        if (raw.isBlank() && usableTitle == null) {
            return VoiceEditApplyResult(
                draft = current,
                errorMessage = "Didn't catch any speech for ${target.displayLabel}. Try again."
            )
        }

        val localParsed = NaturalDateParser.parse(raw, now, resetTime)
        val normalizedCommand = raw
            .lowercase(Locale.US)
            .trim()
            .trimEnd('.', '!', ',', '?')
            .replace(Regex("""\s+"""), " ")

        return when (target) {
            VoiceEditTarget.TASK -> applyTask(current, raw, usableTitle)
            VoiceEditTarget.DATE -> applyDate(current, raw, normalizedCommand, transcription, localParsed)
            VoiceEditTarget.TIME -> applyTime(current, raw, normalizedCommand, transcription, localParsed, now, resetTime)
            VoiceEditTarget.ALL -> applyAll(current, raw, usableTitle, transcription, localParsed)
        }
    }

    private fun applyTask(
        current: VoiceEditDraft,
        raw: String,
        usableTitle: String?
    ): VoiceEditApplyResult {
        val source = usableTitle ?: raw
        val cleaned = NaturalDateParser.cleanReminderTitle(source).trim()
        if (cleaned.isBlank()) {
            return VoiceEditApplyResult(
                draft = current,
                errorMessage = "Didn't catch any task text. Try again."
            )
        }
        return VoiceEditApplyResult(
            draft = current.copy(title = cleaned),
            errorMessage = null
        )
    }

    private fun resolveDateCandidate(
        normalizedCommand: String,
        transcription: TranscriptionResult,
        localParsed: ParsedDateResult
    ): LocalDate? {
        if (transcription.scheduledDate != null) return transcription.scheduledDate
        if (localParsed.scheduledDate != null) return localParsed.scheduledDate
        return ReminderLifecyclePolicy.parseLocalDateOrNull(normalizedCommand)
    }

    private fun resolveTimeCandidate(
        raw: String,
        transcription: TranscriptionResult,
        localParsed: ParsedDateResult,
        now: ZonedDateTime,
        resetTime: LocalTime
    ): LocalTime? {
        NaturalDateParser.extractSingleUnambiguousClockTime(raw)?.let { return it }
        transcription.scheduledTime?.let { return it }
        localParsed.scheduledTime?.let { return it }
        NaturalDateParser.parseExplicitClockTimeOrNull(raw)?.let { return it }
        return if (raw.isNotBlank()) {
            NaturalDateParser.parse("at $raw", now, resetTime).scheduledTime
        } else {
            null
        }
    }

    private fun applyDate(
        current: VoiceEditDraft,
        raw: String,
        normalizedCommand: String,
        transcription: TranscriptionResult,
        localParsed: ParsedDateResult
    ): VoiceEditApplyResult {
        if (normalizedCommand in CLEAR_DATE_PHRASES) {
            return VoiceEditApplyResult(
                draft = current.copy(dateInput = ""),
                errorMessage = null
            )
        }

        val resolvedDate = resolveDateCandidate(normalizedCommand, transcription, localParsed)
        if (resolvedDate != null) {
            return VoiceEditApplyResult(
                draft = current.copy(dateInput = resolvedDate.toString()),
                errorMessage = null
            )
        }

        val snippet = (raw.ifBlank { transcription.reminderTitle }).take(48)
        return VoiceEditApplyResult(
            draft = current,
            errorMessage = "Couldn't parse a date from '$snippet'"
        )
    }

    private fun applyTime(
        current: VoiceEditDraft,
        raw: String,
        normalizedCommand: String,
        transcription: TranscriptionResult,
        localParsed: ParsedDateResult,
        now: ZonedDateTime,
        resetTime: LocalTime
    ): VoiceEditApplyResult {
        if (normalizedCommand in CLEAR_TIME_PHRASES) {
            return VoiceEditApplyResult(
                draft = current.copy(timeInput = ""),
                errorMessage = null
            )
        }

        val resolvedTime = resolveTimeCandidate(raw, transcription, localParsed, now, resetTime)
        if (resolvedTime != null) {
            return VoiceEditApplyResult(
                draft = current.copy(timeInput = TIME_24H_FMT.format(resolvedTime)),
                errorMessage = null
            )
        }

        val snippet = (raw.ifBlank { transcription.reminderTitle }).take(48)
        return VoiceEditApplyResult(
            draft = current,
            errorMessage = "Couldn't parse a time from '$snippet'"
        )
    }

    private fun applyAll(
        current: VoiceEditDraft,
        raw: String,
        usableTitle: String?,
        transcription: TranscriptionResult,
        localParsed: ParsedDateResult
    ): VoiceEditApplyResult {
        val rawTitleSource = when {
            usableTitle != null -> usableTitle
            localParsed.cleanedText.isNotBlank() -> localParsed.cleanedText
            else -> raw
        }
        val candidateTitle = NaturalDateParser.cleanReminderTitle(rawTitleSource).trim()
        val nextTitle = candidateTitle.ifBlank { current.title }

        val resolvedDate = transcription.scheduledDate ?: localParsed.scheduledDate
        val nextDate = resolvedDate?.toString() ?: current.dateInput

        val resolvedTime = NaturalDateParser.extractSingleUnambiguousClockTime(raw)
            ?: transcription.scheduledTime
            ?: localParsed.scheduledTime
        val nextTime = if (resolvedTime != null) TIME_24H_FMT.format(resolvedTime) else current.timeInput

        return VoiceEditApplyResult(
            draft = VoiceEditDraft(
                title = nextTitle,
                dateInput = nextDate,
                timeInput = nextTime
            ),
            errorMessage = null
        )
    }
}
