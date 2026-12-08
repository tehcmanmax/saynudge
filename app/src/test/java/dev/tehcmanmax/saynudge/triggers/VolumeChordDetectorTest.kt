package dev.tehcmanmax.saynudge.triggers

import android.view.KeyEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class VolumeChordDetectorTest {

    @Before
    fun setUp() {
        HardwareTriggerBus.resetForTest()
    }

    @After
    fun tearDown() {
        HardwareTriggerBus.resetForTest()
    }

    @Test
    fun triggersWhenVolumeUpAndDownPressedWithinWindow() {
        val detector = VolumeChordDetector(chordWindowMs = 400L, cooldownMs = 750L)

        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 0, 1000L))
        assertTrue(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0, 1180L))
    }

    @Test
    fun triggersInReverseOrderDownThenUp() {
        val detector = VolumeChordDetector(chordWindowMs = 400L, cooldownMs = 750L)

        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0, 2000L))
        assertTrue(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 0, 2250L))
    }

    @Test
    fun ignoresSingleKeyClicksSpacedApartOrRepeats() {
        val detector = VolumeChordDetector(chordWindowMs = 400L, cooldownMs = 750L)

        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 0, 1000L))
        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 1, 1100L))
        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0, 1600L))
    }

    @Test
    fun enforcesCooldownBetweenSuccessiveChords() {
        val detector = VolumeChordDetector(chordWindowMs = 400L, cooldownMs = 750L)

        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 0, 1000L))
        assertTrue(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0, 1050L))

        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 0, 1300L))
        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0, 1350L))

        assertFalse(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 0, 2000L))
        assertTrue(detector.onKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0, 2080L))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun hardwareTriggerBusTargetsOnlySingleResumedHostAndNeverFiresInBackground() = runTest {
        val received = mutableListOf<HardwareToggleEvent>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            HardwareTriggerBus.toggleEvents.collect { received.add(it) }
        }

        // No foreground host -> must never emit toggle event
        assertFalse(HardwareTriggerBus.isCaptureForeground())
        assertFalse(HardwareTriggerBus.tryEmitToggle(1_000L))
        assertTrue(received.isEmpty())

        // MainActivity resumes, then LockScreenCaptureActivity takes focus before MainActivity pauses
        HardwareTriggerBus.onHostResumed("main_1")
        HardwareTriggerBus.onHostResumed("lockscreen_2")
        HardwareTriggerBus.onHostPaused("main_1")

        // Stale pause from MainActivity must not clear LockScreenCaptureActivity
        assertEquals("lockscreen_2", HardwareTriggerBus.currentForegroundHost())
        assertTrue(HardwareTriggerBus.tryEmitToggle(2_000L))
        assertEquals(1, received.size)
        assertEquals("lockscreen_2", received.single().targetHostToken)

        // Debounce blocks rapid duplicate event
        assertFalse(HardwareTriggerBus.tryEmitToggle(2_400L))
        assertEquals(1, received.size)

        // Once LockScreenCaptureActivity pauses, no foreground host remains and no toggle fires
        HardwareTriggerBus.onHostPaused("lockscreen_2")
        assertNull(HardwareTriggerBus.currentForegroundHost())
        assertFalse(HardwareTriggerBus.isCaptureForeground())
        assertFalse(HardwareTriggerBus.tryEmitToggle(4_000L))
        assertEquals(1, received.size)

        collectJob.cancel()
    }

    @Test
    fun volumeDirectionDetectsOppositeDirectionChordsInEitherOrder() {
        val detector = VolumeChordDetector(chordWindowMs = 400L, cooldownMs = 750L)

        // Up (+1) then Down (-1) within 400ms
        assertFalse(detector.onVolumeDirection(+1, 1_000L))
        assertTrue(detector.onVolumeDirection(-1, 1_200L))

        // Cooldown blocks immediate second trigger
        assertFalse(detector.onVolumeDirection(-1, 1_500L))
        assertFalse(detector.onVolumeDirection(+1, 1_600L))

        // Reverse order Down (-1) then Up (+1) after cooldown
        assertFalse(detector.onVolumeDirection(-1, 2_100L))
        assertFalse(detector.onVolumeDirection(0, 2_140L)) // release ignored
        assertTrue(detector.onVolumeDirection(+1, 2_350L))
    }

    @Test
    fun volumeDirectionIgnoresSingleDirectionsZeroReleasesAndExpiredWindows() {
        val detector = VolumeChordDetector(chordWindowMs = 400L, cooldownMs = 750L)

        assertFalse(detector.onVolumeDirection(0, 1_000L))
        assertFalse(detector.onVolumeDirection(+1, 1_100L))
        assertFalse(detector.onVolumeDirection(+1, 1_200L))
        assertFalse(detector.onVolumeDirection(0, 1_250L))
        // Beyond 400ms window from 1_200L
        assertFalse(detector.onVolumeDirection(-1, 1_700L))
        assertFalse(detector.onVolumeDirection(-1, 1_800L))
    }

    @Test
    fun screenOffTriggerPolicyActivatesStrictlyWhenScreenOffAndNoMusicPlaying() {
        assertTrue(ScreenOffTriggerPolicy.shouldActivateMediaSession(isScreenInteractive = false, isMusicActive = false))
        assertFalse(ScreenOffTriggerPolicy.shouldActivateMediaSession(isScreenInteractive = false, isMusicActive = true))
        assertFalse(ScreenOffTriggerPolicy.shouldActivateMediaSession(isScreenInteractive = true, isMusicActive = false))
        assertFalse(ScreenOffTriggerPolicy.shouldActivateMediaSession(isScreenInteractive = true, isMusicActive = true))
    }

    @Test
    fun screenOffTriggerPolicyRoutesChordActionDeterministically() {
        assertEquals(
            ScreenOffChordAction.WAKE_AND_LAUNCH_LOCK_SCREEN,
            ScreenOffTriggerPolicy.resolveChordAction(isScreenInteractive = false, isCaptureForeground = false)
        )
        assertEquals(
            ScreenOffChordAction.WAKE_AND_LAUNCH_LOCK_SCREEN,
            ScreenOffTriggerPolicy.resolveChordAction(isScreenInteractive = false, isCaptureForeground = true)
        )
        assertEquals(
            ScreenOffChordAction.TOGGLE_FOREGROUND,
            ScreenOffTriggerPolicy.resolveChordAction(isScreenInteractive = true, isCaptureForeground = true)
        )
        assertEquals(
            ScreenOffChordAction.LAUNCH_LOCK_SCREEN,
            ScreenOffTriggerPolicy.resolveChordAction(isScreenInteractive = true, isCaptureForeground = false)
        )
    }

    @Test
    fun hardwareTriggerBusDeduplicatesExternalLaunchAndToggleWithinGlobalCooldown() {
        HardwareTriggerBus.onHostResumed("lockscreen_1")

        // First external launch claim (e.g., from screen-off MediaSession) succeeds
        assertTrue(HardwareTriggerBus.tryClaimExternalLaunch(5_000L))
        // Second simultaneous claim (e.g., from onKeyEvent) within 750ms is blocked
        assertFalse(HardwareTriggerBus.tryClaimExternalLaunch(5_200L))
        assertFalse(HardwareTriggerBus.tryEmitToggle(5_300L))

        // After 750ms cooldown, next claim/toggle succeeds
        assertTrue(HardwareTriggerBus.tryClaimExternalLaunch(5_800L))
        assertTrue(VolumeShortcutAccessibilityService.SCREEN_WAKE_LOCK_TIMEOUT_MS in 1_000L..5_000L)
    }

    @Test
    fun screenOffTriggerPolicyHasZeroAndroidFrameworkImports() {
        val file = listOf(
            java.io.File("src/main/java/dev/tehcmanmax/saynudge/triggers/ScreenOffTriggerPolicy.kt"),
            java.io.File("app/src/main/java/dev/tehcmanmax/saynudge/triggers/ScreenOffTriggerPolicy.kt")
        ).first { it.isFile }
        val source = file.readText()
        assertFalse(source.contains(Regex("""(?m)^\s*import\s+android\.""")))
        assertFalse(source.contains(Regex("""(?m)^\s*import\s+androidx\.""")))
    }

    @Test
    fun screenOffTriggerPolicyYieldsDuringActivePhoneCall() {
        assertFalse(
            ScreenOffTriggerPolicy.shouldActivateMediaSession(
                isScreenInteractive = false,
                isMusicActive = false,
                isInCall = true
            )
        )
        assertTrue(
            ScreenOffTriggerPolicy.shouldActivateMediaSession(
                isScreenInteractive = false,
                isMusicActive = false,
                isInCall = false
            )
        )
    }

    @Test
    fun dispatchDetectedChordRecoversSafelyWhenScreenOffLaunchThrows() {
        val events = mutableListOf<String>()
        val caught = mutableListOf<Exception>()

        val succeeded = ScreenOffTriggerPolicy.dispatchDetectedChord(
            isScreenInteractive = false,
            isCaptureForeground = false,
            actions = ScreenOffChordActions(
                tryEmitToggle = { events.add("toggle"); true },
                tryClaimExternalLaunch = { events.add("claim"); true },
                deactivateMediaSession = { events.add("deactivate") },
                acquireWakeLock = { events.add("acquire_wl") },
                releaseWakeLock = { events.add("release_wl") },
                launchLockScreenCapture = {
                    events.add("launch")
                    throw SecurityException("background activity launch blocked")
                },
                resyncMediaSession = { events.add("resync") },
                onLaunchError = { caught.add(it) }
            )
        )

        assertFalse(succeeded)
        assertEquals(1, caught.size)
        assertEquals(
            listOf("claim", "deactivate", "acquire_wl", "launch", "release_wl", "resync"),
            events
        )
    }

    @Test
    fun dispatchDetectedChordRecoversSafelyWhenScreenOnLaunchThrows() {
        val events = mutableListOf<String>()
        val caught = mutableListOf<Exception>()

        val succeeded = ScreenOffTriggerPolicy.dispatchDetectedChord(
            isScreenInteractive = true,
            isCaptureForeground = false,
            actions = ScreenOffChordActions(
                tryEmitToggle = { events.add("toggle"); true },
                tryClaimExternalLaunch = { events.add("claim"); true },
                deactivateMediaSession = { events.add("deactivate") },
                acquireWakeLock = { events.add("acquire_wl") },
                releaseWakeLock = { events.add("release_wl") },
                launchLockScreenCapture = {
                    events.add("launch")
                    throw IllegalStateException("activity unavailable")
                },
                resyncMediaSession = { events.add("resync") },
                onLaunchError = { caught.add(it) }
            )
        )

        assertFalse(succeeded)
        assertEquals(1, caught.size)
        assertEquals(
            listOf("claim", "deactivate", "launch", "resync"),
            events
        )
    }

    @Test
    fun dispatchDetectedChordDoesNotDeactivateMediaSessionWhenDebounced() {
        val events = mutableListOf<String>()

        val succeeded = ScreenOffTriggerPolicy.dispatchDetectedChord(
            isScreenInteractive = false,
            isCaptureForeground = false,
            actions = ScreenOffChordActions(
                tryEmitToggle = { events.add("toggle"); true },
                tryClaimExternalLaunch = { events.add("claim_rejected"); false },
                deactivateMediaSession = { events.add("deactivate") },
                acquireWakeLock = { events.add("acquire_wl") },
                releaseWakeLock = { events.add("release_wl") },
                launchLockScreenCapture = { events.add("launch") },
                resyncMediaSession = { events.add("resync") }
            )
        )

        assertFalse(succeeded)
        assertEquals(listOf("claim_rejected"), events)
    }

    @Test
    fun hardwareTriggerBusNotifiesHostResumedListenerToReleaseWakeLock() {
        val resumedHosts = mutableListOf<String>()
        HardwareTriggerBus.setHostResumedListener { host -> resumedHosts.add(host) }

        HardwareTriggerBus.onHostResumed("lockscreen_42")
        assertEquals(listOf("lockscreen_42"), resumedHosts)

        HardwareTriggerBus.setHostResumedListener(null)
        HardwareTriggerBus.onHostResumed("lockscreen_43")
        assertEquals(listOf("lockscreen_42"), resumedHosts)
    }
}
