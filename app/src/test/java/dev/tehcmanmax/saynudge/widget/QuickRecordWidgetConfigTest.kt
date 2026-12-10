package dev.tehcmanmax.saynudge.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Regression guard for the one-tap Record widget: an icon-sized (1×1) home-screen widget that
 * opens the same auto-recording quick-capture screen as Volume Up + Volume Down.
 */
class QuickRecordWidgetConfigTest {

    private val androidNs = "http://schemas.android.com/apk/res/android"

    @Test
    fun manifestRegistersProtectedWidgetReceiverBackedByWidgetInfo() {
        val manifest = parse(sourceFile("src/main/AndroidManifest.xml"))
        val receiver = manifest.getElementsByTagName("receiver").elements()
            .single { it.getAttributeNS(androidNs, "name") == ".widget.QuickRecordWidgetProvider" }

        assertEquals("android.permission.BIND_APPWIDGET", receiver.getAttributeNS(androidNs, "permission"))
        val actions = receiver.getElementsByTagName("action").elements()
            .map { it.getAttributeNS(androidNs, "name") }
        assertEquals(listOf("android.appwidget.action.APPWIDGET_UPDATE"), actions)

        val metaData = receiver.getElementsByTagName("meta-data").elements().single()
        assertEquals("android.appwidget.provider", metaData.getAttributeNS(androidNs, "name"))
        assertEquals("@xml/quick_record_widget_info", metaData.getAttributeNS(androidNs, "resource"))
    }

    @Test
    fun widgetIsASingleLauncherIconCellThatNeverPolls() {
        val info = parse(sourceFile("src/main/res/xml/quick_record_widget_info.xml")).documentElement
        assertEquals("1", info.getAttributeNS(androidNs, "targetCellWidth"))
        assertEquals("1", info.getAttributeNS(androidNs, "targetCellHeight"))
        assertEquals("40dp", info.getAttributeNS(androidNs, "minWidth"))
        assertEquals("40dp", info.getAttributeNS(androidNs, "minHeight"))
        assertEquals("none", info.getAttributeNS(androidNs, "resizeMode"))
        assertEquals("0", info.getAttributeNS(androidNs, "updatePeriodMillis"))
        assertEquals("@layout/widget_quick_record", info.getAttributeNS(androidNs, "initialLayout"))
    }

    @Test
    fun tapOpensTheSameAutoRecordingCaptureScreenAsTheVolumeChord() {
        val widget = sourceFile("src/main/java/dev/tehcmanmax/saynudge/widget/QuickRecordWidgetProvider.kt").readText()
        val chord = sourceFile(
            "src/main/java/dev/tehcmanmax/saynudge/triggers/VolumeShortcutAccessibilityService.kt"
        ).readText()
        val capture = sourceFile("src/main/java/dev/tehcmanmax/saynudge/ui/LockScreenCaptureActivity.kt").readText()

        assertTrue(widget.contains("LockScreenCaptureActivity.quickCaptureIntent(context)"))
        assertTrue(widget.contains("setOnClickPendingIntent(R.id.quick_record_root"))
        assertTrue(chord.contains("LockScreenCaptureActivity.quickCaptureIntent(this)"))
        // The shared intent must carry the auto-start flag the capture screen consumes on launch.
        val helper = capture.substringAfter("fun quickCaptureIntent(").substringBefore("\n    }")
        assertTrue(helper.contains("putExtra(EXTRA_FROM_HARDWARE_SHORTCUT, true)"))
        assertTrue(helper.contains("action = ACTION_QUICK_CAPTURE"))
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
