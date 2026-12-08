package dev.tehcmanmax.saynudge.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class ReminderLifecyclePolicyTest {

    private val zone = ZoneId.of("Europe/Zurich")

    @Test
    fun logicalDayStartsAt4Am() {
        val beforeReset = ZonedDateTime.of(2026, 12, 8, 3, 59, 59, 0, zone)
        val atReset = ZonedDateTime.of(2026, 12, 8, 4, 0, 0, 0, zone)
        val afternoon = ZonedDateTime.of(2026, 12, 8, 15, 30, 0, 0, zone)

        assertEquals(LocalDate.of(2026, 12, 7), ReminderLifecyclePolicy.logicalDayOf(beforeReset))
        assertEquals(LocalDate.of(2026, 12, 8), ReminderLifecyclePolicy.logicalDayOf(atReset))
        assertEquals(LocalDate.of(2026, 12, 8), ReminderLifecyclePolicy.logicalDayOf(afternoon))
    }

    @Test
    fun defaultReminderExpiresAtNext4Am() {
        // Recorded Dec 7 at 14:00 -> resets Dec 8 at 04:00
        val daytime = ZonedDateTime.of(2026, 12, 7, 14, 0, 0, 0, zone)
        assertEquals(
            ZonedDateTime.of(2026, 12, 8, 4, 0, 0, 0, zone),
            ReminderLifecyclePolicy.computeExpiresAt(daytime, scheduledDate = null)
        )

        // Recorded Dec 8 at 01:30 AM (still Dec 7 logical day) -> resets Dec 8 at 04:00
        val lateNight = ZonedDateTime.of(2026, 12, 8, 1, 30, 0, 0, zone)
        assertEquals(
            ZonedDateTime.of(2026, 12, 8, 4, 0, 0, 0, zone),
            ReminderLifecyclePolicy.computeExpiresAt(lateNight, scheduledDate = null)
        )

        // Recorded Dec 8 at 04:05 AM (new logical day) -> resets Dec 9 at 04:00
        val earlyMorning = ZonedDateTime.of(2026, 12, 8, 4, 5, 0, 0, zone)
        assertEquals(
            ZonedDateTime.of(2026, 12, 9, 4, 0, 0, 0, zone),
            ReminderLifecyclePolicy.computeExpiresAt(earlyMorning, scheduledDate = null)
        )
    }

    @Test
    fun explicitDateReminderStaysUntilScheduledDatePlus4Am() {
        val created = ZonedDateTime.of(2026, 12, 7, 10, 0, 0, 0, zone)
        val scheduledDate = LocalDate.of(2026, 12, 12)
        val notifyAt = ZonedDateTime.of(2026, 12, 12, 15, 0, 0, 0, zone)

        val expiresAt = ReminderLifecyclePolicy.computeExpiresAt(
            createdAt = created,
            scheduledDate = scheduledDate,
            notifyAt = notifyAt
        )

        assertEquals(ZonedDateTime.of(2026, 12, 13, 4, 0, 0, 0, zone), expiresAt)
        assertTrue(expiresAt.isAfter(notifyAt))
    }

    @Test
    fun binRetentionIsExactly30DaysAndDaysLeftClampsProperly() {
        val binnedAt = ZonedDateTime.of(2026, 12, 8, 4, 0, 0, 0, zone)
        val purgeAt = ReminderLifecyclePolicy.computePurgeAt(binnedAt)

        assertEquals(ZonedDateTime.of(2027, 1, 7, 4, 0, 0, 0, zone), purgeAt)
        assertEquals(
            30L,
            ReminderLifecyclePolicy.daysUntilPurge(binnedAt.toInstant(), purgeAt.toInstant().toEpochMilli())
        )
        assertEquals(
            1L,
            ReminderLifecyclePolicy.daysUntilPurge(
                purgeAt.minusHours(5).toInstant(),
                purgeAt.toInstant().toEpochMilli()
            )
        )
        assertEquals(
            0L,
            ReminderLifecyclePolicy.daysUntilPurge(
                purgeAt.plusMinutes(1).toInstant(),
                purgeAt.toInstant().toEpochMilli()
            )
        )
    }

    @Test
    fun restoreFromBinGrantsFreshDayIfAlreadyExpired() {
        val oldExpiry = ZonedDateTime.of(2026, 12, 8, 4, 0, 0, 0, zone).toInstant().toEpochMilli()
        val restoreMoment = ZonedDateTime.of(2026, 12, 10, 11, 0, 0, 0, zone)

        val restoredExpiry = ReminderLifecyclePolicy.computeRestoredExpiresAt(restoreMoment, oldExpiry)
        assertEquals(ZonedDateTime.of(2026, 12, 11, 4, 0, 0, 0, zone), restoredExpiry)
    }

    @Test
    fun computeNotifyAtHandlesExplicitAndDefaultCases() {
        val created = ZonedDateTime.of(2026, 12, 7, 14, 0, 0, 0, zone)

        // Neither date nor time -> passive same-day reminder
        assertNull(ReminderLifecyclePolicy.computeNotifyAt(created, null, null))

        // Explicit future date without time -> 09:00 AM on that date
        assertEquals(
            ZonedDateTime.of(2026, 12, 10, 9, 0, 0, 0, zone),
            ReminderLifecyclePolicy.computeNotifyAt(created, LocalDate.of(2026, 12, 10), null)
        )

        // Explicit date + time
        assertEquals(
            ZonedDateTime.of(2026, 12, 10, 18, 30, 0, 0, zone),
            ReminderLifecyclePolicy.computeNotifyAt(created, LocalDate.of(2026, 12, 10), LocalTime.of(18, 30))
        )
    }

    @Test
    fun nextDailyResetAfterAlwaysPointsToUpcoming4Am() {
        val before = ZonedDateTime.of(2026, 12, 8, 2, 15, 0, 0, zone)
        assertEquals(
            ZonedDateTime.of(2026, 12, 8, 4, 0, 0, 0, zone),
            ReminderLifecyclePolicy.nextDailyResetAfter(before)
        )

        val after = ZonedDateTime.of(2026, 12, 8, 4, 0, 1, 0, zone)
        assertEquals(
            ZonedDateTime.of(2026, 12, 9, 4, 0, 0, 0, zone),
            ReminderLifecyclePolicy.nextDailyResetAfter(after)
        )
    }

    @Test
    fun customDailyResetTimeAppliesToLogicalDayAndExpiry() {
        val customReset = LocalTime.of(6, 30)

        // 06:15 AM is still previous logical day when reset is 06:30
        val beforeCustom = ZonedDateTime.of(2026, 12, 8, 6, 15, 0, 0, zone)
        assertEquals(
            LocalDate.of(2026, 12, 7),
            ReminderLifecyclePolicy.logicalDayOf(beforeCustom, customReset)
        )
        assertEquals(
            ZonedDateTime.of(2026, 12, 8, 6, 30, 0, 0, zone),
            ReminderLifecyclePolicy.computeExpiresAt(beforeCustom, scheduledDate = null, resetTime = customReset)
        )

        // Explicit scheduled date Dec 12 stays active until Dec 13 at 06:30
        val daytime = ZonedDateTime.of(2026, 12, 8, 12, 0, 0, 0, zone)
        assertEquals(
            ZonedDateTime.of(2026, 12, 13, 6, 30, 0, 0, zone),
            ReminderLifecyclePolicy.computeExpiresAt(daytime, LocalDate.of(2026, 12, 12), resetTime = customReset)
        )

        // Evening custom reset time (22:45)
        val eveningReset = LocalTime.of(22, 45)
        assertEquals(
            ZonedDateTime.of(2026, 12, 8, 22, 45, 0, 0, zone),
            ReminderLifecyclePolicy.nextDailyResetAfter(daytime, eveningReset)
        )
    }

    @Test
    fun lateNightRemindersAlwaysScheduleInTheFutureAndStayInTodayBeforeReset() {
        // Tuesday Dec 8 at 01:26 AM (logical today is Dec 7 before 04:00 reset)
        val lateNight = ZonedDateTime.of(2026, 12, 8, 1, 26, 0, 0, zone)

        // If parser or LLM returns logicalToday (Dec 7) + 02:00, notifyAt must advance to Dec 8 02:00
        val notifyTodayAt2Am = ReminderLifecyclePolicy.computeNotifyAt(
            createdAt = lateNight,
            scheduledDate = LocalDate.of(2026, 12, 7),
            scheduledTime = LocalTime.of(2, 0)
        )
        assertEquals(ZonedDateTime.of(2026, 12, 8, 2, 0, 0, 0, zone), notifyTodayAt2Am)

        // Relative "in 5 minutes" -> Dec 8 01:31, expires at Dec 8 04:00 (still Today, strictly after notifyAt)
        val notifyIn5Min = ReminderLifecyclePolicy.computeNotifyAt(
            createdAt = lateNight,
            scheduledDate = LocalDate.of(2026, 12, 8),
            scheduledTime = LocalTime.of(1, 31)
        )
        assertEquals(ZonedDateTime.of(2026, 12, 8, 1, 31, 0, 0, zone), notifyIn5Min)
        val expiresIn5Min = ReminderLifecyclePolicy.computeExpiresAt(
            createdAt = lateNight,
            scheduledDate = LocalDate.of(2026, 12, 8),
            notifyAt = notifyIn5Min
        )
        assertEquals(ZonedDateTime.of(2026, 12, 8, 4, 0, 0, 0, zone), expiresIn5Min)

        // Even 10 minutes before 04:00 reset, date-only "today" never schedules in the past
        val justBeforeReset = ZonedDateTime.of(2026, 12, 8, 3, 50, 0, 0, zone)
        val notifyBeforeReset = ReminderLifecyclePolicy.computeNotifyAt(
            createdAt = justBeforeReset,
            scheduledDate = LocalDate.of(2026, 12, 7),
            scheduledTime = null
        )
        assertTrue(notifyBeforeReset != null && notifyBeforeReset.isAfter(justBeforeReset))
    }

    @Test
    fun flexibleDateAndTimeParsingAcceptsSingleDigitHoursAndDays() {
        assertEquals(LocalTime.of(1, 35), ReminderLifecyclePolicy.parseLocalTimeOrNull("1:35"))
        assertEquals(LocalTime.of(9, 5, 30), ReminderLifecyclePolicy.parseLocalTimeOrNull("9:05:30"))
        assertEquals(LocalDate.of(2026, 12, 8), ReminderLifecyclePolicy.parseLocalDateOrNull("2026-12-8"))
    }
}
