package com.mashy.walkers.ui.design

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mashy.walkers.R
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashyRadius
import com.mashy.walkers.ui.theme.MashySpacing
import com.mashy.walkers.ui.theme.displayNumberStyle

/** Where a number came from — always shown next to hero metrics. */
enum class MetricSource { PHONE_SENSOR, HEALTH_CONNECT, MANUAL, MIXED }

@Composable
fun SourceTag(source: MetricSource, modifier: Modifier = Modifier) {
    val colors = LocalMashyColors.current
    val label = stringResource(
        when (source) {
            MetricSource.PHONE_SENSOR -> R.string.design_source_phone
            MetricSource.HEALTH_CONNECT -> R.string.design_source_health_connect
            MetricSource.MANUAL -> R.string.design_source_manual
            MetricSource.MIXED -> R.string.design_source_mixed
        }
    )
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = colors.surfaceContainer
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            maxLines = 1
        )
    }
}

/**
 * Hero metric: one big tabular number + unit + source + optional
 * progress toward a goal (section 4: one hero number per screen).
 *
 * R2 ring variant ([ringProgress] != null, design 5.2 Today): a
 * [ProgressRing] carries the value + unit in its centre, with the
 * label, [progressCaption] (e.g. steps remaining), the optional
 * [secondaryCaption] (e.g. "of 10,000 steps") and the [SourceTag]
 * beside it. [progress] (the linear bar) is ignored in ring mode.
 */
@Composable
fun MetricHero(
    value: String,
    unit: String,
    label: String,
    modifier: Modifier = Modifier,
    source: MetricSource? = null,
    progress: Float? = null,
    progressCaption: String? = null,
    color: Color = Color.Unspecified,
    ringProgress: Float? = null,
    secondaryCaption: String? = null
) {
    val colors = LocalMashyColors.current
    val accent = if (color == Color.Unspecified) colors.primary else color
    val arabic = LocalConfiguration.current.locales[0].language == "ar"
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(MashyRadius.card),
        color = colors.surface
    ) {
        if (ringProgress != null) {
            Row(
                modifier = Modifier.padding(MashySpacing.l),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ProgressRing(
                    progress = ringProgress,
                    color = accent,
                    size = 168.dp,
                    contentDescription = "$label: $value $unit"
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        FitText(
                            text = value,
                            style = displayNumberStyle(arabic),
                            color = accent,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.padding(horizontal = MashySpacing.m)
                        )
                        FitText(
                            text = unit,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
                Spacer(Modifier.width(MashySpacing.l))
                Column(Modifier.weight(1f)) {
                    FitText(
                        text = label,
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.onSurface
                    )
                    if (progressCaption != null) {
                        Spacer(Modifier.height(MashySpacing.s))
                        FitText(
                            text = progressCaption,
                            style = MaterialTheme.typography.titleMedium,
                            color = accent
                        )
                    }
                    if (secondaryCaption != null) {
                        Spacer(Modifier.height(MashySpacing.xs))
                        FitText(
                            text = secondaryCaption,
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant
                        )
                    }
                    if (source != null) {
                        Spacer(Modifier.height(MashySpacing.m))
                        SourceTag(source)
                    }
                }
            }
            return@Surface
        }
        Column(Modifier.padding(MashySpacing.l)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FitText(
                    text = label,
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f)
                )
                if (source != null) SourceTag(source)
            }
            Spacer(Modifier.height(MashySpacing.s))
            Row(verticalAlignment = Alignment.Bottom) {
                FitText(
                    text = value,
                    style = displayNumberStyle(arabic),
                    color = accent,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(MashySpacing.s))
                Text(
                    text = unit,
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp),
                    maxLines = 1
                )
            }
            if (progress != null) {
                Spacer(Modifier.height(MashySpacing.m))
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(8.dp)
                        .clip(CircleShape),
                    color = accent,
                    trackColor = colors.surfaceContainer
                )
                if (progressCaption != null) {
                    Spacer(Modifier.height(MashySpacing.xs))
                    FitText(
                        text = progressCaption,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        minScale = 0.6f
                    )
                }
            } else if (progressCaption != null) {
                // R4b: caption without a bar (weight 30-day change).
                Spacer(Modifier.height(MashySpacing.s))
                FitText(
                    text = progressCaption,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    minScale = 0.6f
                )
            }
        }
    }
}

/** Small metric card; the whole card is the tap target (>= 48dp). */
@Composable
fun MetricTile(
    icon: ImageVector,
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    onClick: (() -> Unit)? = null,
    // R3b.1: compact tiles for the Live walk panel, so
    // pause + end fit a real phone height without scrolling.
    compact: Boolean = false,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    actionEnabled: Boolean = true
) {
    val colors = LocalMashyColors.current
    val accent = if (color == Color.Unspecified) colors.primary else color
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (compact) 72.dp else 88.dp)
            .then(
                if (onClick != null) Modifier.clickable(
                    role = Role.Button, onClick = onClick
                ) else Modifier
            ),
        shape = RoundedCornerShape(MashyRadius.card),
        color = colors.surface
    ) {
        Column(
            Modifier.padding(
                if (compact) MashySpacing.m else MashySpacing.l
            )
        ) {
            Box(
                modifier = Modifier.size(if (compact) 28.dp else 36.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(
                        if (compact) 16.dp else 20.dp
                    )
                )
            }
            Spacer(
                Modifier.height(
                    if (compact) MashySpacing.xs else MashySpacing.s
                )
            )
            // R4a (R2 note 1): a tile value ("1,250 / 2,000")
            // shrinks further instead of truncating (D12).
            FitText(
                text = value,
                style = if (compact) {
                    MaterialTheme.typography.titleMedium
                } else {
                    MaterialTheme.typography.titleLarge
                },
                color = colors.onSurface,
                minScale = 0.55f
            )
            FitText(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(MashySpacing.s))
                Box(
                    modifier = Modifier.clip(CircleShape)
                        .background(accent.copy(alpha = 0.16f))
                        .clickable(enabled = actionEnabled, role = Role.Button, onClick = onAction)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    FitText(text = actionLabel, style = MaterialTheme.typography.labelMedium, color = accent, minScale = 0.6f)
                }
            }
        }
    }
}

/** Settings/list row: icon + title + optional description + trailing. */
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconContentDescription: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null
) {
    val colors = LocalMashyColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(
                if (onClick != null) Modifier.clickable(
                    role = Role.Button, onClick = onClick
                ) else Modifier
            )
            .padding(horizontal = MashySpacing.l, vertical = MashySpacing.m),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = iconContentDescription,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(24.dp)
            )
            Spacer(Modifier.width(MashySpacing.m))
        }
        Column(Modifier.weight(1f)) {
            FitText(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurface
            )
            if (subtitle != null) {
                FitText(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    minScale = 0.6f
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(MashySpacing.s))
            trailing()
        }
    }
}

/** Pill chip; 48dp tap target around a 40dp visual. */
@Composable
fun MashyChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMashyColors.current
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.Button) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.height(40.dp),
            shape = CircleShape,
            color = if (selected) colors.primary else colors.surfaceContainer
        ) {
            Box(
                modifier = Modifier.padding(horizontal = MashySpacing.l),
                contentAlignment = Alignment.Center
            ) {
                FitText(
                    text = label,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = if (selected) FontWeight.SemiBold
                        else FontWeight.Medium
                    ),
                    color = if (selected) colors.onPrimary
                    else colors.onSurfaceVariant
                )
            }
        }
    }
}

/** Segmented tabs (week/month/year, Buddy tabs). RTL mirrors order. */
@Composable
fun SegmentedTabs(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    badges: List<Int> = emptyList()
) {
    val colors = LocalMashyColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = CircleShape,
        color = colors.surfaceContainer
    ) {
        Row(Modifier.padding(4.dp).selectableGroup()) {
            options.forEachIndexed { index, option ->
                val selected = index == selectedIndex
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(CircleShape)
                        .background(
                            if (selected) colors.primary else Color.Transparent
                        )
                        .selectable(selected = selected, role = Role.Tab) { onSelect(index) },
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement =
                            Arrangement.spacedBy(6.dp)
                    ) {
                        FitText(
                            text = option,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) colors.onPrimary
                            else colors.onSurfaceVariant,
                            modifier = Modifier.padding(
                                horizontal = MashySpacing.s
                            )
                        )
                        val badgeCount = badges.getOrNull(index) ?: 0
                        if (badgeCount > 0) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(colors.error)
                                    .padding(
                                        horizontal = 6.dp, vertical = 1.dp
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (badgeCount > 9) "9+"
                                    else badgeCount.toString(),
                                    style = MaterialTheme.typography
                                        .labelSmall,
                                    color = colors.onError
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * R2 generic design card: the one card surface screens compose
 * from (20dp radius, surface colour, 16dp padding). Optional tap
 * makes the whole card the target with a Button role.
 */
@Composable
fun DesignCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    containerColor: Color = Color.Unspecified,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalMashyColors.current
    Surface(
        modifier = modifier.fillMaxWidth().then(
            if (onClick != null) Modifier.clickable(
                role = Role.Button, onClick = onClick
            ) else Modifier
        ),
        shape = RoundedCornerShape(MashyRadius.card),
        color = if (containerColor == Color.Unspecified) {
            colors.surface
        } else {
            containerColor
        }
    ) {
        Column(Modifier.padding(MashySpacing.l), content = content)
    }
}

/** Non-interactive label chip (streak metal rank, badges). */
@Composable
fun LabelChip(text: String, modifier: Modifier = Modifier) {
    val colors = LocalMashyColors.current
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = colors.primaryContainer
    ) {
        FitText(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onPrimaryContainer,
            minScale = 0.6f,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

/** Token-coloured progress bar (challenge / goal progress). */
@Composable
fun DesignProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified
) {
    val colors = LocalMashyColors.current
    LinearProgressIndicator(
        progress = { progress.coerceIn(0f, 1f) },
        modifier = modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
        color = if (color == Color.Unspecified) colors.primary else color,
        trackColor = colors.surfaceContainer
    )
}
