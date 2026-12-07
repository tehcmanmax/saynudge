package dev.tehcmanmax.saynudge.triggers

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import dev.tehcmanmax.saynudge.ui.LockScreenCaptureActivity

/**
 * Hardware Volume Up + Volume Down capture trigger.
 * Configured with android:canRetrieveWindowContent="false" so Saynudge CANNOT read screen content.
 *
 * - If Saynudge's capture screen is already visible: toggles start/stop recording directly.
 * - If the phone is locked or another app is open: launches [LockScreenCaptureActivity]
 *   directly over the lock screen and starts recording immediately.
 */
class VolumeShortcutAccessibilityService : AccessibilityService() {

    private val chordDetector = VolumeChordDetector()

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val now = SystemClock.elapsedRealtime()
        val triggered = chordDetector.onKeyEvent(
            keyCode = event.keyCode,
            action = event.action,
            repeatCount = event.repeatCount,
            nowMs = now
        )
        if (triggered) {
            if (HardwareTriggerBus.isCaptureForeground()) {
                HardwareTriggerBus.tryEmitToggle(now)
            } else {
                HardwareTriggerBus.markLaunchedExternally(now)
                val intent = Intent(this, LockScreenCaptureActivity::class.java).apply {
                    action = LockScreenCaptureActivity.ACTION_QUICK_CAPTURE
                    putExtra(LockScreenCaptureActivity.EXTRA_FROM_HARDWARE_SHORTCUT, true)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                startActivity(intent)
            }
            return true
        }
        return super.onKeyEvent(event)
    }
}
