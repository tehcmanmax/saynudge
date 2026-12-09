package dev.tehcmanmax.saynudge.ai

import dev.tehcmanmax.saynudge.domain.OfflineModelOption
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Spec 010, REQ-06: one-time removal of the keyword model v0.3.0 downloaded. */
class LegacyKeywordModelCleanupTest {

    private lateinit var base: File
    private lateinit var filesDir: File
    private lateinit var sherpaRoot: File
    private lateinit var cacheDir: File

    @Before
    fun setUp() {
        base = Files.createTempDirectory("legacy_kws_cleanup").toFile()
        filesDir = File(base, "files").apply { mkdirs() }
        sherpaRoot = File(filesDir, VoskModelManager.SHERPA_MODELS_DIR).apply { mkdirs() }
        cacheDir = File(base, "cache").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        base.walkBottomUp().forEach { it.setWritable(true) }
        base.deleteRecursively()
    }

    /** What v0.3.0 left behind after a keyword-model download (pruned runtime files + keywords). */
    private fun createV030KeywordModel(): File {
        val dir = File(sherpaRoot, "kws-gigaspeech-3.3m").apply { mkdirs() }
        NudgeKeywordModel.REQUIRED_FILES.forEach { File(dir, it).writeText("model bytes") }
        File(dir, "nudge_keywords.txt").writeText(NudgeKeywordModel.KEYWORDS_FILE_LINE)
        return dir
    }

    private fun createSttModels(): List<File> = OfflineModelOption.entries.map { option ->
        File(sherpaRoot, option.id).apply {
            mkdirs()
            File(this, "model.int8.onnx").writeText("stt")
            File(this, "tokens.txt").writeText("tokens")
        }
    }

    @Test
    fun legacyIdMatchesTheDirectoryV030Used() {
        assertEquals("kws-gigaspeech-3.3m", LegacyKeywordModelCleanup.LEGACY_MODEL_ID)
        assertEquals("sherpa_models", VoskModelManager.SHERPA_MODELS_DIR)
        // No offline speech-to-text model id can ever match the cleanup pattern.
        assertTrue(OfflineModelOption.entries.none { LegacyKeywordModelCleanup.isLegacyEntryName(it.id) })
    }

    @Test
    fun deletesDownloadedModelAndPartialDownloadButNoSttModel() {
        val legacy = createV030KeywordModel()
        val partialArchive = File(cacheDir, "kws-gigaspeech-3.3m.tar.bz2.part").apply { writeText("partial") }
        val tempVariant = File(sherpaRoot, "kws-gigaspeech-3.3m.tmp").apply { mkdirs(); File(this, "x").writeText("x") }
        val sttDirs = createSttModels()
        val lookalikes = listOf(
            File(sherpaRoot, "kws-gigaspeech-3.3m-other").apply { writeText("keep") },
            File(sherpaRoot, "my-kws-gigaspeech-3.3m").apply { writeText("keep") },
            File(cacheDir, "other.tar.bz2.part").apply { writeText("keep") },
            File(filesDir, "kws-gigaspeech-3.3m").apply { writeText("outside sherpa_models: keep") }
        )

        val outcome = LegacyKeywordModelCleanup.run(sherpaRoot, cacheDir)

        assertEquals(emptyList<Pair<File, Exception>>(), outcome.failures)
        assertEquals(3, outcome.deleted.size)
        assertFalse(legacy.exists())
        assertFalse(partialArchive.exists())
        assertFalse(tempVariant.exists())
        sttDirs.forEach { dir ->
            assertTrue("${dir.name} kept", File(dir, "model.int8.onnx").isFile)
            assertTrue("${dir.name} kept", File(dir, "tokens.txt").isFile)
        }
        lookalikes.forEach { assertTrue("${it.name} kept", it.exists()) }
        assertTrue(sherpaRoot.isDirectory)
    }

    @Test
    fun isIdempotentAndNoOpWithoutDownload() {
        createV030KeywordModel()
        createSttModels()
        assertEquals(1, LegacyKeywordModelCleanup.run(sherpaRoot, cacheDir).deleted.size)

        val second = LegacyKeywordModelCleanup.run(sherpaRoot, cacheDir)
        assertTrue(second.deleted.isEmpty())
        assertTrue(second.failures.isEmpty())
        assertEquals(OfflineModelOption.entries.size, sherpaRoot.listFiles().orEmpty().size)
    }

    @Test
    fun freshInstallWithoutModelFoldersDoesNothingAndCreatesNothing() {
        val missingRoot = File(base, "nope/sherpa_models")
        val missingCache = File(base, "nope/cache")
        val outcome = LegacyKeywordModelCleanup.run(missingRoot, missingCache)
        assertTrue(outcome.deleted.isEmpty())
        assertTrue(outcome.failures.isEmpty())
        assertFalse(missingRoot.exists())
        assertFalse(missingCache.exists())
    }

    @Test
    fun symbolicLinksAreRemovedNeverFollowed() {
        val stt = createSttModels().first()
        val legacy = createV030KeywordModel()
        Files.createSymbolicLink(File(legacy, "link-to-stt").toPath(), stt.toPath())

        val outcome = LegacyKeywordModelCleanup.run(sherpaRoot, cacheDir)

        assertTrue(outcome.failures.isEmpty())
        assertFalse(legacy.exists())
        assertTrue(File(stt, "model.int8.onnx").isFile)
        assertTrue(File(stt, "tokens.txt").isFile)
    }

    @Test
    fun legacyPathThatIsALinkIsUnlinkedWithoutTouchingItsTarget() {
        val stt = createSttModels().first()
        val link = File(sherpaRoot, "kws-gigaspeech-3.3m")
        Files.createSymbolicLink(link.toPath(), stt.toPath())

        val outcome = LegacyKeywordModelCleanup.run(sherpaRoot, cacheDir)

        assertTrue(outcome.failures.isEmpty())
        assertFalse(Files.exists(link.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
        assertTrue(File(stt, "model.int8.onnx").isFile)
    }

    @Test
    fun deletionFailureIsReportedNotThrown() {
        val legacy = createV030KeywordModel()
        // A read-only directory makes deleting its children fail for a non-root user.
        legacy.setWritable(false)

        val outcome = LegacyKeywordModelCleanup.run(sherpaRoot, cacheDir)

        // Either it was deleted (e.g. running as root) or the failure was reported - never thrown.
        assertEquals(1, outcome.deleted.size + outcome.failures.size)
        if (outcome.failures.isNotEmpty()) {
            assertEquals(legacy, outcome.failures.single().first)
            legacy.setWritable(true)
            // Retried on the next start once deletion is possible again.
            assertEquals(1, LegacyKeywordModelCleanup.run(sherpaRoot, cacheDir).deleted.size)
        }
        assertFalse(legacy.exists())
    }
}
