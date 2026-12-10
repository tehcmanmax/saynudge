package dev.tehcmanmax.saynudge.ui

import dev.tehcmanmax.saynudge.domain.AppThemePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LauncherIconSwitcherTest {

    private fun projectFile(path: String): File =
        listOf(File(path), File("app/$path")).first { it.exists() }

    @Test
    fun everyThemeHasItsOwnLauncherAlias() {
        val aliases = AppThemePreset.entries.map(LauncherIconSwitcher::aliasFor)
        assertEquals(AppThemePreset.entries.size, aliases.toSet().size)
        assertEquals(LauncherIconSwitcher.DEFAULT_ALIAS, LauncherIconSwitcher.aliasFor(AppThemePreset.AMETHYST))
    }

    @Test
    fun manifestDeclaresEveryAliasWithOnlyTheDefaultEnabled() {
        val manifest = projectFile("src/main/AndroidManifest.xml").readText()
        LauncherIconSwitcher.allAliases.forEach { alias ->
            val shortName = alias.removePrefix("dev.tehcmanmax.saynudge")
            val block = Regex("""<activity-alias[^>]*android:name="${Regex.escape(shortName)}"[^>]*>""")
                .find(manifest)?.value
            assertTrue("Missing alias $shortName in manifest", block != null)
            val expectedEnabled = alias == LauncherIconSwitcher.DEFAULT_ALIAS
            assertTrue("$shortName enabled flag", block!!.contains("""android:enabled="$expectedEnabled""""))
            assertTrue("$shortName must target HomeActivity", block.contains("""android:targetActivity=".ui.HomeActivity""""))
        }
    }

    @Test
    fun switchingThemeEnablesNewAliasAndDisablesOldOne() {
        val enabledNow = setOf(LauncherIconSwitcher.DEFAULT_ALIAS)
        val changes = LauncherIconSwitcher.plannedChanges(AppThemePreset.EMERALD_NOIR) { it in enabledNow }
        assertEquals(
            setOf(
                LauncherIconSwitcher.aliasFor(AppThemePreset.EMERALD_NOIR) to true,
                LauncherIconSwitcher.DEFAULT_ALIAS to false
            ),
            changes.toSet()
        )
    }

    @Test
    fun noChangesWhenIconAlreadyMatchesTheme() {
        val target = LauncherIconSwitcher.aliasFor(AppThemePreset.OLED_MONO)
        val changes = LauncherIconSwitcher.plannedChanges(AppThemePreset.OLED_MONO) { it == target }
        assertTrue(changes.isEmpty())
    }
}
