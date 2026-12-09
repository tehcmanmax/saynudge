package dev.tehcmanmax.saynudge.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceStopScreenPolicyTest {

    private fun decide(
        source: CaptureStopSource = CaptureStopSource.VOICE_KEYWORD,
        lockScreenCapture: Boolean = true,
        keyguardLocked: Boolean = true,
        a11yConnected: Boolean = true,
        sdk: Int = 34
    ) = VoiceStopScreenPolicy.decide(source, lockScreenCapture, keyguardLocked, a11yConnected, sdk)

    @Test
    fun voiceStopOverLockedKeyguardLocksViaAccessibility() {
        assertEquals(VoiceStopScreenAction.LOCK_VIA_ACCESSIBILITY, decide())
        assertEquals(VoiceStopScreenAction.LOCK_VIA_ACCESSIBILITY, decide(sdk = 28))
    }

    @Test
    fun voiceStopFallsBackToKeyguardWithoutServiceOrOldApi() {
        assertEquals(VoiceStopScreenAction.FINISH_TO_KEYGUARD, decide(a11yConnected = false))
        assertEquals(VoiceStopScreenAction.FINISH_TO_KEYGUARD, decide(sdk = 27))
        assertEquals(VoiceStopScreenAction.FINISH_TO_KEYGUARD, decide(a11yConnected = false, sdk = 26))
    }

    @Test
    fun buttonChordAndLifecycleStopsNeverTurnScreenOff() {
        listOf(CaptureStopSource.BUTTON, CaptureStopSource.HARDWARE_CHORD, CaptureStopSource.LIFECYCLE)
            .forEach { source ->
                assertEquals(VoiceStopScreenAction.STAY_ON, decide(source = source))
                assertEquals(VoiceStopScreenAction.STAY_ON, decide(source = source, a11yConnected = false))
            }
    }

    @Test
    fun unlockedVoiceStopStaysOnCaptureScreen() {
        assertEquals(VoiceStopScreenAction.STAY_ON, decide(lockScreenCapture = false))
        assertEquals(VoiceStopScreenAction.STAY_ON, decide(keyguardLocked = false))
    }
}
