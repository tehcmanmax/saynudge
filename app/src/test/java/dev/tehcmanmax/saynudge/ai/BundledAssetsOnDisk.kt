package dev.tehcmanmax.saynudge.ai

import org.junit.Assert.assertTrue
import java.io.File

/** Locates the real bundled `app/src/main/assets/kws` folder from the unit-test working dir. */
internal object BundledAssetsOnDisk {
    const val NOTICE_FILE = "NOTICE.txt"

    /** `app/src/main/assets` (the AssetManager root as seen by the APK). */
    fun assetsRoot(): File {
        val root = listOf(File("src/main/assets"), File("app/src/main/assets")).firstOrNull { it.isDirectory }
        assertTrue("Could not locate src/main/assets from ${File("").absolutePath}", root != null)
        return root!!
    }

    fun dir(): File = File(assetsRoot(), NudgeKeywordModel.ASSET_DIR)

    fun file(name: String): File = File(dir(), name)
}

/** [KeywordModelAssets] over a plain directory laid out like the APK's assets root. */
internal class DirectoryKeywordModelAssets(private val root: File) : KeywordModelAssets {
    var reads = 0
        private set

    override fun sizeOf(path: String): Long? {
        reads++
        return File(root, path).takeIf { it.isFile }?.length()
    }

    override fun readText(path: String): String? {
        reads++
        return File(root, path).takeIf { it.isFile }?.readText(Charsets.UTF_8)
    }
}
