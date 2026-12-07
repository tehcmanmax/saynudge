package dev.tehcmanmax.saynudge.triggers

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import dev.tehcmanmax.saynudge.ui.LockScreenCaptureActivity

/**
 * Strictly opt-in hardware shortcut service.
 * Configured with android:canRetrieveWindowContent="false" so Saynudge CANNOT read screen content.
 * Detects simultaneous Volume Up + Volume Down press to launch [LockScreenCaptureActivity]
 * directly over the lock screen.
 */
class VolumeShortcutAccessibilityService : AccessibilityService() {

    private var volumeUpDownAt: Long = 0L
    private var volumeDownDownAt: Long = 0L
    private var lastTriggerAt: Long = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val now = SystemClock.elapsedRealtime()
        when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    volumeUpDownAt = now
                    if (isChordPressed(now)) {
                        launchQuickCapture(now)
                        return true
                    }
                } else if (event.action == KeyEvent.ACTION_UP) {
                    volumeUpDownAt = 0L
                }
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    volumeDownDownAt = now
                    if (isChordPressed(now)) {
                        launchQuickCapture(now)
                        return true
                    }
                } else if (event.action == KeyEvent.ACTION_UP) {
                    volumeDownDownAt = 0L
                }
            }
        }
        return super.onKeyEvent(event)
    }

    private fun isChordPressed(now: Long): Boolean {
        if (volumeUpDownAt == 0L || volumeDownDownAt == 0L) return false
        val delta = kotlin.math.abs(volumeUpDownAt - volumeDownDownAt)
        return delta <= 350L && (now - lastTriggerAt) > 1200L
    }

    private fun launchQuickCapture(now: Long) {
        lastTriggerAt = now
        volumeUpDownAt = 0L
        volumeDownDownAt = 0L
        val intent = Intent(this, LockScreenCaptureActivity::class.java).apply {
            action = LockScreenCaptureActivity.ACTION_QUICK_CAPTURE
            putExtra(LockScreenCaptureActivity.EXTRA_FROM_HARDWARE_SHORTCUT, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(intent)
    }
}
