package com.mashy.walkers.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Mashy brand green. */
val MashyGreen = Color(0xFF22C55E)
val MashyGreenDark = Color(0xFF16A34A)
val MashyGreenLight = Color(0xFF86EFAC)

private val LightColors = lightColorScheme(
    primary = MashyGreenDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCFCE7),
    onPrimaryContainer = Color(0xFF14532D),
    secondary = Color(0xFF0EA5E9),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF0C4A6E),
    tertiary = Color(0xFFF59E0B),
    background = Color(0xFFF8FAF8),
    onBackground = Color(0xFF111827),
    surface = Color.White,
    onSurface = Color(0xFF111827),
    surfaceVariant = Color(0xFFF1F5F1),
    onSurfaceVariant = Color(0xFF4B5563),
    error = Color(0xFFDC2626),
    onError = Color.White,
    outline = Color(0xFFD1D5DB)
)

private val DarkColors = darkColorScheme(
    primary = MashyGreen,
    onPrimary = Color(0xFF052E16),
    primaryContainer = Color(0xFF14532D),
    onPrimaryContainer = Color(0xFFDCFCE7),
    secondary = Color(0xFF38BDF8),
    onSecondary = Color(0xFF082F49),
    secondaryContainer = Color(0xFF0C4A6E),
    onSecondaryContainer = Color(0xFFE0F2FE),
    tertiary = Color(0xFFFBBF24),
    background = Color(0xFF0F1410),
    onBackground = Color(0xFFF3F4F6),
    surface = Color(0xFF1A211A),
    onSurface = Color(0xFFF3F4F6),
    surfaceVariant = Color(0xFF243026),
    onSurfaceVariant = Color(0xFF9CA3AF),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    outline = Color(0xFF374151)
)

/** Mashy Material 3 theme. Follows the system dark/light setting. */
@Composable
fun MashyTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
