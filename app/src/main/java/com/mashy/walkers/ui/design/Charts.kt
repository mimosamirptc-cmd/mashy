package com.mashy.walkers.ui.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashyRadius
import com.mashy.walkers.ui.theme.MashySpacing
import kotlin.math.max

/** Progress ring: tonal track, metric-colour arc, centre content. */
@Composable
fun ProgressRing(
    progress: Float,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    size: Dp = 160.dp,
    strokeWidth: Dp = 14.dp,
    contentDescription: String? = null,
    content: @Composable (() -> Unit)? = null
) {
    val colors = LocalMashyColors.current
    val accent = if (color == Color.Unspecified) colors.primary else color
    val track = colors.surfaceContainer
    Box(
        modifier.size(size).then(
            if (contentDescription != null) Modifier.semantics {
                this.contentDescription = contentDescription
            } else Modifier
        ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = strokeWidth.toPx()
            val inset = stroke / 2f
            val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
            drawArc(
                color = track,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round)
            )
            val sweep = 360f * progress.coerceIn(0f, 1f)
            if (sweep > 0f) {
                drawArc(
                    color = accent,
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
            }
        }
        if (content != null) content()
    }
}

/** One day in the weekly goal chart. steps == null = no data. */
data class WeeklyDay(
    val label: String,
    val steps: Int?,
    val isToday: Boolean = false,
    /** Narrow weekday name, used when the slot is too tight
     * for [label] (R4b.1: labels must never touch). */
    val narrowLabel: String? = null,
    /** Tappable detail shown below chart: date, steps, goal. */
    val detailLabel: String? = null
)

@Composable
private fun ChartDetail(detail: String?) {
    if (detail == null) return
    val colors = LocalMashyColors.current
    Spacer(Modifier.height(MashySpacing.s))
    Surface(
        shape = RoundedCornerShape(MashyRadius.button),
        color = colors.primaryContainer,
        modifier = Modifier.fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
    ) {
        FitText(
            text = detail,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.SemiBold
            ),
            color = colors.onPrimaryContainer,
            textAlign = TextAlign.Center,
            minScale = 0.65f,
            modifier = Modifier.padding(
                horizontal = MashySpacing.m, vertical = MashySpacing.s
            )
        )
    }
}

/**
 * Weekly goal chart (plan update section 2): 7 pill bars, goal-met
 * full primary + small check dot, not-met primary at 35% alpha,
 * missing day outline only, today partial with dashed outline,
 * dotted average line ending in an average pill. Today is
 * bold only — no red weekday (red means error/SOS, R4b.1). Pass days oldest-first; the chart is always LTR
 * so today sits on the right in both languages.
 */
@Composable
fun WeeklyGoalChart(
    days: List<WeeklyDay>,
    goal: Int,
    modifier: Modifier = Modifier,
    averageText: String? = null
) {
    // Time axis never mirrors (same rule as LineChart): oldest
    // left, newest right in Arabic and English alike, so a trend
    // cannot read backwards in RTL.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        WeeklyGoalChartLtr(days, goal, modifier, averageText)
    }
}

@Composable
private fun WeeklyGoalChartLtr(
    days: List<WeeklyDay>,
    goal: Int,
    modifier: Modifier = Modifier,
    averageText: String? = null
) {
    val colors = LocalMashyColors.current
    val maxSteps = max(goal, days.mapNotNull { it.steps }.maxOrNull() ?: 0)
        .coerceAtLeast(1)
    val present = days.mapNotNull { it.steps }
    val average = if (present.isEmpty()) null
    else present.sum().toFloat() / present.size
    val chartHeight = 140.dp
    var selectedIndex by remember(days) {
        mutableStateOf(
            days.indexOfFirst { it.isToday && it.detailLabel != null }
                .takeIf { it >= 0 }
                ?: days.indexOfLast { it.detailLabel != null }
        )
    }
    // R2 (R1 note b): the average pill lives in a reserved end
    // gutter OUTSIDE the bar area, so it can never cover a bar
    // head at either end (in RTL the gutter mirrors to the left).
    // The dotted line spans the plot area only and ends at the
    // gutter edge, level with the pill. (Always LTR now.)
    Column(modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Box(Modifier.fillMaxWidth().height(chartHeight)) {
                // Dotted average line across the plot area.
                if (average != null) {
                    val avgFraction = (average / maxSteps).coerceIn(0f, 1f)
                    Canvas(Modifier.fillMaxSize()) {
                        val reserve = 22.dp.toPx()
                        val y = reserve +
                            (size.height - reserve) * (1f - avgFraction)
                        drawLine(
                            color = colors.onSurfaceVariant,
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 1.5.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(
                                floatArrayOf(6f, 6f)
                            )
                        )
                    }
                }
                Row(
                    Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.Bottom
                ) {
                    days.forEachIndexed { index, day ->
                        WeeklyBar(
                            day = day,
                            goal = goal,
                            maxSteps = maxSteps,
                            selected = index == selectedIndex,
                            onClick = if (day.detailLabel != null) {
                                { selectedIndex = index }
                            } else null,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
            Spacer(Modifier.height(MashySpacing.s))
            // R4b.1: narrow weekday names when the slot cannot
            // hold the short name (fontScale 1.3 overlapped
            // "السبتالجمعة"); FitText + padding as backstop.
            androidx.compose.foundation.layout.BoxWithConstraints(
                Modifier.fillMaxWidth()
            ) {
                val fontScale =
                    androidx.compose.ui.platform.LocalDensity.current.fontScale
                val slot = if (days.isEmpty()) maxWidth
                else maxWidth / days.size
                val useNarrow = slot < 46.dp * fontScale
                Row(Modifier.fillMaxWidth()) {
                    days.forEach { day ->
                        FitText(
                            text = if (useNarrow) {
                                day.narrowLabel ?: day.label
                            } else {
                                day.label
                            },
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontWeight = if (day.isToday) {
                                    FontWeight.Bold
                                } else {
                                    FontWeight.Normal
                                }
                            ),
                            color = if (day.isToday) {
                                colors.onSurface
                            } else {
                                colors.onSurfaceVariant
                            },
                            textAlign = TextAlign.Center,
                            minScale = 0.55f,
                            modifier = Modifier.weight(1f)
                                .padding(horizontal = 1.dp)
                        )
                    }
                }
            }
        }
        if (averageText != null && average != null) {
            val avgFraction = (average / maxSteps).coerceIn(0f, 1f)
            Box(
                Modifier.width(84.dp).height(chartHeight)
            ) {
                Surface(
                    shape = CircleShape,
                    color = colors.primaryContainer,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(
                            x = MashySpacing.s,
                            // Clamped so a very low average cannot
                            // push the pill over the day labels
                            // below the plot (pill height ~24dp).
                            y = (22f + 118f * (1f - avgFraction) - 10f)
                                .coerceIn(0f, 116f).dp
                        )
                ) {
                    FitText(
                        text = averageText,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onPrimaryContainer,
                        modifier = Modifier.padding(
                            horizontal = 8.dp, vertical = 2.dp
                        )
                    )
                }
            }
        }
    }
    ChartDetail(days.getOrNull(selectedIndex)?.detailLabel)
    }
}
@Composable
private fun WeeklyBar(
    day: WeeklyDay,
    goal: Int,
    maxSteps: Int,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val colors = LocalMashyColors.current
    val plotHeight = 140.dp
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(MashyRadius.button))
            .background(
                if (selected) colors.primaryContainer.copy(alpha = 0.55f)
                else Color.Transparent
            )
            .then(
                if (onClick != null && day.detailLabel != null) {
                    Modifier
                        .clickable(role = Role.Button, onClick = onClick)
                        .semantics {
                            contentDescription = day.detailLabel
                            this.selected = selected
                        }
                } else Modifier
            ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        val met = day.steps != null && goal > 0 && day.steps >= goal
        Box(
            modifier = Modifier.size(18.dp),
            contentAlignment = Alignment.Center
        ) {
            if (met) {
                Box(
                    modifier = Modifier.size(16.dp)
                        .clip(CircleShape)
                        .background(colors.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        tint = colors.onPrimary,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        val barWidth = 26.dp
        Canvas(
            Modifier.size(width = barWidth, height = plotHeight - 22.dp)
        ) {
            val radius = CornerRadius(size.width / 2f, size.width / 2f)
            val steps = day.steps
            if (steps == null) {
                // Missing data: outline only, never a zero bar.
                drawRoundRect(
                    color = if (selected) colors.primary
                    else colors.outlineVariant,
                    cornerRadius = radius,
                    style = Stroke(
                        width = if (selected) 2.5.dp.toPx()
                        else 1.5.dp.toPx()
                    )
                )
            } else {
                val fraction = (steps.toFloat() / maxSteps).coerceIn(0f, 1f)
                val barHeight = max(size.height * fraction, size.width)
                val top = size.height - barHeight
                drawRoundRect(
                    color = if (met) colors.primary
                    else colors.primary.copy(alpha = 0.35f),
                    topLeft = Offset(0f, top),
                    size = Size(size.width, barHeight),
                    cornerRadius = radius
                )
                if (day.isToday || selected) {
                    drawRoundRect(
                        color = colors.primary,
                        topLeft = Offset(0f, top),
                        size = Size(size.width, barHeight),
                        cornerRadius = radius,
                        style = Stroke(
                            width = if (selected) 2.5.dp.toPx()
                            else 1.5.dp.toPx(),
                            pathEffect = if (selected) null
                            else PathEffect.dashPathEffect(
                                floatArrayOf(6f, 6f)
                            )
                        )
                    )
                }
            }
        }
    }
}

/** Simple line chart for weight/sleep trends. Empty-safe. */
@Composable
fun LineChart(
    points: List<Float>,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    contentDescription: String? = null
) {
    val colors = LocalMashyColors.current
    val accent = if (color == Color.Unspecified) colors.primary else color
    Canvas(
        modifier.fillMaxWidth().height(120.dp)
            .then(
                if (contentDescription != null) Modifier.semantics {
                    this.contentDescription = contentDescription
                } else Modifier
            )
    ) {
        if (points.isEmpty()) return@Canvas
        val minV = points.min()
        val maxV = points.max()
        val range = max(maxV - minV, 0.0001f)
        val padX = 8.dp.toPx()
        val padY = 12.dp.toPx()
        val stepX = if (points.size > 1) {
            (size.width - padX * 2) / (points.size - 1)
        } else 0f
        fun pointAt(index: Int): Offset {
            // Time axis never mirrors: oldest left, newest right
            // in both languages, like every trend chart.
            val x = if (points.size > 1) padX + stepX * index
            else size.width / 2f
            val y = padY + (1f - (points[index] - minV) / range) *
                (size.height - padY * 2)
            return Offset(x, y)
        }
        if (points.size > 1) {
            val path = Path()
            points.indices.forEach { i ->
                val p = pointAt(i)
                if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            drawPath(
                path = path,
                color = accent,
                style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
            )
        }
        points.indices.forEach { i ->
            drawCircle(color = accent, radius = 3.5.dp.toPx(), center = pointAt(i))
        }
    }
}

/**
 * Card overlaid on a map (Walk Now search). The attribution strip
 * is separate, always fully readable and never truncated.
 */
@Composable
fun MapOverlayCard(
    attribution: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val colors = LocalMashyColors.current
    Column(modifier.fillMaxWidth()) {
        // Blank attribution = the map underneath carries its
        // own strip (Walk Now); render no empty pill.
        if (attribution.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(MashyRadius.button),
                color = colors.surface.copy(alpha = 0.88f),
                modifier = Modifier.align(Alignment.End)
            ) {
                Text(
                    text = attribution,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(
                        horizontal = MashySpacing.s, vertical = 2.dp
                    )
                )
            }
            Spacer(Modifier.height(MashySpacing.s))
        }
        Surface(
            shape = RoundedCornerShape(MashyRadius.card),
            color = colors.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(MashySpacing.l)) { content() }
        }
    }
}

/** One bar in [PeriodBarChart]. value == null = no data (gap). */
data class PeriodBar(
    val label: String,
    val value: Int?,
    val goalMet: Boolean = false,
    val isToday: Boolean = false,
    /** Narrow weekday name for tight slots (R4b.1). */
    val narrowLabel: String? = null,
    /** Tappable detail shown below chart: date, value, goal. */
    val detailLabel: String? = null,
    val detailDate: String? = null,
    val detailGoal: Int? = null,
    val detailGoalDays: Int? = null,
    val detailMonthLabel: String? = null
)

/**
 * R4a period bar chart (Steps month/year, Reports): pill bars,
 * goal-met full primary, not-met primary 35%, missing data
 * outline only (never a zero bar), dashed goal line with its
 * label in a reserved end gutter, sparse FitText labels.
 * Bars oldest-first; always LTR (time never mirrors).
 */
@Composable
fun PeriodBarChart(
    bars: List<PeriodBar>,
    goal: Int?,
    modifier: Modifier = Modifier,
    goalLabel: String? = null,
    labelStep: Int = 1,
    color: Color = Color.Unspecified
) {
    // Time axis never mirrors: oldest left, newest right in
    // both languages (same rule as LineChart/WeeklyGoalChart).
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        PeriodBarChartLtr(bars, goal, modifier, goalLabel, labelStep, color)
    }
}

@Composable
private fun PeriodBarChartLtr(
    bars: List<PeriodBar>,
    goal: Int?,
    modifier: Modifier = Modifier,
    goalLabel: String? = null,
    labelStep: Int = 1,
    color: Color = Color.Unspecified
) {
    val colors = LocalMashyColors.current
    val accent = if (color == Color.Unspecified) colors.primary else color
    if (bars.isEmpty()) return
    val maxValue = max(
        goal ?: 0,
        bars.mapNotNull { it.value }.maxOrNull() ?: 0
    ).coerceAtLeast(1)
    val chartHeight = 150.dp
    var selectedIndex by remember(bars) {
        mutableStateOf(
            bars.indexOfFirst { it.isToday && it.detailLabel != null }
                .takeIf { it >= 0 }
                ?: bars.indexOfLast { it.detailLabel != null }
        )
    }
    Column(modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Box(Modifier.fillMaxWidth().height(chartHeight)) {
                if (goal != null && goal > 0) {
                    val goalFraction = (goal.toFloat() / maxValue)
                        .coerceIn(0f, 1f)
                    Canvas(Modifier.fillMaxSize()) {
                        val y = size.height * (1f - goalFraction)
                        drawLine(
                            color = colors.onSurfaceVariant,
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 1.5.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(
                                floatArrayOf(6f, 6f)
                            )
                        )
                    }
                }
                // Bar width derives from slot width so a
                // 31-day month never overlaps neighbours.
                androidx.compose.foundation.layout.BoxWithConstraints(
                    Modifier.fillMaxSize()
                ) {
                    val slotDp = maxWidth / bars.size
                    val barWidth = minOf(18.dp, slotDp * 0.6f)
                        .coerceAtLeast(3.dp)
                    Row(
                        Modifier.fillMaxSize(),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        bars.forEachIndexed { index, bar ->
                            PeriodBarColumn(
                                bar = bar,
                                maxValue = maxValue,
                                barWidth = barWidth,
                                accent = accent,
                                selected = index == selectedIndex,
                                onClick = if (bar.detailLabel != null) {
                                    { selectedIndex = index }
                                } else null,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(MashySpacing.s))
            // R4b.1: narrow labels in tight slots, today bold
            // only (no red weekday).
            androidx.compose.foundation.layout.BoxWithConstraints(
                Modifier.fillMaxWidth()
            ) {
                val fontScale =
                    androidx.compose.ui.platform.LocalDensity.current.fontScale
                val slot = if (bars.isEmpty()) maxWidth
                else maxWidth / bars.size
                val useNarrow = slot < 46.dp * fontScale
                Row(Modifier.fillMaxWidth()) {
                    bars.forEachIndexed { index, bar ->
                        FitText(
                            text = if (
                                index % labelStep.coerceAtLeast(1) == 0
                            ) {
                                if (useNarrow) {
                                    bar.narrowLabel ?: bar.label
                                } else {
                                    bar.label
                                }
                            } else {
                                ""
                            },
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontWeight = if (bar.isToday) {
                                    FontWeight.Bold
                                } else {
                                    FontWeight.Normal
                                }
                            ),
                            color = if (bar.isToday) {
                                colors.onSurface
                            } else {
                                colors.onSurfaceVariant
                            },
                            textAlign = TextAlign.Center,
                            minScale = 0.55f,
                            modifier = Modifier.weight(1f)
                                .padding(horizontal = 1.dp)
                        )
                    }
                }
            }
        }
        if (goalLabel != null && goal != null && goal > 0) {
            val goalFraction = (goal.toFloat() / maxValue).coerceIn(0f, 1f)
            Box(Modifier.width(84.dp).height(chartHeight)) {
                Surface(
                    shape = CircleShape,
                    color = colors.surfaceContainer,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset(
                            x = MashySpacing.s,
                            y = (150f * (1f - goalFraction) - 10f)
                                .coerceIn(0f, 126f).dp
                        )
                ) {
                    FitText(
                        text = goalLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        minScale = 0.55f,
                        modifier = Modifier.padding(
                            horizontal = 8.dp, vertical = 2.dp
                        )
                    )
                }
            }
        }
    }
    ChartDetail(bars.getOrNull(selectedIndex)?.detailLabel)
    }
}

@Composable
private fun PeriodBarColumn(
    bar: PeriodBar,
    maxValue: Int,
    barWidth: Dp,
    accent: Color,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val colors = LocalMashyColors.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(MashyRadius.button))
            .background(
                if (selected) colors.primaryContainer.copy(alpha = 0.55f)
                else Color.Transparent
            )
            .then(
                if (onClick != null && bar.detailLabel != null) {
                    Modifier
                        .clickable(role = Role.Button, onClick = onClick)
                        .semantics {
                            contentDescription = bar.detailLabel
                            this.selected = selected
                        }
                } else Modifier
            ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.height(150.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            val barWidth = if (bar.value == null) barWidth * 0.8f else barWidth
            Canvas(Modifier.size(width = barWidth, height = 150.dp)) {
                val radius = CornerRadius(size.width / 2f, size.width / 2f)
                val value = bar.value
                if (value == null) {
                    drawRoundRect(
                        color = if (selected) accent
                        else colors.outlineVariant,
                        cornerRadius = radius,
                        style = Stroke(
                            width = if (selected) 2.5.dp.toPx()
                            else 1.5.dp.toPx()
                        )
                    )
                } else {
                    val fraction = (value.toFloat() / maxValue)
                        .coerceIn(0f, 1f)
                    val barHeight = max(size.height * fraction, size.width)
                    val top = size.height - barHeight
                    drawRoundRect(
                        color = if (bar.goalMet) accent
                        else accent.copy(alpha = 0.35f),
                        topLeft = Offset(0f, top),
                        size = Size(size.width, barHeight),
                        cornerRadius = radius
                    )
                    if (bar.isToday || selected) {
                        drawRoundRect(
                            color = accent,
                            topLeft = Offset(0f, top),
                            size = Size(size.width, barHeight),
                            cornerRadius = radius,
                            style = Stroke(
                                width = if (selected) 2.5.dp.toPx()
                                else 1.5.dp.toPx(),
                                pathEffect = if (selected) null
                                else PathEffect.dashPathEffect(
                                    floatArrayOf(6f, 6f)
                                )
                            )
                        )
                    }
                }
            }
        }
    }
}
