package dev.tehcmanmax.saynudge.ui.screens

import dev.tehcmanmax.saynudge.domain.AiProviderType
import dev.tehcmanmax.saynudge.domain.AppSettings
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsLayoutAndDefaultEngineTest {

    @Test
    fun onDeviceEngineIsTheDefaultAndListedFirst() {
        assertEquals(AiProviderType.OFFLINE_ONLY, AiProviderType.DEFAULT)
        assertEquals(AiProviderType.OFFLINE_ONLY, AiProviderType.entries.first())
        assertEquals(AiProviderType.OFFLINE_ONLY, AppSettings().aiProvider)
        assertTrue(AiProviderType.OFFLINE_ONLY.displayName.contains("Default"))
        assertFalse(AiProviderType.entries.any { it.displayName.contains("Recommended") })
    }

    @Test
    fun freshInstallResolvesToOnDevice() {
        assertEquals(AiProviderType.OFFLINE_ONLY, AiProviderType.resolveStored(null, hasGroqKey = false))
    }

    @Test
    fun anExplicitChoiceAlwaysWins() {
        AiProviderType.entries.forEach { provider ->
            assertEquals(provider, AiProviderType.resolveStored(provider.name, hasGroqKey = true))
            assertEquals(provider, AiProviderType.resolveStored(provider.name, hasGroqKey = false))
        }
    }

    @Test
    fun existingGroqSetupFromTheOldImplicitDefaultIsKept() {
        assertEquals(AiProviderType.GROQ_FREE, AiProviderType.resolveStored(null, hasGroqKey = true))
        assertEquals(AiProviderType.GROQ_FREE, AiProviderType.resolveStored("REMOVED_ENGINE", hasGroqKey = true))
        assertEquals(AiProviderType.OFFLINE_ONLY, AiProviderType.resolveStored("REMOVED_ENGINE", hasGroqKey = false))
    }

    @Test
    fun settingsSectionsAreSortedByImportance() {
        val keys = Regex("""item\(key = "([a-z_]+)"\)""")
            .findAll(settingsSource())
            .map { it.groupValues[1] }
            .toList()
        assertEquals(
            listOf(
                "header",
                "volume_trigger",
                "reminder_delivery",
                "ai_provider",
                "offline_models",
                "auto_stop_silence",
                "connection",
                "calendar_sync",
                "theme",
                "reset_time",
                "privacy_audit",
                "author_credit",
                "bottom_spacer"
            ),
            keys
        )
    }

    @Test
    fun everySettingsSectionIsACompactCollapsibleCard() {
        val source = settingsSource()
        assertFalse("Plain always-open SectionCard is gone", Regex("""\bSectionCard\(""").containsMatchIn(source))
        assertEquals(10, Regex("""ExpandableSectionCard\(\s*title = """).findAll(source).count())
        assertFalse("Cards never auto-expand and push the list off screen", source.contains("initiallyExpanded"))
    }

    @Test
    fun captureArchiveActionNeverEllipsizes() {
        assertFalse(CAPTURE_ARCHIVE_ACTION_SHRINKABLE)
    }

    private fun settingsSource(): String {
        val relative = "src/main/java/dev/tehcmanmax/saynudge/ui/screens/SettingsScreen.kt"
        return listOf(File(relative), File("app", relative)).first { it.isFile }.readText()
    }
}
