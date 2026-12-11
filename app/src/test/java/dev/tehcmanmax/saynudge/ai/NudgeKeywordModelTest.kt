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
        // Spec 010: the model is bundled instead of downloaded; its official source is recorded
        // in the NOTICE next to the assets (was: DOWNLOAD_URL constant in spec 008).
        val notice = BundledAssetsOnDisk.file(BundledAssetsOnDisk.NOTICE_FILE).readText()
        assertTrue(
            notice.contains(
                "https://github.com/k2-fsa/sherpa-onnx/releases/download/kws-models/" +
                    "sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01.tar.bz2"
            )
        )
        assertFalse(notice.contains("-mobile.tar.bz2"))
        assertEquals("kws", NudgeKeywordModel.ASSET_DIR)
    }

    @Test
    fun keywordLineUsesBpeTokensOfNudge() {
        assertEquals(listOf("▁", "N", "U", "D", "GE"), NudgeKeywordModel.KEYWORD_TOKENS)
        assertEquals("▁ N U D GE :4.0 #0.02 @NUDGE", NudgeKeywordModel.KEYWORDS_FILE_LINE)
    }

    @Test
    fun notchAndOtherSoundalikesAlsoFireTheNudgeStop() {
        // "nudge" is often heard as "notch" by the small KWS model; every soundalike reports @NUDGE.
        assertEquals(
            listOf(
                "▁ N U D GE :4.0 #0.02 @NUDGE",
                "▁NOT CH :3.0 #0.03 @NUDGE",
                "▁NO D GE :3.0 #0.03 @NUDGE",
                "▁NA D GE :3.0 #0.03 @NUDGE"
            ),
            NudgeKeywordModel.KEYWORDS_FILE_CONTENT.lines()
        )
        assertEquals(listOf("nudge", "notch", "nodge", "nadge"), NudgeKeywordModel.KEYWORD_VARIANTS.map { it.spoken })
        assertTrue(NudgeKeywordModel.KEYWORD_VARIANTS.all { it.fileLine.endsWith("@NUDGE") })
    }

    @Test
    fun keywordTokensMustAllExistInVocabulary() {
        val full = listOf(
            "<blk> 0", "N 9", "D 11", "▁ 20", "U 28", "GE 161", "▁THE 5",
            "▁NOT 200", "CH 201", "▁NO 202", "▁NA 203"
        )
        assertTrue(NudgeKeywordModel.keywordTokensSupported(full))
        assertFalse(NudgeKeywordModel.keywordTokensSupported(full - "GE 161"))
        assertFalse(NudgeKeywordModel.keywordTokensSupported(full - "CH 201"))
        assertFalse(NudgeKeywordModel.keywordTokensSupported(emptyList()))
        assertFalse(NudgeKeywordModel.keywordTokensSupported(listOf("garbage")))
    }

    @Test
    fun preflightRejectsMissingAndTruncatedRuntimeFiles() {
        // Replaces spec 008's prune/hasRequiredFiles test: the runtime files now come from the APK
        // assets, and a missing or truncated file must never reach sherpa-onnx (native abort).
        val dir = Files.createTempDirectory("kws_assets_test").toFile()
        try {
            val kws = File(dir, NudgeKeywordModel.ASSET_DIR).apply { mkdirs() }
            BundledAssetsOnDisk.dir().listFiles().orEmpty().forEach { it.copyTo(File(kws, it.name)) }
            val assets = DirectoryKeywordModelAssets(dir)
            assertEquals(BundledKeywordModelStatus.READY, NudgeKeywordModel.checkBundledModel(assets))

            val joiner = File(kws, NudgeKeywordModel.JOINER_FILE)
            val joinerBytes = joiner.readBytes()
            joiner.writeBytes(joinerBytes.copyOf(joinerBytes.size - 1))
            assertEquals(BundledKeywordModelStatus.SIZE_MISMATCH, NudgeKeywordModel.checkBundledModel(assets))

            joiner.writeBytes(ByteArray(0))
            assertEquals(BundledKeywordModelStatus.SIZE_MISMATCH, NudgeKeywordModel.checkBundledModel(assets))

            assertTrue(joiner.delete())
            assertEquals(BundledKeywordModelStatus.MISSING_FILE, NudgeKeywordModel.checkBundledModel(assets))

            joiner.writeBytes(joinerBytes)
            assertEquals(BundledKeywordModelStatus.READY, NudgeKeywordModel.checkBundledModel(assets))
            assertTrue(File(kws, NudgeKeywordModel.KEYWORDS_FILE).delete())
            assertEquals(BundledKeywordModelStatus.MISSING_FILE, NudgeKeywordModel.checkBundledModel(assets))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun emptyOrMissingAssetDirectoryIsNotReady() {
        val dir = Files.createTempDirectory("kws_assets_empty").toFile()
        try {
            assertEquals(
                BundledKeywordModelStatus.MISSING_FILE,
                NudgeKeywordModel.checkBundledModel(DirectoryKeywordModelAssets(dir))
            )
            val kws = File(dir, NudgeKeywordModel.ASSET_DIR).apply { mkdirs() }
            NudgeKeywordModel.REQUIRED_FILES.forEach { File(kws, it).createNewFile() }
            assertEquals(
                BundledKeywordModelStatus.SIZE_MISMATCH,
                NudgeKeywordModel.checkBundledModel(DirectoryKeywordModelAssets(dir))
            )
        } finally {
            dir.deleteRecursively()
        }
    }
}
