package dev.tehcmanmax.saynudge.triggers

import kotlin.math.abs

/**
 * Pure, JVM-testable resolution of what a detected Volume Up + Volume Down chord should do
 * based on display interactivity and foreground capture host state (zero android.* imports).
 */
enum class ScreenOffChordAction {
    TOGGLE_FOREGROUND,
    WAKE_AND_LAUNCH_LOCK_SCREEN,
    LAUNCH_LOCK_SCREEN
}

/**
 * Side-effect callbacks executed by [ScreenOffTriggerPolicy.dispatchDetectedChord].
 */
data class ScreenOffChordActions(
    val tryEmitToggle: () -> Boolean,
    val tryClaimExternalLaunch: () -> Boolean,
    val deactivateMediaSession: () -> Unit,
    val acquireWakeLock: () -> Unit,
    val releaseWakeLock: () -> Unit,
    val launchLockScreenCapture: () -> Unit,
    val resyncMediaSession: () -> Unit,
    val onLaunchError: (Exception) -> Unit = {}
)

/**
 * Pure, JVM-testable policy governing screen-off MediaSession activation and chord routing
 * (zero android.* imports).
 */
object ScreenOffTriggerPolicy {
    /**
     * Activate the lightweight remote-volume MediaSession strictly while the screen is OFF
     * and no music/media playback is active so media apps and on-screen volume controls are
     * never hijacked.
     */
    fun shouldActivateMediaSession(
        isScreenInteractive: Boolean,
        isMusicActive: Boolean
    ): Boolean = shouldActivateMediaSession(
        isScreenInteractive = isScreenInteractive,
        isMusicActive = isMusicActive,
        isInCall = false
    )

    /**
     * Overload also yielding when an active phone/VoIP call or ringtone is in progress.
     */
    fun shouldActivateMediaSession(
        isScreenInteractive: Boolean,
        isMusicActive: Boolean,
        isInCall: Boolean
    ): Boolean = !isScreenInteractive && !isMusicActive && !isInCall

    /**
     * Determines the action to take when a Volume Up + Volume Down chord is detected.
     */
    fun resolveChordAction(
        isScreenInteractive: Boolean,
        isCaptureForeground: Boolean
    ): ScreenOffChordAction = when {
        !isScreenInteractive -> ScreenOffChordAction.WAKE_AND_LAUNCH_LOCK_SCREEN
        isCaptureForeground -> ScreenOffChordAction.TOGGLE_FOREGROUND
        else -> ScreenOffChordAction.LAUNCH_LOCK_SCREEN
    }

    /**
     * Pure, JVM-testable resilient dispatcher for a detected hardware chord:
     * - Checks global debounce ([ScreenOffChordActions.tryClaimExternalLaunch]) BEFORE tearing
     *   down the screen-off MediaSession so a debounced duplicate callback never strands the
     *   trigger dead.
     * - Catches any exception thrown while launching LockScreenCaptureActivity so the host
     *   AccessibilityService never crashes, immediately releases any acquired WakeLock, and
     *   re-arms the screen-off listener via [ScreenOffChordActions.resyncMediaSession].
     *
     * @return true if the chord triggered an active toggle or successful activity launch.
     */
    fun dispatchDetectedChord(
        isScreenInteractive: Boolean,
        isCaptureForeground: Boolean,
        actions: ScreenOffChordActions
    ): Boolean {
        return when (resolveChordAction(isScreenInteractive, isCaptureForeground)) {
            ScreenOffChordAction.TOGGLE_FOREGROUND -> actions.tryEmitToggle()

            ScreenOffChordAction.WAKE_AND_LAUNCH_LOCK_SCREEN -> {
                if (!actions.tryClaimExternalLaunch()) return false
                actions.deactivateMediaSession()
                actions.acquireWakeLock()
                try {
                    actions.launchLockScreenCapture()
                    true
                } catch (error: Exception) {
                    actions.onLaunchError(error)
                    actions.releaseWakeLock()
                    actions.resyncMediaSession()
                    false
                }
            }

            ScreenOffChordAction.LAUNCH_LOCK_SCREEN -> {
                if (!actions.tryClaimExternalLaunch()) return false
                actions.deactivateMediaSession()
                try {
                    actions.launchLockScreenCapture()
                    true
                } catch (error: Exception) {
                    actions.onLaunchError(error)
                    actions.resyncMediaSession()
                    false
                }
            }
        }
    }
}

/**
 * Pure, thread-safe, unit-testable detector for simultaneous Volume Up + Volume Down press chords
 * from both key events (screen on) and relative volume directions (screen off).
 */
class VolumeChordDetector(
    private val chordWindowMs: Long = 400L,
    private val cooldownMs: Long = 750L
) {
    companion object {
        // Mirror android.view.KeyEvent constants so this class has zero android.* imports.
        internal const val KEYCODE_VOLUME_UP = 24
        internal const val KEYCODE_VOLUME_DOWN = 25
        internal const val ACTION_DOWN = 0
        internal const val ACTION_UP = 1
        private const val UNSET_MS = -1L
        private const val NEVER_TRIGGERED_MS = Long.MIN_VALUE / 4
    }

    private var volumeUpDownAt: Long = UNSET_MS
    private var volumeDownDownAt: Long = UNSET_MS
    private var lastTriggerAt: Long = NEVER_TRIGGERED_MS

    @Synchronized
    fun onKeyEvent(keyCode: Int, action: Int, repeatCount: Int, nowMs: Long): Boolean {
        if (repeatCount > 0) return false
        when (keyCode) {
            KEYCODE_VOLUME_UP -> {
                if (action == ACTION_DOWN) {
                    volumeUpDownAt = nowMs
                    return checkChordLocked(nowMs)
                } else if (action == ACTION_UP) {
                    volumeUpDownAt = UNSET_MS
                }
            }
            KEYCODE_VOLUME_DOWN -> {
                if (action == ACTION_DOWN) {
                    volumeDownDownAt = nowMs
                    return checkChordLocked(nowMs)
                } else if (action == ACTION_UP) {
                    volumeDownDownAt = UNSET_MS
                }
            }
        }
        return false
    }

    /**
     * Handles relative volume adjustment callbacks from a screen-off remote VolumeProvider:
     * - `direction > 0` (+1): Volume Up
     * - `direction < 0` (-1): Volume Down
     * - `direction == 0`: key release / neutral adjustment (ignored)
     */
    @Synchronized
    fun onVolumeDirection(direction: Int, nowMs: Long): Boolean {
        return when {
            direction > 0 -> {
                volumeUpDownAt = nowMs
                checkChordLocked(nowMs)
            }
            direction < 0 -> {
                volumeDownDownAt = nowMs
                checkChordLocked(nowMs)
            }
            else -> false
        }
    }

    @Synchronized
    fun reset() {
        volumeUpDownAt = UNSET_MS
        volumeDownDownAt = UNSET_MS
    }

    private fun checkChordLocked(nowMs: Long): Boolean {
        if (volumeUpDownAt == UNSET_MS || volumeDownDownAt == UNSET_MS) return false
        val delta = abs(volumeUpDownAt - volumeDownDownAt)
        if (delta <= chordWindowMs && (nowMs - lastTriggerAt) >= cooldownMs) {
            lastTriggerAt = nowMs
            volumeUpDownAt = UNSET_MS
            volumeDownDownAt = UNSET_MS
            return true
        }
        return false
    }
}
