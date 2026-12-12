package com.mashy.walkers.ui

import androidx.compose.ui.graphics.Color
import com.mashy.walkers.ui.theme.MashyColors
import com.mashy.walkers.ui.theme.MashyDarkColors
import com.mashy.walkers.ui.theme.MashyLightColors
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * R1: WCAG contrast of every text/background token pair must be
 * >= 4.5:1 for normal text and >= 3:1 for large/graphic elements
 * (design section 4 accessibility). Metric colours are graphics
 * (icons, bars, rings) always paired with a label, so they are
 * held to the 3:1 graphic threshold; light sky distance is 4.1:1.
 */
class ContrastTest {

    private fun luminance(color: Color): Double {
        fun channel(v: Float): Double {
            val s = v.toDouble()
            return if (s <= 0.03928) s / 12.92
            else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(color.red) +
            0.7152 * channel(color.green) +
            0.0722 * channel(color.blue)
    }

    private fun contrast(a: Color, b: Color): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private fun assertPairs(
        name: String,
        pairs: List<Triple<String, Color, Color>>,
        minimum: Double
    ) {
        pairs.forEach { (label, fg, bg) ->
            val ratio = contrast(fg, bg)
            assertTrue(
                "$name $label contrast $ratio < $minimum",
                ratio >= minimum
            )
        }
    }

    private fun textPairs(c: MashyColors) = listOf(
        Triple("onPrimary/primary", c.onPrimary, c.primary),
        Triple(
            "onPrimaryContainer/primaryContainer",
            c.onPrimaryContainer, c.primaryContainer
        ),
        Triple("onSurface/background", c.onSurface, c.background),
        Triple("onSurface/surface", c.onSurface, c.surface),
        Triple(
            "onSurface/surfaceContainer",
            c.onSurface, c.surfaceContainer
        ),
        Triple(
            "onSurfaceVariant/background",
            c.onSurfaceVariant, c.background
        ),
        Triple("onSurfaceVariant/surface", c.onSurfaceVariant, c.surface),
        Triple(
            "onSurfaceVariant/surfaceContainer",
            c.onSurfaceVariant, c.surfaceContainer
        ),
        Triple("onError/error", c.onError, c.error),
        Triple("error/surface", c.error, c.surface),
        Triple("warning/surface", c.warning, c.surface),
        Triple("primary/surface", c.primary, c.surface)
    ) + containerPairs(c)

    // Container slots mapped in Theme.kt (M3 baseline otherwise).
    private fun containerPairs(c: MashyColors): List<Triple<String, Color, Color>> {
        val light = c == MashyLightColors
        return listOf(
            Triple(
                "onSecondaryContainer/secondaryContainer",
                if (light) Color(0xFF0C4A6E) else Color(0xFFE0F2FE),
                if (light) Color(0xFFE0F2FE) else Color(0xFF0C4A6E)
            ),
            Triple(
                "onTertiaryContainer/tertiaryContainer",
                if (light) Color(0xFF78350F) else Color(0xFFFDE68A),
                if (light) Color(0xFFFEF3C7) else Color(0xFF3B2A0B)
            ),
            Triple(
                "onErrorContainer/errorContainer",
                if (light) Color(0xFF7F1D1D) else Color(0xFFFECACA),
                if (light) Color(0xFFFEE2E2) else Color(0xFF450A0A)
            ),
            Triple(
                "inverseOnSurface/inverseSurface",
                c.background, c.onSurface
            )
        )
    }

    private fun metricPairs(c: MashyColors) = listOf(
        Triple("steps/surface", c.metricSteps, c.surface),
        Triple("distance/surface", c.metricDistance, c.surface),
        Triple("calories/surface", c.metricCalories, c.surface),
        Triple("active/surface", c.metricActive, c.surface),
        Triple("sleep/surface", c.metricSleep, c.surface),
        Triple("water/surface", c.metricWater, c.surface),
        Triple("weight/surface", c.metricWeight, c.surface)
    )

    @Test
    fun lightTextPairsMeet45() =
        assertPairs("light", textPairs(MashyLightColors), 4.5)

    @Test
    fun darkTextPairsMeet45() =
        assertPairs("dark", textPairs(MashyDarkColors), 4.5)

    @Test
    fun lightMetricGraphicsMeet3() =
        assertPairs("light", metricPairs(MashyLightColors), 3.0)

    @Test
    fun darkMetricGraphicsMeet3() =
        assertPairs("dark", metricPairs(MashyDarkColors), 3.0)
}
