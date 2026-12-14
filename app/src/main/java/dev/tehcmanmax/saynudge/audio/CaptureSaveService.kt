package dev.tehcmanmax.saynudge.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.tehcmanmax.saynudge.R
import dev.tehcmanmax.saynudge.SaynudgeApplication
import dev.tehcmanmax.saynudge.reminders.NotificationHelper
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * When to let the keep-alive service stop: never while a save is still running, then after a
 * short grace ([POST_SAVE_GRACE_MS]) so follow-up work such as the widget refresh can finish.
 * Everything else (DB row, alarm, calendar event) is already done when the save releases its hold.
 *
 * @return `null` while a save is still in flight, `0` to stop now, or the delay to wait.
 */
internal object CaptureSaveHoldPolicy {
    const val POST_SAVE_GRACE_MS = 1_000L

    fun stopDelayMs(activeSaves: Int, holdUntilElapsedMs: Long, nowElapsedMs: Long): Long? = when {
        activeSaves > 0 -> null
        nowElapsedMs >= holdUntilElapsedMs -> 0L
        else -> holdUntilElapsedMs - nowElapsedMs
    }
}

/**
 * Short-lived foreground service that keeps the process alive after the user exits the app
 * (Home, Back, swipe-away, auto-close) so the recording can finish transcribing and be saved.
 * It stops [CaptureSaveHoldPolicy.POST_SAVE_GRACE_MS] after the last in-flight save is done.
 * Its notification uses the default deferred behaviour, so quick saves never show it.
 */
class CaptureSaveService : Service() {

    companion object {
        private const val CHANNEL_ID = "saynudge_capture_save"
        private const val NOTIFICATION_ID = 4_101

        /** Upper bound in case a hold is never released (shortService allows ~3 min). */
        private const val SAFETY_STOP_MS = 150_000L

        private val activeSaves = AtomicInteger(0)

        @Volatile
        private var holdUntilElapsedMs = 0L

        @Volatile
        private var running: CaptureSaveService? = null

        private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

        /**
         * Marks the start of a save and keeps the app alive in the background. Returns a release
         * callback (safe to call more than once) for when the reminder has been saved.
         */
        fun begin(context: Context): () -> Unit {
            val appContext = context.applicationContext
            activeSaves.incrementAndGet()
            // Starting a foreground service can be refused (e.g. from the background on
            // Android 12+); the partial wake lock still covers the save in that case.
            runCatching {
                ContextCompat.startForegroundService(
                    appContext,
                    Intent(appContext, CaptureSaveService::class.java)
                )
            }
            val released = AtomicBoolean(false)
            return {
                if (released.compareAndSet(false, true)) {
                    synchronized(this) {
                        holdUntilElapsedMs = maxOf(
                            holdUntilElapsedMs,
                            SystemClock.elapsedRealtime() + CaptureSaveHoldPolicy.POST_SAVE_GRACE_MS
                        )
                    }
                    activeSaves.updateAndGet { (it - 1).coerceAtLeast(0) }
                    mainHandler.post { running?.scheduleStopCheck() }
                }
            }
        }
    }

    /** Main-thread only. False once [stopNow] removes the notification, so a late tint can't repost it. */
    private var inForeground = false

    private val stopCheck = Runnable { scheduleStopCheck() }
    private val safetyStop = Runnable { stopNow() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val promoted = runCatching {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
                } else {
                    0
                }
            )
        }.isSuccess
        if (!promoted) {
            stopNow()
            return START_NOT_STICKY
        }
        inForeground = true
        mainHandler.removeCallbacks(safetyStop)
        mainHandler.postDelayed(safetyStop, SAFETY_STOP_MS)
        scheduleStopCheck()
        tintWithThemeAccent()
        return START_NOT_STICKY
    }

    /** Android 14+ shortService time limit reached: stop immediately to avoid an ANR. */
    override fun onTimeout(startId: Int) {
        stopNow()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(stopCheck)
        mainHandler.removeCallbacks(safetyStop)
        if (running === this) running = null
        super.onDestroy()
    }

    private fun scheduleStopCheck() {
        mainHandler.removeCallbacks(stopCheck)
        val delay = CaptureSaveHoldPolicy.stopDelayMs(
            activeSaves = activeSaves.get(),
            holdUntilElapsedMs = holdUntilElapsedMs,
            nowElapsedMs = SystemClock.elapsedRealtime()
        ) ?: return
        if (delay == 0L) stopNow() else mainHandler.postDelayed(stopCheck, delay)
    }

    private fun stopNow() {
        inForeground = false
        mainHandler.removeCallbacks(stopCheck)
        mainHandler.removeCallbacks(safetyStop)
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    /**
     * Promotes first with no color, then re-posts the notification tinted with the theme accent.
     * The notification is deferred, so the user sees only the tinted version.
     */
    private fun tintWithThemeAccent() {
        val app = application as? SaynudgeApplication ?: return
        app.container.appScope.launch {
            val accent = NotificationHelper.themeAccentColor(applicationContext)
            mainHandler.post {
                if (!inForeground) return@post
                runCatching {
                    val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    manager.notify(NOTIFICATION_ID, buildNotification(accent))
                }
            }
        }
    }

    private fun buildNotification(accent: Int? = null): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Saving recordings",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shown briefly while a voice reminder is transcribed and saved"
                setShowBadge(false)
            }
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic_tile)
            .setContentTitle("Saving voice reminder…")
            .setContentText("Transcribing and saving your recording")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFAULT)
            .apply { if (accent != null) setColor(accent) }
            .build()
    }
}
