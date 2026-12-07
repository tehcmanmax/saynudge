package dev.tehcmanmax.saynudge.triggers

import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/**
 * Pure, unit-testable detector for simultaneous Volume Up + Volume Down press chords.
 */
class VolumeChordDetector(
    private val chordWindowMs: Long = 400L,
    private val cooldownMs: Long = 750L
) {
    private var volumeUpDownAt: Long = 0L
    private var volumeDownDownAt: Long = 0L
    private var lastTriggerAt: Long = 0L

    fun onKeyEvent(keyCode: Int, action: Int, repeatCount: Int, nowMs: Long): Boolean {
        if (repeatCount > 0) return false
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                if (action == KeyEvent.ACTION_DOWN) {
                    volumeUpDownAt = nowMs
                    return checkChord(nowMs)
                } else if (action == KeyEvent.ACTION_UP) {
                    volumeUpDownAt = 0L
                }
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (action == KeyEvent.ACTION_DOWN) {
                    volumeDownDownAt = nowMs
                    return checkChord(nowMs)
                } else if (action == KeyEvent.ACTION_UP) {
                    volumeDownDownAt = 0L
                }
            }
        }
        return false
    }

    fun reset() {
        volumeUpDownAt = 0L
        volumeDownDownAt = 0L
    }

    private fun checkChord(nowMs: Long): Boolean {
        if (volumeUpDownAt == 0L || volumeDownDownAt == 0L) return false
        val delta = abs(volumeUpDownAt - volumeDownDownAt)
        if (delta <= chordWindowMs && (nowMs - lastTriggerAt) >= cooldownMs) {
            lastTriggerAt = nowMs
            volumeUpDownAt = 0L
            volumeDownDownAt = 0L
            return true
        }
        return false
    }
}

/**
 * Process-wide bus bridging [VolumeShortcutAccessibilityService] and foreground capture activities
 * so pressing Volume Up + Volume Down starts/stops recording cleanly with zero double-triggers.
 */
object HardwareTriggerBus {
    private const val GLOBAL_DEBOUNCE_MS = 750L

    private val lastDispatchedAt = AtomicLong(0L)
    private val captureForeground = AtomicBoolean(false)

    private val _toggleEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val toggleEvents: SharedFlow<Unit> = _toggleEvents.asSharedFlow()

    fun setCaptureForeground(visible: Boolean) {
        captureForeground.set(visible)
    }

    fun isCaptureForeground(): Boolean = captureForeground.get()

    fun tryEmitToggle(nowMs: Long = SystemClock.elapsedRealtime()): Boolean {
        val prev = lastDispatchedAt.get()
        if (nowMs - prev < GLOBAL_DEBOUNCE_MS) return false
        if (!lastDispatchedAt.compareAndSet(prev, nowMs)) return false
        _toggleEvents.tryEmit(Unit)
        return true
    }

    fun markLaunchedExternally(nowMs: Long = SystemClock.elapsedRealtime()) {
        lastDispatchedAt.set(nowMs)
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
