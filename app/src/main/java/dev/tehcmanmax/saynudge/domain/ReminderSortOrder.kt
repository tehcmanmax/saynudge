package dev.tehcmanmax.saynudge.domain

import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import java.time.LocalTime
import java.time.ZonedDateTime

/** How the Active Reminders list (and the home-screen widget) is ordered inside its Today / Upcoming sections. */
enum class ReminderSortOrder(val displayName: String) {
    /** Earliest reminder (or reset) time first — the original default order. */
    DUE_SOONEST("Due soonest"),
    NEWEST_FIRST("Newest first"),
    OLDEST_FIRST("Oldest first"),
    TITLE_A_TO_Z("A–Z");

    companion object {
        val DEFAULT = DUE_SOONEST

        fun fromNameOrDefault(name: String?): ReminderSortOrder =
            entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

private val dueComparator: Comparator<ReminderEntity> =
    compareBy<ReminderEntity> { it.notifyAtMillis ?: it.expiresAtMillis }
        .thenByDescending { it.createdAtMillis }
        .thenBy { it.id }

/** Returns [reminders] ordered by [order]. Ties always fall back to due time so the result is stable. */
fun sortReminders(reminders: List<ReminderEntity>, order: ReminderSortOrder): List<ReminderEntity> {
    val comparator: Comparator<ReminderEntity> = when (order) {
        ReminderSortOrder.DUE_SOONEST -> dueComparator
        ReminderSortOrder.NEWEST_FIRST ->
            compareByDescending<ReminderEntity> { it.createdAtMillis }.then(dueComparator)
        ReminderSortOrder.OLDEST_FIRST ->
            compareBy<ReminderEntity> { it.createdAtMillis }.then(dueComparator)
        ReminderSortOrder.TITLE_A_TO_Z ->
            compareBy<ReminderEntity, String>(String.CASE_INSENSITIVE_ORDER) { it.title.trim() }
                .then(dueComparator)
    }
    return reminders.sortedWith(comparator)
}

/** The Active Reminders list as the Reminders tab shows it: a Today section, then Upcoming. */
data class ReminderSections(
    val today: List<ReminderEntity>,
    val upcoming: List<ReminderEntity>
) {
    /** Today items followed by Upcoming items — the exact top-to-bottom order of the Reminders tab. */
    val inDisplayOrder: List<ReminderEntity> get() = today + upcoming
}

/** Millis of the reset that ends the current "Today" section for [resetTime] as seen at [now]. */
fun todaySectionEndMillis(
    resetTime: LocalTime,
    now: ZonedDateTime = ReminderLifecyclePolicy.zonedNow()
): Long =
    // Between midnight and the reset time "Today" covers both the calendar day that just began
    // and leftovers from the previous logical day (which reset earlier anyway).
    ReminderLifecyclePolicy.computeExpiresAt(
        createdAt = now,
        scheduledDate = now.toLocalDate(),
        resetTime = resetTime
    ).toInstant().toEpochMilli()

/**
 * Single source of truth for how reminders are ordered on screen: sorted by [order], then split
 * into Today (resets by [todayEndMillis]) and Upcoming. Used by both the Reminders tab and the
 * home-screen widget so they always agree.
 */
fun sectionReminders(
    reminders: List<ReminderEntity>,
    order: ReminderSortOrder,
    todayEndMillis: Long
): ReminderSections {
    val (today, upcoming) = sortReminders(reminders, order).partition { it.expiresAtMillis <= todayEndMillis }
    return ReminderSections(today = today, upcoming = upcoming)
}
