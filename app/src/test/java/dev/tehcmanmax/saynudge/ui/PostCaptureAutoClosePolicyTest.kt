package dev.tehcmanmax.saynudge.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

class PostCaptureAutoClosePolicyTest {

    private fun decide(
        source: CaptureStopSource = CaptureStopSource.BUTTON,
        lockScreenCapture: Boolean = true,
        keyguardLocked: Boolean = true,
        interacted: Boolean = false,
        a11yConnected: Boolean = true,
        sdk: Int = 34
    ) = PostCaptureAutoClosePolicy.decide(source, lockScreenCapture, keyguardLocked, interacted, a11yConnected, sdk)

    @Test
    fun waitsThreeSecondsAfterSave() {
        assertEquals(3_000L, PostCaptureAutoClosePolicy.AUTO_CLOSE_DELAY_MS)
    }

    @Test
    fun crossAndChordStopOnLockedScreenCloseBackToKeyguard() {
        listOf(CaptureStopSource.BUTTON, CaptureStopSource.HARDWARE_CHORD).forEach { source ->
            assertEquals(PostCaptureCloseAction.FINISH_TO_KEYGUARD, decide(source = source))
            assertEquals(PostCaptureCloseAction.FINISH_TO_KEYGUARD, decide(source = source, a11yConnected = false))
        }
    }

    @Test
    fun nudgeStopOnLockedScreenClosesAndTurnsDisplayOff() {
        assertEquals(PostCaptureCloseAction.LOCK_VIA_ACCESSIBILITY, decide(source = CaptureStopSource.VOICE_KEYWORD))
        assertEquals(
            PostCaptureCloseAction.FINISH_TO_KEYGUARD,
            decide(source = CaptureStopSource.VOICE_KEYWORD, a11yConnected = false)
        )
        assertEquals(
            PostCaptureCloseAction.FINISH_TO_KEYGUARD,
            decide(source = CaptureStopSource.VOICE_KEYWORD, sdk = 27)
        )
    }

    @Test
    fun unlockedPhoneClosesBackToPreviousAppWithoutTurningScreenOff() {
        listOf(CaptureStopSource.BUTTON, CaptureStopSource.HARDWARE_CHORD, CaptureStopSource.VOICE_KEYWORD)
            .forEach { source ->
                assertEquals(
                    PostCaptureCloseAction.CLOSE_TO_PREVIOUS_APP,
                    decide(source = source, keyguardLocked = false)
                )
            }
    }

    @Test
    fun inAppCaptureNeverAutoCloses() {
        CaptureStopSource.values().forEach { source ->
            assertEquals(PostCaptureCloseAction.STAY_OPEN, decide(source = source, lockScreenCapture = false))
            assertEquals(
                PostCaptureCloseAction.STAY_OPEN,
                decide(source = source, lockScreenCapture = false, keyguardLocked = false)
            )
        }
    }

    @Test
    fun interactionOnUnlockedOverlayKeepsItOpen() {
        assertEquals(PostCaptureCloseAction.STAY_OPEN, decide(keyguardLocked = false, interacted = true))
        assertEquals(
            PostCaptureCloseAction.STAY_OPEN,
            decide(source = CaptureStopSource.LIFECYCLE, keyguardLocked = false)
        )
    }

    @Test
    fun userInteractionKeepsCardOpen() {
        CaptureStopSource.values().forEach { source ->
            assertEquals(PostCaptureCloseAction.STAY_OPEN, decide(source = source, interacted = true))
        }
    }

    @Test
    fun lifecycleStopNeverAutoCloses() {
        assertEquals(PostCaptureCloseAction.STAY_OPEN, decide(source = CaptureStopSource.LIFECYCLE))
    }

    @Test
    fun policyIsPureKotlin() {
        val relative = "src/main/java/dev/tehcmanmax/saynudge/ui/PostCaptureAutoClosePolicy.kt"
        val source = listOf(File(relative), File("app", relative)).first { it.isFile }.readText()
        assertFalse(source.contains(Regex("""(?m)^\s*import\s+androidx?\.""")))
    }
}
