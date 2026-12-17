package com.mashy.walkers.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * R1 design tokens (Claude design report section 4, "Calm Emerald").
 * Values are exact from the spec table; do not tweak without updating
 * the contrast test in test/.../ui/ContrastTest.kt.
 */
data class MashyColors(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val background: Color,
    val surface: Color,
    val surfaceContainer: Color,
    val surfaceContainerHigh: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val outlineVariant: Color,
    val error: Color,
    val onError: Color,
    val warning: Color,
    // Metric colours: one fixed colour per metric app-wide. Always pair
    // with an icon or label so meaning never depends on colour alone.
    val metricSteps: Color,
    val metricDistance: Color,
    val metricCalories: Color,
    val metricActive: Color,
    val metricSleep: Color,
    val metricWater: Color,
    val metricWeight: Color
)

val MashyLightColors = MashyColors(
    primary = Color(0xFF047857),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD1FAE5),
    onPrimaryContainer = Color(0xFF064E3B),
    background = Color(0xFFF7F8F6),
    surface = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF0F2EF),
    surfaceContainerHigh = Color(0xFFE7EAE6),
    onSurface = Color(0xFF101412),
    onSurfaceVariant = Color(0xFF5B635E),
    outlineVariant = Color(0xFFDDE2DC),
    error = Color(0xFFB91C1C),
    onError = Color(0xFFFFFFFF),
    warning = Color(0xFFB45309),
    metricSteps = Color(0xFF047857),
    metricDistance = Color(0xFF0284C7),
    metricCalories = Color(0xFFB45309),
    metricActive = Color(0xFF6D28D9),
    metricSleep = Color(0xFF4338CA),
    metricWater = Color(0xFF0E7490),
    metricWeight = Color(0xFFBE185D)
)

val MashyDarkColors = MashyColors(
    primary = Color(0xFF34D399),
    onPrimary = Color(0xFF052E21),
    primaryContainer = Color(0xFF0B3B2C),
    onPrimaryContainer = Color(0xFFA7F3D0),
    background = Color(0xFF0B0F0D),
    surface = Color(0xFF121815),
    surfaceContainer = Color(0xFF18201C),
    surfaceContainerHigh = Color(0xFF1F2924),
    onSurface = Color(0xFFE8EDEA),
    onSurfaceVariant = Color(0xFFA3ADA7),
    outlineVariant = Color(0xFF2A332E),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    warning = Color(0xFFFBBF24),
    metricSteps = Color(0xFF34D399),
    metricDistance = Color(0xFF38BDF8),
    metricCalories = Color(0xFFF59E0B),
    metricActive = Color(0xFFA78BFA),
    metricSleep = Color(0xFF818CF8),
    metricWater = Color(0xFF22D3EE),
    metricWeight = Color(0xFFF472B6)
)

/** Provided by MashyTheme next to MaterialTheme.colorScheme. */
val LocalMashyColors = staticCompositionLocalOf { MashyLightColors }

/** The app's resolved dark/light choice (in-app setting, not just
 * the system), provided by MashyTheme. Maps read this so their
 * style follows the app theme everywhere. */
val LocalMashyDarkTheme = staticCompositionLocalOf { false }

/** 4-pt spacing grid (section 4): screen margins 16, card gaps 12. */
object MashySpacing {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
    val screenMargin = 16.dp
    val cardGap = 12.dp
}

/** Corner radii (section 4). Elevation is tonal only, no shadows. */
object MashyRadius {
    val card = 20.dp
    val button = 14.dp
    val input = 14.dp
    val sheetTop = 28.dp
    // chips/pills: fully rounded (CircleShape)
}
