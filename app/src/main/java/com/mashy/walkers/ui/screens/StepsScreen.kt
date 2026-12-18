package com.mashy.walkers.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.DailyStepEntity
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.Levels
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.LabelChip
import com.mashy.walkers.ui.design.MetricHero
import com.mashy.walkers.ui.design.MetricSource
import com.mashy.walkers.ui.design.MetricTile
import com.mashy.walkers.ui.design.PeriodBar
import com.mashy.walkers.ui.design.PeriodBarChart
import com.mashy.walkers.ui.design.SegmentedTabs
import com.mashy.walkers.ui.design.SourceTag
import com.mashy.walkers.ui.design.StateKind
import com.mashy.walkers.ui.design.StateView
import com.mashy.walkers.ui.design.WeeklyDay
import com.mashy.walkers.ui.design.WeeklyGoalChart
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatKcal
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.formatPlainInt
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashySpacing
import kotlinx.coroutines.CancellationException
import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale

/**
 * R4a Steps screen: SegmentedTabs Day/Week/Month/Year +
 * period arrows. Hero total + goal days, WeeklyGoalChart for
 * the week, day bars with goal line for the month, month
 * bars for the year. Missing days are gaps, never zero bars.
 * The Day view shows only what the data has (total /
 * distance / calories / active) — no hourly chart, because
 * daily_steps stores day totals only. Source tags per day
 * where sources are mixed. Badge progress card kept below.
 */
data class StepsState(
    val arabic: Boolean = false,
    val loaded: Boolean = false,
    val loadError: Boolean = false,
    val kind: PeriodKind = PeriodKind.WEEK,
    val anchor: LocalDate = LocalDate.of(2026, 12, 12),
    val today: LocalDate = LocalDate.of(2026, 12, 12),
    val rows: List<DailyStepEntity> = emptyList(),
    val goal: Int = Constants.DEFAULT_GOAL,
    val weightKg: Int = Constants.DEFAULT_WEIGHT_KG,
    val activeMinutes: Int = 0,
    val currentStreak: Int? = null,
    val longestStreak: Int = 0,
    val earnedStreakBadges: Int? = null,
    val isSample: Boolean = false
)

data class StepsCallbacks(
    val onBack: () -> Unit = {},
    val onSelectKind: (PeriodKind) -> Unit = {},
    val onShiftPeriod: (Long) -> Unit = {},
    val onRetry: () -> Unit = {}
)

@Composable
fun StepsScreen(navController: NavController) {
    val repository = AppContainer.repository
    val profile by repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"
    var todayDate by remember { mutableStateOf(Dates.todayLocalDate()) }
    var kindName by rememberSaveable { mutableStateOf(PeriodKind.WEEK.name) }
    val kind = PeriodKind.valueOf(kindName)
    var anchorIso by rememberSaveable {
        mutableStateOf(Dates.format(Dates.todayLocalDate()))
    }
    val anchor = Dates.parse(anchorIso)
    var state by remember { mutableStateOf(StepsState()) }
    var reloadToken by remember { mutableStateOf(0) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val resumed = Dates.todayLocalDate()
        if (resumed != todayDate) todayDate = resumed
    }

    LaunchedEffect(kind, anchorIso, todayDate, reloadToken, profile?.language) {
        // Never show the previous period under the new label.
        if (state.kind != kind || state.anchor != anchor) {
            state = state.copy(loaded = false, loadError = false)
        }
        try {
            repository.today()
            val range = PeriodMath.rangeFor(kind, anchor)
            val rows = repository.daysInRange(
                Dates.format(range.start),
                Dates.format(minOf(range.end, todayDate))
            )
            val activeMinutes = repository.activeMinutesInRange(
                Dates.format(range.start),
                Dates.format(minOf(range.end, todayDate))
            )
            val lifetimeRows = repository.lifetimeDailySteps()
            val streak = repository.computeStreak(lifetimeRows)
            val lifetimeKm = repository.lifetimeKm()
            val totalWalks = repository.totalWalks()
            state = StepsState(
                arabic = arabic,
                loaded = true,
                loadError = false,
                kind = kind,
                anchor = anchor,
                today = todayDate,
                rows = rows,
                goal = profile?.goal ?: Constants.DEFAULT_GOAL,
                weightKg = profile?.weightKg
                    ?: Constants.DEFAULT_WEIGHT_KG,
                activeMinutes = activeMinutes,
                currentStreak = streak.currentStreak,
                longestStreak = streak.longestStreak,
                earnedStreakBadges = Levels.badgesFor(
                    lifetimeKm, streak.longestStreak,
                    streak.currentStreak, totalWalks, arabic
                ).count { it.id.startsWith("streak-") }
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            state = state.copy(loadError = true)
        }
    }

    StepsContent(
        state = state.copy(arabic = arabic, kind = kind, anchor = anchor),
        callbacks = StepsCallbacks(
            onBack = { navController.popBackStack() },
            onSelectKind = { kindName = it.name },
            onShiftPeriod = { delta ->
                anchorIso = Dates.format(
                    PeriodMath.shift(kind, anchor, delta, todayDate)
                )
            },
            onRetry = { reloadToken++ }
        )
    )
}

@Composable
fun StepsContent(
    state: StepsState,
    callbacks: StepsCallbacks = StepsCallbacks()
) {
    val colors = LocalMashyColors.current
    val arabic = state.arabic
    val range = PeriodMath.rangeFor(state.kind, state.anchor)
    val total = PeriodMath.totalSteps(state.rows)
    val (goalMetDays, elapsedDays) = PeriodMath.goalDays(
        range, state.rows, state.today
    )
    val locale = if (arabic) Locale("ar", "EG") else Locale.US

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(rememberScrollState())
            .padding(MashySpacing.screenMargin),
        verticalArrangement = Arrangement.spacedBy(MashySpacing.cardGap)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = callbacks.onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                    tint = colors.onSurface
                )
            }
            FitText(
                text = stringResource(R.string.steps_title),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (state.isSample) {
                LabelChip(stringResource(R.string.design_catalog_example))
            }
        }

        val kinds = listOf(
            PeriodKind.DAY, PeriodKind.WEEK,
            PeriodKind.MONTH, PeriodKind.YEAR
        )
        SegmentedTabs(
            options = listOf(
                stringResource(R.string.period_day),
                stringResource(R.string.period_week),
                stringResource(R.string.period_month),
                stringResource(R.string.period_year)
            ),
            selectedIndex = kinds.indexOf(state.kind),
            onSelect = { callbacks.onSelectKind(kinds[it]) }
        )

        // Period arrows + label (‹ › mirror in RTL).
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { callbacks.onShiftPeriod(-1) },
                enabled = PeriodMath.canShift(
                    state.kind, state.anchor, -1, state.today
                )
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.period_prev),
                    tint = colors.onSurface
                )
            }
            FitText(
                text = periodLabel(state, range, locale),
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = { callbacks.onShiftPeriod(1) },
                enabled = PeriodMath.canShift(
                    state.kind, state.anchor, 1, state.today
                )
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = stringResource(R.string.period_next),
                    tint = colors.onSurface
                )
            }
        }

        when {
            state.loadError -> StateView(
                kind = StateKind.ERROR,
                title = stringResource(R.string.common_error),
                actionLabel = stringResource(R.string.common_retry),
                onAction = callbacks.onRetry
            )
            !state.loaded -> StateView(
                kind = StateKind.LOADING,
                title = stringResource(R.string.common_loading)
            )
            state.rows.isEmpty() -> {
                StateView(
                    kind = StateKind.EMPTY,
                    title = stringResource(R.string.steps_empty_title),
                    body = stringResource(R.string.steps_empty_body)
                )
                BadgeProgressCard(state)
            }
            else -> {
                MetricHero(
                    value = formatNum(total, arabic),
                    unit = stringResource(R.string.steps_steps),
                    label = stringResource(R.string.steps_period_total),
                    progressCaption = stringResource(
                        R.string.steps_goal_days_fmt,
                        formatNum(goalMetDays, arabic),
                        formatNum(elapsedDays, arabic)
                    ),
                    color = colors.metricSteps
                )
                DesignCard {
                    when (state.kind) {
                        PeriodKind.DAY -> DayTiles(state, total)
                        PeriodKind.WEEK -> {
                            val bars = PeriodMath.dayBars(
                                range, state.rows, state.today
                            )
                            // Pad future days of the current week
                            // as gaps so the chart keeps 7 slots.
                            val byDate = bars.associateBy { it.date }
                            val days = range.allDays().map { date ->
                                val bar = byDate[date]
                                WeeklyDay(
                                    label = date.dayOfWeek.getDisplayName(
                                        TextStyle.SHORT, locale
                                    ),
                                    steps = bar?.steps,
                                    isToday = date == state.today,
                                    narrowLabel = date.dayOfWeek
                                        .getDisplayName(
                                            TextStyle.NARROW, locale
                                        ),
                                    detailLabel = stepDayDetail(
                                        date, bar?.steps,
                                        bar?.goal?.takeIf { it > 0 }
                                            ?: state.goal, arabic
                                    )
                                )
                            }
                            // Average over elapsed days (gaps
                            // count as 0), like Samsung Health.
                            val average = if (bars.isEmpty()) 0
                            else bars.sumOf { it.steps ?: 0 } / bars.size
                            WeeklyGoalChart(
                                days = days,
                                goal = state.goal,
                                averageText = stringResource(
                                    R.string.steps_avg_fmt,
                                    formatNum(average, arabic)
                                )
                            )
                        }
                        PeriodKind.MONTH -> {
                            val bars = PeriodMath.dayBars(
                                range, state.rows, state.today
                            )
                            PeriodBarChart(
                                bars = bars.map { bar ->
                                    PeriodBar(
                                        label = formatPlainInt(
                                            bar.date.dayOfMonth, arabic
                                        ),
                                        value = bar.steps,
                                        goalMet = bar.goalMet,
                                        isToday = bar.date == state.today,
                                        detailLabel = stepDayDetail(
                                            bar.date, bar.steps,
                                            bar.goal.takeIf { it > 0 }
                                                ?: state.goal, arabic
                                        )
                                    )
                                },
                                goal = bars.lastOrNull { it.goal > 0 }?.goal
                                    ?: state.goal,
                                goalLabel = stringResource(
                                    R.string.steps_goal_fmt,
                                    formatNum(
                                        bars.lastOrNull { it.goal > 0 }?.goal
                                            ?: state.goal, arabic
                                    )
                                ),
                                labelStep = 2
                            )
                        }
                        PeriodKind.YEAR -> {
                            val bars = PeriodMath.monthBars(
                                range, state.rows, state.today
                            )
                            PeriodBarChart(
                                bars = bars.map { bar ->
                                    PeriodBar(
                                        label = bar.month.month
                                            .getDisplayName(
                                                TextStyle.SHORT, locale
                                            ),
                                        narrowLabel = bar.month.month
                                            .getDisplayName(
                                                TextStyle.NARROW, locale
                                            ),
                                        value = bar.steps,
                                        // No daily-goal colouring
                                        // at month scale.
                                        goalMet = false,
                                        isToday = bar.month ==
                                            state.today.withDayOfMonth(1),
                                        detailLabel = stepMonthDetail(
                                            bar.month, bar.steps,
                                            bar.goalDays, arabic, locale
                                        )
                                    )
                                },
                                goal = null
                            )
                        }
                    }
                }
                // Source tags per day where sources are mixed.
                val mixedDays = PeriodMath.dayBars(
                    range, state.rows, state.today
                ).filter { it.source == DaySource.MIXED }
                if (mixedDays.isNotEmpty() &&
                    state.kind != PeriodKind.YEAR
                ) {
                    DesignCard {
                        mixedDays.forEach { day ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                FitText(
                                    text = stringResource(
                                        R.string.steps_source_mixed_day_fmt,
                                        formatDisplayDate(
                                            Dates.format(day.date), arabic
                                        )
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                SourceTag(MetricSource.MIXED)
                            }
                        }
                    }
                }
                if (state.kind != PeriodKind.DAY) {
                    Row(
                        horizontalArrangement =
                            Arrangement.spacedBy(MashySpacing.cardGap)
                    ) {
                        MetricTile(
                            icon = Icons.Outlined.Place,
                            value = formatKm(
                                Constants.kmForSteps(total), arabic
                            ) + " " + stringResource(R.string.common_km),
                            label = stringResource(R.string.rep_tiles_distance),
                            color = colors.metricDistance,
                            modifier = Modifier.weight(1f)
                        )
                        MetricTile(
                            icon = Icons.Outlined.LocalFireDepartment,
                            value = formatKcal(
                                Constants.kcalForSteps(total, state.weightKg),
                                arabic
                            ) + " " + stringResource(R.string.common_kcal),
                            label = stringResource(R.string.rep_tiles_calories),
                            color = colors.metricCalories,
                            modifier = Modifier.weight(1f)
                        )
                        MetricTile(
                            icon = Icons.Outlined.Timer,
                            value = pluralStringResource(
                                R.plurals.act_min_fmt,
                                state.activeMinutes,
                                formatNum(state.activeMinutes, arabic)
                            ),
                            label = stringResource(R.string.rep_tiles_active),
                            color = colors.metricActive,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                BadgeProgressCard(state)
            }
        }
        Spacer(Modifier.height(MashySpacing.l))
    }
}

@Composable
private fun DayTiles(state: StepsState, total: Int) {
    val colors = LocalMashyColors.current
    val arabic = state.arabic
    Row(
        horizontalArrangement = Arrangement.spacedBy(MashySpacing.cardGap)
    ) {
        MetricTile(
            icon = Icons.AutoMirrored.Filled.DirectionsWalk,
            value = formatNum(total, arabic),
            label = stringResource(R.string.steps_steps),
            color = colors.metricSteps,
            modifier = Modifier.weight(1f)
        )
        MetricTile(
            icon = Icons.Outlined.Place,
            value = formatKm(Constants.kmForSteps(total), arabic) +
                " " + stringResource(R.string.common_km),
            label = stringResource(R.string.rep_tiles_distance),
            color = colors.metricDistance,
            modifier = Modifier.weight(1f)
        )
    }
    Spacer(Modifier.height(MashySpacing.cardGap))
    Row(
        horizontalArrangement = Arrangement.spacedBy(MashySpacing.cardGap)
    ) {
        MetricTile(
            icon = Icons.Outlined.LocalFireDepartment,
            value = formatKcal(
                Constants.kcalForSteps(total, state.weightKg), arabic
            ) + " " + stringResource(R.string.common_kcal),
            label = stringResource(R.string.rep_tiles_calories),
            color = colors.metricCalories,
            modifier = Modifier.weight(1f)
        )
        MetricTile(
            icon = Icons.Outlined.Timer,
            value = pluralStringResource(
                R.plurals.act_min_fmt, state.activeMinutes,
                formatNum(state.activeMinutes, arabic)
            ),
            label = stringResource(R.string.rep_tiles_active),
            color = colors.metricActive,
            modifier = Modifier.weight(1f)
        )
    }
    // The day's own source, honestly labelled.
    val row = state.rows.firstOrNull()
    val source = row?.let { PeriodMath.sourceOf(it) }
    if (source != null && source != DaySource.UNKNOWN) {
        Spacer(Modifier.height(MashySpacing.m))
        SourceTag(
            when (source) {
                DaySource.PHONE -> MetricSource.PHONE_SENSOR
                DaySource.HEALTH_CONNECT -> MetricSource.HEALTH_CONNECT
                DaySource.MANUAL -> MetricSource.MANUAL
                DaySource.MIXED -> MetricSource.MIXED
                DaySource.UNKNOWN -> MetricSource.MIXED
            }
        )
    }
}

@Composable
private fun BadgeProgressCard(state: StepsState) {
    val colors = LocalMashyColors.current
    val arabic = state.arabic
    val currentStreak = state.currentStreak ?: return
    DesignCard {
        FitText(
            text = stringResource(R.string.steps_badge_progress),
            style = MaterialTheme.typography.titleLarge,
            color = colors.onSurface
        )
        Spacer(Modifier.height(MashySpacing.s))
        androidx.compose.material3.Text(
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
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(MashySpacing.m))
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
                            if (checked) colors.primary
                            else colors.surfaceContainer
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (checked) {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = null,
                            tint = colors.onPrimary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(MashySpacing.xs))
        Row(modifier = Modifier.fillMaxWidth()) {
            (1..10).forEach { n ->
                FitText(
                    text = formatPlainInt(n, arabic),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        if (state.longestStreak > 0) {
            Spacer(Modifier.height(MashySpacing.s))
            FitText(
                text = pluralStringResource(
                    R.plurals.steps_longest_fmt,
                    state.longestStreak,
                    formatNum(state.longestStreak, arabic)
                ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
        }
        state.earnedStreakBadges?.let { earned ->
            FitText(
                text = pluralStringResource(
                    R.plurals.steps_badges_earned_fmt,
                    earned,
                    formatNum(earned, arabic)
                ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
        }
    }
}

private fun periodLabel(
    state: StepsState,
    range: PeriodRange,
    locale: Locale
): String {
    val arabic = state.arabic
    return when (state.kind) {
        PeriodKind.DAY -> formatDisplayDate(
            Dates.format(range.start), arabic
        )
        PeriodKind.WEEK -> shortWeekLabel(range.start, range.end, arabic)
        PeriodKind.MONTH -> Month.of(range.start.monthValue)
            .getDisplayName(TextStyle.FULL, locale) + " " +
            formatPlainInt(range.start.year, arabic)
        PeriodKind.YEAR -> formatPlainInt(range.start.year, arabic)
    }
}

/** Screenshot sample states, clearly labelled مثال/Example. */
internal fun stepsSampleState(
    arabic: Boolean,
    kind: PeriodKind
): StepsState {
    // Friday: the sample week (Sat-Fri) is fully elapsed.
    val today = LocalDate.of(2026, 12, 11)
    val range = PeriodMath.rangeFor(kind, today)
    val stepsByOffset = listOf(
        8200, 10400, 0, 6100, 12300, 9800, 8420, 7600, 11200, 5400,
        10100, 8900, 6700, 10800, 9200, 4800, 11500, 8300, 9900, 7200,
        10600, 8100, 5900, 12100, 9400, 7800, 10300, 8600, 6900, 10900, 8420
    )
    val rows = range.elapsedDays(today).mapIndexedNotNull { index, date ->
        // One honest gap in the week/month samples.
        if (kind != PeriodKind.YEAR && index == 2) {
            null
        } else {
            DailyStepEntity(
                date = Dates.format(date),
                steps = stepsByOffset[index % stepsByOffset.size],
                goal = 10000,
                backgroundSteps = stepsByOffset[index % stepsByOffset.size]
            )
        }
    }
    return StepsState(
        arabic = arabic,
        loaded = true,
        kind = kind,
        anchor = today,
        today = today,
        rows = rows,
        goal = 10000,
        activeMinutes = 96,
        currentStreak = 4,
        longestStreak = 9,
        earnedStreakBadges = 2,
        isSample = true
    )
}

internal fun stepsEmptySampleState(arabic: Boolean) = StepsState(
    arabic = arabic,
    loaded = true,
    kind = PeriodKind.WEEK,
    anchor = LocalDate.of(2026, 12, 12),
    today = LocalDate.of(2026, 12, 12),
    rows = emptyList(),
    currentStreak = 0,
    isSample = true
)


@Composable
private fun stepDayDetail(
    date: LocalDate, steps: Int?, goal: Int, arabic: Boolean
): String = if (steps == null) {
    stringResource(
        R.string.steps_day_no_data_fmt,
        formatDisplayDate(Dates.format(date), arabic),
        formatNum(goal, arabic)
    )
} else {
    stringResource(
        R.string.steps_day_detail_fmt,
        formatDisplayDate(Dates.format(date), arabic),
        formatNum(steps, arabic),
        formatNum(goal, arabic)
    )
}

@Composable
private fun stepMonthDetail(
    month: LocalDate, steps: Int?, goalDays: Int,
    arabic: Boolean, locale: Locale
): String {
    val label = month.month.getDisplayName(TextStyle.FULL, locale) +
        " " + formatPlainInt(month.year, arabic)
    return if (steps == null) {
        stringResource(R.string.steps_month_no_data_fmt, label)
    } else {
        stringResource(
            R.string.steps_month_detail_fmt, label,
            formatNum(steps, arabic), formatNum(goalDays, arabic)
        )
    }
}
