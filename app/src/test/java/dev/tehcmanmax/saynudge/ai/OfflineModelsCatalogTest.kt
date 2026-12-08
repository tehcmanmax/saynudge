package dev.tehcmanmax.saynudge.ai

import dev.tehcmanmax.saynudge.domain.OfflineModelOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineModelsCatalogTest {

    @Test
    fun allOfflineModelsHaveUniqueIdsAndValidSherpaArchives() {
        val ids = OfflineModelOption.entries.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        OfflineModelOption.entries.forEach { option ->
            assertTrue("Expected HTTPS URL for ${option.id}", option.downloadUrl.startsWith("https://"))
            assertTrue("Expected .tar.bz2 for ${option.id}", option.downloadUrl.endsWith(".tar.bz2"))
        }
        assertTrue(OfflineModelOption.entries.size >= 8)
    }

    @Test
    fun cleansSenseVoiceAndWhisperControlTags() {
        val engine = SherpaOnnxRecognizerEngine()
        assertEquals(
            "Call dentist Friday at 3 PM.",
            engine.cleanNeuralTranscript("<|en|><|NEUTRAL|><|Speech|><|withitn|> Call dentist   Friday at 3 PM. ")
        )
        assertNull(engine.cleanNeuralTranscript("<|nospeech|><|NEUTRAL|>   "))
    }
}
