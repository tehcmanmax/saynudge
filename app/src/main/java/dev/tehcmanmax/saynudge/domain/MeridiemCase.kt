package dev.tehcmanmax.saynudge.domain

/**
 * Speech-to-text models write the part of day in all sorts of ways after a clock time:
 * "8 P.M.", "8 PM", "8pm", "8 p.m". Saynudge always shows it the same way, lowercase with
 * dots: "8 p.m.". Only an a.m. / p.m. that directly follows an hour (digits, "8:30", or a
 * spelled-out hour such as "eight") is touched, so the words "I am" / "PM" elsewhere stay.
 */
private val meridiemAfterTimeRegex = Regex(
    """(?<![\p{L}\p{N}])(\d{1,2}(?:[:.][0-5]\d)?|twelve|eleven|ten|nine|eight|seven|six|five|four|three|two|one)((?:\s+o['’]?\s*clock)?)\s*([ap])\.?\s?m\b\.?""",
    RegexOption.IGNORE_CASE
)

fun normalizeMeridiemCase(text: String): String =
    meridiemAfterTimeRegex.replace(text) { match ->
        val hour = match.groupValues[1]
        val oClock = match.groupValues[2]
        val letter = match.groupValues[3].lowercase()
        "$hour$oClock $letter.m."
    }

/** Applies [normalizeMeridiemCase] to the saved transcript and the reminder text. */
fun TranscriptionResult.withLowercaseMeridiem(): TranscriptionResult {
    val raw = normalizeMeridiemCase(rawTranscript)
    val title = normalizeMeridiemCase(reminderTitle)
    if (raw == rawTranscript && title == reminderTitle) return this
    return copy(rawTranscript = raw, reminderTitle = title)
}
