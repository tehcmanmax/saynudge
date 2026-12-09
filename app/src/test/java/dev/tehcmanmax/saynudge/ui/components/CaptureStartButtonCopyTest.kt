package dev.tehcmanmax.saynudge.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureStartButtonCopyTest {

    @Test
    fun idleWithStartButton_mentionsMicAndVolumeChord() {
        val copy = volumeTriggerStatusCopy(isRecording = false, isProcessing = false, hasStartButton = true)
        assertEquals("Tap the mic or press Vol+ & Vol− together", copy.title)
        assertTrue(copy.subtitle.contains("lock screen"))
    }

    @Test
    fun idleWithoutStartButton_keepsHardwareOnlyCopy() {
        val copy = volumeTriggerStatusCopy(isRecording = false, isProcessing = false, hasStartButton = false)
        assertEquals("Press Vol+ & Vol− together to record", copy.title)
    }

    @Test
    fun recordingAndProcessing_copyUnchangedByStartButton() {
        val recording = volumeTriggerStatusCopy(isRecording = true, isProcessing = false, hasStartButton = true)
        assertEquals("Listening • Tap × or press Vol+ & Vol− to finish", recording.title)
        val processing = volumeTriggerStatusCopy(isRecording = false, isProcessing = true, hasStartButton = true)
        assertEquals("Transcribing & scheduling…", processing.title)
    }

    @Test
    fun startButtonHasAccessibleLabel() {
        assertEquals("Start recording", START_RECORDING_LABEL)
    }
}
