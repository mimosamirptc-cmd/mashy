package com.mashy.walkers.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp

/**
 * Mashy brand green. Kept for existing call sites; new code should
 * read LocalMashyColors.current.primary (light/dark aware).
 */
val MashyGreen = Color(0xFF047857)
val MashyGreenDark = Color(0xFF047857)
val MashyGreenLight = Color(0xFF34D399)

private fun lightScheme(c: MashyColors) = lightColorScheme(
    primary = c.primary,
    onPrimary = c.onPrimary,
    primaryContainer = c.primaryContainer,
    onPrimaryContainer = c.onPrimaryContainer,
    secondary = c.metricDistance,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF0C4A6E),
    tertiary = c.metricCalories,
    tertiaryContainer = Color(0xFFFEF3C7),
    onTertiaryContainer = Color(0xFF78350F),
    background = c.background,
    onBackground = c.onSurface,
    surface = c.surface,
    onSurface = c.onSurface,
    surfaceVariant = c.surfaceContainer,
    onSurfaceVariant = c.onSurfaceVariant,
    surfaceContainer = c.surfaceContainer,
    surfaceContainerHigh = c.surfaceContainerHigh,
    surfaceContainerLow = c.surface,
    surfaceContainerLowest = c.surface,
    surfaceContainerHighest = c.surfaceContainerHigh,
    error = c.error,
    onError = c.onError,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
    inverseSurface = c.onSurface,
    inverseOnSurface = c.background,
    inversePrimary = MashyDarkColors.primary,
    surfaceDim = c.surfaceContainer,
    surfaceBright = c.surface,
    outline = c.onSurfaceVariant,
    outlineVariant = c.outlineVariant
)

private fun darkScheme(c: MashyColors) = darkColorScheme(
    primary = c.primary,
    onPrimary = c.onPrimary,
    primaryContainer = c.primaryContainer,
    onPrimaryContainer = c.onPrimaryContainer,
    secondary = c.metricDistance,
    onSecondary = Color(0xFF082F49),
    secondaryContainer = Color(0xFF0C4A6E),
    onSecondaryContainer = Color(0xFFE0F2FE),
    tertiary = c.metricCalories,
    tertiaryContainer = Color(0xFF3B2A0B),
    onTertiaryContainer = Color(0xFFFDE68A),
    background = c.background,
    onBackground = c.onSurface,
    surface = c.surface,
    onSurface = c.onSurface,
    surfaceVariant = c.surfaceContainer,
    onSurfaceVariant = c.onSurfaceVariant,
    surfaceContainer = c.surfaceContainer,
    surfaceContainerHigh = c.surfaceContainerHigh,
    surfaceContainerLow = c.surface,
    surfaceContainerLowest = c.background,
    surfaceContainerHighest = c.surfaceContainerHigh,
    error = c.error,
    onError = c.onError,
    errorContainer = Color(0xFF450A0A),
    onErrorContainer = Color(0xFFFECACA),
    inverseSurface = c.onSurface,
    inverseOnSurface = c.background,
    inversePrimary = MashyLightColors.primary,
    surfaceDim = c.background,
    surfaceBright = c.surfaceContainerHigh,
    outline = c.onSurfaceVariant,
    outlineVariant = c.outlineVariant
)

/** Cards 20, buttons/inputs 14, chips fully rounded (section 4). */
private val MashyShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(MashyRadius.button),
    medium = RoundedCornerShape(MashyRadius.card),
    large = RoundedCornerShape(MashyRadius.card),
    extraLarge = RoundedCornerShape(MashyRadius.sheetTop)
)

/**
 * Mashy Material 3 theme (R1 "Calm Emerald"). Follows the system
 * dark/light setting; typography switches Plex Sans Arabic / Plex
 * Sans by UI language. Tonal elevation only.
 */
@Composable
fun MashyTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colors = if (darkTheme) MashyDarkColors else MashyLightColors
    val arabic = LocalConfiguration.current.locales[0].language == "ar"
    CompositionLocalProvider(
        LocalMashyColors provides colors,
        LocalMashyDarkTheme provides darkTheme
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) darkScheme(colors) else lightScheme(colors),
            typography = mashyTypography(arabic),
            shapes = MashyShapes,
            content = content
        )
    }
}
