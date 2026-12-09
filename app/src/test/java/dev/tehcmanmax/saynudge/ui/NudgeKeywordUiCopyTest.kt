package dev.tehcmanmax.saynudge.ui

import dev.tehcmanmax.saynudge.ai.NudgeKeywordModel
import dev.tehcmanmax.saynudge.ai.OfflineModelDownloadState
import dev.tehcmanmax.saynudge.data.prefs.SettingsRepository
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.ui.components.volumeTriggerStatusCopy
import dev.tehcmanmax.saynudge.ui.screens.NUDGE_STOP_TOGGLE_HELPER
import dev.tehcmanmax.saynudge.ui.screens.NUDGE_STOP_TOGGLE_TITLE
import dev.tehcmanmax.saynudge.ui.screens.keywordModelStatusLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NudgeKeywordUiCopyTest {

    @Test
    fun settingDefaultsToOnWithSpecKey() {
        assertTrue(AppSettings().nudgeKeywordStopEnabled)
        assertTrue(SettingsRepository.DEFAULT_NUDGE_KEYWORD_STOP_ENABLED)
        assertEquals("nudge_keyword_stop_enabled", SettingsRepository.NUDGE_KEYWORD_STOP_KEY_NAME)
    }

    @Test
    fun settingsToggleCopy() {
        assertEquals("Say “nudge” to finish", NUDGE_STOP_TOGGLE_TITLE)
        assertEquals("Stop recording hands-free by saying nudge. Works offline.", NUDGE_STOP_TOGGLE_HELPER)
    }

    @Test
    fun keywordModelStatusLabels() {
        assertEquals(
            "Not downloaded · ${NudgeKeywordModel.SIZE_LABEL}",
            keywordModelStatusLabel(isInstalled = false, downloadState = OfflineModelDownloadState())
        )
        assertEquals(
            "Downloading… 42%",
            keywordModelStatusLabel(
                isInstalled = false,
                downloadState = OfflineModelDownloadState(
                    downloadingModelId = NudgeKeywordModel.MODEL_ID,
                    progressPercent = 42
                )
            )
        )
        assertEquals("Ready", keywordModelStatusLabel(isInstalled = true, downloadState = OfflineModelDownloadState()))
        // Another model downloading does not change the keyword model's status.
        assertEquals(
            "Ready",
            keywordModelStatusLabel(
                isInstalled = true,
                downloadState = OfflineModelDownloadState(downloadingModelId = "sherpa-whisper-tiny", progressPercent = 10)
            )
        )
    }

    @Test
    fun recordingCopySwitchesOnlyWhenVoiceStopAvailable() {
        val voice = volumeTriggerStatusCopy(
            isRecording = true,
            isProcessing = false,
            hasStartButton = true,
            isVoiceStopAvailable = true
        )
        assertEquals("Listening • Say “nudge” or tap × to finish", voice.title)
        assertEquals("Speak, then say “nudge” — or tap × / press Vol+ & Vol−.", voice.subtitle)

        val classic = volumeTriggerStatusCopy(
            isRecording = true,
            isProcessing = false,
            hasStartButton = true,
            isVoiceStopAvailable = false
        )
        assertEquals("Listening • Tap × or press Vol+ & Vol− to finish", classic.title)

        // Idle / processing copy is unchanged by the feature.
        assertEquals(
            volumeTriggerStatusCopy(isRecording = false, isProcessing = false, hasStartButton = true),
            volumeTriggerStatusCopy(isRecording = false, isProcessing = false, hasStartButton = true, isVoiceStopAvailable = true)
        )
        assertEquals(
            "Transcribing & scheduling…",
            volumeTriggerStatusCopy(isRecording = false, isProcessing = true, hasStartButton = true, isVoiceStopAvailable = true).title
        )
    }
}
