package dev.tehcmanmax.saynudge.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Regression guard: the Tasks widget must show a real preview in the launcher's widget picker.
 * The live widget's ListView is filled by a RemoteViewsService the picker never binds, so it needs
 * a static previewLayout (Android 12+) and a previewImage fallback (Android 8–11).
 */
class TasksWidgetPreviewConfigTest {

    private val androidNs = "http://schemas.android.com/apk/res/android"

    @Test
    fun widgetInfoDeclaresPreviewLayoutAndFallbackImage() {
        val info = parse(sourceFile("src/main/res/xml/tasks_widget_info.xml")).documentElement
        assertEquals("@layout/widget_tasks_preview", info.getAttributeNS(androidNs, "previewLayout"))
        assertEquals("@drawable/widget_tasks_preview", info.getAttributeNS(androidNs, "previewImage"))
        assertTrue(sourceFile("src/main/res/drawable-xxhdpi/widget_tasks_preview.png").length() > 0)
    }

    @Test
    fun previewLayoutShowsSampleTasksWithoutACollectionAdapter() {
        val preview = parse(sourceFile("src/main/res/layout/widget_tasks_preview.xml"))
        val all = preview.getElementsByTagName("*").elements()

        // A ListView/GridView would render empty in the picker: nothing binds its adapter there.
        assertTrue(all.none { it.tagName in setOf("ListView", "GridView", "StackView") })

        val texts = all.filter { it.tagName == "TextView" }.map { it.getAttributeNS(androidNs, "text") }
        assertTrue("Header title missing", "Saynudge" in texts)
        val sampleTasks = texts.filter { it.startsWith("@string/widget_tasks_preview_item_") }
        assertTrue("Expected sample task rows, got $texts", sampleTasks.size >= 3)

        val strings = parse(sourceFile("src/main/res/values/strings.xml"))
            .getElementsByTagName("string").elements()
            .associate { it.getAttribute("name") to it.textContent }
        sampleTasks.forEach { ref ->
            val value = strings[ref.removePrefix("@string/")]
            assertTrue("$ref must resolve to non-blank text", !value.isNullOrBlank())
        }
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
