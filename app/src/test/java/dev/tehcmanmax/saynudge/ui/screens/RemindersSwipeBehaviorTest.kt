package dev.tehcmanmax.saynudge.ui.screens

import androidx.compose.material3.SwipeToDismissBoxValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemindersSwipeBehaviorTest {

    @Test
    fun confirmsOnlyRightToLeftSwipeToFinish() {
        assertTrue(isSwipeToFinishValue(SwipeToDismissBoxValue.EndToStart))
        assertFalse(isSwipeToFinishValue(SwipeToDismissBoxValue.StartToEnd))
        assertFalse(isSwipeToFinishValue(SwipeToDismissBoxValue.Settled))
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
}
