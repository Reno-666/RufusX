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

// Bảng màu token hóa theo design-system/rufusx/MASTER.md (đạt độ tương phản WCAG AA >= 4.5:1)
object RufusXColors {
    val DarkBackground = Color(0xFF0F172A)
    val DarkSurface = Color(0xFF1B2336)
    val DarkSurfaceVariant = Color(0xFF272F42)
    val DarkBorder = Color(0xFF475569)
    val DarkForeground = Color(0xFFF8FAFC)
    val DarkMutedText = Color(0xFF94A3B8)
    val AccentGreen = Color(0xFF22C55E)
    val OnAccentGreen = Color(0xFF0F172A)
    val DestructiveRed = Color(0xFFEF4444)
    val WarningAmber = Color(0xFFF59E0B)
    val InfoCyan = Color(0xFF38BDF8)

    val LightBackground = Color(0xFFF8FAFC)
    val LightSurface = Color(0xFFFFFFFF)
    val LightSurfaceVariant = Color(0xFFE2E8F0)
    val LightBorder = Color(0xFFCBD5E1)
    val LightForeground = Color(0xFF0F172A)
    val LightMutedText = Color(0xFF475569)
    val LightAccentGreen = Color(0xFF15803D)
    val LightDestructiveRed = Color(0xFFDC2626)
}

private val DarkPalette = darkColorScheme(
    primary = RufusXColors.AccentGreen,
    onPrimary = RufusXColors.OnAccentGreen,
    primaryContainer = Color(0xFF14532D),
    onPrimaryContainer = Color(0xFFDCFCE7),
    secondary = Color(0xFF38BDF8),
    onSecondary = Color(0xFF0F172A),
    secondaryContainer = Color(0xFF1E293B),
    onSecondaryContainer = Color(0xFFE0F2FE),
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
    primary = RufusXColors.LightAccentGreen,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCFCE7),
    onPrimaryContainer = Color(0xFF14532D),
    secondary = Color(0xFF0369A1),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF0C4A6E),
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
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Normal),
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
