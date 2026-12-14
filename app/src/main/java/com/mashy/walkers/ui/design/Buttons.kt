package com.mashy.walkers.ui.design

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashyRadius
import androidx.compose.material3.TextButton as M3TextButton

/**
 * R1 buttons: 52dp tall, inline loading state inside the button
 * (spinner replaces nothing — label stays, button disables).
 */

@Composable
private fun ButtonContent(
    text: String,
    loading: Boolean,
    spinnerColor: androidx.compose.ui.graphics.Color,
    minScale: Float = 0.75f
) {
    if (loading) {
        CircularProgressIndicator(
            modifier = Modifier.size(20.dp),
            strokeWidth = 2.dp,
            color = spinnerColor
        )
        Spacer(Modifier.width(8.dp))
    }
    FitText(text = text, style = MaterialTheme.typography.labelLarge, minScale = minScale)
}

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false
) {
    val colors = LocalMashyColors.current
    Button(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(52.dp),
        enabled = enabled && !loading,
        shape = RoundedCornerShape(MashyRadius.button),
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.primary,
            contentColor = colors.onPrimary
        )
    ) { ButtonContent(text, loading, colors.onPrimary) }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    minScale: Float = 0.75f
) {
    val colors = LocalMashyColors.current
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().height(52.dp),
        enabled = enabled && !loading,
        shape = RoundedCornerShape(MashyRadius.button),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.primary)
    ) { ButtonContent(text, loading, colors.primary, minScale) }
}

@Composable
fun TextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false
) {
    M3TextButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 52.dp),
        enabled = enabled && !loading
    ) { ButtonContent(text, loading, LocalMashyColors.current.primary) }
}
