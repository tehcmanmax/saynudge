package dev.tehcmanmax.saynudge.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CaptureOverlayLifecyclePolicyTest {

    @Test
    fun shouldKeepScreenOnCoversAllEightStateCombinations() {
        val states = listOf(false, true)
        var evaluated = 0
        for (isRecording in states) {
            for (isProcessing in states) {
                for (isPlayingAudio in states) {
                    val expected = isRecording || isProcessing || isPlayingAudio
                    assertEquals(
                        "shouldKeepScreenOn(recording=$isRecording, processing=$isProcessing, playing=$isPlayingAudio)",
                        expected,
                        CaptureOverlayLifecyclePolicy.shouldKeepScreenOn(
                            isRecording = isRecording,
                            isProcessing = isProcessing,
                            isPlayingAudio = isPlayingAudio
                        )
                    )
                    evaluated++
                }
            }
        }
        assertEquals(8, evaluated)
        assertFalse(
            CaptureOverlayLifecyclePolicy.shouldKeepScreenOn(
                isRecording = false,
                isProcessing = false,
                isPlayingAudio = false
            )
        )
        assertTrue(
            CaptureOverlayLifecyclePolicy.shouldKeepScreenOn(
                isRecording = false,
                isProcessing = false,
                isPlayingAudio = true
            )
        )
    }

    @Test
    fun shouldDismissOverlayOnStopCoversAllEightStateCombinations() {
        val states = listOf(false, true)
        var evaluated = 0
        for (isChangingConfigurations in states) {
            for (awaitingPermissionResult in states) {
                for (awaitingKeyguardDismiss in states) {
                    val expected = !isChangingConfigurations && !awaitingPermissionResult && !awaitingKeyguardDismiss
                    assertEquals(
                        "shouldDismissOverlayOnStop(config=$isChangingConfigurations, perm=$awaitingPermissionResult, keyguard=$awaitingKeyguardDismiss)",
                        expected,
                        CaptureOverlayLifecyclePolicy.shouldDismissOverlayOnStop(
                            isChangingConfigurations = isChangingConfigurations,
                            awaitingPermissionResult = awaitingPermissionResult,
                            awaitingKeyguardDismiss = awaitingKeyguardDismiss
                        )
                    )
                    evaluated++
                }
            }
        }
        assertEquals(8, evaluated)
        assertTrue(
            CaptureOverlayLifecyclePolicy.shouldDismissOverlayOnStop(
                isChangingConfigurations = false,
                awaitingPermissionResult = false,
                awaitingKeyguardDismiss = false
            )
        )
        assertFalse(
            CaptureOverlayLifecyclePolicy.shouldDismissOverlayOnStop(
                isChangingConfigurations = false,
                awaitingPermissionResult = false,
                awaitingKeyguardDismiss = true
            )
        )
    }

    @Test
    fun shouldConsumeInitialHardwareLaunchIntentCoversAllFourStateCombinations() {
        assertFalse(
            CaptureOverlayLifecyclePolicy.shouldConsumeInitialHardwareLaunchIntent(
                hasSavedInstanceState = false,
                fromHardwareShortcut = false
            )
        )
        assertTrue(
            CaptureOverlayLifecyclePolicy.shouldConsumeInitialHardwareLaunchIntent(
                hasSavedInstanceState = false,
                fromHardwareShortcut = true
            )
        )
        assertFalse(
            CaptureOverlayLifecyclePolicy.shouldConsumeInitialHardwareLaunchIntent(
                hasSavedInstanceState = true,
                fromHardwareShortcut = false
            )
        )
        assertFalse(
            CaptureOverlayLifecyclePolicy.shouldConsumeInitialHardwareLaunchIntent(
                hasSavedInstanceState = true,
                fromHardwareShortcut = true
            )
        )
    }

    @Test
    fun policyObjectHasZeroAndroidFrameworkImports() {
        val source = sourceFile("src/main/java/dev/tehcmanmax/saynudge/ui/CaptureOverlayLifecyclePolicy.kt")
            .readText()
        assertFalse(
            "CaptureOverlayLifecyclePolicy must stay pure Kotlin without android.* imports",
            source.contains(Regex("""(?m)^\s*import\s+android\."""))
        )
        assertFalse(
            "CaptureOverlayLifecyclePolicy must stay pure Kotlin without androidx.* imports",
            source.contains(Regex("""(?m)^\s*import\s+androidx\."""))
        )
    }

    @Test
    fun lockScreenCaptureActivityGatesPostSaveAutoCloseAndDelegatesLifecycleToPolicy() {
        val raw = sourceFile("src/main/java/dev/tehcmanmax/saynudge/ui/LockScreenCaptureActivity.kt")
            .readText()
        val code = stripComments(raw)

        // The only post-save timer is the policy-gated 3 s auto-close, started from the *saved* event
        // (after transcription + scheduling), never from the raw stop event.
        assertFalse("AUTO_CLOSE_AFTER_SAVE_MS must be removed", raw.contains("AUTO_CLOSE_AFTER_SAVE_MS"))
        assertFalse("Dead isSharingState auto-close plumbing must be removed", raw.contains("isSharingState"))
        assertEquals(1, Regex("""\bdelay\(""").findAll(code).count())
        assertTrue(code.contains("delay(PostCaptureAutoClosePolicy.AUTO_CLOSE_DELAY_MS)"))
        assertTrue(code.contains("viewModel.lastSavedStopEvent"))
        assertFalse("Must not react to the raw stop event", code.contains("viewModel.lastStopEvent"))

        // REQ-01 + REQ-02: dismissLockScreenCleanly() exists only as declaration + explicit close + guarded onStop,
        // plus (spec 008 REQ-08) the policy-gated "nudge" voice-stop fallback back to the keyguard,
        // plus the policy-gated auto-close back to the previous app when the phone is unlocked.
        val dismissRefs = Regex("""\bdismissLockScreenCleanly\s*\(""").findAll(code).count()
        assertEquals(
            "Expected exactly 5 occurrences of dismissLockScreenCleanly(: declaration, explicit close, guarded onStop, voice-stop fallback, unlocked auto-close)",
            5,
            dismissRefs
        )
        val fallbackBody = code.substringAfter("private fun finishBackToKeyguard()").substringBefore("private fun ")
        assertTrue(
            "Keyguard fallback must be the only extra dismiss caller",
            fallbackBody.contains("dismissLockScreenCleanly(")
        )
        assertTrue(
            "Post-save close / screen-off must be gated by PostCaptureAutoClosePolicy",
            code.contains("PostCaptureAutoClosePolicy.decide(")
        )
        assertTrue(code.contains("onCloseLockScreen = {"))
        assertTrue(code.contains("viewModel.stopRecordingIfActiveOnBackground()"))
        assertTrue(code.contains("viewModel.releaseMicrophoneImmediate()"))
        assertTrue(code.contains("HardwareTriggerBus.onHostResumed(hostToken)"))
        assertTrue(code.contains("HardwareTriggerBus.onHostPaused(hostToken)"))

        // REQ-02: keyguard dismissal guard + new-task share launch preserved
        assertTrue(code.contains("CaptureOverlayLifecyclePolicy.shouldDismissOverlayOnStop("))
        assertTrue(code.contains("awaitingKeyguardDismiss = true"))
        assertTrue(code.contains("launchInNewTask = true"))
        val keyguardResetCount = Regex("""\bawaitingKeyguardDismiss\s*=\s*false\b""").findAll(code).count()
        assertTrue(
            "awaitingKeyguardDismiss must be reset in onResume, onDismissSucceeded, onDismissError, and onDismissCancelled",
            keyguardResetCount >= 4
        )

        // REQ-03: keep-screen-on includes active playback via policy
        assertTrue(code.contains("LaunchedEffect(isRecording, isProcessing, playingId)"))
        assertTrue(code.contains("CaptureOverlayLifecyclePolicy.shouldKeepScreenOn("))

        // REQ-04: config-change-safe initial launch + active-session guard on hardware launch
        assertTrue(code.contains("CaptureOverlayLifecyclePolicy.shouldConsumeInitialHardwareLaunchIntent("))
        assertTrue(code.contains("hasSavedInstanceState = savedInstanceState != null"))
        assertTrue(code.contains("!viewModel.recorder.isRecording.value && !viewModel.isProcessing.value"))
    }

    @Test
    fun mainActivityNeverAutoExitsAndDelegatesKeepScreenOnToPolicy() {
        val code = stripComments(
            sourceFile("src/main/java/dev/tehcmanmax/saynudge/ui/HomeActivity.kt").readText()
        )

        assertFalse("HomeActivity must never call finish()", Regex("""\bfinish\s*\(""").containsMatchIn(code))
        assertFalse(
            "HomeActivity must never call finishAndRemoveTask()",
            code.contains("finishAndRemoveTask(")
        )
        assertTrue(code.contains("LaunchedEffect(isRecording, isProcessing, playingId)"))
        assertTrue(code.contains("CaptureOverlayLifecyclePolicy.shouldKeepScreenOn("))
    }

    private fun sourceFile(relative: String): File {
        val file = listOf(File(relative), File("app", relative)).firstOrNull { it.isFile }
        assertTrue("Could not locate $relative from ${File("").absolutePath}", file != null)
        return file!!
    }

    private fun stripComments(source: String): String =
        source
            .replace(Regex("""/\*[\s\S]*?\*/"""), "")
            .replace(Regex("""//.*"""), "")
}
