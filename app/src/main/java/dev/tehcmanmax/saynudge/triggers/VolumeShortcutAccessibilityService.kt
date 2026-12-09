package dev.tehcmanmax.saynudge.triggers

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat
import dev.tehcmanmax.saynudge.ui.LockScreenCaptureActivity
import java.lang.ref.WeakReference

/**
 * Hardware Volume Up + Volume Down capture trigger.
 * Configured with android:canRetrieveWindowContent="false" so Saynudge CANNOT read screen content.
 *
 * - Screen ON & Saynudge capture visible: toggles start/stop recording directly.
 * - Screen ON & locked or another app open: launches [LockScreenCaptureActivity] over lock screen.
 * - Screen OFF (when no music/media is playing): registers a lightweight native framework
 *   [MediaSession] with a remote [VolumeProvider] to detect opposite-direction hardware volume
 *   chords, wakes the display with a bounded WakeLock, deactivates the session immediately, and
 *   launches [LockScreenCaptureActivity] with live waveform + finish button.
 */
class VolumeShortcutAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "SaynudgeVolShortcut"
        internal const val SCREEN_WAKE_LOCK_TIMEOUT_MS = 4_000L
        private const val MEDIA_SESSION_TAG = "SaynudgeScreenOffTrigger"

        @Volatile
        private var connectedService: WeakReference<VolumeShortcutAccessibilityService>? = null

        /** True while the Saynudge accessibility service is bound and connected. */
        fun isConnected(): Boolean = connectedService?.get() != null

        /**
         * Spec 008 (REQ-08): turns the display off after a lock-screen voice stop via
         * GLOBAL_ACTION_LOCK_SCREEN (API 28+). Returns false when unavailable so callers fall back.
         */
        fun lockScreenNow(): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
            val service = connectedService?.get() ?: return false
            return runCatching { service.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) }
                .onFailure { Log.w(TAG, "Global lock-screen action failed", it) }
                .getOrDefault(false)
        }
    }

    private val chordDetector = VolumeChordDetector()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sessionLock = Any()
    private val wakeLockMonitor = Any()

    private var screenOffMediaSession: MediaSession? = null
    private var screenWakeLock: PowerManager.WakeLock? = null
    private var screenReceiverRegistered = false
    private var audioPlaybackCallbackRegistered = false

    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    chordDetector.reset()
                    syncScreenOffSession(forceScreenInteractive = false)
                }
                Intent.ACTION_SCREEN_ON -> {
                    chordDetector.reset()
                    deactivateScreenOffMediaSession()
                }
            }
        }
    }

    private val audioPlaybackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            syncScreenOffSession()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        connectedService = WeakReference(this)
        HardwareTriggerBus.setHostResumedListener { releaseScreenWakeLock() }
        registerScreenStateReceiver()
        registerAudioPlaybackCallback()
        syncScreenOffSession()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        teardownScreenOffResources()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardownScreenOffResources()
        super.onDestroy()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val now = SystemClock.elapsedRealtime()
        val triggered = chordDetector.onKeyEvent(
            keyCode = event.keyCode,
            action = event.action,
            repeatCount = event.repeatCount,
            nowMs = now
        )
        if (triggered) {
            val pm = getSystemService(PowerManager::class.java)
            val isInteractive = pm?.isInteractive ?: true
            handleDetectedChord(nowMs = now, isScreenInteractive = isInteractive)
            return true
        }
        return super.onKeyEvent(event)
    }

    private fun handleDetectedChord(nowMs: Long, isScreenInteractive: Boolean) {
        ScreenOffTriggerPolicy.dispatchDetectedChord(
            isScreenInteractive = isScreenInteractive,
            isCaptureForeground = HardwareTriggerBus.isCaptureForeground(),
            actions = ScreenOffChordActions(
                tryEmitToggle = { HardwareTriggerBus.tryEmitToggle(nowMs) },
                tryClaimExternalLaunch = { HardwareTriggerBus.tryClaimExternalLaunch(nowMs) },
                deactivateMediaSession = { deactivateScreenOffMediaSession() },
                acquireWakeLock = { acquireScreenWakeLock() },
                releaseWakeLock = { releaseScreenWakeLock() },
                launchLockScreenCapture = { launchLockScreenCapture() },
                resyncMediaSession = { syncScreenOffSession() },
                onLaunchError = { error ->
                    Log.w(TAG, "Failed to launch LockScreenCaptureActivity from hardware chord", error)
                }
            )
        )
    }

    private fun isAudioCallActive(audioManager: AudioManager?): Boolean {
        val mode = audioManager?.mode ?: return false
        return mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_IN_COMMUNICATION ||
            mode == AudioManager.MODE_RINGTONE
    }

    private fun syncScreenOffSession(forceScreenInteractive: Boolean? = null) {
        val pm = getSystemService(PowerManager::class.java)
        val am = getSystemService(AudioManager::class.java)
        val isInteractive = forceScreenInteractive ?: (pm?.isInteractive == true)
        val isMusicActive = am?.isMusicActive == true
        val isInCall = isAudioCallActive(am)
        if (ScreenOffTriggerPolicy.shouldActivateMediaSession(isInteractive, isMusicActive, isInCall)) {
            activateScreenOffMediaSession()
        } else {
            deactivateScreenOffMediaSession()
        }
    }

    private fun activateScreenOffMediaSession() {
        synchronized(sessionLock) {
            if (screenOffMediaSession != null) return
            val am = getSystemService(AudioManager::class.java)
            if (am?.isMusicActive == true || isAudioCallActive(am)) return

            runCatching {
                val session = MediaSession(this, MEDIA_SESSION_TAG)
                val playbackState = PlaybackState.Builder()
                    .setState(PlaybackState.STATE_PLAYING, 0L, 1.0f)
                    .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE)
                    .build()
                session.setPlaybackState(playbackState)
                session.setPlaybackToRemote(createScreenOffVolumeProvider())
                session.isActive = true
                screenOffMediaSession = session
            }.onFailure { error ->
                Log.w(TAG, "Could not activate screen-off MediaSession", error)
            }
        }
    }

    private fun createScreenOffVolumeProvider(): VolumeProvider =
        object : VolumeProvider(VOLUME_CONTROL_RELATIVE, 100, 50) {
            override fun onAdjustVolume(direction: Int) {
                handleScreenOffVolumeAdjustment(direction)
            }
        }

    private fun handleScreenOffVolumeAdjustment(direction: Int) {
        try {
            val pm = getSystemService(PowerManager::class.java)
            val audioManager = getSystemService(AudioManager::class.java)
            val isInteractive = pm?.isInteractive == true
            val isMusicActive = audioManager?.isMusicActive == true
            val isInCall = isAudioCallActive(audioManager)
            if (!ScreenOffTriggerPolicy.shouldActivateMediaSession(isInteractive, isMusicActive, isInCall)) {
                deactivateScreenOffMediaSession()
                return
            }
            val now = SystemClock.elapsedRealtime()
            if (chordDetector.onVolumeDirection(direction, now)) {
                handleDetectedChord(nowMs = now, isScreenInteractive = false)
            }
        } catch (error: Exception) {
            Log.w(TAG, "Screen-off volume callback failed safely", error)
            releaseScreenWakeLock()
            syncScreenOffSession()
        }
    }

    private fun deactivateScreenOffMediaSession() {
        synchronized(sessionLock) {
            val session = screenOffMediaSession ?: return
            screenOffMediaSession = null
            runCatching { session.isActive = false }
            runCatching { session.release() }
        }
    }

    private fun acquireScreenWakeLock() {
        synchronized(wakeLockMonitor) {
            releaseScreenWakeLockLocked()
            val pm = getSystemService(PowerManager::class.java) ?: return
            @Suppress("DEPRECATION")
            val wakeLock = runCatching {
                pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "saynudge:screen_off_wake"
                ).apply {
                    setReferenceCounted(false)
                    acquire(SCREEN_WAKE_LOCK_TIMEOUT_MS)
                }
            }.getOrNull()
            screenWakeLock = wakeLock
        }
    }

    private fun releaseScreenWakeLock() {
        synchronized(wakeLockMonitor) {
            releaseScreenWakeLockLocked()
        }
    }

    private fun releaseScreenWakeLockLocked() {
        val wl = screenWakeLock ?: return
        screenWakeLock = null
        runCatching {
            if (wl.isHeld) wl.release()
        }
    }

    private fun launchLockScreenCapture() {
        val intent = Intent(this, LockScreenCaptureActivity::class.java).apply {
            action = LockScreenCaptureActivity.ACTION_QUICK_CAPTURE
            putExtra(LockScreenCaptureActivity.EXTRA_FROM_HARDWARE_SHORTCUT, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        startActivity(intent)
    }

    private fun registerScreenStateReceiver() {
        if (screenReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        runCatching {
            ContextCompat.registerReceiver(
                this,
                screenStateReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            screenReceiverRegistered = true
        }
    }

    private fun registerAudioPlaybackCallback() {
        if (audioPlaybackCallbackRegistered) return
        val am = getSystemService(AudioManager::class.java) ?: return
        runCatching {
            am.registerAudioPlaybackCallback(audioPlaybackCallback, mainHandler)
            audioPlaybackCallbackRegistered = true
        }
    }

    private fun teardownScreenOffResources() {
        if (connectedService?.get() === this) connectedService = null
        HardwareTriggerBus.setHostResumedListener(null)
        chordDetector.reset()
        deactivateScreenOffMediaSession()
        releaseScreenWakeLock()
        if (screenReceiverRegistered) {
            runCatching { unregisterReceiver(screenStateReceiver) }
            screenReceiverRegistered = false
        }
        if (audioPlaybackCallbackRegistered) {
            val am = getSystemService(AudioManager::class.java)
            runCatching { am?.unregisterAudioPlaybackCallback(audioPlaybackCallback) }
            audioPlaybackCallbackRegistered = false
        }
    }
}
