package dev.tehcmanmax.saynudge.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object SaynudgeColors {
    val Background = Color(0xFF090D14)
    val Surface = Color(0xFF111826)
    val SurfaceVariant = Color(0xFF192334)
    val Border = Color(0xFF263449)
    val Amber = Color(0xFFF59E0B)
    val AmberSoft = Color(0xFF2C210E)
    val Sky = Color(0xFF38BDF8)
    val Emerald = Color(0xFF10B981)
    val Rose = Color(0xFFF43F5E)
    val TextPrimary = Color(0xFFF8FAFC)
    val TextSecondary = Color(0xFF94A3B8)
}

private val SaynudgeDarkScheme = darkColorScheme(
    primary = SaynudgeColors.Amber,
    onPrimary = Color(0xFF161005),
    primaryContainer = SaynudgeColors.AmberSoft,
    onPrimaryContainer = Color(0xFFFDE68A),
    secondary = SaynudgeColors.Sky,
    onSecondary = Color(0xFF041A24),
    tertiary = SaynudgeColors.Emerald,
    background = SaynudgeColors.Background,
    onBackground = SaynudgeColors.TextPrimary,
    surface = SaynudgeColors.Surface,
    onSurface = SaynudgeColors.TextPrimary,
    surfaceVariant = SaynudgeColors.SurfaceVariant,
    onSurfaceVariant = SaynudgeColors.TextSecondary,
    outline = SaynudgeColors.Border,
    error = SaynudgeColors.Rose,
    onError = Color.White
)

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
fun SaynudgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SaynudgeDarkScheme,
        typography = SaynudgeTypography,
        content = content
    )
}
