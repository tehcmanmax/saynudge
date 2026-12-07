package dev.tehcmanmax.saynudge.widget

import android.content.Context
import android.content.Intent
import android.util.TypedValue
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import androidx.compose.ui.graphics.toArgb
import dev.tehcmanmax.saynudge.R
import dev.tehcmanmax.saynudge.SaynudgeApplication
import dev.tehcmanmax.saynudge.data.db.ReminderEntity
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.domain.ReminderLifecyclePolicy
import dev.tehcmanmax.saynudge.ui.theme.paletteForPreset
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class TasksWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        TasksWidgetViewsFactory(applicationContext)
}

private class TasksWidgetViewsFactory(
    private val context: Context
) : RemoteViewsService.RemoteViewsFactory {

    companion object {
        private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
        private val DAY_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.getDefault())
    }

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
                    .sortedWith(
                        compareBy<ReminderEntity>(
                            { it.notifyAtMillis ?: Long.MAX_VALUE },
                            { it.expiresAtMillis },
                            { it.createdAtMillis }
                        )
                    )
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

        val timeBadge = formatMinimalTimeBadge(reminder, settings)
        views.setTextViewText(R.id.widget_item_time, timeBadge)
        views.setTextColor(
            R.id.widget_item_time,
            if (reminder.notifyAtMillis != null) palette.accent.toArgb() else palette.textSecondary.toArgb()
        )
        views.setTextViewTextSize(R.id.widget_item_time, TypedValue.COMPLEX_UNIT_SP, sizePreset.metaSp)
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

    private fun formatMinimalTimeBadge(reminder: ReminderEntity, currentSettings: AppSettings): String {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val notifyMillis = reminder.notifyAtMillis
        return if (notifyMillis != null) {
            val notifyZoned = Instant.ofEpochMilli(notifyMillis).atZone(zone)
            if (notifyZoned.toLocalDate() == today) {
                TIME_FMT.format(notifyZoned)
            } else {
                DAY_TIME_FMT.format(notifyZoned)
            }
        } else {
            "↻ ${ReminderLifecyclePolicy.formatResetTime(currentSettings.resetTime)}"
        }
    }
}
