package dev.tehcmanmax.saynudge.ui

/** What the lock-screen capture overlay does once a finished recording has been saved. */
enum class PostCaptureCloseAction {
    /** Leave the confirmation card on screen (unlocked phone, app in use, or the user interacted). */
    STAY_OPEN,

    /** Close the overlay and turn the display off via the connected accessibility service. */
    LOCK_VIA_ACCESSIBILITY,

    /** Close the overlay back to the keyguard so the normal lock-screen timeout applies. */
    FINISH_TO_KEYGUARD
}

/**
 * Pure, JVM-testable policy for the post-save auto-close of the lock-screen capture overlay.
 *
 * After a recording finished with the center ×, the Vol+ & Vol− chord, or the spoken "nudge"
 * keyword has been transcribed and its reminder scheduled, the confirmation stays visible for
 * [AUTO_CLOSE_DELAY_MS] and then the overlay closes — but only while the phone is still locked.
 * With the phone unlocked (an app is open) nothing happens and the card stays on screen.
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
        !isLockScreenCapture || !isKeyguardLocked -> PostCaptureCloseAction.STAY_OPEN
        userInteractedSinceSave -> PostCaptureCloseAction.STAY_OPEN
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
