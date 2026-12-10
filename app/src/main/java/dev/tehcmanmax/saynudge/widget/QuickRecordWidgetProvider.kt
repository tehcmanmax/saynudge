package dev.tehcmanmax.saynudge.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import dev.tehcmanmax.saynudge.R
import dev.tehcmanmax.saynudge.SaynudgeApplication
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.ui.LockScreenCaptureActivity
import dev.tehcmanmax.saynudge.ui.theme.paletteForPreset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * One-tap "Record" home-screen widget, the size of a standard launcher icon (1×1).
 *
 * Tapping it opens exactly the same full-screen quick-capture screen as Volume Up + Volume Down
 * ([LockScreenCaptureActivity] via [LockScreenCaptureActivity.quickCaptureIntent]): recording
 * starts automatically, and 3 s after the reminder is saved the screen closes itself back to the
 * home screen. Needs no accessibility service, so it works on phones (e.g. GrapheneOS) where the
 * volume-key chord is not set up. Static except for theme tint (`updatePeriodMillis="0"`).
 */
class QuickRecordWidgetProvider : AppWidgetProvider() {

    companion object {
        private const val CLICK_REQUEST_CODE = 80_000

        fun refreshAll(context: Context) {
            val appContext = context.applicationContext
            CoroutineScope(Dispatchers.IO).launch { updateAll(appContext) }
        }

        fun requestPinWidget(context: Context): Boolean {
            val manager = AppWidgetManager.getInstance(context)
            if (!manager.isRequestPinAppWidgetSupported) return false
            val provider = ComponentName(context, QuickRecordWidgetProvider::class.java)
            return runCatching { manager.requestPinAppWidget(provider, null, null) }.getOrDefault(false)
        }

        private suspend fun updateAll(appContext: Context) {
            val manager = AppWidgetManager.getInstance(appContext)
            val component = ComponentName(appContext, QuickRecordWidgetProvider::class.java)
            val ids = runCatching { manager.getAppWidgetIds(component) }.getOrDefault(IntArray(0))
            if (ids.isEmpty()) return
            val app = appContext as? SaynudgeApplication
            val settings = runCatching { app?.container?.settingsRepository?.currentSettings() }
                .getOrNull() ?: AppSettings()
            val views = buildViews(appContext, settings)
            ids.forEach { manager.updateAppWidget(it, views) }
        }

        internal fun buildViews(context: Context, settings: AppSettings): RemoteViews {
            val palette = paletteForPreset(settings.themePreset)
            val views = RemoteViews(context.packageName, R.layout.widget_quick_record)
            views.setInt(R.id.quick_record_disc, "setColorFilter", palette.accent.toArgb())
            views.setInt(R.id.quick_record_mic, "setColorFilter", palette.onAccent.toArgb())

            val recordPending = PendingIntent.getActivity(
                context,
                CLICK_REQUEST_CODE,
                LockScreenCaptureActivity.quickCaptureIntent(context),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.quick_record_root, recordPending)
            return views
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        // Keep the broadcast alive until the click target is bound, so a freshly placed widget is
        // tappable immediately even if the process was cold-started for this update.
        val pending = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                updateAll(appContext)
            } finally {
                pending.finish()
            }
        }
    }
}
