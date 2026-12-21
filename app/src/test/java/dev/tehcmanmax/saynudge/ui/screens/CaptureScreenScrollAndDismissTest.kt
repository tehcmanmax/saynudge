package dev.tehcmanmax.saynudge.ui.screens

import androidx.compose.ui.unit.dp
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureScreenScrollAndDismissTest {

    @Test
    fun captureScreenWrapsSpaceBetweenColumnInScrollableBoxWithConstraints() {
        val source = captureScreenSource()
        val boxIndex = source.indexOf("BoxWithConstraints(")
        val scrollIndex = source.indexOf(".verticalScroll(rememberScrollState())")
        val heightInIndex = source.indexOf(".heightIn(min = maxHeight)")
        val spaceBetweenIndex = source.indexOf("verticalArrangement = Arrangement.SpaceBetween")

        assertTrue("CaptureScreen must wrap its root column in BoxWithConstraints", boxIndex > 0)
        assertTrue("CaptureScreen column must use verticalScroll(rememberScrollState())", scrollIndex > boxIndex)
        assertTrue(
            "heightIn(min = maxHeight) must follow verticalScroll so SpaceBetween fills tall screens while cramped viewports scroll",
            heightInIndex > scrollIndex
        )
        assertTrue("CaptureScreen must preserve Arrangement.SpaceBetween", spaceBetweenIndex > heightInIndex)
    }

    @Test
    fun dismissButtonTouchTargetIsAtLeast40DpWithCrispIcon() {
        assertTrue(
            "Dismiss button touch target must be at least 40.dp",
            CAPTURE_DISMISS_BUTTON_SIZE >= 40.dp
        )
        val source = captureScreenSource()
        assertFalse(
            "Undersized 28.dp Dismiss IconButton must not remain",
            source.contains("IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp))")
        )
        assertTrue(
            "Dismiss IconButton must use CAPTURE_DISMISS_BUTTON_SIZE",
            source.contains("modifier = Modifier.size(CAPTURE_DISMISS_BUTTON_SIZE)")
        )
        assertTrue(
            "Dismiss close icon stays crisp at 18.dp",
            source.contains("contentDescription = \"Dismiss\"") && source.contains("modifier = Modifier.size(18.dp)")
        )
    }

    private fun captureScreenSource(): String {
        val relative = "src/main/java/dev/tehcmanmax/saynudge/ui/screens/CaptureScreen.kt"
        return listOf(File(relative), File("app", relative)).first { it.isFile }.readText()
    }
}
