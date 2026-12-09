package dev.tehcmanmax.saynudge.ui

import dev.tehcmanmax.saynudge.ai.BundledNudgeKeywordModel
import dev.tehcmanmax.saynudge.ai.KeywordModelAssets
import dev.tehcmanmax.saynudge.data.prefs.SettingsRepository
import dev.tehcmanmax.saynudge.domain.AppSettings
import dev.tehcmanmax.saynudge.ui.components.volumeTriggerStatusCopy
import dev.tehcmanmax.saynudge.ui.screens.NUDGE_STOP_BUILT_IN_LABEL
import dev.tehcmanmax.saynudge.ui.screens.NUDGE_STOP_TOGGLE_HELPER
import dev.tehcmanmax.saynudge.ui.screens.NUDGE_STOP_TOGGLE_TITLE
import dev.tehcmanmax.saynudge.ui.screens.isVoiceStopAvailable
import dev.tehcmanmax.saynudge.ui.screens.nudgeKeywordSettingsUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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
    fun handsFreeCardShowsToggleAndBuiltInLineWithoutDownloadState() {
        // Spec 010 (REQ-05) replaces spec 008's "Not downloaded / Downloading… / Ready" labels:
        // the model is built in, so the card only has the toggle, helper and a static line.
        assertEquals("Built in · works offline", NUDGE_STOP_BUILT_IN_LABEL)
        listOf(true, false).forEach { enabled ->
            val state = nudgeKeywordSettingsUiState(enabled)
            assertEquals(enabled, state.enabled)
            assertEquals(listOf(NUDGE_STOP_TOGGLE_TITLE, NUDGE_STOP_TOGGLE_HELPER, NUDGE_STOP_BUILT_IN_LABEL), state.texts)
            state.texts.forEach { text ->
                listOf("download", "remove", "mb", "%", "ready").forEach { banned ->
                    assertFalse("\"$text\" must not mention $banned", text.lowercase().contains(banned))
                }
            }
        }
    }

    @Test
    fun keywordModelDownloadPathIsGoneFromAppSources() {
        val sources = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val kotlin = sources.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue(kotlin.isNotEmpty())
        val banned = listOf(
            "sherpa-onnx-kws-zipformer",
            "downloadKeywordModel",
            "deleteKeywordModel",
            "onDownloadKeywordModel",
            "onDeleteKeywordModel",
            "keywordModelStatusLabel",
            "pruneToRuntimeFiles",
            "NudgeKeywordModel.DOWNLOAD_URL",
            "NudgeKeywordModel.SIZE_LABEL"
        )
        kotlin.forEach { file ->
            val text = file.readText()
            banned.forEach { token ->
                assertFalse("${file.name} still references $token", text.contains(token))
            }
        }
        // The offline speech-to-text model downloads stay (REQ-05).
        val settings = kotlin.first { it.name == "SettingsScreen.kt" }.readText()
        assertTrue(settings.contains("onDownloadOfflineModel"))
    }

    @Test
    fun freshInstallShowsNudgeHintWhenToggleOn() {
        // REQ-04: no Settings visit, no download - the bundled model is ready before any check.
        val untouchedAssets = object : KeywordModelAssets {
            override fun sizeOf(path: String): Long? = error("readiness must not need a check")
            override fun readText(path: String): String? = error("readiness must not need a check")
        }
        val ready = BundledNudgeKeywordModel(untouchedAssets).ready.value
        assertTrue(ready)

        val available = isVoiceStopAvailable(AppSettings().nudgeKeywordStopEnabled, ready)
        assertTrue(available)
        assertEquals(
            "Listening • Say “nudge” or tap × to finish",
            volumeTriggerStatusCopy(
                isRecording = true,
                isProcessing = false,
                hasStartButton = true,
                isVoiceStopAvailable = available
            ).title
        )

        assertFalse(isVoiceStopAvailable(toggleOn = false, bundledModelReady = true))
        assertFalse(isVoiceStopAvailable(toggleOn = true, bundledModelReady = false))
        assertFalse(isVoiceStopAvailable(toggleOn = false, bundledModelReady = false))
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
