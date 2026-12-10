package dev.tehcmanmax.saynudge.widget

import android.content.Context
import android.content.Intent
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import androidx.compose.ui.graphics.toArgb
import dev.tehcmanmax.saynudge.R
import dev.tehcmanmax.saynudge.SaynudgeApplication
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.sectionReminders
import dev.tehcmanmax.saynudge.domain.todaySectionEndMillis
import dev.tehcmanmax.saynudge.ui.theme.paletteForPreset
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val WIDGET_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
private val WIDGET_DAY_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.getDefault())

/**
 * Pure, JVM-testable helper formatting the widget's scheduled time badge.
 * Returns null for untimed reminders (never displays reset-time wording).
 */
internal fun formatWidgetTimeBadge(
    reminder: ReminderEntity,
    zone: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zone)
): String? {
    val notifyMillis = reminder.notifyAtMillis ?: return null
    val notifyZoned = Instant.ofEpochMilli(notifyMillis).atZone(zone)
    return if (notifyZoned.toLocalDate() == today) {
        WIDGET_TIME_FMT.format(notifyZoned)
    } else {
        WIDGET_DAY_TIME_FMT.format(notifyZoned)
    }
}

class TasksWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        TasksWidgetViewsFactory(applicationContext)
}

private class TasksWidgetViewsFactory(
    private val context: Context
) : RemoteViewsService.RemoteViewsFactory {

    private var items: List<ReminderEntity> = emptyList()
    private var settings: AppSettings = AppSettings()

    override fun onCreate() = Unit

    override fun onDataSetChanged() {
        val app = context.applicationContext as? SaynudgeApplication ?: return
        runBlocking {
            settings = runCatching { app.container.settingsRepository.currentSettings() }
                .getOrDefault(AppSettings())
            val now = System.currentTimeMillis()
            items = runCatching {
                app.container.database.reminderDao()
                    .getAllActive()
                    .filter { it.expiresAtMillis > now }
                    .let { active ->
                        // Same order as the Reminders tab: the user's chosen sort, Today before Upcoming.
                        sectionReminders(
                            reminders = active,
                            order = settings.reminderSortOrder,
                            todayEndMillis = todaySectionEndMillis(settings.resetTime)
                        ).inDisplayOrder
                    }
            }.getOrDefault(emptyList())
        }
    }

    override fun onDestroy() {
        items = emptyList()
    }

    override fun getCount(): Int = items.size

    override fun getViewAt(position: Int): RemoteViews {
        val reminder = items.getOrNull(position)
            ?: return RemoteViews(context.packageName, R.layout.widget_task_item)

        val palette = paletteForPreset(settings.themePreset)
        val sizePreset = settings.widgetSizePreset
        val density = context.resources.displayMetrics.density
        val padV = (sizePreset.rowVerticalPaddingDp * density).toInt()

        val views = RemoteViews(context.packageName, R.layout.widget_task_item)
        views.setViewPadding(R.id.widget_item_root, 0, padV, 0, padV)

        views.setTextViewText(R.id.widget_item_title, reminder.title)
        views.setTextColor(R.id.widget_item_title, palette.textPrimary.toArgb())
        views.setTextViewTextSize(R.id.widget_item_title, TypedValue.COMPLEX_UNIT_SP, sizePreset.titleSp)

        val timeBadge = formatWidgetTimeBadge(reminder)
        if (timeBadge != null) {
            views.setViewVisibility(R.id.widget_item_time, View.VISIBLE)
            views.setTextViewText(R.id.widget_item_time, timeBadge)
            views.setTextColor(R.id.widget_item_time, palette.accent.toArgb())
            views.setTextViewTextSize(R.id.widget_item_time, TypedValue.COMPLEX_UNIT_SP, sizePreset.metaSp)
        } else {
            views.setTextViewText(R.id.widget_item_time, "")
            views.setViewVisibility(R.id.widget_item_time, View.GONE)
        }
        views.setInt(R.id.widget_item_dot, "setColorFilter", palette.accent.toArgb())

        val fillIn = Intent().apply {
            putExtra("open_reminder_id", reminder.id)
        }
        views.setOnClickFillInIntent(R.id.widget_item_root, fillIn)

        return views
    }

    override fun getLoadingView(): RemoteViews? = null

    override fun getViewTypeCount(): Int = 1

    override fun getItemId(position: Int): Long = items.getOrNull(position)?.id ?: position.toLong()

    override fun hasStableIds(): Boolean = true
}
