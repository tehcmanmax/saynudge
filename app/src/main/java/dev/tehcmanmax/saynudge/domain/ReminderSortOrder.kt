package dev.tehcmanmax.saynudge.domain

import dev.tehcmanmax.saynudge.data.db.ReminderEntity

/** How the Active Reminders list is ordered inside its Today / Upcoming sections. */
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
