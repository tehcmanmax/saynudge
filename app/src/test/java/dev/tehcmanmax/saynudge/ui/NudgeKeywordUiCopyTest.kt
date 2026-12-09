package dev.tehcmanmax.saynudge.ui

import dev.tehcmanmax.saynudge.ai.BundledNudgeKeywordModel
import dev.tehcmanmax.saynudge.ai.KeywordModelAssets
import dev.tehcmanmax.saynudge.ui.components.VOICE_STOP_RECORDING_TITLE
import dev.tehcmanmax.saynudge.ui.components.volumeTriggerStatusCopy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NudgeKeywordUiCopyTest {

    @Test
    fun handsFreeFinishToggleIsGoneAndAlwaysOn() {
        val sources = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val kotlin = sources.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        listOf("nudgeKeywordStopEnabled", "setNudgeKeywordStopEnabled", "Hands-Free Finish", "isFeatureEnabled")
            .forEach { token ->
                kotlin.forEach { file ->
                    assertFalse("${file.name} still references $token", file.readText().contains(token))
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
    fun freshInstallShowsNudgeHintWhileRecording() {
        // REQ-04: no Settings visit, no download - the bundled model is ready before any check.
        val untouchedAssets = object : KeywordModelAssets {
            override fun sizeOf(path: String): Long? = error("readiness must not need a check")
            override fun readText(path: String): String? = error("readiness must not need a check")
        }
        val ready = BundledNudgeKeywordModel(untouchedAssets).ready.value
        assertTrue(ready)

        assertEquals(
            "Say “nudge” to finish recording",
            volumeTriggerStatusCopy(
                isRecording = true,
                isProcessing = false,
                hasStartButton = true,
                isVoiceStopAvailable = ready
            ).title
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
        assertEquals(VOICE_STOP_RECORDING_TITLE, voice.title)
        assertEquals("Say “nudge” to finish recording", voice.title)
        assertEquals("Or tap × / press Vol+ & Vol−.", voice.subtitle)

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
