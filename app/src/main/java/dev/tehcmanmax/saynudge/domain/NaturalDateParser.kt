package dev.tehcmanmax.saynudge.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters

data class ParsedDateResult(
    val cleanedText: String,
    val scheduledDate: LocalDate?,
    val scheduledTime: LocalTime?,
    val hasExplicitDate: Boolean
)

/**
 * Deterministic, zero-network natural-language date & time extractor for spoken reminders.
 * Used both as the primary parser in Offline Mode and as a reliable fallback when online
 * LLM extraction is unavailable or returns partial output.
 */
object NaturalDateParser {

    private val halfHourDurationRegex = Regex(
        """\bin\s+(?:a\s+)?half\s+(?:an\s+)?hour\b""",
        RegexOption.IGNORE_CASE
    )

    private val relativeDurationRegex = Regex(
        """\bin\s+(\d+|a|an|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|fifteen|twenty[- ]five|twenty|thirty|forty[- ]five|forty|fifty|sixty)\s+(minute|minutes|min|mins|hour|hours|hr|hrs|day|days|week|weeks)\b""",
        RegexOption.IGNORE_CASE
    )

    private val isoDateRegex = Regex("""\b(20\d{2})-(\d{1,2})-(\d{1,2})\b""")

    private val slashDateRegex = Regex("""\b(\d{1,2})/(\d{1,2})(?:/(20\d{2}|\d{2}))?\b""")

    private val monthNamePattern =
        "(january|jan|february|feb|march|mar|april|apr|may|june|jun|july|jul|august|aug|september|sept|sep|october|oct|november|nov|december|dec)"

    private val monthDayRegex = Regex(
        """\b(?:on\s+)?$monthNamePattern\.?\s+(\d{1,2})(?:st|nd|rd|th)?(?:,?\s*(20\d{2}))?\b""",
        RegexOption.IGNORE_CASE
    )

    private val dayMonthRegex = Regex(
        """\b(?:on\s+)?(?:the\s+)?(\d{1,2})(?:st|nd|rd|th)?\s+(?:of\s+)?$monthNamePattern\.?(?:,?\s*(20\d{2}))?\b""",
        RegexOption.IGNORE_CASE
    )

    private val weekdayRegex = Regex(
        """\b(?:(next|this)\s+|on\s+)?(monday|mon|tuesday|tues|tue|wednesday|wed|thursday|thurs|thur|thu|friday|fri|saturday|sat|sunday|sun)\b""",
        RegexOption.IGNORE_CASE
    )

    private const val HOUR_WORD_PATTERN =
        "(?:twelve|eleven|ten|nine|eight|seven|six|five|four|three|two|one)"

    private const val TENS_COMPOUND_PATTERN =
        "(?:(?:twenty|thirty|forty|fifty)[- ](?:nine|eight|seven|six|five|four|three|two|one))"

    private const val MINUTE_WORD_PATTERN =
        "(?:$TENS_COMPOUND_PATTERN|fifty|forty|thirty|twenty|nineteen|eighteen|seventeen|sixteen|fifteen|fourteen|thirteen|twelve|eleven|ten|(?:oh|o)['’]?\\s*(?:nine|eight|seven|six|five|four|three|two|one))"

    private const val MERIDIEM_PATTERN =
        "(a\\.?\\s*m\\.?|p\\.?\\s*m\\.?)"

    private val explicitTimeRegex = Regex(
        """\b(?:at\s+)?(\d{1,2})(?:(?::|\.)([0-5]\d)|\s+o['’]?\s*clock)?\s*$MERIDIEM_PATTERN(?![A-Za-z])""",
        RegexOption.IGNORE_CASE
    )

    private val wordExplicitTimeRegex = Regex(
        """\b(?:at\s+)?($HOUR_WORD_PATTERN)(?:\s+(?:o['’]?\s*clock|($MINUTE_WORD_PATTERN)))?\s+$MERIDIEM_PATTERN(?![A-Za-z])""",
        RegexOption.IGNORE_CASE
    )

    private val time24hRegex = Regex(
        """\b(?:at\s+)?([01]?\d|2[0-3]):([0-5]\d)\b""",
        RegexOption.IGNORE_CASE
    )

    private val oClockTimeRegex = Regex(
        """\b(?:at\s+)?(\d{1,2}|$HOUR_WORD_PATTERN)\s+o['’]?\s*clock\b""",
        RegexOption.IGNORE_CASE
    )

    private val timeHourOnlyWithAtRegex = Regex(
        """\bat\s+(\d{1,2})\b(?!\s*(?:/|-|st|nd|rd|th|minutes?|mins?|hours?|hrs?|days?|weeks?|%|percent))""",
        RegexOption.IGNORE_CASE
    )

    private val wordHourWithAtRegex = Regex(
        """\bat\s+($HOUR_WORD_PATTERN)(?:\s+($MINUTE_WORD_PATTERN)\b|\b(?=$|[,.;:!?]|\s+(?:to|for|and|or|on|in|about|with|then|sharp|today|tomorrow|tonight|this|next|monday|mon|tuesday|tues|tue|wednesday|wed|thursday|thurs|thur|thu|friday|fri|saturday|sat|sunday|sun)\b))""",
        RegexOption.IGNORE_CASE
    )

    private val relativeAnchorRegex = Regex(
        """\b(?:before|after|earlier|later|prior\s+to|ahead\s+of|minus|plus)\b""",
        RegexOption.IGNORE_CASE
    )

    private val pmContextHintRegex = Regex(
        """\b(?:afternoon|evening|tonight|at\s+night)\b""",
        RegexOption.IGNORE_CASE
    )

    private val amContextHintRegex = Regex(
        """\bmorning\b""",
        RegexOption.IGNORE_CASE
    )

    private val leadingFillerRegex = Regex(
        """^\s*(?:hey\s+saynudge[,]?\s*)?(?:please\s+)?(?:remind\s+me\s+(?:to\s+|about\s+|that\s+)?|don'?t\s+forget\s+(?:to\s+)?|remember\s+(?:to\s+)?|note\s+to\s+self[,]?\s*|set\s+a\s+reminder\s+(?:to\s+|for\s+)?)\s*""",
        RegexOption.IGNORE_CASE
    )

    fun parse(
        rawTranscript: String,
        now: ZonedDateTime,
        resetTime: LocalTime = ReminderLifecyclePolicy.DEFAULT_RESET_TIME
    ): ParsedDateResult {
        val trimmed = rawTranscript.trim()
        if (trimmed.isEmpty()) {
            return ParsedDateResult(
                cleanedText = "",
                scheduledDate = null,
                scheduledTime = null,
                hasExplicitDate = false
            )
        }

        val logicalToday = ReminderLifecyclePolicy.logicalDayOf(now, resetTime)
        var detectedDate: LocalDate? = null
        var detectedTime: LocalTime? = null
        var explicitDate = false

        // 1. Relative durations: "in half an hour", "in 30 minutes", "in 2 hours", "in 3 days", "in 1 week"
        if (halfHourDurationRegex.containsMatchIn(trimmed)) {
            val target = now.plusMinutes(30L)
            detectedDate = target.toLocalDate()
            detectedTime = target.toLocalTime().withNano(0)
            explicitDate = true
        }

        if (detectedDate == null) {
            relativeDurationRegex.find(trimmed)?.let { match ->
                val amount = parseNumberWord(match.groupValues[1])
                val unit = match.groupValues[2].lowercase()
                if (amount != null && amount > 0) {
                    when {
                        unit.startsWith("min") -> {
                            val target = now.plusMinutes(amount.toLong())
                            detectedDate = target.toLocalDate()
                            detectedTime = target.toLocalTime().withNano(0)
                            explicitDate = true
                        }
                        unit.startsWith("h") -> {
                            val target = now.plusHours(amount.toLong())
                            detectedDate = target.toLocalDate()
                            detectedTime = target.toLocalTime().withNano(0)
                            explicitDate = true
                        }
                        unit.startsWith("day") -> {
                            detectedDate = logicalToday.plusDays(amount.toLong())
                            explicitDate = true
                        }
                        unit.startsWith("week") -> {
                            detectedDate = logicalToday.plusWeeks(amount.toLong())
                            explicitDate = true
                        }
                    }
                }
            }
        }

        // 2. Explicit ISO / Month-Day / Day-Month / Slash dates
        if (detectedDate == null) {
            isoDateRegex.find(trimmed)?.let { m ->
                val y = m.groupValues[1].toIntOrNull()
                val mo = m.groupValues[2].toIntOrNull()
                val d = m.groupValues[3].toIntOrNull()
                if (y != null && mo != null && d != null) {
                    runCatching { LocalDate.of(y, mo, d) }.getOrNull()?.let {
                        detectedDate = it
                        explicitDate = true
                    }
                }
            }
        }

        if (detectedDate == null) {
            monthDayRegex.find(trimmed)?.let { m ->
                val month = parseMonth(m.groupValues[1])
                val day = m.groupValues[2].toIntOrNull()
                val year = m.groupValues[3].toIntOrNull()
                if (month != null && day != null) {
                    detectedDate = resolveMonthDay(month, day, year, logicalToday)
                    explicitDate = detectedDate != null
                }
            }
        }

        if (detectedDate == null) {
            dayMonthRegex.find(trimmed)?.let { m ->
                val day = m.groupValues[1].toIntOrNull()
                val month = parseMonth(m.groupValues[2])
                val year = m.groupValues[3].toIntOrNull()
                if (month != null && day != null) {
                    detectedDate = resolveMonthDay(month, day, year, logicalToday)
                    explicitDate = detectedDate != null
                }
            }
        }

        if (detectedDate == null) {
            slashDateRegex.find(trimmed)?.let { m ->
                val first = m.groupValues[1].toIntOrNull()
                val second = m.groupValues[2].toIntOrNull()
                val rawYear = m.groupValues[3].toIntOrNull()
                val year = when {
                    rawYear == null -> null
                    rawYear < 100 -> 2000 + rawYear
                    else -> rawYear
                }
                if (first != null && second != null) {
                    // Prefer MM/DD when first <= 12, fallback to DD/MM if first > 12
                    val pair = if (first in 1..12 && second in 1..31) {
                        Month.of(first) to second
                    } else if (second in 1..12 && first in 1..31) {
                        Month.of(second) to first
                    } else null

                    pair?.let { (mo, d) ->
                        detectedDate = resolveMonthDay(mo, d, year, logicalToday)
                        explicitDate = detectedDate != null
                    }
                }
            }
        }

        // 3. Relative named days: "day after tomorrow", "tomorrow", "tonight", "today"
        if (detectedDate == null) {
            when {
                Regex("""\bday\s+after\s+tomorrow\b""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed) -> {
                    detectedDate = logicalToday.plusDays(2)
                    explicitDate = true
                }
                Regex("""\btomorrow\b""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed) -> {
                    detectedDate = logicalToday.plusDays(1)
                    explicitDate = true
                }
                Regex("""\btonight\b""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed) -> {
                    detectedDate = logicalToday
                    explicitDate = true
                }
                Regex("""\btoday\b""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed) -> {
                    detectedDate = logicalToday
                    explicitDate = true
                }
            }
        }

        // 4. Weekdays: "next Friday", "on Monday", "Tuesday"
        if (detectedDate == null) {
            weekdayRegex.find(trimmed)?.let { m ->
                val modifier = m.groupValues[1].lowercase()
                val dow = parseDayOfWeek(m.groupValues[2])
                if (dow != null) {
                    var candidate = logicalToday.with(TemporalAdjusters.nextOrSame(dow))
                    if (candidate == logicalToday && modifier != "this") {
                        candidate = candidate.plusWeeks(1)
                    } else if (modifier == "next" && candidate.isBefore(logicalToday.plusDays(7))) {
                        // "next Friday" on a Monday usually means upcoming or following week;
                        // if same day, already +7; if within same week, advance if it's <=2 days away
                        if (candidate.isEqual(logicalToday)) {
                            candidate = candidate.plusWeeks(1)
                        }
                    }
                    detectedDate = candidate
                    explicitDate = true
                }
            }
        }

        // 5. Explicit times: "3:30 pm", "five p.m.", "5 p m", "at 15:45", "5 o'clock", "at 9", part-of-day hints
        if (detectedTime == null) {
            explicitTimeRegex.find(trimmed)?.let { m ->
                detectedTime = parseDigitMeridiemMatch(m)
            }
        }

        if (detectedTime == null) {
            wordExplicitTimeRegex.find(trimmed)?.let { m ->
                detectedTime = parseWordMeridiemMatch(m)
            }
        }

        if (detectedTime == null) {
            time24hRegex.find(trimmed)?.let { m ->
                val h = m.groupValues[1].toIntOrNull()
                val min = m.groupValues[2].toIntOrNull()
                if (h != null && min != null) {
                    detectedTime = LocalTime.of(h, min)
                }
            }
        }

        if (detectedTime == null) {
            oClockTimeRegex.find(trimmed)?.let { m ->
                val h = parseNumberWord(m.groupValues[1])
                if (h != null && h in 0..23) {
                    detectedTime = resolveAmbiguousHour(h, 0, trimmed, now, detectedDate, logicalToday)
                }
            }
        }

        if (detectedTime == null) {
            timeHourOnlyWithAtRegex.find(trimmed)?.let { m ->
                val h = m.groupValues[1].toIntOrNull()
                if (h != null && h in 0..23) {
                    detectedTime = resolveAmbiguousHour(h, 0, trimmed, now, detectedDate, logicalToday)
                }
            }
        }

        if (detectedTime == null) {
            wordHourWithAtRegex.find(trimmed)?.let { m ->
                val h = parseNumberWord(m.groupValues[1])
                val min = m.groupValues[2].takeIf { it.isNotBlank() }?.let(::parseMinuteWord) ?: 0
                if (h != null && h in 1..12 && min in 0..59) {
                    detectedTime = resolveAmbiguousHour(h, min, trimmed, now, detectedDate, logicalToday)
                }
            }
        }

        if (detectedTime == null) {
            when {
                Regex("""\bnoon\b""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed) ->
                    detectedTime = LocalTime.of(12, 0)
                Regex("""\bmidnight\b""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed) ->
                    detectedTime = LocalTime.of(0, 0)
                Regex("""\b(?:in\s+the\s+)?morning\b""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed) ->
                    detectedTime = LocalTime.of(9, 0)
                Regex("""\b(?:in\s+the\s+)?afternoon\b""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed) ->
                    detectedTime = LocalTime.of(14, 0)
                Regex("""\b(?:in\s+the\s+)?evening\b""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed) ->
                    detectedTime = LocalTime.of(18, 0)
                Regex("""\btonight\b""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed) ->
                    detectedTime = LocalTime.of(20, 0)
            }
        }

        val cleaned = cleanReminderTitle(trimmed)

        return ParsedDateResult(
            cleanedText = cleaned.ifBlank { trimmed },
            scheduledDate = detectedDate,
            scheduledTime = detectedTime,
            hasExplicitDate = explicitDate
        )
    }

    /**
     * Parses a standalone explicit clock-time string (e.g. "5:00 PM", "5 p.m.", "17:00")
     * returned by an LLM or spoken transcript.
     */
    internal fun parseExplicitClockTimeOrNull(raw: String?): LocalTime? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        explicitTimeRegex.matchEntire(trimmed)?.let { return parseDigitMeridiemMatch(it) }
        wordExplicitTimeRegex.matchEntire(trimmed)?.let { return parseWordMeridiemMatch(it) }
        time24hRegex.matchEntire(trimmed)?.let { m ->
            val h = m.groupValues[1].toIntOrNull()
            val min = m.groupValues[2].toIntOrNull()
            if (h != null && min != null) return LocalTime.of(h, min)
        }
        return null
    }

    /**
     * Returns the exact local wall-clock [LocalTime] when [rawTranscript] contains a single
     * unambiguous spoken clock time (explicit AM/PM or unambiguous 24h HH:mm) with no relative
     * offset words (such as "before"/"after"). Guards against LLM timezone-offset drift.
     */
    internal fun extractSingleUnambiguousClockTime(rawTranscript: String): LocalTime? {
        val trimmed = rawTranscript.trim()
        if (trimmed.isEmpty()) return null
        if (relativeAnchorRegex.containsMatchIn(trimmed)) return null
        if (halfHourDurationRegex.containsMatchIn(trimmed) || relativeDurationRegex.containsMatchIn(trimmed)) {
            return null
        }

        val unambiguousSpans = mutableListOf<Pair<IntRange, LocalTime>>()

        fun addMatch(range: IntRange, time: LocalTime) {
            if (unambiguousSpans.none { (existing, _) -> existing.first <= range.last && range.first <= existing.last }) {
                unambiguousSpans.add(range to time)
            }
        }

        explicitTimeRegex.findAll(trimmed).forEach { m ->
            parseDigitMeridiemMatch(m)?.let { addMatch(m.range, it) }
        }
        wordExplicitTimeRegex.findAll(trimmed).forEach { m ->
            parseWordMeridiemMatch(m)?.let { addMatch(m.range, it) }
        }
        time24hRegex.findAll(trimmed).forEach { m ->
            val hourText = m.groupValues[1]
            val h = hourText.toIntOrNull()
            val min = m.groupValues[2].toIntOrNull()
            if (h != null && min != null && (h == 0 || h >= 13 || hourText.startsWith("0"))) {
                addMatch(m.range, LocalTime.of(h, min))
            }
        }

        if (unambiguousSpans.size != 1) return null
        val (onlyRange, onlyTime) = unambiguousSpans.single()

        fun overlapsOnly(range: IntRange): Boolean =
            onlyRange.first <= range.last && range.first <= onlyRange.last

        val hasOtherTimeMention =
            time24hRegex.findAll(trimmed).any { !overlapsOnly(it.range) } ||
                oClockTimeRegex.findAll(trimmed).any { !overlapsOnly(it.range) } ||
                timeHourOnlyWithAtRegex.findAll(trimmed).any { !overlapsOnly(it.range) } ||
                wordHourWithAtRegex.findAll(trimmed).any { !overlapsOnly(it.range) } ||
                Regex("""\b(?:noon|midnight)\b""", RegexOption.IGNORE_CASE).findAll(trimmed).any { !overlapsOnly(it.range) }

        return if (hasOtherTimeMention) null else onlyTime
    }

    private fun parseDigitMeridiemMatch(match: MatchResult): LocalTime? {
        val rawHour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull() ?: 0
        val meridiem = normalizeMeridiem(match.groupValues[3])
        return to24HourTime(rawHour, minute, meridiem)
    }

    private fun parseWordMeridiemMatch(match: MatchResult): LocalTime? {
        val rawHour = parseNumberWord(match.groupValues[1]) ?: return null
        val minute = match.groupValues[2].takeIf { it.isNotBlank() }?.let(::parseMinuteWord) ?: 0
        val meridiem = normalizeMeridiem(match.groupValues[3])
        return to24HourTime(rawHour, minute, meridiem)
    }

    private fun normalizeMeridiem(raw: String): String =
        raw.lowercase().filter { it == 'a' || it == 'p' || it == 'm' }

    private fun to24HourTime(rawHour: Int, minute: Int, meridiem: String): LocalTime? {
        if (rawHour !in 1..12 || minute !in 0..59) return null
        val hour24 = when {
            meridiem == "am" && rawHour == 12 -> 0
            meridiem == "pm" && rawHour != 12 -> rawHour + 12
            meridiem == "am" || meridiem == "pm" -> rawHour
            else -> return null
        }
        return LocalTime.of(hour24, minute)
    }

    private fun resolveAmbiguousHour(
        rawHour: Int,
        minute: Int,
        transcript: String,
        now: ZonedDateTime,
        detectedDate: LocalDate?,
        logicalToday: LocalDate
    ): LocalTime {
        if (rawHour == 0 || rawHour >= 13) return LocalTime.of(rawHour, minute)
        if (rawHour == 12) {
            return if (Regex("""\bmidnight\b""", RegexOption.IGNORE_CASE).containsMatchIn(transcript)) {
                LocalTime.of(0, minute)
            } else {
                LocalTime.of(12, minute)
            }
        }
        if (pmContextHintRegex.containsMatchIn(transcript)) {
            return LocalTime.of(rawHour + 12, minute)
        }
        if (amContextHintRegex.containsMatchIn(transcript)) {
            return LocalTime.of(rawHour, minute)
        }
        if (detectedDate == null || detectedDate == logicalToday) {
            val baseDate = if (detectedDate == null) {
                now.toLocalDate()
            } else {
                val amOnLogical = ZonedDateTime.of(logicalToday, LocalTime.of(rawHour, minute), now.zone)
                if (now.toLocalDate() != logicalToday && !amOnLogical.isAfter(now)) {
                    now.toLocalDate()
                } else {
                    logicalToday
                }
            }
            val amCandidate = ZonedDateTime.of(baseDate, LocalTime.of(rawHour, minute), now.zone)
            val pmCandidate = ZonedDateTime.of(baseDate, LocalTime.of(rawHour + 12, minute), now.zone)
            if (!amCandidate.isAfter(now) && pmCandidate.isAfter(now)) {
                return LocalTime.of(rawHour + 12, minute)
            }
        }
        return LocalTime.of(rawHour, minute)
    }

    private fun parseMinuteWord(token: String): Int? {
        val cleaned = token.trim().lowercase()
        cleaned.toIntOrNull()?.let { return it.takeIf { v -> v in 0..59 } }
        val ohMatch = Regex("""^(?:oh|o)['’]?\s*(\w+)$""").matchEntire(cleaned)
        if (ohMatch != null) {
            return parseNumberWord(ohMatch.groupValues[1])?.takeIf { it in 1..9 }
        }
        parseNumberWord(cleaned)?.let { return it.takeIf { v -> v in 0..59 } }
        val parts = cleaned.split('-', ' ').filter { it.isNotBlank() }
        if (parts.size == 2) {
            val tens = parseNumberWord(parts[0])
            val units = parseNumberWord(parts[1])
            if (tens != null && tens in setOf(20, 30, 40, 50) && units != null && units in 1..9) {
                return tens + units
            }
        }
        return null
    }

    fun cleanReminderTitle(raw: String): String {
        val stripped = leadingFillerRegex.replace(raw.trim(), "").trim()
        if (stripped.isEmpty()) return raw.trim()
        return stripped.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
    }

    private fun resolveMonthDay(
        month: Month,
        day: Int,
        explicitYear: Int?,
        today: LocalDate
    ): LocalDate? {
        val baseYear = explicitYear ?: today.year
        val candidate = runCatching { LocalDate.of(baseYear, month, day) }.getOrNull() ?: return null
        return if (explicitYear == null && candidate.isBefore(today)) {
            runCatching { LocalDate.of(baseYear + 1, month, day) }.getOrNull() ?: candidate
        } else {
            candidate
        }
    }

    private fun parseMonth(token: String): Month? = when (token.lowercase()) {
        "jan", "january" -> Month.JANUARY
        "feb", "february" -> Month.FEBRUARY
        "mar", "march" -> Month.MARCH
        "apr", "april" -> Month.APRIL
        "may" -> Month.MAY
        "jun", "june" -> Month.JUNE
        "jul", "july" -> Month.JULY
        "aug", "august" -> Month.AUGUST
        "sep", "sept", "september" -> Month.SEPTEMBER
        "oct", "october" -> Month.OCTOBER
        "nov", "november" -> Month.NOVEMBER
        "dec", "december" -> Month.DECEMBER
        else -> null
    }

    private fun parseDayOfWeek(token: String): DayOfWeek? = when (token.lowercase()) {
        "mon", "monday" -> DayOfWeek.MONDAY
        "tue", "tues", "tuesday" -> DayOfWeek.TUESDAY
        "wed", "wednesday" -> DayOfWeek.WEDNESDAY
        "thu", "thur", "thurs", "thursday" -> DayOfWeek.THURSDAY
        "fri", "friday" -> DayOfWeek.FRIDAY
        "sat", "saturday" -> DayOfWeek.SATURDAY
        "sun", "sunday" -> DayOfWeek.SUNDAY
        else -> null
    }

    private fun parseNumberWord(token: String): Int? = token.toIntOrNull() ?: when (token.lowercase()) {
        "a", "an", "one" -> 1
        "two" -> 2
        "three" -> 3
        "four" -> 4
        "five" -> 5
        "six" -> 6
        "seven" -> 7
        "eight" -> 8
        "nine" -> 9
        "ten" -> 10
        "eleven" -> 11
        "twelve" -> 12
        "thirteen" -> 13
        "fourteen" -> 14
        "fifteen" -> 15
        "sixteen" -> 16
        "seventeen" -> 17
        "eighteen" -> 18
        "nineteen" -> 19
        "twenty" -> 20
        "twenty-five", "twenty five" -> 25
        "thirty" -> 30
        "forty" -> 40
        "forty-five", "forty five" -> 45
        "fifty" -> 50
        "sixty" -> 60
        else -> null
    }
}
