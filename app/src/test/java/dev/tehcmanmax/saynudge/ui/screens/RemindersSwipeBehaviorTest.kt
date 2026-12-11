package dev.tehcmanmax.saynudge.ui.screens

import androidx.compose.material3.SwipeToDismissBoxValue
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemindersSwipeBehaviorTest {

    @Test
    fun rightToLeftArchivesAndLeftToRightDeletesForeverOnActiveCards() {
        assertEquals(CardSwipeAction.ARCHIVE, swipeActionFor(SwipeToDismissBoxValue.EndToStart, isArchived = false))
        assertEquals(CardSwipeAction.DELETE_FOREVER, swipeActionFor(SwipeToDismissBoxValue.StartToEnd, isArchived = false))
        assertNull(swipeActionFor(SwipeToDismissBoxValue.Settled, isArchived = false))
    }

    @Test
    fun rightToLeftRestoresInTheArchiveAndLeftToRightStillDeletesForever() {
        assertEquals(CardSwipeAction.RESTORE, swipeActionFor(SwipeToDismissBoxValue.EndToStart, isArchived = true))
        assertEquals(CardSwipeAction.DELETE_FOREVER, swipeActionFor(SwipeToDismissBoxValue.StartToEnd, isArchived = true))
        assertNull(swipeActionFor(SwipeToDismissBoxValue.Settled, isArchived = true))
    }

    @Test
    fun swipeLabelsNameTheAction() {
        assertEquals("Archive", swipeActionLabel(CardSwipeAction.ARCHIVE))
        assertEquals("Restore", swipeActionLabel(CardSwipeAction.RESTORE))
        assertEquals("Delete forever", swipeActionLabel(CardSwipeAction.DELETE_FOREVER))
        assertEquals("Swipe left to restore, right to delete forever", ARCHIVE_SWIPE_HINT)
    }

    @Test
    fun keepsCardOpaqueUntilLateSwipeThenFadesOutCleanly() {
        assertEquals(1f, swipeCardAlpha(-0.2f), 1e-4f)
        assertEquals(1f, swipeCardAlpha(0f), 1e-4f)
        assertEquals(1f, swipeCardAlpha(0.35f), 1e-4f)
        assertEquals(1f, swipeCardAlpha(0.65f), 1e-4f)

        val midFade = swipeCardAlpha(0.825f)
        assertEquals(0.5f, midFade, 1e-3f)

        assertEquals(0f, swipeCardAlpha(1f), 1e-4f)
        assertEquals(0f, swipeCardAlpha(1.5f), 1e-4f)
    }

    @Test
    fun everyTabUsesTheSwipeCardAndHasNoArchiveOrDeleteButtons() {
        mapOf(
            "RemindersScreen.kt" to false,
            "BinScreen.kt" to true,
            "CaptureScreen.kt" to false
        ).forEach { (name, archived) ->
            val source = sourceFile("src/main/java/dev/tehcmanmax/saynudge/ui/screens/$name").readText()
            assertTrue("$name must wrap its cards in SwipeActionCard", source.contains("SwipeActionCard("))
            assertTrue("$name isArchived", source.contains("isArchived = $archived"))
            listOf(
                "Icons.Rounded.DeleteForever",
                "Icons.Rounded.DeleteOutline",
                "Icons.Rounded.Restore",
                "Text(\"Restore\"",
                "Text(\"Delete Forever\"",
                "label = CAPTURE_ARCHIVE_ACTION_LABEL"
            ).forEach { button ->
                assertFalse("$name still has a per-card button: $button", source.contains(button))
            }
        }
    }

    private fun sourceFile(relative: String): File =
        listOf(File(relative), File("app", relative)).first { it.isFile }
}
