package dev.tehcmanmax.saynudge.triggers

import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Targeted hardware trigger event delivered exclusively to the single currently resumed
 * capture host so a backgrounded activity can never accidentally start recording.
 */
data class HardwareToggleEvent(
    val targetHostToken: String,
    val timestampMs: Long
)

/**
 * Process-wide bus bridging [VolumeShortcutAccessibilityService] and the single active
 * foreground capture activity with strict foreground-host targeting and global debounce.
 */
object HardwareTriggerBus {
    internal const val GLOBAL_DEBOUNCE_MS = 750L
    private const val UNSET_DISPATCH_MS = Long.MIN_VALUE / 4

    private val lastDispatchedAt = AtomicLong(UNSET_DISPATCH_MS)
    private val activeHostToken = AtomicReference<String?>(null)
    private val hostResumedListener = AtomicReference<((String) -> Unit)?>(null)

    private val _toggleEvents = MutableSharedFlow<HardwareToggleEvent>(extraBufferCapacity = 2)
    val toggleEvents: SharedFlow<HardwareToggleEvent> = _toggleEvents.asSharedFlow()

    fun setHostResumedListener(listener: ((String) -> Unit)?) {
        hostResumedListener.set(listener)
    }

    fun onHostResumed(hostToken: String) {
        activeHostToken.set(hostToken)
        hostResumedListener.get()?.invoke(hostToken)
    }

    fun onHostPaused(hostToken: String) {
        activeHostToken.compareAndSet(hostToken, null)
    }

    fun currentForegroundHost(): String? = activeHostToken.get()

    fun isCaptureForeground(): Boolean = activeHostToken.get() != null

    fun tryEmitToggle(nowMs: Long = SystemClock.elapsedRealtime()): Boolean {
        val target = activeHostToken.get() ?: return false
        val prev = lastDispatchedAt.get()
        if (nowMs - prev < GLOBAL_DEBOUNCE_MS) return false
        if (!lastDispatchedAt.compareAndSet(prev, nowMs)) return false
        _toggleEvents.tryEmit(HardwareToggleEvent(targetHostToken = target, timestampMs = nowMs))
        return true
    }

    /**
     * Atomically claims an external LockScreenCaptureActivity launch within the shared
     * [GLOBAL_DEBOUNCE_MS] window so a single physical squeeze cannot trigger twice even
     * if both screen-off MediaSession and AccessibilityService.onKeyEvent fire together.
     */
    fun tryClaimExternalLaunch(nowMs: Long = SystemClock.elapsedRealtime()): Boolean {
        val prev = lastDispatchedAt.get()
        if (nowMs - prev < GLOBAL_DEBOUNCE_MS) return false
        return lastDispatchedAt.compareAndSet(prev, nowMs)
    }

    fun markLaunchedExternally(nowMs: Long = SystemClock.elapsedRealtime()) {
        lastDispatchedAt.set(nowMs)
    }

    internal fun resetForTest() {
        lastDispatchedAt.set(UNSET_DISPATCH_MS)
        activeHostToken.set(null)
        hostResumedListener.set(null)
    }

    fun isVolumeAccessibilityServiceEnabled(context: Context): Boolean {
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val expected = ComponentName(context, VolumeShortcutAccessibilityService::class.java)
            .flattenToString()
        val shortName = ComponentName(context, VolumeShortcutAccessibilityService::class.java)
            .flattenToShortString()
        return enabledServices.split(':').any { entry ->
            entry.equals(expected, ignoreCase = true) || entry.equals(shortName, ignoreCase = true)
        }
    }
}
