package dev.tehcmanmax.saynudge.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class NudgeKeywordModelTest {

    @Test
    fun modelSourceIsOfficialK2fsaKwsRelease() {
        assertEquals("kws-gigaspeech-3.3m", NudgeKeywordModel.MODEL_ID)
        assertTrue(
            NudgeKeywordModel.DOWNLOAD_URL.startsWith(
                "https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/" +
                    "sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01"
            )
        )
        assertTrue(NudgeKeywordModel.DOWNLOAD_URL.endsWith(".tar.bz2"))
    }

    @Test
    fun keywordLineUsesBpeTokensOfNudge() {
        assertEquals(listOf("▁", "N", "U", "D", "GE"), NudgeKeywordModel.KEYWORD_TOKENS)
        assertEquals("▁ N U D GE :4.0 #0.02 @NUDGE", NudgeKeywordModel.KEYWORDS_FILE_LINE)
    }

    @Test
    fun keywordTokensMustAllExistInVocabulary() {
        val full = listOf("<blk> 0", "N 9", "D 11", "▁ 20", "U 28", "GE 161", "▁THE 5")
        assertTrue(NudgeKeywordModel.keywordTokensSupported(full))
        assertFalse(NudgeKeywordModel.keywordTokensSupported(full - "GE 161"))
        assertFalse(NudgeKeywordModel.keywordTokensSupported(emptyList()))
        assertFalse(NudgeKeywordModel.keywordTokensSupported(listOf("garbage")))
    }

    @Test
    fun pruneKeepsOnlyRuntimeFilesAndValidates() {
        val dir = Files.createTempDirectory("kws_model_test").toFile()
        try {
            NudgeKeywordModel.REQUIRED_FILES.forEach { File(dir, it).writeText("x") }
            listOf(
                "bpe.model",
                "README.md",
                "encoder-epoch-12-avg-2-chunk-16-left-64.onnx",
                "keywords.txt"
            ).forEach { File(dir, it).writeText("x") }
            File(dir, "test_wavs").mkdirs()
            File(dir, "test_wavs/0.wav").writeText("x")

            NudgeKeywordModel.pruneToRuntimeFiles(dir)

            assertEquals(
                NudgeKeywordModel.REQUIRED_FILES.toSet(),
                dir.listFiles().orEmpty().map { it.name }.toSet()
            )
            assertTrue(NudgeKeywordModel.hasRequiredFiles(dir))

            File(dir, NudgeKeywordModel.JOINER_FILE).delete()
            assertFalse(NudgeKeywordModel.hasRequiredFiles(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun emptyOrMissingFilesAreNotInstalled() {
        val dir = Files.createTempDirectory("kws_model_empty").toFile()
        try {
            NudgeKeywordModel.REQUIRED_FILES.forEach { File(dir, it).createNewFile() }
            assertFalse(NudgeKeywordModel.hasRequiredFiles(dir))
            assertFalse(NudgeKeywordModel.hasRequiredFiles(File(dir, "missing")))
        } finally {
            dir.deleteRecursively()
        }
    }
}
