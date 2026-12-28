package com.rufusx.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Bảng màu Cinematic Obsidian + Emerald-Cyan đồng bộ giữa Linux và Android (WCAG AA >= 4.5:1)
object RufusXColors {
    val DarkBackground = Color(0xFF090E1A)
    val DarkSurface = Color(0xFF111A2E)
    val DarkSurfaceVariant = Color(0xFF1B2740)
    val DarkBorder = Color(0xFF334155)
    val DarkForeground = Color(0xFFF8FAFC)
    val DarkMutedText = Color(0xFF94A3B8)
    val AccentEmerald = Color(0xFF10B981)
    val AccentBright = Color(0xFF34D399)
    val OnAccent = Color(0xFF04130D)
    val DestructiveRed = Color(0xFFEF4444)
    val WarningAmber = Color(0xFFF59E0B)
    val InfoBlue = Color(0xFF38BDF8)
    val InfoCyan = Color(0xFF06B6D4)

    val LightBackground = Color(0xFFF4F7FB)
    val LightSurface = Color(0xFFFFFFFF)
    val LightSurfaceVariant = Color(0xFFE2E8F0)
    val LightBorder = Color(0xFFCBD5E1)
    val LightForeground = Color(0xFF0F172A)
    val LightMutedText = Color(0xFF475569)
    val LightAccent = Color(0xFF059669)
    val LightDestructiveRed = Color(0xFFDC2626)
}

private val DarkPalette = darkColorScheme(
    primary = RufusXColors.AccentBright,
    onPrimary = RufusXColors.OnAccent,
    primaryContainer = Color(0xFF064E3B),
    onPrimaryContainer = Color(0xFFD1FAE5),
    secondary = RufusXColors.InfoBlue,
    onSecondary = Color(0xFF090E1A),
    secondaryContainer = Color(0xFF16253E),
    onSecondaryContainer = Color(0xFFE0F2FE),
    tertiary = RufusXColors.WarningAmber,
    onTertiary = Color(0xFF1C1917),
    background = RufusXColors.DarkBackground,
    onBackground = RufusXColors.DarkForeground,
    surface = RufusXColors.DarkSurface,
    onSurface = RufusXColors.DarkForeground,
    surfaceVariant = RufusXColors.DarkSurfaceVariant,
    onSurfaceVariant = RufusXColors.DarkMutedText,
    outline = RufusXColors.DarkBorder,
    error = RufusXColors.DestructiveRed,
    onError = Color.White,
    errorContainer = Color(0xFF450A0A),
    onErrorContainer = Color(0xFFFECACA)
)

private val LightPalette = lightColorScheme(
    primary = RufusXColors.LightAccent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD1FAE5),
    onPrimaryContainer = Color(0xFF064E3B),
    secondary = Color(0xFF0369A1),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF0C4A6E),
    tertiary = Color(0xFFB45309),
    onTertiary = Color.White,
    background = RufusXColors.LightBackground,
    onBackground = RufusXColors.LightForeground,
    surface = RufusXColors.LightSurface,
    onSurface = RufusXColors.LightForeground,
    surfaceVariant = RufusXColors.LightSurfaceVariant,
    onSurfaceVariant = RufusXColors.LightMutedText,
    outline = RufusXColors.LightBorder,
    error = RufusXColors.LightDestructiveRed,
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

private val RufusXTypography = Typography(
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun RufusXTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkPalette else LightPalette,
        typography = RufusXTypography,
        content = content
    )
}
