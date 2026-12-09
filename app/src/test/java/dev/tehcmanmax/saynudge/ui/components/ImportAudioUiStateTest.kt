package dev.tehcmanmax.saynudge.ui.components

import dev.tehcmanmax.saynudge.ui.screens.IMPORT_AUDIO_LABEL
import dev.tehcmanmax.saynudge.ui.screens.ImportAudioButtonState
import dev.tehcmanmax.saynudge.ui.screens.importAudioButtonState
import org.junit.Assert.assertEquals
import org.junit.Test

class ImportAudioUiStateTest {

    private fun state(lock: Boolean = false, recording: Boolean = false, processing: Boolean = false, action: Boolean = true) =
        importAudioButtonState(lock, recording, processing, action)

    @Test
    fun visibleAndEnabledWhenUnlockedAndIdle() {
        assertEquals(ImportAudioButtonState.ENABLED, state())
        assertEquals("Import audio", IMPORT_AUDIO_LABEL)
    }

    @Test
    fun hiddenInLockScreenModeAndWhileRecording() {
        assertEquals(ImportAudioButtonState.HIDDEN, state(lock = true))
        assertEquals(ImportAudioButtonState.HIDDEN, state(recording = true))
        assertEquals(ImportAudioButtonState.HIDDEN, state(lock = true, processing = true))
        assertEquals(ImportAudioButtonState.HIDDEN, state(action = false))
    }

    @Test
    fun disabledNotHiddenWhileProcessing() {
        assertEquals(ImportAudioButtonState.DISABLED, state(processing = true))
    }

    @Test
    fun importProgressCopy_replacesTranscribingTitleOnlyWhileImporting() {
        val importing = volumeTriggerStatusCopy(isRecording = false, isProcessing = true, hasStartButton = true, isImporting = true)
        assertEquals("Importing & transcribing…", importing.title)
        val capture = volumeTriggerStatusCopy(isRecording = false, isProcessing = true, hasStartButton = true, isImporting = false)
        assertEquals("Transcribing & scheduling…", capture.title)
        val idle = volumeTriggerStatusCopy(isRecording = false, isProcessing = false, hasStartButton = true, isImporting = true)
        assertEquals("Tap the mic or press Vol+ & Vol− together", idle.title)
    }
}
