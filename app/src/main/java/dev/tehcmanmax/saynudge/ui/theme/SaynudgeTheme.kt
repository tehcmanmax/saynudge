package dev.tehcmanmax.saynudge.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.tehcmanmax.saynudge.domain.AppThemePreset

@Immutable
data class SaynudgePalette(
    val background: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val border: Color,
    val accent: Color,
    val accentGlow: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val secondary: Color,
    val success: Color,
    val danger: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val isLight: Boolean = false
)

private val PALETTES: Map<AppThemePreset, SaynudgePalette> = AppThemePreset.entries.associateWith { preset ->
    when (preset) {
        AppThemePreset.AMETHYST -> SaynudgePalette(
            background = Color(0xFF0B0814),
            surface = Color(0xFF141024),
            surfaceVariant = Color(0xFF1E1736),
            border = Color(0xFF2F254E),
            accent = Color(0xFFA855F7),
            accentGlow = Color(0xFFD946EF),
            accentSoft = Color(0xFF2B1B4D),
            onAccent = Color(0xFFFFFFFF),
            secondary = Color(0xFF818CF8),
            success = Color(0xFF10B981),
            danger = Color(0xFFF43F5E),
            textPrimary = Color(0xFFF8F7FC),
            textSecondary = Color(0xFFA39CB8)
        )

        AppThemePreset.MIDNIGHT_INDIGO -> SaynudgePalette(
            background = Color(0xFF070B16),
            surface = Color(0xFF101729),
            surfaceVariant = Color(0xFF19233D),
            border = Color(0xFF273557),
            accent = Color(0xFF6366F1),
            accentGlow = Color(0xFF818CF8),
            accentSoft = Color(0xFF1C214A),
            onAccent = Color(0xFFFFFFFF),
            secondary = Color(0xFF22D3EE),
            success = Color(0xFF10B981),
            danger = Color(0xFFF43F5E),
            textPrimary = Color(0xFFF8FAFC),
            textSecondary = Color(0xFF94A3B8)
        )

        AppThemePreset.EMERALD_NOIR -> SaynudgePalette(
            background = Color(0xFF06110E),
            surface = Color(0xFF0D1D18),
            surfaceVariant = Color(0xFF142B24),
            border = Color(0xFF1F4036),
            accent = Color(0xFF10B981),
            accentGlow = Color(0xFF34D399),
            accentSoft = Color(0xFF0E2F24),
            onAccent = Color(0xFF03140E),
            secondary = Color(0xFF2DD4BF),
            success = Color(0xFF34D399),
            danger = Color(0xFFF43F5E),
            textPrimary = Color(0xFFF0FDF8),
            textSecondary = Color(0xFF8EB8A8)
        )

        AppThemePreset.CRIMSON_VELVET -> SaynudgePalette(
            background = Color(0xFF130811),
            surface = Color(0xFF20101D),
            surfaceVariant = Color(0xFF2E172A),
            border = Color(0xFF472441),
            accent = Color(0xFFEC4899),
            accentGlow = Color(0xFFF472B6),
            accentSoft = Color(0xFF3F1630),
            onAccent = Color(0xFFFFFFFF),
            secondary = Color(0xFFC084FC),
            success = Color(0xFF10B981),
            danger = Color(0xFFFB7185),
            textPrimary = Color(0xFFFDF2F8),
            textSecondary = Color(0xFFC4A1B6)
        )

        AppThemePreset.OLED_MONO -> SaynudgePalette(
            background = Color(0xFF000000),
            surface = Color(0xFF101114),
            surfaceVariant = Color(0xFF1A1C22),
            border = Color(0xFF2C303A),
            accent = Color(0xFFE2E8F0),
            accentGlow = Color(0xFFFFFFFF),
            accentSoft = Color(0xFF232730),
            onAccent = Color(0xFF090A0D),
            secondary = Color(0xFF94A3B8),
            success = Color(0xFF10B981),
            danger = Color(0xFFF43F5E),
            textPrimary = Color(0xFFF8FAFC),
            textSecondary = Color(0xFF94A3B8)
        )

        AppThemePreset.DAYLIGHT_LAVENDER -> SaynudgePalette(
            background = Color(0xFFF7F5FC),
            surface = Color(0xFFFFFFFF),
            surfaceVariant = Color(0xFFEDE8F8),
            border = Color(0xFFD8CEEE),
            accent = Color(0xFF7C3AED),
            accentGlow = Color(0xFFA855F7),
            accentSoft = Color(0xFFEDE9FE),
            onAccent = Color(0xFFFFFFFF),
            secondary = Color(0xFF4F46E5),
            success = Color(0xFF059669),
            danger = Color(0xFFE11D48),
            textPrimary = Color(0xFF171128),
            textSecondary = Color(0xFF5D5475),
            isLight = true
        )

        AppThemePreset.OCEAN_DEPTHS -> SaynudgePalette(
            background = Color(0xFF04121A),
            surface = Color(0xFF0A1D28),
            surfaceVariant = Color(0xFF102B3A),
            border = Color(0xFF1B4055),
            accent = Color(0xFF06B6D4),
            accentGlow = Color(0xFF22D3EE),
            accentSoft = Color(0xFF0B3040),
            onAccent = Color(0xFF021014),
            secondary = Color(0xFF38BDF8),
            success = Color(0xFF10B981),
            danger = Color(0xFFF43F5E),
            textPrimary = Color(0xFFF0FBFF),
            textSecondary = Color(0xFF8FB3C4)
        )

        AppThemePreset.SUNSET_EMBER -> SaynudgePalette(
            background = Color(0xFF140C07),
            surface = Color(0xFF1F140D),
            surfaceVariant = Color(0xFF2C1D13),
            border = Color(0xFF4A311F),
            accent = Color(0xFFF97316),
            accentGlow = Color(0xFFFB923C),
            accentSoft = Color(0xFF3D200C),
            onAccent = Color(0xFF1A0A02),
            secondary = Color(0xFFFBBF24),
            success = Color(0xFF10B981),
            danger = Color(0xFFF43F5E),
            textPrimary = Color(0xFFFFF7ED),
            textSecondary = Color(0xFFC2A48E)
        )

        AppThemePreset.CYBER_LIME -> SaynudgePalette(
            background = Color(0xFF0A0C08),
            surface = Color(0xFF13170F),
            surfaceVariant = Color(0xFF1C2216),
            border = Color(0xFF2F3824),
            accent = Color(0xFFA3E635),
            accentGlow = Color(0xFFBEF264),
            accentSoft = Color(0xFF25310F),
            onAccent = Color(0xFF0F1504),
            secondary = Color(0xFF4ADE80),
            success = Color(0xFF22C55E),
            danger = Color(0xFFF43F5E),
            textPrimary = Color(0xFFF7FEE7),
            textSecondary = Color(0xFFA3B08F)
        )

        AppThemePreset.ARCTIC_DAY -> SaynudgePalette(
            background = Color(0xFFF4F8FC),
            surface = Color(0xFFFFFFFF),
            surfaceVariant = Color(0xFFE6EFF8),
            border = Color(0xFFCBDCEC),
            accent = Color(0xFF0369A1),
            accentGlow = Color(0xFF0284C7),
            accentSoft = Color(0xFFE0F2FE),
            onAccent = Color(0xFFFFFFFF),
            secondary = Color(0xFF4F46E5),
            success = Color(0xFF059669),
            danger = Color(0xFFE11D48),
            textPrimary = Color(0xFF0B1A2A),
            textSecondary = Color(0xFF4F6478),
            isLight = true
        )

        AppThemePreset.SAKURA_BLUSH -> SaynudgePalette(
            background = Color(0xFFFDF6F8),
            surface = Color(0xFFFFFFFF),
            surfaceVariant = Color(0xFFF8E8EE),
            border = Color(0xFFEDCFDB),
            accent = Color(0xFFBE185D),
            accentGlow = Color(0xFFDB2777),
            accentSoft = Color(0xFFFCE7F3),
            onAccent = Color(0xFFFFFFFF),
            secondary = Color(0xFF9333EA),
            success = Color(0xFF059669),
            danger = Color(0xFFDC2626),
            textPrimary = Color(0xFF2A0F1C),
            textSecondary = Color(0xFF74566A),
            isLight = true
        )

        AppThemePreset.MINT_BREEZE -> SaynudgePalette(
            background = Color(0xFFF3FAF8),
            surface = Color(0xFFFFFFFF),
            surfaceVariant = Color(0xFFE3F3EF),
            border = Color(0xFFC6E4DC),
            accent = Color(0xFF0F766E),
            accentGlow = Color(0xFF14B8A6),
            accentSoft = Color(0xFFCCFBF1),
            onAccent = Color(0xFFFFFFFF),
            secondary = Color(0xFF0369A1),
            success = Color(0xFF15803D),
            danger = Color(0xFFE11D48),
            textPrimary = Color(0xFF0B201C),
            textSecondary = Color(0xFF4D6B64),
            isLight = true
        )
    }
}

fun paletteForPreset(preset: AppThemePreset): SaynudgePalette =
    PALETTES.getValue(preset)

val LocalSaynudgePalette = staticCompositionLocalOf { paletteForPreset(AppThemePreset.AMETHYST) }

object SaynudgeThemeDefaults {
    val palette: SaynudgePalette
        @Composable get() = LocalSaynudgePalette.current
}

private val SaynudgeTypography = Typography(
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.4).sp
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.3.sp
    )
)

@Composable
fun SaynudgeTheme(
    preset: AppThemePreset = AppThemePreset.AMETHYST,
    content: @Composable () -> Unit
) {
    val palette = paletteForPreset(preset)
    val colorScheme = if (palette.isLight) {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            primaryContainer = palette.accentSoft,
            onPrimaryContainer = palette.accent,
            secondary = palette.secondary,
            onSecondary = Color.White,
            tertiary = palette.success,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceVariant,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.border,
            error = palette.danger,
            onError = Color.White,
            inverseSurface = palette.surfaceVariant,
            inverseOnSurface = palette.textPrimary,
            inversePrimary = palette.accent
        )
    } else {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            primaryContainer = palette.accentSoft,
            onPrimaryContainer = palette.textPrimary,
            secondary = palette.secondary,
            onSecondary = Color.White,
            tertiary = palette.success,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.surface,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.surfaceVariant,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.border,
            error = palette.danger,
            onError = Color.White,
            inverseSurface = palette.surfaceVariant,
            inverseOnSurface = palette.textPrimary,
            inversePrimary = palette.accent
        )
    }

    CompositionLocalProvider(LocalSaynudgePalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = SaynudgeTypography,
            content = content
        )
    }
}
