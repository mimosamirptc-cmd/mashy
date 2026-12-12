package com.mashy.walkers.ui.design

import androidx.compose.foundation.layout.BoxWithConstraints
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
fun fitTextScale(textWidthAtFullSize: Float, availableWidth: Float): Float {
    if (availableWidth <= 0f || textWidthAtFullSize <= 0f) return 1f
    for (scale in FitTextScales) {
        if (textWidthAtFullSize * scale <= availableWidth) return scale
    }
    return FitTextScales.last()
}

@Composable
fun FitText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    textAlign: TextAlign? = null
) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val availablePx = with(density) { maxWidth.toPx() }
        val scale = remember(text, style, availablePx, density.density, density.fontScale) {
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
                fitTextScale(measured.size.width.toFloat(), availablePx)
            }
        }
        Text(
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
