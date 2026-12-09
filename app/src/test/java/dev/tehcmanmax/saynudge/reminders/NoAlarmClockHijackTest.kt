package dev.tehcmanmax.saynudge.reminders

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Regression guard: scheduling reminders with AlarmManager.setAlarmClock makes Android treat
 * Saynudge as the user's next alarm clock, so tapping the alarm in Quick Settings / the lock
 * screen opened Saynudge instead of the Clock app. Reminders must use plain exact alarms.
 */
class NoAlarmClockHijackTest {

    @Test
    fun mainSourcesNeverRegisterAnAlarmClock() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).firstOrNull { it.isDirectory }
        assertTrue("Could not locate src/main/java from ${File("").absolutePath}", root != null)

        val offenders = root!!.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .filter { file ->
                file.readLines()
                    .map { it.trim() }
                    .filterNot { it.startsWith("*") || it.startsWith("//") || it.startsWith("/*") }
                    .any { it.contains("setAlarmClock(") || it.contains("AlarmClockInfo(") }
            }
            .map { it.relativeTo(root).path }
            .toList()

        assertTrue("setAlarmClock hijacks the system Clock shortcut; found in: $offenders", offenders.isEmpty())
    }

    @Test
    fun reminderSchedulerUsesExactAllowWhileIdleAlarms() {
        val scheduler = listOf(
            File("src/main/java/dev/tehcmanmax/saynudge/reminders/ReminderScheduler.kt"),
            File("app/src/main/java/dev/tehcmanmax/saynudge/reminders/ReminderScheduler.kt")
        ).first { it.isFile }.readText()

        assertTrue(scheduler.contains("setExactAndAllowWhileIdle("))
    }
}
