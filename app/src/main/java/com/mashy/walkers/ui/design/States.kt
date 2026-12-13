package com.mashy.walkers.ui.design

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashyRadius
import com.mashy.walkers.ui.theme.MashySpacing

enum class StateKind { LOADING, EMPTY, ERROR, OFFLINE, PERMISSION }

/**
 * One unified state view: icon + title + body + optional action.
 * Body text wraps (never truncated, QA #20).
 */
@Composable
fun StateView(
    kind: StateKind,
    title: String,
    modifier: Modifier = Modifier,
    body: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val colors = LocalMashyColors.current
    Column(
        modifier = modifier.fillMaxWidth().padding(MashySpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        when (kind) {
            StateKind.LOADING -> CircularProgressIndicator(
                modifier = Modifier.size(40.dp),
                color = colors.primary
            )
            else -> {
                val icon: ImageVector = when (kind) {
                    StateKind.EMPTY -> Icons.Outlined.Inbox
                    StateKind.ERROR -> Icons.Outlined.ErrorOutline
                    StateKind.OFFLINE -> Icons.Outlined.WifiOff
                    StateKind.PERMISSION -> Icons.Outlined.Lock
                    StateKind.LOADING -> Icons.Outlined.Info
                }
                Box(
                    modifier = Modifier.size(64.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = title,
                        tint = if (kind == StateKind.ERROR) colors.error
                        else colors.onSurfaceVariant,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(MashySpacing.l))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = colors.onSurface,
            textAlign = TextAlign.Center
        )
        if (body != null) {
            Spacer(Modifier.height(MashySpacing.s))
            Text(
                text = body,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(MashySpacing.l))
            PrimaryButton(text = actionLabel, onClick = onAction)
        }
    }
}

enum class BannerTone { INFO, WARNING, ERROR }

/** In-page banner; text wraps onto as many lines as it needs. */
@Composable
fun InlineBanner(
    text: String,
    modifier: Modifier = Modifier,
    tone: BannerTone = BannerTone.INFO
) {
    val colors = LocalMashyColors.current
    val (container, content, icon) = when (tone) {
        BannerTone.INFO -> Triple(
            colors.primaryContainer, colors.onPrimaryContainer,
            Icons.Outlined.Info
        )
        BannerTone.WARNING -> Triple(
            colors.surfaceContainerHigh, colors.warning,
            Icons.Outlined.WarningAmber
        )
        BannerTone.ERROR -> Triple(
            colors.surfaceContainerHigh, colors.error,
            Icons.Outlined.ErrorOutline
        )
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(MashyRadius.button),
        color = container
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .padding(MashySpacing.l),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(24.dp)
            )
            Spacer(Modifier.width(MashySpacing.m))
            Text(
                text = text,
                style = MaterialTheme.typography.bodyLarge,
                color = if (tone == BannerTone.INFO) content
                else colors.onSurface,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/** Bottom sheet with 28dp top corners (section 4). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppBottomSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    // B11: long sheets (add-food) open fully expanded instead of
    // at half height, so search + quantity + Add are all reachable
    // without first dragging the sheet up.
    skipPartiallyExpanded: Boolean = false,
    content: @Composable () -> Unit
) {
    val colors = LocalMashyColors.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = skipPartiallyExpanded
        ),
        shape = RoundedCornerShape(
            topStart = MashyRadius.sheetTop,
            topEnd = MashyRadius.sheetTop
        ),
        containerColor = colors.surface
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = MashySpacing.l)
                .padding(bottom = MashySpacing.xl)
        ) { content() }
    }
}

/** Confirmation sheet: title + wrapping body + confirm/cancel. */
@Composable
fun ConfirmSheet(
    title: String,
    body: String,
    confirmLabel: String,
    cancelLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false
) {
    AppBottomSheet(onDismiss = onDismiss, modifier = modifier) {
        ConfirmSheetContent(
            title = title,
            body = body,
            confirmLabel = confirmLabel,
            cancelLabel = cancelLabel,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
            destructive = destructive
        )
    }
}

/**
 * Stateless ConfirmSheet body (M7): production sheet and
 * screenshot samples render this exact content; the sample
 * wraps it in a card instead of a modal window.
 */
@Composable
fun ConfirmSheetContent(
    title: String,
    body: String,
    confirmLabel: String,
    cancelLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false
) {
    val colors = LocalMashyColors.current
    Column {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = colors.onSurface
        )
        Spacer(Modifier.height(MashySpacing.s))
        Text(
            text = body,
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(MashySpacing.xl))
        if (destructive) {
            androidx.compose.material3.Button(
                onClick = onConfirm,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(MashyRadius.button),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = colors.error,
                    contentColor = colors.onError
                )
            ) {
                FitText(
                    text = confirmLabel,
                    style = MaterialTheme.typography.labelLarge
                )
            }
        } else {
            PrimaryButton(text = confirmLabel, onClick = onConfirm)
        }
        Spacer(Modifier.height(MashySpacing.s))
        SecondaryButton(text = cancelLabel, onClick = onDismiss)
    }
}
