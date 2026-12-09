package dev.tehcmanmax.saynudge.domain

/**
 * Pure helpers for the spoken stop keyword "nudge" (spec 008, REQ-07).
 *
 * Only a case-insensitive final word `nudge` — or one of the ways speech-to-text commonly
 * mishears it ([NUDGE_SOUNDALIKES], e.g. "notch") — is removed (optionally surrounded by
 * whitespace / punctuation). Earlier occurrences and inflections such as `nudges` / `nudged`
 * are always preserved. Only ever applied to recordings that were finished by saying "nudge".
 */
internal val NUDGE_SOUNDALIKES = listOf("nudge", "notch", "nadge", "nodge", "nudj", "nuj")

private val trailingNudgeRegex = Regex(
    """(?i)(?:^|(?<=[^\p{L}\p{N}_'’]))(?:${NUDGE_SOUNDALIKES.joinToString("|")})[\p{P}\p{S}\s]*$"""
)

/** Separators that would dangle once the keyword is gone ("call mom, nudge" -> "call mom"). */
private const val DANGLING_SEPARATORS = ",;:-–—\"“‘'(["

fun stripTrailingNudge(text: String): String {
    val match = trailingNudgeRegex.find(text) ?: return text
    return text.substring(0, match.range.first)
        .trimEnd()
        .trimEnd { it in DANGLING_SEPARATORS || it.isWhitespace() }
}

/**
 * Safety net applied to a finished transcription of a recording that was stopped by voice:
 * strips a trailing keyword from both the transcript and the title. Engines already strip the
 * transcript before title/date extraction; this only guarantees the persisted text is clean.
 */
fun TranscriptionResult.withTrailingNudgeRemoved(): TranscriptionResult {
    val cleanedRaw = stripTrailingNudge(rawTranscript)
    val cleanedTitle = stripTrailingNudge(reminderTitle).ifBlank {
        cleanedRaw.ifBlank { EMPTY_VOICE_STOP_TITLE }
    }
    if (cleanedRaw == rawTranscript && cleanedTitle == reminderTitle) return this
    return copy(rawTranscript = cleanedRaw, reminderTitle = cleanedTitle)
}

internal const val EMPTY_VOICE_STOP_TITLE = "Voice reminder"
