package com.mashy.walkers.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.Levels
import com.mashy.walkers.data.Streak
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatKcal
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.formatPlainInt
import com.mashy.walkers.ui.MashyScreenSidePadding
import com.mashy.walkers.ui.MashySectionGap
import com.mashy.walkers.ui.theme.MashyGreen
import kotlinx.coroutines.CancellationException
import java.time.LocalDate

/**
 * Steps detail screen, shaped like the Samsung Health Steps screen the
 * user sent as reference (Today card, 7-day bars with average, badge
 * progress) — built ONLY from Mashy's own daily_steps data. The weekly
 * bars use Samsung Health's mini-chart language: rounded bars, solid
 * green for a day the daily goal was met, pale grey-green for a day it
 * was missed, a dashed average line, and a solid goal line.
 *
 * Deliberately NOT built:
 * - "Compare my steps": needs other users' data and a backend, which
 *   do not exist. No fake comparison numbers, ever.
 * - "Steps by time of day" (hourly bars + most active period): Mashy
 *   stores daily totals, not hourly buckets. Adding hourly collection
 *   would need a new table + migration + TrackingService changes, and
 *   Health Connect imports arrive as daily deltas with no hourly
 *   split — so hourly history could never be backfilled and would
 *   only ever cover sensor-counted steps going forward. Deferred.
 *
 * Entry: Home's "See step details" button (tapped by the user only).
 * The Home step ring itself stays untouched.
 */
@Composable
fun StepsScreen(navController: NavController) {
    val repository = AppContainer.repository
    val profile by repository.profileFlow().collectAsState(initial = null)
    var todayDate by remember { mutableStateOf(Dates.todayLocalDate()) }
    val today by remember(todayDate) { repository.todayFlow() }.collectAsState(initial = null)
    val arabic = profile?.language == "ar"

    var last7Steps by remember { mutableStateOf<List<Int>?>(null) }
    // Active minutes per day (yyyy-MM-dd -> minutes), from FINISHED
    // walks only — same definition as Home's active time. Null until
    // loaded; a day with no finished walk is 0, never invented.
    var activeMinutesByDate by remember { mutableStateOf<Map<String, Int>?>(null) }
    var streak by remember { mutableStateOf<Streak.Result?>(null) }
    var earnedStreakBadges by remember { mutableStateOf<Int?>(null) }
    var loadError by remember { mutableStateOf(false) }

    // Refresh on return (Home's pattern): a screen left open across
    // midnight must switch to the new day, not yesterday's. Updating
    // todayDate re-runs the keyed load effect below.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val resumedDate = Dates.todayLocalDate()
        if (resumedDate != todayDate) todayDate = resumedDate
    }

    LaunchedEffect(todayDate) {
        try {
            // Ensure the new day's row exists before the re-keyed
            // todayFlow() is collected — otherwise it emits null and
            // the screen sticks on the spinner (Home's refresh does
            // the same get-or-insert).
            repository.today()
            // Last 7 calendar days, oldest first, via the same query
            // path ReportScreen uses (Repository.daysInRange). A day
            // with no row is 0 steps — never invented.
            val from = todayDate.minusDays(6)
            val rows = repository.daysInRange(Dates.format(from), Dates.format(todayDate))
            val byDate = rows.associate { it.date to it.steps.coerceAtLeast(0) }
            val days = (0..6).map { offset ->
                byDate[Dates.format(from.plusDays(offset.toLong()))] ?: 0
            }
            last7Steps = days
            // Active minutes per day for the same 7 days: FINISHED
            // walks only (walksFinishedInRange), minutes per walk
            // truncating (durationSec / 60), summed per day.
            val finished = repository.walksFinishedInRange(
                Dates.format(from), Dates.format(todayDate)
            )
            activeMinutesByDate = finished.groupBy { it.date }
                .mapValues { (_, dayWalks) -> dayWalks.sumOf { it.durationSec / 60 } }
            // One lifetime read feeds both the streak and the badge
            // count: computeStreak(rows) reuses the loaded rows instead
            // of re-reading the table, and the same rows give lifetime
            // km for Levels.badgesFor — nothing re-derived.
            val lifetimeRows = repository.lifetimeDailySteps()
            val result = repository.computeStreak(lifetimeRows)
            streak = result
            val lifetimeKm = Constants.kmForSteps(lifetimeRows.sumOf { it.steps })
            val totalWalks = repository.totalWalks()
            earnedStreakBadges = Levels.badgesFor(
                lifetimeKm,
                result.longestStreak,
                result.currentStreak,
                totalWalks,
                arabic
            ).count { it.id.startsWith("streak-") }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            loadError = true
        }
    }

    val steps = today?.steps ?: 0
    val goal = today?.goal ?: profile?.goal ?: Constants.DEFAULT_GOAL
    val km = Constants.kmForSteps(steps)
    val kcal = Constants.kcalForSteps(steps, profile?.weightKg ?: Constants.DEFAULT_WEIGHT_KG)
    val progress = if (goal > 0) (steps.toFloat() / goal).coerceIn(0f, 1f) else 0f
    val week = last7Steps
    val weekTotal = week?.sum() ?: 0
    // Average over the 7 calendar days shown, days with no data
    // counting as 0 — the same 7 days the bars show.
    val weekAvg = if (week != null) weekTotal / 7 else 0
    // Active minutes: today from the grouped map (0 when no finished
    // walk today), and the 7-day total over the same days the chart shows.
    val weekFrom = todayDate.minusDays(6)
    val activeByDate = activeMinutesByDate
    val todayActiveMin = activeByDate?.get(Dates.format(todayDate)) ?: 0
    val weekActiveTotal = if (activeByDate != null) {
        (0..6).sumOf { offset ->
            activeByDate[Dates.format(weekFrom.plusDays(offset.toLong()))] ?: 0
        }
    } else 0

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MashyScreenSidePadding),
        // Defect 8: the shared 20dp section rhythm.
        verticalArrangement = Arrangement.spacedBy(MashySectionGap)
    ) {
        // Header with back — same pattern as HistoryScreen.
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.back)
                )
            }
            Text(
                text = stringResource(R.string.steps_title),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }

        val loaded = profile != null && today != null && week != null && streak != null &&
            activeMinutesByDate != null
        if (!loaded && loadError) {
            Text(
                text = stringResource(R.string.common_error),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Button(onClick = { navController.popBackStack() }) {
                Text(
                    stringResource(R.string.common_back),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        } else if (!loaded) {
            Spacer(modifier = Modifier.height(48.dp))
            CircularProgressIndicator()
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.loading),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        } else {
            // ---- Today card ----
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                ),
                shape = RoundedCornerShape(24.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    // Date pill, like Samsung's "Today" pill — the real
                    // date, so the card is never ambiguous after midnight.
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = formatDisplayDate(Dates.format(todayDate), arabic),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = formatNum(steps, arabic),
                                style = MaterialTheme.typography.displayMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = stringResource(R.string.steps_steps),
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = formatKm(km, arabic) + " " +
                                    stringResource(R.string.common_km),
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = formatKcal(kcal, arabic) + " " +
                                    stringResource(R.string.common_kcal),
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surface
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = formatNum(0, arabic),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stringResource(
                                R.string.steps_goal_fmt,
                                formatNum(goal, arabic)
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        // Active minutes today, from FINISHED walks
                        // only — 0 when no walk today, never invented.
                        text = stringResource(
                            R.string.steps_active_today_fmt,
                            pluralStringResource(
                                R.plurals.act_min_fmt,
                                todayActiveMin,
                                formatNum(todayActiveMin, arabic)
                            )
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // ---- Steps over last 7 days ----
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                ),
                shape = RoundedCornerShape(24.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.steps_last_7_days),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .border(
                                    1.dp,
                                    MaterialTheme.colorScheme.onSurfaceVariant,
                                    RoundedCornerShape(8.dp)
                                )
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.steps_avg_fmt,
                                    formatNum(weekAvg, arabic)
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    val days = week ?: List(7) { 0 }
                    val maxSteps = (days.maxOrNull() ?: 0).coerceAtLeast(1)
                    // The goal line must stay inside the chart even on
                    // a week where no day reached it, so the scale
                    // covers the current daily goal too. Bars and both
                    // lines share this scale, so a bar that crosses
                    // the goal line is exactly a goal-met day.
                    val chartMax = maxSteps.coerceAtLeast(goal).coerceAtLeast(1)
                    // Samsung Health mini-chart language: solid green
                    // for a goal-met day, the same green faded to a
                    // pale grey-green for a missed day. Theme primary
                    // keeps both correct in light and dark themes.
                    val hitColor = MaterialTheme.colorScheme.primary
                    val missedColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)
                    val avgColor = MaterialTheme.colorScheme.onSurfaceVariant
                    // Amber, the theme tertiary: distinct from the
                    // green bars and the grey dashed average line.
                    val goalColor = MaterialTheme.colorScheme.tertiary
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                    ) {
                        val slot = size.width / 7f
                        val barWidth = slot * 0.5f
                        val chartHeight = size.height
                        // RTL: the Canvas draws in raw coordinates, but
                        // the day-label Row below is RTL-aware — in
                        // Arabic the oldest day sits at the far right.
                        // Mirror the bar position so each bar stays
                        // under its own label in both directions.
                        val rtl = layoutDirection == LayoutDirection.Rtl
                        days.forEachIndexed { index, value ->
                            // A day with no data is an honest 4 dp tick,
                            // never a fabricated height.
                            val barHeight = if (value <= 0) 4.dp.toPx()
                            else (chartHeight * value.toFloat() / chartMax)
                                .coerceAtLeast(4.dp.toPx())
                            val drawIndex = if (rtl) 6 - index else index
                            val left = drawIndex * slot + (slot - barWidth) / 2f
                            val top = chartHeight - barHeight
                            drawRoundRect(
                                // Goal-met vs missed is judged against
                                // the current daily goal — the same goal
                                // the Today card shows and the goal line
                                // marks, so colour and line agree.
                                color = if (goal > 0 && value >= goal) hitColor
                                else missedColor,
                                topLeft = Offset(left, top),
                                size = androidx.compose.ui.geometry.Size(barWidth, barHeight),
                                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                            )
                        }
                        // Both lines are inset by half the stroke width
                        // so a line at the chart edge (goal == chartMax,
                        // average == 0) is not half-clipped by the
                        // Canvas top/bottom edge.
                        val halfStroke = 2.dp.toPx() / 2f
                        fun insetY(y: Float) =
                            y.coerceIn(halfStroke, chartHeight - halfStroke)
                        // Solid goal line at the current daily goal's
                        // height, drawn over the bars so it is never
                        // hidden behind one.
                        if (goal > 0) {
                            val goalY = insetY(
                                chartHeight - (chartHeight * goal.toFloat() / chartMax)
                            )
                            drawLine(
                                color = goalColor,
                                start = Offset(0f, goalY),
                                end = Offset(size.width, goalY),
                                strokeWidth = 2.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                        }
                        // Dotted average line across the chart, at the
                        // average's height (0 average sits on the baseline).
                        // Drawn last — after the goal line — so when
                        // goal == average the dashes still show over
                        // the solid line instead of being hidden by it.
                        val avgY = insetY(
                            chartHeight - (chartHeight * weekAvg.toFloat() / chartMax)
                        )
                        drawLine(
                            color = avgColor,
                            start = Offset(0f, avgY),
                            end = Offset(size.width, avgY),
                            strokeWidth = 2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f),
                            cap = StrokeCap.Round
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        (0..6).forEach { offset ->
                            val date: LocalDate = todayDate.minusDays((6 - offset).toLong())
                            Text(
                                text = formatPlainInt(date.dayOfMonth, arabic),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (offset == 6) FontWeight.Bold else FontWeight.Normal,
                                color = if (offset == 6) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    // Legend for the bar/line language above. Rows are
                    // RTL-aware, so the swatch stays next to its label
                    // in Arabic too; labels shrink to one line, never wrap.
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 12.dp, height = 8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(hitColor)
                            )
                            Text(
                                text = stringResource(R.string.steps_legend_goal_met),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 12.dp, height = 8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(missedColor)
                            )
                            Text(
                                text = stringResource(R.string.steps_legend_goal_missed),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 16.dp, height = 2.dp)
                                    .clip(RoundedCornerShape(1.dp))
                                    .background(goalColor)
                            )
                            Text(
                                text = stringResource(R.string.steps_legend_goal),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (weekTotal == 0) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.steps_no_data),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    // Active minutes this week, per day: same 7 days
                    // as the chart, oldest first, each row one line
                    // (D12). A day with no finished walk reads 0 min.
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = stringResource(
                            R.string.steps_active_week_fmt,
                            pluralStringResource(
                                R.plurals.act_min_fmt,
                                weekActiveTotal,
                                formatNum(weekActiveTotal, arabic)
                            )
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    (0..6).forEach { offset ->
                        val date: LocalDate = weekFrom.plusDays(offset.toLong())
                        val dayMin = activeByDate?.get(Dates.format(date)) ?: 0
                        Text(
                            text = stringResource(
                                R.string.steps_active_day_fmt,
                                formatPlainInt(date.dayOfMonth, arabic),
                                pluralStringResource(
                                    R.plurals.act_min_fmt,
                                    dayMin,
                                    formatNum(dayMin, arabic)
                                )
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // ---- Badge progress ----
            val currentStreak = streak?.currentStreak ?: 0
            val longestStreak = streak?.longestStreak ?: 0
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                ),
                shape = RoundedCornerShape(24.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = stringResource(R.string.steps_badge_progress),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        // Honest wording from the real N: no fake
                        // "doing great" when the streak is 0.
                        text = if (currentStreak > 0) {
                            pluralStringResource(
                                R.plurals.steps_badge_streak_fmt,
                                currentStreak,
                                formatNum(currentStreak, arabic)
                            )
                        } else {
                            stringResource(R.string.steps_badge_none)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    // Dots 1-10, like Samsung's badge track: the first
                    // N (capped at 10) are checked, where N is the real
                    // current goal-met streak from Repository.computeStreak.
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        (1..10).forEach { n ->
                            val checked = n <= currentStreak.coerceAtMost(10)
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (checked) MashyGreen
                                        else MaterialTheme.colorScheme.surface
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (checked) {
                                    Icon(
                                        Icons.Filled.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(modifier = Modifier.fillMaxWidth()) {
                        (1..10).forEach { n ->
                            Text(
                                text = formatPlainInt(n, arabic),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    if (longestStreak > 0) {
                        Text(
                            text = pluralStringResource(
                                R.plurals.steps_longest_fmt,
                                longestStreak,
                                formatNum(longestStreak, arabic)
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    earnedStreakBadges?.let { earned ->
                        Text(
                            text = pluralStringResource(
                                R.plurals.steps_badges_earned_fmt,
                                earned,
                                formatNum(earned, arabic)
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
