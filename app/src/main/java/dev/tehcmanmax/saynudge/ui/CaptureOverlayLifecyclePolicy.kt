package dev.tehcmanmax.saynudge.ui

/**
 * Pure, JVM-testable lifecycle policy shared by capture hosts so behavior across
 * unlocked-screen and lock-screen capture is explicit and deterministic.
 */
object CaptureOverlayLifecyclePolicy {
    /** Keep the screen awake strictly while actively recording, transcribing/saving, or playing audio. */
    fun shouldKeepScreenOn(
        isRecording: Boolean,
        isProcessing: Boolean,
        isPlayingAudio: Boolean
    ): Boolean = isRecording || isProcessing || isPlayingAudio

    /**
     * Dismiss the capture overlay on onStop() only when genuinely leaving/screen-off,
     * never during configuration changes, runtime permission prompts, or in-flight
     * lock-screen keyguard dismissal for Share.
     */
    fun shouldDismissOverlayOnStop(
        isChangingConfigurations: Boolean,
        awaitingPermissionResult: Boolean,
        awaitingKeyguardDismiss: Boolean
    ): Boolean = !isChangingConfigurations && !awaitingPermissionResult && !awaitingKeyguardDismiss

    /**
     * Auto-start recording from the Activity launch Intent only on a fresh launch
     * (never when Android recreates the Activity for a configuration change).
     */
    fun shouldConsumeInitialHardwareLaunchIntent(
        hasSavedInstanceState: Boolean,
        fromHardwareShortcut: Boolean
    ): Boolean = !hasSavedInstanceState && fromHardwareShortcut
}
