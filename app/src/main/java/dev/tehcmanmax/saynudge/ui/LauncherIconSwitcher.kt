package dev.tehcmanmax.saynudge.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import dev.tehcmanmax.saynudge.domain.AppThemePreset

/**
 * Switches the home-screen app icon to match the chosen theme by enabling exactly one of the
 * themed launcher `activity-alias` entries in the manifest (all target [HomeActivity]).
 */
object LauncherIconSwitcher {

    /** Amethyst keeps the original `.ui.MainActivity` name so existing home-screen icons survive. */
    internal const val DEFAULT_ALIAS = "dev.tehcmanmax.saynudge.ui.MainActivity"

    internal fun aliasFor(preset: AppThemePreset): String = when (preset) {
        AppThemePreset.AMETHYST -> DEFAULT_ALIAS
        AppThemePreset.MIDNIGHT_INDIGO -> "dev.tehcmanmax.saynudge.ui.LauncherIndigo"
        AppThemePreset.EMERALD_NOIR -> "dev.tehcmanmax.saynudge.ui.LauncherEmerald"
        AppThemePreset.CRIMSON_VELVET -> "dev.tehcmanmax.saynudge.ui.LauncherCrimson"
        AppThemePreset.OLED_MONO -> "dev.tehcmanmax.saynudge.ui.LauncherMono"
        AppThemePreset.DAYLIGHT_LAVENDER -> "dev.tehcmanmax.saynudge.ui.LauncherDaylight"
        AppThemePreset.OCEAN_DEPTHS -> "dev.tehcmanmax.saynudge.ui.LauncherOcean"
        AppThemePreset.SUNSET_EMBER -> "dev.tehcmanmax.saynudge.ui.LauncherEmber"
        AppThemePreset.CYBER_LIME -> "dev.tehcmanmax.saynudge.ui.LauncherLime"
        AppThemePreset.ARCTIC_DAY -> "dev.tehcmanmax.saynudge.ui.LauncherArctic"
        AppThemePreset.SAKURA_BLUSH -> "dev.tehcmanmax.saynudge.ui.LauncherSakura"
        AppThemePreset.MINT_BREEZE -> "dev.tehcmanmax.saynudge.ui.LauncherMint"
    }

    internal val allAliases: List<String> = AppThemePreset.entries.map(::aliasFor).distinct()

    /**
     * Returns the component state changes needed so that only [preset]'s alias is enabled,
     * given each alias's current effective enabled state. Empty when nothing needs to change.
     */
    internal fun plannedChanges(
        preset: AppThemePreset,
        isEnabledNow: (String) -> Boolean
    ): List<Pair<String, Boolean>> {
        val target = aliasFor(preset)
        return allAliases.mapNotNull { alias ->
            val shouldBeEnabled = alias == target
            if (isEnabledNow(alias) == shouldBeEnabled) null else alias to shouldBeEnabled
        }
    }

    /**
     * Applies the icon for [preset]. Enables the new alias before disabling the old one so the
     * app never ends up without a launcher entry. Call while the app is leaving the foreground:
     * disabling the alias a running task was launched from can close that task.
     */
    fun apply(context: Context, preset: AppThemePreset) {
        val pm = context.packageManager
        val pkg = context.packageName
        val changes = plannedChanges(preset) { alias -> isEnabled(pm, ComponentName(pkg, alias)) }
            .sortedByDescending { it.second }
        changes.forEach { (alias, enable) ->
            runCatching {
                pm.setComponentEnabledSetting(
                    ComponentName(pkg, alias),
                    if (enable) {
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    } else {
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    },
                    PackageManager.DONT_KILL_APP
                )
            }
        }
    }

    private fun isEnabled(pm: PackageManager, component: ComponentName): Boolean =
        when (pm.getComponentEnabledSetting(component)) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> component.className == DEFAULT_ALIAS
            else -> false
        }
}
