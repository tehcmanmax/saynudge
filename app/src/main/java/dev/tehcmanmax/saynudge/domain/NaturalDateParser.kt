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

    private const val HOUR_12_WORD_PATTERN =
        "(?:twelve|eleven|ten|nine|eight|seven|six|five|four|three|two|one)"

    private const val HOUR_24_ONLY_WORD_PATTERN =
        "(?:twenty[- ]three|twenty[- ]two|twenty[- ]one|twenty|nineteen|eighteen|seventeen|sixteen|fifteen|fourteen|thirteen|zero)"

    private const val HOUR_24_WORD_PATTERN =
        "(?:$HOUR_24_ONLY_WORD_PATTERN|$HOUR_12_WORD_PATTERN)"

    private const val TENS_COMPOUND_PATTERN =
        "(?:(?:twenty|thirty|forty|fifty)[- ](?:nine|eight|seven|six|five|four|three|two|one))"

    private const val MINUTE_WORD_PATTERN =
        "(?:$TENS_COMPOUND_PATTERN|fifty|forty|thirty|twenty|nineteen|eighteen|seventeen|sixteen|fifteen|fourteen|thirteen|twelve|eleven|ten|(?:oh|o)['’]?\\s*(?:nine|eight|seven|six|five|four|three|two|one))"

    private const val MERIDIEM_PATTERN =
        "(a\\.?\\s*m\\.?|p\\.?\\s*m\\.?)"

    private const val CURRENCY_AND_UNIT_FOLLOWERS =
        "dollars?|bucks?|euros?|pounds?|cents?|francs?|chf|usd|eur|gbp|percent|kg|grams?|lbs?|km|kilometers?|meters?|metres?|cm|mm|mb|gb|tb|ml|oz|ft|feet|inches?|miles?|degrees?|calories|mhz|ghz|hz|px"

    private const val NON_TIME_FOLLOWERS =
        "thing|things|point|points|place|places|spot|spots|location|locations|time|times|glance|minutes?|mins?|seconds?|secs?|days?|weeks?|months?|years?|items?|pieces?|people|persons?|steps?|levels?|ways?|sides?|ends?|parts?|stops?|blocks?|floors?|pages?|chapters?|shots?|tries?|attempts?|guesses?|clicks?|taps?|hundred|thousand|million|billion|$CURRENCY_AND_UNIT_FOLLOWERS"

    private val explicitTimeRegex = Regex(
        """\b(?:at\s+)?(\d{1,2})(?:(?::|\.)([0-5]\d)|\s+o['’]?\s*clock)?\s*$MERIDIEM_PATTERN(?![A-Za-z])""",
        RegexOption.IGNORE_CASE
    )

    private val wordExplicitTimeRegex = Regex(
        """\b(?:at\s+)?($HOUR_12_WORD_PATTERN)(?:\s+(?:o['’]?\s*clock|($MINUTE_WORD_PATTERN)))?\s+$MERIDIEM_PATTERN(?![A-Za-z])""",
        RegexOption.IGNORE_CASE
    )

    private val time24hRegex = Regex(
        """\b(?:at\s+)?([01]?\d|2[0-3]):([0-5]\d)\b""",
        RegexOption.IGNORE_CASE
    )

    private val uhrTimeRegex = Regex(
        """\b(?:um\s+|at\s+)?([01]?\d|2[0-3])(?:(?::|\.)([0-5]\d))?\s*uhr\b""",
        RegexOption.IGNORE_CASE
    )

    private val hNotationTimeRegex = Regex(
        """(?<!\bin\s)(?<!\bfor\s)\b(?:at\s+)?([01]?\d|2[0-3])h([0-5]\d)?\b""",
        RegexOption.IGNORE_CASE
    )

    private val hoursNotationWithAtRegex = Regex(
        """\bat\s+([01]?\d|2[0-3]|$HOUR_24_WORD_PATTERN)\s+(?:hours?|hrs?)\b(?!\s+(?:ago|later|earlier|before|after|long|straight|sleep|drive|flight|work|delay)\b)""",
        RegexOption.IGNORE_CASE
    )

    private val bare24hHoursNotationRegex = Regex(
        """(?<!\bin\s)(?<!\bfor\s)(?<!\babout\s)(?<!\baround\s)(?<!\bover\s)(?<!\bunder\s)(?<!\bafter\s)(?<!\bnext\s)(?<!\blast\s)(?<!\bpast\s)(?<!\bevery\s)\b(0\d|1[3-9]|2[0-3]|$HOUR_24_ONLY_WORD_PATTERN)\s+(?:hours?|hrs?)\b(?!\s+(?:ago|later|earlier|before|after|long|straight|sleep|drive|flight|work|delay)\b)""",
        RegexOption.IGNORE_CASE
    )

    private val hundredTimeRegex = Regex(
        """\b(?:at\s+)?([01]?\d|2[0-3]|$HOUR_24_WORD_PATTERN)\s+hundred(?:\s+(?:hours?|hrs?))?\b(?!\s*(?:$CURRENCY_AND_UNIT_FOLLOWERS|people|items?|steps?|words?|pages?)\b)(?!\s*%)""",
        RegexOption.IGNORE_CASE
    )

    private val militaryFourDigitWithContextRegex = Regex(
        """\b(?:at\s+([01]\d|2[0-3])([0-5]\d)\b|([01]\d|2[0-3])([0-5]\d)\s*(?:hours?|hrs?)\b)(?!\s*(?:-|/|\.|(?:$CURRENCY_AND_UNIT_FOLLOWERS)\b))(?!\s*%)""",
        RegexOption.IGNORE_CASE
    )

    private val bareMilitaryFourDigitRegex = Regex(
        """(?<![\$€£\-/.])\b(0\d|1[0-8]|2[1-3])(00|15|30|45)\b(?!\s*(?:-|/|\.|(?:$CURRENCY_AND_UNIT_FOLLOWERS|steps?|words?|pages?|items?)\b))(?!\s*%)""",
        RegexOption.IGNORE_CASE
    )

    private val dotTimeWithAtRegex = Regex(
        """(?<![\$€£\d.])\bat\s+([01]?\d|2[0-3])\.([0-5]\d)\b(?!\.\d|\s*(?:$CURRENCY_AND_UNIT_FOLLOWERS)\b)(?!\s*%)""",
        RegexOption.IGNORE_CASE
    )

    private val bare24hDotTimeRegex = Regex(
        """(?<![\$€£\d.vV])\b(0\d|1[3-9]|2[0-3])\.([0-5]\d)\b(?!\.\d|\s*(?:$CURRENCY_AND_UNIT_FOLLOWERS)\b)(?!\s*%)""",
        RegexOption.IGNORE_CASE
    )

    private val halfPastRegex = Regex(
        """\b(?:at\s+)?half\s+past\s+([01]?\d|2[0-3]|$HOUR_24_WORD_PATTERN)\b(?:\s*$MERIDIEM_PATTERN(?![A-Za-z]))?""",
        RegexOption.IGNORE_CASE
    )

    private val quarterPastRegex = Regex(
        """\b(?:at\s+)?(?:a\s+)?quarter\s+past\s+([01]?\d|2[0-3]|$HOUR_24_WORD_PATTERN)\b(?:\s*$MERIDIEM_PATTERN(?![A-Za-z]))?""",
        RegexOption.IGNORE_CASE
    )

    private val quarterToRegex = Regex(
        """\b(?:at\s+)?(?:a\s+)?quarter\s+to\s+([01]?\d|2[0-3]|$HOUR_24_WORD_PATTERN)\b(?:\s*$MERIDIEM_PATTERN(?![A-Za-z]))?""",
        RegexOption.IGNORE_CASE
    )

    private val oClockTimeRegex = Regex(
        """\b(?:at\s+)?([01]?\d|2[0-3]|$HOUR_24_WORD_PATTERN)\s+o['’]?\s*clock\b""",
        RegexOption.IGNORE_CASE
    )

    private val timeHourOnlyWithAtRegex = Regex(
        """(?<!\blook\s)(?<!\blooking\s)(?<!\blooked\s)\bat\s+([01]?\d|2[0-3])\b(?!\s*(?::|/|-|\.\d|h\b|h[0-5]\d\b|st\b|nd\b|rd\b|th\b|hours?\b|hrs?\b|uhr\b|(?:$NON_TIME_FOLLOWERS)\b))(?!\s*%)""",
        RegexOption.IGNORE_CASE
    )

    private val wordHourWithAtRegex = Regex(
        """(?<!\blook\s)(?<!\blooking\s)(?<!\blooked\s)\bat\s+($HOUR_24_WORD_PATTERN)(?:\s+($MINUTE_WORD_PATTERN))?\b(?!\s*(?:hours?\b|hrs?\b|uhr\b|(?:$NON_TIME_FOLLOWERS)\b))(?!\s*%)""",
        RegexOption.IGNORE_CASE
    )

    private val bareDateFollowedBy24HourRegex = Regex(
        """\b(?:today|tomorrow|tonight|monday|mon|tuesday|tues|tue|wednesday|wed|thursday|thurs|thur|thu|friday|fri|saturday|sat|sunday|sun)[,]?\s+(1[3-9]|2[0-3]|$HOUR_24_ONLY_WORD_PATTERN)\b(?!\s*(?::|/|-|\.\d|h\b|h[0-5]\d\b|st\b|nd\b|rd\b|th\b|hours?\b|hrs?\b|uhr\b|(?:$NON_TIME_FOLLOWERS)\b))(?!\s*%)""",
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
        // "today"/"tonight" always mean the current calendar date, even between midnight and the
        // daily reset time (saying "today" at 01:30 means the day that just started, not yesterday).
        val calendarToday = now.toLocalDate()
        var detectedDate: LocalDate? = null
        var detectedTime: LocalTime? = null
        var explicitDate = false

        // Where in [trimmed] the date / time were said, so those words can be dropped from the
        // reminder text: the schedule already lives in its own fields (date + time chips).
        var dateSpan: IntRange? = null
        var timeSpan: IntRange? = null
        var lastMatch: IntRange? = null

        fun Regex.recordIn(text: String): Boolean {
            val match = find(text) ?: return false
            lastMatch = match.range
            return true
        }

        /**
         * "morning" / "afternoon" / "evening" set a default time, but are only removed from the
         * text when said as a schedule ("in the evening", "tomorrow evening"), never inside a
         * task ("prepare the morning routine slides").
         */
        fun Regex.recordPartOfDayIn(text: String): Boolean {
            val match = find(text) ?: return false
            val date = dateSpan
            val followsDate = date != null && match.range.first > date.last &&
                text.substring(date.last + 1, match.range.first).isBlank()
            if (match.value.any { it.isWhitespace() } || followsDate) lastMatch = match.range
            return true
        }

        // 1. Relative durations: "in half an hour", "in 30 minutes", "in 2 hours", "in 3 days", "in 1 week"
        if (halfHourDurationRegex.recordIn(trimmed)) {
            dateSpan = lastMatch
            val target = now.plusMinutes(30L)
            detectedDate = target.toLocalDate()
            detectedTime = target.toLocalTime().withNano(0)
            explicitDate = true
        }

        lastMatch = null
        if (detectedDate == null) {
            relativeDurationRegex.find(trimmed)?.let { match ->
                lastMatch = match.range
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
        if (detectedDate != null && dateSpan == null) dateSpan = lastMatch

        // 2. Explicit ISO / Month-Day / Day-Month / Slash dates
        lastMatch = null
        if (detectedDate == null) {
            isoDateRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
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
        if (detectedDate != null && dateSpan == null) dateSpan = lastMatch

        lastMatch = null
        if (detectedDate == null) {
            monthDayRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                val month = parseMonth(m.groupValues[1])
                val day = m.groupValues[2].toIntOrNull()
                val year = m.groupValues[3].toIntOrNull()
                if (month != null && day != null) {
                    detectedDate = resolveMonthDay(month, day, year, logicalToday)
                    explicitDate = detectedDate != null
                }
            }
        }
        if (detectedDate != null && dateSpan == null) dateSpan = lastMatch

        lastMatch = null
        if (detectedDate == null) {
            dayMonthRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                val day = m.groupValues[1].toIntOrNull()
                val month = parseMonth(m.groupValues[2])
                val year = m.groupValues[3].toIntOrNull()
                if (month != null && day != null) {
                    detectedDate = resolveMonthDay(month, day, year, logicalToday)
                    explicitDate = detectedDate != null
                }
            }
        }
        if (detectedDate != null && dateSpan == null) dateSpan = lastMatch

        lastMatch = null
        if (detectedDate == null) {
            slashDateRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                val first = m.groupValues[1].toIntOrNull()
                val second = m.groupValues[2].toIntOrNull()
                val rawYear = m.groupValues[3].toIntOrNull()
                val year = when {
                    rawYear == null -> null
                    rawYear < 100 -> 2000 + rawYear
                    else -> rawYear
                }
                if (first != null && second != null) {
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
        if (detectedDate != null && dateSpan == null) dateSpan = lastMatch

        // 3. Relative named days: "day after tomorrow", "tomorrow", "tonight", "today"
        lastMatch = null
        if (detectedDate == null) {
            when {
                Regex("""\bday\s+after\s+tomorrow\b""", RegexOption.IGNORE_CASE).recordIn(trimmed) -> {
                    detectedDate = logicalToday.plusDays(2)
                    explicitDate = true
                }
                Regex("""\btomorrow\b""", RegexOption.IGNORE_CASE).recordIn(trimmed) -> {
                    detectedDate = logicalToday.plusDays(1)
                    explicitDate = true
                }
                Regex("""\btonight\b""", RegexOption.IGNORE_CASE).recordIn(trimmed) -> {
                    detectedDate = calendarToday
                    explicitDate = true
                }
                Regex("""\btoday\b""", RegexOption.IGNORE_CASE).recordIn(trimmed) -> {
                    detectedDate = calendarToday
                    explicitDate = true
                }
            }
        }
        if (detectedDate != null && dateSpan == null) dateSpan = lastMatch

        // 4. Weekdays: "next Friday", "on Monday", "Tuesday"
        lastMatch = null
        if (detectedDate == null) {
            weekdayRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                val modifier = m.groupValues[1].lowercase()
                val dow = parseDayOfWeek(m.groupValues[2])
                if (dow != null) {
                    var candidate = logicalToday.with(TemporalAdjusters.nextOrSame(dow))
                    if (candidate == logicalToday && modifier != "this") {
                        candidate = candidate.plusWeeks(1)
                    } else if (modifier == "next" && candidate.isBefore(logicalToday.plusDays(7))) {
                        if (candidate.isEqual(logicalToday)) {
                            candidate = candidate.plusWeeks(1)
                        }
                    }
                    detectedDate = candidate
                    explicitDate = true
                }
            }
        }
        if (detectedDate != null && dateSpan == null) dateSpan = lastMatch

        // 5. Explicit & spoken clock times (AM/PM, 24h colon, EU Uhr/h/dot/hours/1700/hundred, half/quarter, o'clock, at <hour>, bare date+24h)
        lastMatch = null
        if (detectedTime == null) {
            explicitTimeRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                detectedTime = parseDigitMeridiemMatch(m)
            }
        }
        if (detectedTime != null && timeSpan == null) timeSpan = lastMatch

        lastMatch = null
        if (detectedTime == null) {
            wordExplicitTimeRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                detectedTime = parseWordMeridiemMatch(m)
            }
        }
        if (detectedTime != null && timeSpan == null) timeSpan = lastMatch

        lastMatch = null
        if (detectedTime == null) {
            time24hRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                val h = m.groupValues[1].toIntOrNull()
                val min = m.groupValues[2].toIntOrNull()
                if (h != null && min != null) {
                    detectedTime = LocalTime.of(h, min)
                }
            }
        }
        if (detectedTime != null && timeSpan == null) timeSpan = lastMatch

        lastMatch = null
        if (detectedTime == null) {
            uhrTimeRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                val h = m.groupValues[1].toIntOrNull()
                val min = m.groupValues[2].toIntOrNull() ?: 0
                if (h != null && h in 0..23 && min in 0..59) {
                    detectedTime = resolveAmbiguousHour(h, min, trimmed, now, detectedDate, logicalToday)
                }
            }
        }
        if (detectedTime != null && timeSpan == null) timeSpan = lastMatch

        lastMatch = null
        if (detectedTime == null) {
            hNotationTimeRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                val h = m.groupValues[1].toIntOrNull()
                val min = m.groupValues[2].toIntOrNull() ?: 0
                if (h != null && h in 0..23 && min in 0..59) {
                    detectedTime = resolveAmbiguousHour(h, min, trimmed, now, detectedDate, logicalToday)
                }
            }
        }
        if (detectedTime != null && timeSpan == null) timeSpan = lastMatch

        lastMatch = null
        if (detectedTime == null) {
            hoursNotationWithAtRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                val h = parseNumberWord(m.groupValues[1])
                if (h != null && h in 0..23) {
                    detectedTime = resolveAmbiguousHour(h, 0, trimmed, now, detectedDate, logicalToday)
                }
            }
        }
        if (detectedTime != null && timeSpan == null) timeSpan = lastMatch

        lastMatch = null
        if (detectedTime == null) {
            bare24hHoursNotationRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                val h = parseNumberWord(m.groupValues[1])
                if (h != null && h in 0..23) {
                    detectedTime = LocalTime.of(h, 0)
                }
            }
        }
        if (detectedTime != null && timeSpan == null) timeSpan = lastMatch

        lastMatch = null
        if (detectedTime == null) {
            hundredTimeRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                val h = parseNumberWord(m.groupValues[1])
                if (h != null && h in 0..23 && (h == 0 || h >= 13 || m.value.lowercase().startsWith("at ") || m.value.lowercase().contains("hour") || m.value.lowercase().contains("hr"))) {
                    detectedTime = resolveAmbiguousHour(h, 0, trimmed, now, detectedDate, logicalToday)
                }
            }
        }
        if (detectedTime != null && timeSpan == null) timeSpan = lastMatch

        lastMatch = null
        if (detectedTime == null) {
            militaryFourDigitWithContextRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                val h = (m.groupValues[1].ifEmpty { m.groupValues[3] }).toIntOrNull()
                val min = (m.groupValues[2].ifEmpty { m.groupValues[4] }).toIntOrNull()
                if (h != null && min != null && h in 0..23 && min in 0..59) {
                    detectedTime = LocalTime.of(h, min)
                }
            }
        }
        if (detectedTime != null && timeSpan == null) timeSpan = lastMatch

        lastMatch = null
        if (detectedTime == null) {
            bareMilitaryFourDigitRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                val h = m.groupValues[1].toIntOrNull()
                val min = m.groupValues[2].toIntOrNull()
                if (h != null && min != null && h in 0..23 && min in 0..59) {
                    detectedTime = LocalTime.of(h, min)
                }
            }
        }
        if (detectedTime != null && timeSpan == null) timeSpan = lastMatch

        lastMatch = null
        if (detectedTime == null) {
            dotTimeWithAtRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                val h = m.groupValues[1].toIntOrNull()
                val min = m.groupValues[2].toIntOrNull()
                if (h != null && min != null && h in 0..23 && min in 0..59) {
                    detectedTime = resolveAmbiguousHour(h, min, trimmed, now, detectedDate, logicalToday)
                }
            }
        }
        if (detectedTime != null && timeSpan == null) timeSpan = lastMatch

        lastMatch = null
        if (detectedTime == null) {
            bare24hDotTimeRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                val h = m.groupValues[1].toIntOrNull()
                val min = m.groupValues[2].toIntOrNull()
                if (h != null && min != null && h in 0..23 && min in 0..59) {
                    detectedTime = LocalTime.of(h, min)
                }
            }
        }
        if (detectedTime != null && timeSpan == null) timeSpan = lastMatch

        lastMatch = null
        if (detectedTime == null) {
            halfPastRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                detectedTime = parseRelativePastOrToMatch(
                    hourToken = m.groupValues[1],
                    meridiemToken = m.groupValues[2],
                    minuteOffset = 30,
                    transcript = trimmed,
                    now = now,
                    detectedDate = detectedDate,
                    logicalToday = logicalToday
                )
            }
        }
        if (detectedTime != null && timeSpan == null) timeSpan = lastMatch

        lastMatch = null
        if (detectedTime == null) {
            quarterPastRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                detectedTime = parseRelativePastOrToMatch(
                    hourToken = m.groupValues[1],
                    meridiemToken = m.groupValues[2],
                    minuteOffset = 15,
                    transcript = trimmed,
                    now = now,
                    detectedDate = detectedDate,
                    logicalToday = logicalToday
                )
            }
        }
        if (detectedTime != null && timeSpan == null) timeSpan = lastMatch

        lastMatch = null
        if (detectedTime == null) {
            quarterToRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                detectedTime = parseRelativePastOrToMatch(
                    hourToken = m.groupValues[1],
                    meridiemToken = m.groupValues[2],
                    minuteOffset = -15,
                    transcript = trimmed,
                    now = now,
                    detectedDate = detectedDate,
                    logicalToday = logicalToday
                )
            }
        }
        if (detectedTime != null && timeSpan == null) timeSpan = lastMatch

        lastMatch = null
        if (detectedTime == null) {
            oClockTimeRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                val h = parseNumberWord(m.groupValues[1])
                if (h != null && h in 0..23) {
                    detectedTime = resolveAmbiguousHour(h, 0, trimmed, now, detectedDate, logicalToday)
                }
            }
        }
        if (detectedTime != null && timeSpan == null) timeSpan = lastMatch

        lastMatch = null
        if (detectedTime == null) {
            timeHourOnlyWithAtRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                val h = m.groupValues[1].toIntOrNull()
                if (h != null && h in 0..23) {
                    detectedTime = resolveAmbiguousHour(h, 0, trimmed, now, detectedDate, logicalToday)
                }
            }
        }
        if (detectedTime != null && timeSpan == null) timeSpan = lastMatch

        lastMatch = null
        if (detectedTime == null) {
            wordHourWithAtRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                val h = parseNumberWord(m.groupValues[1])
                val min = m.groupValues[2].takeIf { it.isNotBlank() }?.let(::parseMinuteWord) ?: 0
                if (h != null && h in 0..23 && min in 0..59) {
                    detectedTime = resolveAmbiguousHour(h, min, trimmed, now, detectedDate, logicalToday)
                }
            }
        }
        if (detectedTime != null && timeSpan == null) timeSpan = lastMatch

        lastMatch = null
        if (detectedTime == null) {
            bareDateFollowedBy24HourRegex.find(trimmed)?.let { m ->
                lastMatch = m.range
                val h = parseNumberWord(m.groupValues[1])
                if (h != null && h in 13..23) {
                    detectedTime = LocalTime.of(h, 0)
                }
            }
        }
        if (detectedTime != null && timeSpan == null) timeSpan = lastMatch

        lastMatch = null
        if (detectedTime == null) {
            when {
                Regex("""\bnoon\b""", RegexOption.IGNORE_CASE).recordIn(trimmed) ->
                    detectedTime = LocalTime.of(12, 0)
                Regex("""\bmidnight\b""", RegexOption.IGNORE_CASE).recordIn(trimmed) ->
                    detectedTime = LocalTime.of(0, 0)
                Regex("""\b(?:in\s+the\s+)?morning\b""", RegexOption.IGNORE_CASE).recordPartOfDayIn(trimmed) ->
                    detectedTime = LocalTime.of(9, 0)
                Regex("""\b(?:in\s+the\s+)?afternoon\b""", RegexOption.IGNORE_CASE).recordPartOfDayIn(trimmed) ->
                    detectedTime = LocalTime.of(14, 0)
                Regex("""\b(?:in\s+the\s+)?evening\b""", RegexOption.IGNORE_CASE).recordPartOfDayIn(trimmed) ->
                    detectedTime = LocalTime.of(18, 0)
                Regex("""\btonight\b""", RegexOption.IGNORE_CASE).recordIn(trimmed) ->
                    detectedTime = LocalTime.of(20, 0)
            }
        }
        if (detectedTime != null && timeSpan == null) timeSpan = lastMatch

        val cleaned = cleanReminderTitle(removeSpans(trimmed, listOfNotNull(dateSpan, timeSpan)))

        return ParsedDateResult(
            cleanedText = cleaned.ifBlank { trimmed },
            scheduledDate = detectedDate,
            scheduledTime = detectedTime,
            hasExplicitDate = explicitDate
        )
    }

    /**
     * Parses a standalone explicit clock-time string (e.g. "5:00 PM", "5 p.m.", "17:00",
     * "17.00", "17h30", "17 Uhr", "1700") returned by an LLM or spoken transcript.
     */
    internal fun parseExplicitClockTimeOrNull(raw: String?): LocalTime? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        explicitTimeRegex.matchEntire(trimmed)?.let { return parseDigitMeridiemMatch(it) }
        wordExplicitTimeRegex.matchEntire(trimmed)?.let { return parseWordMeridiemMatch(it) }
        return matchExplicitNumericClockTime(trimmed)
    }

    private fun matchExplicitNumericClockTime(trimmed: String): LocalTime? {
        val hourMinRegexes = listOf(
            time24hRegex,
            dotTimeWithAtRegex,
            bare24hDotTimeRegex,
            bareMilitaryFourDigitRegex
        )
        for (regex in hourMinRegexes) {
            regex.matchEntire(trimmed)?.let { m ->
                localTimeOrNull(m.groupValues[1].toIntOrNull(), m.groupValues[2].toIntOrNull())?.let { return it }
            }
        }
        for (regex in listOf(uhrTimeRegex, hNotationTimeRegex)) {
            regex.matchEntire(trimmed)?.let { m ->
                localTimeOrNull(m.groupValues[1].toIntOrNull(), m.groupValues[2].toIntOrNull() ?: 0)?.let { return it }
            }
        }
        militaryFourDigitWithContextRegex.matchEntire(trimmed)?.let { m ->
            val h = m.groupValues[1].ifEmpty { m.groupValues[3] }.toIntOrNull()
            val min = m.groupValues[2].ifEmpty { m.groupValues[4] }.toIntOrNull()
            return localTimeOrNull(h, min)
        }
        return null
    }

    private fun localTimeOrNull(hour: Int?, minute: Int?): LocalTime? =
        if (hour != null && minute != null && hour in 0..23 && minute in 0..59) {
            LocalTime.of(hour, minute)
        } else {
            null
        }

    private fun isUnambiguous24h(hour: Int, hourToken: String): Boolean =
        hour == 0 || hour >= 13 || (hourToken.length == 2 && hourToken.startsWith("0"))

    /**
     * Returns the exact local wall-clock [LocalTime] when [rawTranscript] contains a single
     * unambiguous spoken clock time (explicit AM/PM or unambiguous 24h expression such as
     * "17:00", "at 17", "at seventeen", "17.00", "17h", "17h30", "at 17 hours", "1700",
     * "17 Uhr", "seventeen o'clock") with no relative offset words (such as "before"/"after").
     * Guards against LLM timezone-offset drift.
     */
    internal fun extractSingleUnambiguousClockTime(rawTranscript: String): LocalTime? {
        val trimmed = rawTranscript.trim()
        if (trimmed.isEmpty() || relativeAnchorRegex.containsMatchIn(trimmed)) return null
        if (halfHourDurationRegex.containsMatchIn(trimmed) || relativeDurationRegex.containsMatchIn(trimmed)) {
            return null
        }

        val unambiguousSpans = mutableListOf<Pair<IntRange, LocalTime>>()
        fun addMatch(range: IntRange, time: LocalTime) {
            if (unambiguousSpans.none { (existing, _) -> existing.first <= range.last && range.first <= existing.last }) {
                unambiguousSpans.add(range to time)
            }
        }

        collectMeridiemUnambiguousSpans(trimmed, ::addMatch)
        collectNumeric24hUnambiguousSpans(trimmed, ::addMatch)
        collectWordAndHourUnambiguousSpans(trimmed, ::addMatch)

        if (unambiguousSpans.size != 1) return null
        val (onlyRange, onlyTime) = unambiguousSpans.single()
        return if (hasNonOverlappingTimeMention(trimmed, onlyRange)) null else onlyTime
    }

    private fun collectMeridiemUnambiguousSpans(
        trimmed: String,
        addMatch: (IntRange, LocalTime) -> Unit
    ) {
        explicitTimeRegex.findAll(trimmed).forEach { m ->
            parseDigitMeridiemMatch(m)?.let { addMatch(m.range, it) }
        }
        wordExplicitTimeRegex.findAll(trimmed).forEach { m ->
            parseWordMeridiemMatch(m)?.let { addMatch(m.range, it) }
        }
    }

    private fun collectNumeric24hUnambiguousSpans(
        trimmed: String,
        addMatch: (IntRange, LocalTime) -> Unit
    ) {
        val strictHourMinRegexes = listOf(
            time24hRegex,
            bareMilitaryFourDigitRegex,
            dotTimeWithAtRegex,
            bare24hDotTimeRegex
        )
        strictHourMinRegexes.forEach { regex ->
            regex.findAll(trimmed).forEach { m ->
                addUnambiguous24hMatch(m.range, m.groupValues[1], m.groupValues[2].toIntOrNull(), addMatch)
            }
        }
        listOf(uhrTimeRegex, hNotationTimeRegex).forEach { regex ->
            regex.findAll(trimmed).forEach { m ->
                addUnambiguous24hMatch(m.range, m.groupValues[1], m.groupValues[2].toIntOrNull() ?: 0, addMatch)
            }
        }
        militaryFourDigitWithContextRegex.findAll(trimmed).forEach { m ->
            val hourText = m.groupValues[1].ifEmpty { m.groupValues[3] }
            val min = m.groupValues[2].ifEmpty { m.groupValues[4] }.toIntOrNull()
            addUnambiguous24hMatch(m.range, hourText, min, addMatch)
        }
    }

    private fun collectWordAndHourUnambiguousSpans(
        trimmed: String,
        addMatch: (IntRange, LocalTime) -> Unit
    ) {
        val zeroMinWordRegexes = listOf(
            hoursNotationWithAtRegex,
            bare24hHoursNotationRegex,
            hundredTimeRegex,
            oClockTimeRegex,
            timeHourOnlyWithAtRegex
        )
        zeroMinWordRegexes.forEach { regex ->
            regex.findAll(trimmed).forEach { m ->
                val token = m.groupValues[1]
                val h = parseNumberWord(token)
                if (h != null && isUnambiguous24h(h, token)) {
                    localTimeOrNull(h, 0)?.let { addMatch(m.range, it) }
                }
            }
        }
        wordHourWithAtRegex.findAll(trimmed).forEach { m ->
            val token = m.groupValues[1]
            val h = parseNumberWord(token)
            val min = m.groupValues[2].takeIf { it.isNotBlank() }?.let(::parseMinuteWord) ?: 0
            if (h != null && isUnambiguous24h(h, token)) {
                localTimeOrNull(h, min)?.let { addMatch(m.range, it) }
            }
        }
        bareDateFollowedBy24HourRegex.findAll(trimmed).forEach { m ->
            val h = parseNumberWord(m.groupValues[1])
            if (h != null && h in 13..23) addMatch(m.range, LocalTime.of(h, 0))
        }
    }

    private fun addUnambiguous24hMatch(
        range: IntRange,
        hourText: String,
        minute: Int?,
        addMatch: (IntRange, LocalTime) -> Unit
    ) {
        val h = hourText.toIntOrNull() ?: return
        if (isUnambiguous24h(h, hourText)) {
            localTimeOrNull(h, minute)?.let { addMatch(range, it) }
        }
    }

    private fun hasNonOverlappingTimeMention(trimmed: String, onlyRange: IntRange): Boolean {
        val allTimeRegexes = listOf(
            time24hRegex,
            uhrTimeRegex,
            hNotationTimeRegex,
            hoursNotationWithAtRegex,
            bare24hHoursNotationRegex,
            hundredTimeRegex,
            militaryFourDigitWithContextRegex,
            bareMilitaryFourDigitRegex,
            dotTimeWithAtRegex,
            bare24hDotTimeRegex,
            halfPastRegex,
            quarterPastRegex,
            quarterToRegex,
            oClockTimeRegex,
            timeHourOnlyWithAtRegex,
            wordHourWithAtRegex,
            bareDateFollowedBy24HourRegex,
            Regex("""\b(?:noon|midnight)\b""", RegexOption.IGNORE_CASE)
        )
        return allTimeRegexes.any { regex ->
            regex.findAll(trimmed).any { m ->
                onlyRange.first > m.range.last || m.range.first > onlyRange.last
            }
        }
    }

    private fun parseRelativePastOrToMatch(
        hourToken: String,
        meridiemToken: String,
        minuteOffset: Long,
        transcript: String,
        now: ZonedDateTime,
        detectedDate: LocalDate?,
        logicalToday: LocalDate
    ): LocalTime? {
        val rawHour = parseNumberWord(hourToken) ?: return null
        if (rawHour !in 0..23) return null
        if (meridiemToken.isNotBlank()) {
            val anchor = to24HourTime(rawHour, 0, normalizeMeridiem(meridiemToken)) ?: return null
            return anchor.plusMinutes(minuteOffset)
        }
        if (rawHour == 0 || rawHour >= 13) {
            return LocalTime.of(rawHour, 0).plusMinutes(minuteOffset)
        }
        return if (minuteOffset >= 0L) {
            resolveAmbiguousHour(rawHour, minuteOffset.toInt(), transcript, now, detectedDate, logicalToday)
        } else {
            val adjustedHour = if (rawHour == 1) 12 else rawHour - 1
            val adjustedMinute = (60L + minuteOffset).toInt()
            resolveAmbiguousHour(adjustedHour, adjustedMinute, transcript, now, detectedDate, logicalToday)
        }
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
        if (detectedDate == null || detectedDate == logicalToday || detectedDate == now.toLocalDate()) {
            val baseDate = if (detectedDate == null || detectedDate == now.toLocalDate()) {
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

    /** Words that only glue a removed date/time to the rest of the sentence ("call mom at"). */
    private val danglingScheduleWordRegex = Regex(
        """(?:^|\s)(?:on|at|by|for|this|next|around|until|till|the)\s*$""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Cuts the spoken date / time [spans] out of [text] and tidies the seams: doubled spaces,
     * space before punctuation, dangling "at" / "on" and stray commas. Returns [text] unchanged
     * when nothing would be left (a reminder that is only a date keeps its words).
     */
    internal fun removeSpans(text: String, spans: List<IntRange>): String {
        if (spans.isEmpty()) return text
        val keep = BooleanArray(text.length) { true }
        spans.forEach { span ->
            for (i in span.first.coerceAtLeast(0)..span.last.coerceAtMost(text.length - 1)) keep[i] = false
        }
        // Each kept piece, and whether a removed date/time came right after it.
        val pieces = mutableListOf<Pair<String, Boolean>>()
        val current = StringBuilder()
        text.forEachIndexed { index, ch ->
            if (keep[index]) {
                current.append(ch)
            } else if (current.isNotEmpty()) {
                pieces += current.toString() to true
                current.clear()
            }
        }
        if (current.isNotEmpty()) pieces += current.toString() to false
        val joined = pieces.joinToString(" ") { (piece, beforeRemoved) ->
            if (!beforeRemoved) return@joinToString piece
            // "call mom at [8 p.m.]" -> "call mom"; at most two glue words ("in the").
            var p = piece.trimEnd()
            repeat(2) { p = danglingScheduleWordRegex.replace(p, "").trimEnd() }
            p
        }
        val tidy = joined
            .replace(Regex("""\s+"""), " ")
            .replace(Regex("""\s+([,.;:!?])"""), "$1")
            .replace(Regex("""([,;:])(?:\s*[,;:])+"""), "$1")
            .trim()
            .trimStart { it in ",;:-–—" || it.isWhitespace() }
            .trimEnd { it in ",;:-–—" || it.isWhitespace() }
        return if (tidy.any { it.isLetterOrDigit() }) tidy else text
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

    private fun parseNumberWord(token: String): Int? {
        val cleaned = token.trim().lowercase()
        cleaned.toIntOrNull()?.let { return it }
        when (cleaned) {
            "zero" -> return 0
            "a", "an", "one" -> return 1
            "two" -> return 2
            "three" -> return 3
            "four" -> return 4
            "five" -> return 5
            "six" -> return 6
            "seven" -> return 7
            "eight" -> return 8
            "nine" -> return 9
            "ten" -> return 10
            "eleven" -> return 11
            "twelve" -> return 12
            "thirteen" -> return 13
            "fourteen" -> return 14
            "fifteen" -> return 15
            "sixteen" -> return 16
            "seventeen" -> return 17
            "eighteen" -> return 18
            "nineteen" -> return 19
            "twenty" -> return 20
            "thirty" -> return 30
            "forty" -> return 40
            "fifty" -> return 50
            "sixty" -> return 60
        }
        val parts = cleaned.split('-', ' ').filter { it.isNotBlank() }
        if (parts.size == 2) {
            val tens = when (parts[0]) {
                "twenty" -> 20
                "thirty" -> 30
                "forty" -> 40
                "fifty" -> 50
                else -> null
            }
            val units = when (parts[1]) {
                "one" -> 1
                "two" -> 2
                "three" -> 3
                "four" -> 4
                "five" -> 5
                "six" -> 6
                "seven" -> 7
                "eight" -> 8
                "nine" -> 9
                else -> null
            }
            if (tens != null && units != null) return tens + units
        }
        return null
    }
}
