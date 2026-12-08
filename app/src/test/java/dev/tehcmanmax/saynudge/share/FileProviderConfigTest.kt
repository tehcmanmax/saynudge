package dev.tehcmanmax.saynudge.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Regression guard for the least-privilege FileProvider configuration (REQ-01). */
class FileProviderConfigTest {

    private val androidNs = "http://schemas.android.com/apk/res/android"

    @Test
    fun manifestRegistersNonExportedGrantingFileProviderBackedByFilePaths() {
        val manifest = parse(sourceFile("src/main/AndroidManifest.xml"))
        val providers = manifest.getElementsByTagName("provider").elements()
            .filter { it.getAttributeNS(androidNs, "name") == "androidx.core.content.FileProvider" }

        assertEquals(1, providers.size)
        val provider = providers.single()
        assertEquals("\${applicationId}.fileprovider", provider.getAttributeNS(androidNs, "authorities"))
        assertEquals("false", provider.getAttributeNS(androidNs, "exported"))
        assertEquals("true", provider.getAttributeNS(androidNs, "grantUriPermissions"))

        val metaData = provider.getElementsByTagName("meta-data").elements().single()
        assertEquals("android.support.FILE_PROVIDER_PATHS", metaData.getAttributeNS(androidNs, "name"))
        assertEquals("@xml/file_paths", metaData.getAttributeNS(androidNs, "resource"))
    }

    @Test
    fun filePathsExposeOnlyTheVoiceRemindersDirectory() {
        val paths = parse(sourceFile("src/main/res/xml/file_paths.xml")).documentElement
        assertEquals("paths", paths.tagName)

        val entries = paths.childNodes.elements()
        assertEquals("Exactly one exposed path is allowed", 1, entries.size)
        val entry = entries.single()
        assertEquals("files-path", entry.tagName)
        assertEquals("voice_reminders", entry.getAttribute("name"))
        assertEquals("voice_reminders/", entry.getAttribute("path"))
    }

    private fun sourceFile(relative: String): File {
        val file = listOf(File(relative), File("app", relative)).firstOrNull { it.isFile }
        assertTrue("Could not locate $relative from ${File("").absolutePath}", file != null)
        return file!!
    }

    private fun parse(file: File) = DocumentBuilderFactory.newInstance()
        .apply { isNamespaceAware = true }
        .newDocumentBuilder()
        .parse(file)

    private fun org.w3c.dom.NodeList.elements(): List<Element> =
        (0 until length).map { item(it) }.filterIsInstance<Element>()
}
