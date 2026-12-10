package dev.tehcmanmax.saynudge.ui

/** What the quick-capture overlay does once a finished recording has been saved. */
enum class PostCaptureCloseAction {
    /** Leave the confirmation card on screen (in-app capture, or the user interacted). */
    STAY_OPEN,

    /** Close the overlay and turn the display off via the connected accessibility service. */
    LOCK_VIA_ACCESSIBILITY,

    /** Close the overlay back to the keyguard so the normal lock-screen timeout applies. */
    FINISH_TO_KEYGUARD,

    /** Phone unlocked: close the overlay and return to whatever app was open before. */
    CLOSE_TO_PREVIOUS_APP
}

/**
 * Pure, JVM-testable policy for the post-save auto-close of the quick-capture overlay
 * ([LockScreenCaptureActivity], opened by Vol+ & Vol− from the lock screen or from any app).
 *
 * After a recording finished with the center ×, the Vol+ & Vol− chord, the spoken "nudge"
 * keyword, or a pause (opt-in auto-stop) has been transcribed and its reminder scheduled, the confirmation stays visible for
 * [AUTO_CLOSE_DELAY_MS] and then the overlay closes:
 * - phone locked → back to the keyguard (a "nudge" or pause stop also turns the display off);
 * - phone unlocked → back to the app that was in use.
 * Capture inside the Saynudge app itself never auto-closes, and touching the overlay during the
 * delay (Play, Share, Edit, Redo…) keeps it open.
 */
object PostCaptureAutoClosePolicy {
    const val AUTO_CLOSE_DELAY_MS = 3_000L

    fun decide(
        stopSource: CaptureStopSource,
        isLockScreenCapture: Boolean,
        isKeyguardLocked: Boolean,
        userInteractedSinceSave: Boolean,
        isAccessibilityServiceConnected: Boolean,
        sdkInt: Int
    ): PostCaptureCloseAction = when {
        stopSource == CaptureStopSource.LIFECYCLE -> PostCaptureCloseAction.STAY_OPEN
        !isLockScreenCapture -> PostCaptureCloseAction.STAY_OPEN
        userInteractedSinceSave -> PostCaptureCloseAction.STAY_OPEN
        !isKeyguardLocked -> PostCaptureCloseAction.CLOSE_TO_PREVIOUS_APP
        else -> when (
            VoiceStopScreenPolicy.decide(
                stopSource = stopSource,
                isLockScreenCapture = true,
                isKeyguardLocked = true,
                isAccessibilityServiceConnected = isAccessibilityServiceConnected,
                sdkInt = sdkInt
            )
        ) {
            VoiceStopScreenAction.LOCK_VIA_ACCESSIBILITY -> PostCaptureCloseAction.LOCK_VIA_ACCESSIBILITY
            else -> PostCaptureCloseAction.FINISH_TO_KEYGUARD
        }
    }
}
