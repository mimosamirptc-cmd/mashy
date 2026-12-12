package com.mashy.walkers.ui.design

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
enum class MetricSource { PHONE_SENSOR, HEALTH_CONNECT, MANUAL }

@Composable
fun SourceTag(source: MetricSource, modifier: Modifier = Modifier) {
    val colors = LocalMashyColors.current
    val label = stringResource(
        when (source) {
            MetricSource.PHONE_SENSOR -> R.string.design_source_phone
            MetricSource.HEALTH_CONNECT -> R.string.design_source_health_connect
            MetricSource.MANUAL -> R.string.design_source_manual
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
    color: Color = Color.Unspecified
) {
    val colors = LocalMashyColors.current
    val accent = if (color == Color.Unspecified) colors.primary else color
    val arabic = LocalConfiguration.current.locales[0].language == "ar"
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(MashyRadius.card),
        color = colors.surface
    ) {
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
                    Text(
                        text = progressCaption,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant
                    )
                }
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
    onClick: (() -> Unit)? = null
) {
    val colors = LocalMashyColors.current
    val accent = if (color == Color.Unspecified) colors.primary else color
    Surface(
        modifier = modifier
            .heightIn(min = 88.dp)
            .then(
                if (onClick != null) Modifier.clickable(
                    role = Role.Button, onClick = onClick
                ) else Modifier
            ),
        shape = RoundedCornerShape(MashyRadius.card),
        color = colors.surface
    ) {
        Column(Modifier.padding(MashySpacing.l)) {
            Box(
                modifier = Modifier.size(36.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.height(MashySpacing.s))
            FitText(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                color = colors.onSurface
            )
            FitText(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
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
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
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
    modifier: Modifier = Modifier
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
                    FitText(
                        text = option,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) colors.onPrimary
                        else colors.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = MashySpacing.s)
                    )
                }
            }
        }
    }
}
