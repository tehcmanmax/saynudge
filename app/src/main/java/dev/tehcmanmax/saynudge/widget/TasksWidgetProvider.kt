package dev.tehcmanmax.saynudge.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import dev.tehcmanmax.saynudge.R
import dev.tehcmanmax.saynudge.SaynudgeApplication
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.ui.HomeActivity
import dev.tehcmanmax.saynudge.ui.theme.paletteForPreset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Minimalistic, resizable home-screen widget displaying all active tasks before their
 * daily reset or scheduled reminder.
 *
 * Updates strictly on data/theme/size changes (`updatePeriodMillis="0"`, zero polling drain)
 * and responds smoothly to both launcher drag-resizing and in-app Compact/Normal/Large sizing.
 */
class TasksWidgetProvider : AppWidgetProvider() {

    companion object {
        fun refreshAll(context: Context) {
            val appContext = context.applicationContext
            CoroutineScope(Dispatchers.IO).launch { updateAll(appContext) }
        }

        private suspend fun updateAll(appContext: Context) {
            val manager = AppWidgetManager.getInstance(appContext)
            val component = ComponentName(appContext, TasksWidgetProvider::class.java)
            val ids = runCatching { manager.getAppWidgetIds(component) }.getOrDefault(IntArray(0))
            if (ids.isEmpty()) return

            val app = appContext as? SaynudgeApplication ?: return
            val settings = runCatching { app.container.settingsRepository.currentSettings() }
                .getOrDefault(AppSettings())
            val activeCount = runCatching {
                val now = System.currentTimeMillis()
                app.container.database.reminderDao().getAllActive().count { it.expiresAtMillis > now }
            }.getOrDefault(0)

            ids.forEach { appWidgetId ->
                val options = manager.getAppWidgetOptions(appWidgetId)
                val views = buildWidgetViews(appContext, appWidgetId, settings, activeCount, options)
                manager.updateAppWidget(appWidgetId, views)
            }
            @Suppress("DEPRECATION")
            manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_tasks_list)
        }

        internal fun buildWidgetViews(
            context: Context,
            appWidgetId: Int,
            settings: AppSettings,
            activeCount: Int,
            options: Bundle?
        ): RemoteViews {
            val palette = paletteForPreset(settings.themePreset)
            val sizePreset = settings.widgetSizePreset
            val minHeightDp = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 120) ?: 120
            val isUltraCompactStrip = minHeightDp in 1..84

            val views = RemoteViews(context.packageName, R.layout.widget_tasks)
            views.setInt(
                R.id.widget_root,
                "setBackgroundResource",
                if (palette.isLight) R.drawable.widget_bg_light else R.drawable.widget_bg_dark
            )

            // Hide header automatically when dragged down to a sleek 1-row strip so tasks stay visible
            views.setViewVisibility(R.id.widget_header, if (isUltraCompactStrip) View.GONE else View.VISIBLE)
            views.setTextColor(R.id.widget_title, palette.accent.toArgb())
            views.setTextViewTextSize(R.id.widget_title, TypedValue.COMPLEX_UNIT_SP, sizePreset.metaSp + 2f)

            val countText = if (activeCount > 0) "$activeCount" else ""
            views.setTextViewText(R.id.widget_count, countText)
            views.setTextColor(R.id.widget_count, palette.textSecondary.toArgb())
            views.setTextViewTextSize(R.id.widget_count, TypedValue.COMPLEX_UNIT_SP, sizePreset.metaSp)

            views.setTextColor(R.id.widget_empty, palette.textSecondary.toArgb())
            views.setTextViewTextSize(R.id.widget_empty, TypedValue.COMPLEX_UNIT_SP, sizePreset.titleSp)
            views.setEmptyView(R.id.widget_tasks_list, R.id.widget_empty)

            // Open Reminders tab on header or empty-state tap
            val openAppIntent = Intent(context, HomeActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("open_reminder_id", -1L)
            }
            val openPending = PendingIntent.getActivity(
                context,
                appWidgetId + 70_000,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_header, openPending)
            views.setOnClickPendingIntent(R.id.widget_empty, openPending)

            // Bind scrollable tasks RemoteViewsService
            val serviceIntent = Intent(context, TasksWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
            @Suppress("DEPRECATION")
            views.setRemoteAdapter(R.id.widget_tasks_list, serviceIntent)

            val itemClickTemplate = Intent(context, HomeActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val itemPendingTemplate = PendingIntent.getActivity(
                context,
                appWidgetId + 75_000,
                itemClickTemplate,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            views.setPendingIntentTemplate(R.id.widget_tasks_list, itemPendingTemplate)

            return views
        }
    }

    internal fun runAsyncUpdate(
        scope: CoroutineScope = CoroutineScope(Dispatchers.IO),
        onFinish: () -> Unit,
        update: suspend () -> Unit
    ) {
        scope.launch {
            try {
                update()
            } finally {
                onFinish()
            }
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        // Keep the broadcast alive until RemoteViews are pushed, so cold-start updates are not
        // dropped before updateAppWidget completes.
        val pending = goAsync()
        val appContext = context.applicationContext
        runAsyncUpdate(onFinish = { pending?.finish() }) {
            updateAll(appContext)
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        // Keep the broadcast alive until resized RemoteViews are pushed.
        val pending = goAsync()
        val appContext = context.applicationContext
        runAsyncUpdate(onFinish = { pending?.finish() }) {
            updateAll(appContext)
        }
    }
}
