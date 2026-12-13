package com.mashy.walkers.ui.design

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints

/**
 * FitText (R1, D12): single line; the font steps down to 75% before
 * an ellipsis is the last resort. Replaces the old shrink-to-fit
 * one-off hacks across screens (adopted screen by screen in R2+).
 */

/** Scale steps tried, largest first. Floor is 75% per spec. */
val FitTextScales: List<Float> = listOf(1f, 0.95f, 0.9f, 0.85f, 0.8f, 0.75f)

/**
 * Pure fit logic: given the text width at 100% and the available
 * width (same unit), returns the largest scale step that fits,
 * or the 75% floor when even that overflows (ellipsis then applies).
 * Width is assumed to scale linearly with font size.
 */
fun fitTextScale(
    textWidthAtFullSize: Float,
    availableWidth: Float,
    minScale: Float = 0.75f
): Float {
    if (availableWidth <= 0f || textWidthAtFullSize <= 0f) return 1f
    // R4a (R2 note 1): callers whose value must never truncate
    // (MetricTile) may lower the floor below the 75% default;
    // steps continue every 5% down to that floor.
    val floor = minScale.coerceIn(0.4f, 1f)
    var scale = 1f
    while (scale > floor + 0.001f) {
        if (textWidthAtFullSize * scale <= availableWidth) return scale
        scale -= 0.05f
    }
    return floor
}

@Composable
fun FitText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    textAlign: TextAlign? = null,
    minScale: Float = 0.75f
) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val availablePx = with(density) { maxWidth.toPx() }
        val scale = remember(text, style, availablePx, density.density, density.fontScale, minScale) {
            if (!availablePx.isFinite() || availablePx <= 0f) {
                1f
            } else {
                val measured = measurer.measure(
                    text = AnnotatedString(text),
                    style = style,
                    maxLines = 1,
                    softWrap = false,
                    constraints = Constraints(maxWidth = Int.MAX_VALUE)
                )
                fitTextScale(measured.size.width.toFloat(), availablePx, minScale)
            }
        }
        Text(
            // F16: an explicit alignment needs the full width,
            // else an English title in RTL hugs the left edge.
            modifier = if (textAlign != null) {
                Modifier.fillMaxWidth()
            } else {
                Modifier
            },
            text = text,
            style = if (scale == 1f) style else style.copy(
                fontSize = style.fontSize * scale,
                lineHeight = if (style.lineHeight.isSp) style.lineHeight * scale
                else style.lineHeight
            ),
            color = color,
            textAlign = textAlign,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}
