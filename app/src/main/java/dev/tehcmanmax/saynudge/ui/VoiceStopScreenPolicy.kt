package dev.tehcmanmax.saynudge.ui

/** How a capture recording was finished. Only [VOICE_KEYWORD] can turn the screen off. */
enum class CaptureStopSource {
    BUTTON,
    HARDWARE_CHORD,
    VOICE_KEYWORD,

    /** Activity left / screen turned off / close button while recording. */
    LIFECYCLE
}

enum class VoiceStopScreenAction {
    /** Keep today's behaviour: screen stays on with the confirmation card. */
    STAY_ON,

    /** Turn the display off via the connected accessibility service (API 28+). */
    LOCK_VIA_ACCESSIBILITY,

    /** Finish the overlay and drop keep-screen-on / turn-screen-on so the keyguard + timeout apply. */
    FINISH_TO_KEYGUARD
}

/**
 * Pure, JVM-testable policy for what the capture screen does right after a stop (spec 008,
 * REQ-08 / REQ-09). Only a voice stop of a lock-screen capture shown over a locked keyguard
 * turns the display off; × / volume-chord stops and unlocked captures never do.
 */
object VoiceStopScreenPolicy {
    const val MIN_SDK_GLOBAL_LOCK_SCREEN = 28

    fun decide(
        stopSource: CaptureStopSource,
        isLockScreenCapture: Boolean,
        isKeyguardLocked: Boolean,
        isAccessibilityServiceConnected: Boolean,
        sdkInt: Int
    ): VoiceStopScreenAction = when {
        stopSource != CaptureStopSource.VOICE_KEYWORD -> VoiceStopScreenAction.STAY_ON
        !isLockScreenCapture || !isKeyguardLocked -> VoiceStopScreenAction.STAY_ON
        isAccessibilityServiceConnected && sdkInt >= MIN_SDK_GLOBAL_LOCK_SCREEN ->
            VoiceStopScreenAction.LOCK_VIA_ACCESSIBILITY
        else -> VoiceStopScreenAction.FINISH_TO_KEYGUARD
    }
}
