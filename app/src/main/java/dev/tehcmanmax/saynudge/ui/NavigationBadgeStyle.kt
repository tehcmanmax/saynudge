package dev.tehcmanmax.saynudge.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import dev.tehcmanmax.saynudge.ui.theme.SaynudgePalette

/**
 * High-contrast theme-accent badge styling for bottom-navigation item counts
 * (Reminders & Archive). Never uses [SaynudgePalette.danger].
 */
@Immutable
data class NavBadgeStyle(
    val containerColor: Color,
    val contentColor: Color,
    val borderColor: Color
)

/**
 * Computes theme-consistent high-contrast badge colors with a crisp cutout ring
 * that separates the badge cleanly from both selected indicator pills and unselected icons.
 */
fun navBadgeStyle(palette: SaynudgePalette, isSelected: Boolean): NavBadgeStyle =
    NavBadgeStyle(
        containerColor = palette.accent,
        contentColor = palette.onAccent,
        borderColor = if (isSelected) palette.background else palette.surface
    )
