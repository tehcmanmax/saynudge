package dev.tehcmanmax.saynudge.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Core temporal lifecycle rules for Saynudge:
 * - A logical day starts at the user's configured [resetTime] (default 04:00 local time)
 *   and ends at [resetTime] the next day.
 * - Default (no spoken date): active for the current logical day, resetting to Bin at the next [resetTime].
 * - Explicit spoken date D: stays active through date D plus until [resetTime] on D+1
 *   (and always strictly after notifyAt).
 * - Reset = soft-delete into Bin; items in Bin are permanently purged (DB row + voice audio file) after 30 days.
 */
object ReminderLifecyclePolicy {
    const val RESET_HOUR: Int = 4
    const val RESET_MINUTE: Int = 0
    const val BIN_RETENTION_DAYS: Long = 30L
    const val DEFAULT_MORNING_HOUR: Int = 9
    const val DEFAULT_MORNING_MINUTE: Int = 0
    const val DEFAULT_IMMEDIATE_DELAY_MINUTES: Long = 60L

    val RESET_TIME: LocalTime = LocalTime.of(RESET_HOUR, RESET_MINUTE)
    val DEFAULT_RESET_TIME: LocalTime = RESET_TIME

    private val TIME_24H_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
    private val FLEXIBLE_DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-M-d", Locale.US)
    private val FLEXIBLE_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("H:mm[:ss]", Locale.US)

    fun formatResetTime(resetTime: LocalTime = DEFAULT_RESET_TIME): String =
        TIME_24H_FMT.format(resetTime)

    /**
     * Returns the logical calendar day for [moment] relative to [resetTime].
     * Times strictly before [resetTime] belong to the previous calendar day because
     * the new day begins at [resetTime].
     */
    fun logicalDayOf(
        moment: ZonedDateTime,
        resetTime: LocalTime = DEFAULT_RESET_TIME
    ): LocalDate {
        return if (moment.toLocalTime().isBefore(resetTime)) {
            moment.toLocalDate().minusDays(1)
        } else {
            moment.toLocalDate()
        }
    }

    /**
     * Computes the exact reset instant when an active reminder transitions into the Bin.
     *
     * - If [scheduledDate] is null (default 1-day reminder): expires at [resetTime] on logicalDay(createdAt) + 1 day.
     * - If [scheduledDate] is specified: expires at [resetTime] on scheduledDate + 1 day.
     * - Safety invariant: if [notifyAt] is provided and falls on or after that reset cutoff,
     *   expiry is pushed to the next [resetTime] strictly after [notifyAt] so the reminder is never
     *   deleted before it fires.
     */
    fun computeExpiresAt(
        createdAt: ZonedDateTime,
        scheduledDate: LocalDate?,
        notifyAt: ZonedDateTime? = null,
        resetTime: LocalTime = DEFAULT_RESET_TIME
    ): ZonedDateTime {
        val zone = createdAt.zone
        val effectiveDay = notifyAt?.let { logicalDayOf(it, resetTime) }
            ?: scheduledDate
            ?: logicalDayOf(createdAt, resetTime)
        var expiresAt = ZonedDateTime.of(effectiveDay.plusDays(1), resetTime, zone)

        if (!expiresAt.isAfter(createdAt)) {
            expiresAt = nextDailyResetAfter(createdAt, resetTime)
        }
        if (notifyAt != null && !expiresAt.isAfter(notifyAt)) {
            val notifyLogicalDay = logicalDayOf(notifyAt, resetTime)
            expiresAt = ZonedDateTime.of(notifyLogicalDay.plusDays(1), resetTime, zone)
        }
        return expiresAt
    }

    /**
     * Computes when a reminder notification should fire based on extracted date/time.
     */
    fun computeNotifyAt(
        createdAt: ZonedDateTime,
        scheduledDate: LocalDate?,
        scheduledTime: LocalTime?,
        resetTime: LocalTime = DEFAULT_RESET_TIME
    ): ZonedDateTime? {
        val zone = createdAt.zone
        return when {
            scheduledDate != null && scheduledTime != null -> {
                val candidate = ZonedDateTime.of(scheduledDate, scheduledTime, zone)
                val logicalToday = logicalDayOf(createdAt, resetTime)
                if (!candidate.isAfter(createdAt) && (scheduledDate == logicalToday || scheduledDate == createdAt.toLocalDate())) {
                    val nextDayCandidate = ZonedDateTime.of(scheduledDate.plusDays(1), scheduledTime, zone)
                    if (nextDayCandidate.isAfter(createdAt)) nextDayCandidate else candidate
                } else {
                    candidate
                }
            }
            scheduledDate != null && scheduledTime == null -> {
                val defaultSlot = ZonedDateTime.of(
                    scheduledDate,
                    LocalTime.of(DEFAULT_MORNING_HOUR, DEFAULT_MORNING_MINUTE),
                    zone
                )
                if (defaultSlot.isAfter(createdAt)) {
                    defaultSlot
                } else {
                    val fallback = createdAt.plusMinutes(DEFAULT_IMMEDIATE_DELAY_MINUTES)
                    val endOfDay = ZonedDateTime.of(scheduledDate.plusDays(1), resetTime, zone)
                    val beforeReset = endOfDay.minusMinutes(15)
                    when {
                        fallback.isBefore(endOfDay) -> fallback
                        beforeReset.isAfter(createdAt) -> beforeReset
                        else -> fallback
                    }
                }
            }
            scheduledDate == null && scheduledTime != null -> {
                val candidateToday = ZonedDateTime.of(createdAt.toLocalDate(), scheduledTime, zone)
                if (candidateToday.isAfter(createdAt)) {
                    candidateToday
                } else {
                    candidateToday.plusDays(1)
                }
            }
            else -> null
        }
    }

    /**
     * Computes the next upcoming daily reset trigger strictly after [now].
     */
    fun nextDailyResetAfter(
        now: ZonedDateTime,
        resetTime: LocalTime = DEFAULT_RESET_TIME
    ): ZonedDateTime {
        val todayReset = ZonedDateTime.of(now.toLocalDate(), resetTime, now.zone)
        return if (now.isBefore(todayReset)) todayReset else todayReset.plusDays(1)
    }

    /**
     * Computes the permanent deletion timestamp (30 days after entering the Bin).
     */
    fun computePurgeAt(binnedAt: ZonedDateTime): ZonedDateTime {
        return binnedAt.plusDays(BIN_RETENTION_DAYS)
    }

    /**
     * Computes the new expiry when restoring a reminder from the Bin:
     * keeps its original expiry if still in the future, otherwise grants the current logical day until next [resetTime].
     */
    fun computeRestoredExpiresAt(
        now: ZonedDateTime,
        originalExpiresAtMillis: Long,
        resetTime: LocalTime = DEFAULT_RESET_TIME
    ): ZonedDateTime {
        val original = Instant.ofEpochMilli(originalExpiresAtMillis).atZone(now.zone)
        return if (original.isAfter(now)) {
            original
        } else {
            computeExpiresAt(createdAt = now, scheduledDate = null, notifyAt = null, resetTime = resetTime)
        }
    }

    /**
     * Whole days remaining in the Bin before permanent deletion (clamped to 0..30).
     */
    fun daysUntilPurge(now: Instant, purgeAtMillis: Long): Long {
        val purgeInstant = Instant.ofEpochMilli(purgeAtMillis)
        if (!purgeInstant.isAfter(now)) return 0L
        val hours = ChronoUnit.HOURS.between(now, purgeInstant)
        return ((hours + 23) / 24).coerceIn(1L, BIN_RETENTION_DAYS)
    }

    fun formatLogicalDate(date: LocalDate): String = date.toString()

    fun parseLocalDateOrNull(iso: String?): LocalDate? {
        val clean = iso?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { LocalDate.parse(clean) }.getOrNull()
            ?: runCatching { LocalDate.parse(clean, FLEXIBLE_DATE_FMT) }.getOrNull()
    }

    fun parseLocalTimeOrNull(iso: String?): LocalTime? {
        val clean = iso?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { LocalTime.parse(clean) }.getOrNull()
            ?: runCatching { LocalTime.parse(clean, FLEXIBLE_TIME_FMT) }.getOrNull()
    }

    fun zonedNow(zoneId: ZoneId = ZoneId.systemDefault()): ZonedDateTime = ZonedDateTime.now(zoneId)

    fun toZonedDateTime(epochMillis: Long, zoneId: ZoneId = ZoneId.systemDefault()): ZonedDateTime =
        Instant.ofEpochMilli(epochMillis).atZone(zoneId)

    fun localDateTimeOf(date: LocalDate, time: LocalTime): LocalDateTime = LocalDateTime.of(date, time)
}
