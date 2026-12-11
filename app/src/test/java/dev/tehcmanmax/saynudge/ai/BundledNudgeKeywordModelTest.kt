package dev.tehcmanmax.saynudge.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.security.MessageDigest

/** Spec 010: bundled "nudge" keyword model (REQ-01, REQ-02, REQ-04, REQ-08, REQ-09). */
class BundledNudgeKeywordModelTest {

    private companion object {
        /** SHA-256 of the files in the official k2-fsa `kws-models` archive (see PLAN.md / NOTICE.txt). */
        val OFFICIAL_SHA256 = mapOf(
            "encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx" to
                "1e721676515bcd42a186979733981213c66c80db680e1cc582dfedf3be76e678",
            "decoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx" to
                "e40ff43297abe815e8898494c17e71bba2152d9d40fa3eb803f75d0f7533329a",
            "joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx" to
                "eae9da0c7e1e6c6a3f4cc42d167899c388f6c6701b94cb96320e4f55df79624c",
            "tokens.txt" to
                "fd2ded4050a55d2b1578870ba8697d02371980217806b7558bd0a5cc60f3ba53"
        )
        const val ARCHIVE_SHA256 = "f170013b4716e41b62b9bfd809687c207cef798ef9bc6534d524e17af9b6561a"
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun bundledFilesAreByteIdenticalToOfficialK2fsaFiles() {
        assertEquals(OFFICIAL_SHA256.keys, NudgeKeywordModel.REQUIRED_FILES.toSet())
        OFFICIAL_SHA256.forEach { (name, expected) ->
            val file = BundledAssetsOnDisk.file(name)
            assertTrue("missing bundled asset $name", file.isFile)
            assertEquals("size of $name", NudgeKeywordModel.MODEL_FILE_SIZES.getValue(name), file.length())
            assertEquals("sha256 of $name", expected, sha256(file.readBytes()))
        }
    }

    @Test
    fun assetFolderHoldsOnlyRuntimeFilesKeywordLineAndNotice() {
        val names = BundledAssetsOnDisk.dir().listFiles().orEmpty().map { it.name }.toSet()
        assertEquals(
            NudgeKeywordModel.REQUIRED_FILES.toSet() + NudgeKeywordModel.KEYWORDS_FILE + BundledAssetsOnDisk.NOTICE_FILE,
            names
        )
        // No fp32 weights, test wavs, bpe.model or -mobile files.
        assertTrue(names.none { it.endsWith(".wav") || it == "bpe.model" || it.contains("mobile") })
        assertTrue(names.filter { it.endsWith(".onnx") }.all { it.endsWith(".int8.onnx") })
    }

    @Test
    fun keywordsAssetIsExactlyTheValidatedNudgeLines() {
        val text = BundledAssetsOnDisk.file(NudgeKeywordModel.KEYWORDS_FILE).readText(Charsets.UTF_8)
        assertEquals(NudgeKeywordModel.KEYWORDS_FILE_CONTENT + "\n", text)
        assertEquals(
            listOf("NUDGE", "4.0", "0.02"),
            listOf("@", ":", "#").map { marker -> text.lines().first().split(' ').first { it.startsWith(marker) }.drop(1) }
        )
        assertTrue(text.trim().lines().all { it.endsWith(" @NUDGE") })
    }

    @Test
    fun realBundledTokensEncodeNudgeAndPassPreflight() {
        val tokens = BundledAssetsOnDisk.file(NudgeKeywordModel.TOKENS_FILE).readLines()
        assertTrue(NudgeKeywordModel.keywordTokensSupported(tokens))
        val assets = DirectoryKeywordModelAssets(BundledAssetsOnDisk.assetsRoot())
        assertEquals(BundledKeywordModelStatus.READY, NudgeKeywordModel.checkBundledModel(assets))
    }

    @Test
    fun noticeCreditsK2fsaApacheLicenseAndPinsChecksums() {
        val notice = BundledAssetsOnDisk.file(BundledAssetsOnDisk.NOTICE_FILE).readText()
        assertTrue(notice.contains("sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01"))
        assertTrue(notice.contains("k2-fsa"))
        assertTrue(notice.contains("Next-gen Kaldi"))
        assertTrue(notice.contains("Apache License 2.0"))
        assertTrue(notice.contains("https://www.apache.org/licenses/LICENSE-2.0"))
        assertTrue(notice.contains(ARCHIVE_SHA256))
        OFFICIAL_SHA256.forEach { (name, hash) ->
            assertTrue("NOTICE lists $name", notice.lines().any { it.contains(hash) && it.trim().endsWith(name) })
        }
    }

    @Test
    fun preflightCatchesUnsupportedTokensChangedKeywordsAndReadErrors() {
        val goodTokens = BundledAssetsOnDisk.file(NudgeKeywordModel.TOKENS_FILE).readText()

        fun fake(tokens: String?, keywords: String?, throwOn: String? = null) = object : KeywordModelAssets {
            override fun sizeOf(path: String): Long? {
                if (path == throwOn) throw IOException("boom")
                val name = path.substringAfter('/')
                return NudgeKeywordModel.MODEL_FILE_SIZES[name]
            }

            override fun readText(path: String): String? {
                if (path == throwOn) throw IOException("boom")
                return when (path) {
                    NudgeKeywordModel.assetPath(NudgeKeywordModel.TOKENS_FILE) -> tokens
                    NudgeKeywordModel.assetPath(NudgeKeywordModel.KEYWORDS_FILE) -> keywords
                    else -> null
                }
            }
        }

        val line = NudgeKeywordModel.KEYWORDS_FILE_CONTENT
        assertEquals(BundledKeywordModelStatus.READY, NudgeKeywordModel.checkBundledModel(fake(goodTokens, "$line\n")))
        assertEquals(
            BundledKeywordModelStatus.KEYWORDS_MISMATCH,
            NudgeKeywordModel.checkBundledModel(fake(goodTokens, NudgeKeywordModel.KEYWORDS_FILE_LINE))
        )
        assertEquals(
            BundledKeywordModelStatus.UNSUPPORTED_TOKENS,
            NudgeKeywordModel.checkBundledModel(fake(goodTokens.lines().filterNot { it.startsWith("GE ") }.joinToString("\n"), line))
        )
        assertEquals(
            BundledKeywordModelStatus.KEYWORDS_MISMATCH,
            NudgeKeywordModel.checkBundledModel(fake(goodTokens, "▁ N U D GE :4.0 #0.5 @NUDGE"))
        )
        assertEquals(
            BundledKeywordModelStatus.KEYWORDS_MISMATCH,
            NudgeKeywordModel.checkBundledModel(fake(goodTokens, "$line\n▁HELLO :1.0 #0.1 @HELLO"))
        )
        assertEquals(BundledKeywordModelStatus.MISSING_FILE, NudgeKeywordModel.checkBundledModel(fake(null, line)))
        assertEquals(
            BundledKeywordModelStatus.UNREADABLE,
            NudgeKeywordModel.checkBundledModel(
                fake(goodTokens, line, throwOn = NudgeKeywordModel.assetPath(NudgeKeywordModel.ENCODER_FILE))
            )
        )
    }

    @Test
    fun readyFromFirstLaunchWithoutAnyCheck() {
        val assets = DirectoryKeywordModelAssets(BundledAssetsOnDisk.assetsRoot())
        val model = BundledNudgeKeywordModel(assets)
        assertTrue(model.ready.value)
        assertEquals(0, assets.reads)
        assertTrue(model.isAvailable())
        assertEquals(BundledKeywordModelStatus.READY, model.lastStatus)
    }

    @Test
    fun successIsCachedButFailureIsRecheckedNextRecording() {
        var broken = true
        val real = DirectoryKeywordModelAssets(BundledAssetsOnDisk.assetsRoot())
        var reads = 0
        val flaky = object : KeywordModelAssets {
            override fun sizeOf(path: String): Long? {
                reads++
                return if (broken) null else real.sizeOf(path)
            }

            override fun readText(path: String): String? {
                reads++
                return if (broken) null else real.readText(path)
            }
        }
        val model = BundledNudgeKeywordModel(flaky)

        // Unreadable assets: this recording runs without voice stop, the hint falls back.
        assertFalse(model.isAvailable())
        assertFalse(model.ready.value)
        assertEquals(BundledKeywordModelStatus.MISSING_FILE, model.lastStatus)

        // Next recording checks again instead of remembering the failure.
        broken = false
        assertTrue(model.isAvailable())
        assertTrue(model.ready.value)

        // Once verified, availability is cheap (no further asset reads).
        val readsAfterSuccess = reads
        repeat(3) { assertTrue(model.isAvailable()) }
        assertEquals(readsAfterSuccess, reads)

        // The pre-native-load check always re-reads the assets.
        assertTrue(model.verify())
        assertTrue(reads > readsAfterSuccess)
    }
}
