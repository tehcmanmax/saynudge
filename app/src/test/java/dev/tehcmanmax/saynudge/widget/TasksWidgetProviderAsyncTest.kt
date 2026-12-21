package dev.tehcmanmax.saynudge.widget

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class TasksWidgetProviderAsyncTest {

    @Test
    fun runAsyncUpdateFinishesOnlyAfterUpdateCompletes() = runTest {
        val provider = TasksWidgetProvider()
        val gate = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        var finished = false

        provider.runAsyncUpdate(
            scope = this,
            onFinish = {
                finished = true
                events += "finish"
            }
        ) {
            events += "update_start"
            gate.await()
            events += "update_end"
        }

        testScheduler.runCurrent()
        assertEquals(listOf("update_start"), events)
        assertFalse("PendingResult must not finish while update is still suspended", finished)

        gate.complete(Unit)
        testScheduler.advanceUntilIdle()

        assertTrue("PendingResult must finish after update completes", finished)
        assertEquals(listOf("update_start", "update_end", "finish"), events)
    }

    @Test
    fun runAsyncUpdateFinishesInFinallyWhenUpdateThrows() = runTest {
        val provider = TasksWidgetProvider()
        var finished = false
        val errors = mutableListOf<Throwable>()
        val scope = CoroutineScope(
            StandardTestDispatcher(testScheduler) + SupervisorJob() + CoroutineExceptionHandler { _, throwable ->
                errors += throwable
            }
        )

        provider.runAsyncUpdate(
            scope = scope,
            onFinish = { finished = true }
        ) {
            throw IllegalStateException("Simulated widget update failure")
        }

        testScheduler.advanceUntilIdle()

        assertTrue("PendingResult must still finish when update throws", finished)
        assertEquals(1, errors.size)
        assertEquals("Simulated widget update failure", errors.single().message)
    }

    @Test
    fun broadcastEntryPointsUseGoAsyncAndFinishInFinally() {
        val source = sourceFile("src/main/java/dev/tehcmanmax/saynudge/widget/TasksWidgetProvider.kt").readText()

        val onUpdateBody = source.substringAfter("override fun onUpdate(")
            .substringBefore("override fun onAppWidgetOptionsChanged(")
        val onOptionsChangedBody = source.substringAfter("override fun onAppWidgetOptionsChanged(")
        val runAsyncBody = source.substringAfter("internal fun runAsyncUpdate(")
            .substringBefore("override fun onUpdate(")

        assertTrue("onUpdate must acquire goAsync()", onUpdateBody.contains("val pending = goAsync()"))
        assertTrue("onUpdate must finish pending result", onUpdateBody.contains("pending?.finish()"))
        assertTrue("onUpdate must call updateAll", onUpdateBody.contains("updateAll(appContext)"))

        assertTrue(
            "onAppWidgetOptionsChanged must acquire goAsync()",
            onOptionsChangedBody.contains("val pending = goAsync()")
        )
        assertTrue(
            "onAppWidgetOptionsChanged must finish pending result",
            onOptionsChangedBody.contains("pending?.finish()")
        )
        assertTrue(
            "onAppWidgetOptionsChanged must call updateAll",
            onOptionsChangedBody.contains("updateAll(appContext)")
        )

        assertTrue("runAsyncUpdate must call onFinish() in finally", runAsyncBody.contains("finally"))
        assertTrue("runAsyncUpdate must invoke onFinish()", runAsyncBody.contains("onFinish()"))
    }

    private fun sourceFile(relative: String): File {
        val file = listOf(File(relative), File("app", relative)).firstOrNull { it.isFile }
        assertTrue("Could not locate $relative from ${File("").absolutePath}", file != null)
        return file!!
    }
}
