package dev.tehcmanmax.saynudge.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class SilenceStopCopyTest {

    private fun recordingCopy(voice: Boolean, silence: Boolean) = volumeTriggerStatusCopy(
        isRecording = true,
        isProcessing = false,
        hasStartButton = true,
        isVoiceStopAvailable = voice,
        isSilenceStopEnabled = silence
    )

    @Test
    fun recordingHintMentionsThePauseOnlyWhenAutoStopIsOn() {
        assertEquals(SILENCE_STOP_WITH_VOICE_SUBTITLE, recordingCopy(voice = true, silence = true).subtitle)
        assertEquals(VOICE_STOP_RECORDING_TITLE, recordingCopy(voice = true, silence = true).title)
        assertEquals("Or tap × / press Vol+ & Vol−.", recordingCopy(voice = true, silence = false).subtitle)

        assertEquals(SILENCE_STOP_RECORDING_TITLE, recordingCopy(voice = false, silence = true).title)
        assertEquals("Listening • Tap × or press Vol+ & Vol− to finish", recordingCopy(voice = false, silence = false).title)
    }

    @Test
    fun idleCopyIsUnchanged() {
        assertEquals(
            volumeTriggerStatusCopy(isRecording = false, isProcessing = false, hasStartButton = true),
            volumeTriggerStatusCopy(isRecording = false, isProcessing = false, hasStartButton = true, isSilenceStopEnabled = true)
        )
    }
}
