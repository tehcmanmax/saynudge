package dev.tehcmanmax.saynudge.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/**
 * Core temporal lifecycle rules for Saynudge:
 * - A logical day starts at 04:00 local time and ends at 04:00 the next morning.
 * - Default (no spoken date): active for the current logical day, resetting to Bin at the next 04:00.
 * - Explicit spoken date D: stays active through date D plus until 04:00 on D+1 (and always strictly after notifyAt).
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

    /**
     * Returns the logical calendar day for [moment].
     * Times between 00:00 and 03:59:59.999 belong to the previous calendar day because
     * the new day begins at 04:00 AM.
     */
    fun logicalDayOf(moment: ZonedDateTime): LocalDate {
        return if (moment.toLocalTime().isBefore(RESET_TIME)) {
            moment.toLocalDate().minusDays(1)
        } else {
            moment.toLocalDate()
        }
    }

    /**
     * Computes the exact 04:00 AM expiry instant when an active reminder transitions into the Bin.
     *
     * - If [scheduledDate] is null (default 1-day reminder): expires at 04:00 AM on logicalDay(createdAt) + 1 day.
     * - If [scheduledDate] is specified: expires at 04:00 AM on scheduledDate + 1 day.
     * - Safety invariant: if [notifyAt] is provided and falls on or after that 04:00 AM cutoff,
     *   expiry is pushed to the next 04:00 AM strictly after [notifyAt] so the reminder is never
     *   deleted before it fires.
     */
    fun computeExpiresAt(
        createdAt: ZonedDateTime,
        scheduledDate: LocalDate?,
        notifyAt: ZonedDateTime? = null
    ): ZonedDateTime {
        val zone = createdAt.zone
        val effectiveDay = scheduledDate ?: logicalDayOf(createdAt)
        var expiresAt = ZonedDateTime.of(effectiveDay.plusDays(1), RESET_TIME, zone)

        if (notifyAt != null && !expiresAt.isAfter(notifyAt)) {
            val notifyLogicalDay = logicalDayOf(notifyAt)
            expiresAt = ZonedDateTime.of(notifyLogicalDay.plusDays(1), RESET_TIME, zone)
        }
        return expiresAt
    }

    /**
     * Computes when a reminder notification should fire based on extracted date/time.
     * - Explicit date + explicit time -> that exact date & time.
     * - Explicit date only -> 09:00 AM on that date (or if that date is today and 09:00 passed, 1 hour from now capped before 04:00 reset).
     * - Explicit time only (no date) -> that time today (or tomorrow if already passed, unless late-night 00:00..03:59).
     * - Neither date nor time -> null (passive same-day voice reminder staying visible until 04:00 AM reset; optional gentle nudge if user enables it).
     */
    fun computeNotifyAt(
        createdAt: ZonedDateTime,
        scheduledDate: LocalDate?,
        scheduledTime: LocalTime?
    ): ZonedDateTime? {
        val zone = createdAt.zone
        return when {
            scheduledDate != null && scheduledTime != null -> {
                ZonedDateTime.of(scheduledDate, scheduledTime, zone)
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
                    val endOfDay = ZonedDateTime.of(scheduledDate.plusDays(1), RESET_TIME, zone)
                    if (fallback.isBefore(endOfDay)) fallback else endOfDay.minusMinutes(15)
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
     * Computes the next upcoming 04:00 AM rollover trigger strictly after [now].
     */
    fun nextDailyResetAfter(now: ZonedDateTime): ZonedDateTime {
        val todayReset = ZonedDateTime.of(now.toLocalDate(), RESET_TIME, now.zone)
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
     * keeps its original expiry if still in the future, otherwise grants the current logical day until next 04:00 AM.
     */
    fun computeRestoredExpiresAt(
        now: ZonedDateTime,
        originalExpiresAtMillis: Long
    ): ZonedDateTime {
        val original = Instant.ofEpochMilli(originalExpiresAtMillis).atZone(now.zone)
        return if (original.isAfter(now)) {
            original
        } else {
            computeExpiresAt(createdAt = now, scheduledDate = null, notifyAt = null)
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

    fun parseLocalDateOrNull(iso: String?): LocalDate? =
        iso?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    fun parseLocalTimeOrNull(iso: String?): LocalTime? =
        iso?.takeIf { it.isNotBlank() }?.let { runCatching { LocalTime.parse(it) }.getOrNull() }

    fun zonedNow(zoneId: ZoneId = ZoneId.systemDefault()): ZonedDateTime = ZonedDateTime.now(zoneId)

    fun toZonedDateTime(epochMillis: Long, zoneId: ZoneId = ZoneId.systemDefault()): ZonedDateTime =
        Instant.ofEpochMilli(epochMillis).atZone(zoneId)

    fun localDateTimeOf(date: LocalDate, time: LocalTime): LocalDateTime = LocalDateTime.of(date, time)
}
