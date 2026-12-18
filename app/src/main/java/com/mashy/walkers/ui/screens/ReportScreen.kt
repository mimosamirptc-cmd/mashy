package com.mashy.walkers.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.MashyFeatures
import com.mashy.walkers.data.Streak
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.LabelChip
import com.mashy.walkers.ui.design.MetricHero
import com.mashy.walkers.ui.design.MetricTile
import com.mashy.walkers.ui.design.PeriodBar
import com.mashy.walkers.ui.design.PeriodBarChart
import com.mashy.walkers.ui.design.SegmentedTabs
import com.mashy.walkers.ui.design.StateKind
import com.mashy.walkers.ui.design.StateView
import com.mashy.walkers.ui.design.TextButton
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatKcal
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.formatPlainInt
import com.mashy.walkers.ui.parseStrictIsoDate
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashySpacing
import kotlinx.coroutines.CancellationException
import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale

private val KNOWN_PERIODS = setOf("week", "month", "year")

private fun normalisePeriod(period: String): String =
    if (period in KNOWN_PERIODS) period else "week"

private val MIN_MONTH = LocalDate.of(2020, 1, 1)

private fun stepMonth(year: Int, month: Int, deltaMonths: Long, today: LocalDate): Pair<Int, Int> {
    val stepped = LocalDate.of(year, month, 1).plusMonths(deltaMonths)
    val clamped = stepped.coerceIn(MIN_MONTH, LocalDate.of(today.year, today.monthValue, 1))
    return clamped.year to clamped.monthValue
}

/**
 * R4a Reports (design 5.10): SegmentedTabs + period arrows,
 * hero total, bar chart, 4 MetricTiles, goal days X/Y, best
 * streak in the period. Load logic, clamps, period-streak
 * simulation and honest states unchanged from pre-R4a.
 * No share/export exists on this screen to change.
 */
data class ReportState(
    val arabic: Boolean = false,
    val loaded: Boolean = false,
    val loadError: Boolean = false,
    val period: String = "week",
    val periodLabel: String = "",
    val bars: List<PeriodBar> = emptyList(),
    val barLabelStep: Int = 1,
    val goal: Int? = null,
    val totalSteps: Int = 0,
    val totalKm: Double = 0.0,
    val totalKcal: Double = 0.0,
    val goalDays: Int = 0,
    val daysCount: Int = 0,
    val totalActiveMin: Int = 0,
    val totalWalks: Int = 0,
    val bestStreak: Int? = null,
    val streakNow: Int? = null,
    val streakIsCurrentPeriod: Boolean = true,
    val freezesLeft: Int? = null,
    val canPrev: Boolean = true,
    val canNext: Boolean = false,
    val isSample: Boolean = false
) {
    val isEmpty: Boolean get() = totalSteps == 0 && totalWalks == 0
}

data class ReportCallbacks(
    val onBack: () -> Unit = {},
    val onSelectPeriod: (String) -> Unit = {},
    val onShift: (Long) -> Unit = {},
    val onShiftYear10: (Long) -> Unit = {},
    val onRetry: () -> Unit = {}
)

@Composable
fun ReportScreen(navController: NavController, period: String = "week") {
    val repository = AppContainer.repository
    val features = AppContainer.features
    val profile by repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"
    var currentDate by remember { mutableStateOf(Dates.todayLocalDate()) }
    val today = currentDate
    val todayStr = Dates.format(today)
    var year by rememberSaveable { mutableStateOf(today.year) }
    var viewedMonthYear by rememberSaveable { mutableStateOf(today.year) }
    var viewedMonth by rememberSaveable { mutableStateOf(today.monthValue) }
    var selectedPeriod by rememberSaveable { mutableStateOf(normalisePeriod(period)) }
    var viewedWeekStartIso by rememberSaveable {
        mutableStateOf(Dates.format(Dates.weekStart(today)))
    }
    var lastNavPeriod by rememberSaveable { mutableStateOf(normalisePeriod(period)) }
    var weekReport by remember { mutableStateOf<MashyFeatures.WeekReport?>(null) }
    var monthReport by remember { mutableStateOf<MashyFeatures.MonthReport?>(null) }
    var yearReport by remember { mutableStateOf<MashyFeatures.YearReport?>(null) }
    var periodStreak by remember { mutableStateOf<Streak.Result?>(null) }
    var elapsedRows by remember {
        mutableStateOf<List<com.mashy.walkers.data.DailyStepEntity>>(emptyList())
    }
    var elapsedActiveMin by remember { mutableIntStateOf(0) }
    var elapsedWalks by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf(false) }
    var loadGen by remember { mutableIntStateOf(0) }
    var reloadToken by remember { mutableIntStateOf(0) }

    LaunchedEffect(period) {
        val normalised = normalisePeriod(period)
        if (normalised != lastNavPeriod) {
            lastNavPeriod = normalised
            selectedPeriod = normalised
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val now = Dates.todayLocalDate()
        if (year == currentDate.year) year = now.year
        if (viewedMonthYear == currentDate.year && viewedMonth == currentDate.monthValue) {
            viewedMonthYear = now.year
            viewedMonth = now.monthValue
        }
        currentDate = now
    }
    LaunchedEffect(selectedPeriod, year, viewedMonthYear, viewedMonth, viewedWeekStartIso, reloadToken, currentDate) {
        val gen = loadGen + 1
        loadGen = gen
        weekReport = null
        monthReport = null
        yearReport = null
        periodStreak = null
        loading = true
        loadError = false
        try {
            when (selectedPeriod) {
                "month" -> monthReport = features.monthReport(viewedMonthYear, viewedMonth)
                "year" -> yearReport = features.yearReport(year)
                else -> weekReport = features.weekReport(Dates.parse(viewedWeekStartIso))
            }
            val periodStart: LocalDate
            val periodEnd: LocalDate
            when (selectedPeriod) {
                "month" -> {
                    periodStart = LocalDate.of(viewedMonthYear, viewedMonth, 1)
                    periodEnd = minOf(periodStart.plusMonths(1).minusDays(1), today)
                }
                "year" -> {
                    periodStart = LocalDate.of(year, 1, 1)
                    periodEnd = if (year == today.year) today else LocalDate.of(year, 12, 31)
                }
                else -> {
                    periodStart = Dates.parse(viewedWeekStartIso)
                    periodEnd = minOf(periodStart.plusDays(6), today)
                }
            }
            val rows = repository.daysInRange(Dates.format(periodStart), Dates.format(periodEnd))
                .filter { parseStrictIsoDate(it.date) != null }
            elapsedRows = rows
            elapsedActiveMin = repository.activeMinutesInRange(
                Dates.format(periodStart), Dates.format(periodEnd)
            )
            elapsedWalks = repository.walksFinishedInRange(
                Dates.format(periodStart), Dates.format(periodEnd)
            ).size
            periodStreak = if (rows.isEmpty() || rows.sumOf { it.steps.coerceAtLeast(0) } == 0) null else Streak.fromDailySteps(
                rows, startingFreezes = 1, today = today,
                periodStart = periodStart, periodEnd = periodEnd
            )
            if (loadGen == gen) loadError = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (loadGen == gen) loadError = true
        } finally {
            if (loadGen == gen) loading = false
        }
    }

    val locale = if (arabic) Locale("ar", "EG") else Locale.US
    ReportContent(
        state = buildReportState(
            arabic, !loading, loadError, selectedPeriod, today, todayStr,
            year, viewedMonthYear, viewedMonth,
            weekReport, monthReport, yearReport, periodStreak, locale,
            elapsedRows, elapsedActiveMin, elapsedWalks,
            profile?.weightKg ?: com.mashy.walkers.data.Constants.DEFAULT_WEIGHT_KG,
            Dates.parse(viewedWeekStartIso)
        ),
        callbacks = ReportCallbacks(
            onBack = { navController.popBackStack() },
            onSelectPeriod = { selectedPeriod = it },
            onShift = { delta ->
                when (selectedPeriod) {
                    "month" -> {
                        val (y, m) = stepMonth(viewedMonthYear, viewedMonth, delta, today)
                        viewedMonthYear = y
                        viewedMonth = m
                    }
                    "year" -> year = (year + delta.toInt()).coerceIn(2020, today.year)
                    else -> {
                        val shifted = Dates.parse(viewedWeekStartIso)
                            .plusWeeks(delta)
                        viewedWeekStartIso = Dates.format(
                            shifted.coerceIn(
                                Dates.weekStart(LocalDate.of(2020, 1, 1)),
                                Dates.weekStart(today)
                            )
                        )
                    }
                }
            },
            onShiftYear10 = { delta ->
                year = (year + delta.toInt()).coerceIn(2020, today.year)
            },
            onRetry = { reloadToken++ }
        )
    )
}

private fun buildReportState(
    arabic: Boolean, loaded: Boolean, loadError: Boolean, period: String,
    today: LocalDate, todayStr: String, year: Int,
    viewedMonthYear: Int, viewedMonth: Int,
    weekReport: MashyFeatures.WeekReport?,
    monthReport: MashyFeatures.MonthReport?,
    yearReport: MashyFeatures.YearReport?,
    periodStreak: Streak.Result?, locale: Locale,
    elapsedRows: List<com.mashy.walkers.data.DailyStepEntity> = emptyList(),
    elapsedActiveMin: Int = 0,
    elapsedWalks: Int = 0,
    weightKg: Int = com.mashy.walkers.data.Constants.DEFAULT_WEIGHT_KG,
    viewedWeekStart: LocalDate = today
): ReportState {
    // Honest elapsed totals: future-dated rows never inflate
    // the hero or goal-days beyond the elapsed denominator.
    val elapsedTotalSteps = elapsedRows.sumOf { it.steps.coerceAtLeast(0) }
    val elapsedGoalDays = elapsedRows.count { it.goal > 0 && it.steps >= it.goal }
    val rowDates = elapsedRows.map { it.date }.toSet()
    val elapsedKm = com.mashy.walkers.data.Constants.kmForSteps(elapsedTotalSteps)
    val elapsedKcal = com.mashy.walkers.data.Constants.kcalForSteps(elapsedTotalSteps, weightKg)
    val isCurrentPeriod = when (period) {
        "month" -> viewedMonthYear == today.year && viewedMonth == today.monthValue
        "year" -> year == today.year
        else -> viewedWeekStart == Dates.weekStart(today)
    }
    val base = ReportState(
        arabic = arabic, loaded = loaded, loadError = loadError,
        period = period, bestStreak = periodStreak?.longestStreak,
        streakNow = periodStreak?.currentStreak,
        streakIsCurrentPeriod = isCurrentPeriod,
        freezesLeft = periodStreak?.freezesLeft
    )
    fun dayBar(
        dateStr: String, steps: Int, goal: Int, label: String,
        narrowLabel: String? = null
    ): PeriodBar {
        val date = Dates.parse(dateStr)
        return PeriodBar(
            // Missing day = gap, stored zero = real zero.
            label = label, narrowLabel = narrowLabel,
            value = if (dateStr in rowDates) steps else null,
            goalMet = goal > 0 && steps >= goal,
            isToday = dateStr == todayStr,
            detailDate = dateStr,
            detailGoal = goal.takeIf { it > 0 }
        )
    }
    return when (period) {
        "month" -> {
            val report = monthReport
            val viewed = LocalDate.of(viewedMonthYear, viewedMonth, 1)
            base.copy(
                periodLabel = Month.of(viewedMonth)
                    .getDisplayName(TextStyle.FULL, locale) + " " +
                    formatPlainInt(viewedMonthYear, arabic),
                canPrev = viewed > MIN_MONTH,
                canNext = viewed < LocalDate.of(today.year, today.monthValue, 1),
                bars = report?.days?.filter { it.date <= todayStr }?.map {
                    dayBar(it.date, it.steps, it.goal,
                        formatPlainInt(Dates.parse(it.date).dayOfMonth, arabic))
                } ?: emptyList(),
                barLabelStep = 2,
                goal = report?.days?.firstOrNull()?.goal,
                totalSteps = elapsedTotalSteps,
                totalKm = elapsedKm,
                totalKcal = elapsedKcal,
                goalDays = elapsedGoalDays,
                daysCount = report?.days?.count { it.date <= todayStr } ?: 0,
                totalActiveMin = elapsedActiveMin,
                totalWalks = elapsedWalks
            )
        }
        "year" -> {
            val report = yearReport
            base.copy(
                periodLabel = formatPlainInt(year, arabic),
                canPrev = year > 2020,
                canNext = year < today.year,
                bars = report?.months
                    ?.filter { year < today.year || it.month <= today.monthValue }
                    ?.map { month ->
                        PeriodBar(
                            label = Month.of(month.month)
                                .getDisplayName(TextStyle.SHORT, locale),
                            narrowLabel = Month.of(month.month)
                                .getDisplayName(TextStyle.NARROW, locale),
                            value = if (elapsedRows.none {
                                    it.date.take(7) ==
                                        "%04d-%02d".format(year, month.month)
                                }
                            ) {
                                null
                            } else {
                                month.totalSteps
                            },
                            goalMet = false,
                            isToday = year == today.year && month.month == today.monthValue,
                            detailGoalDays = elapsedRows.count {
                                it.date.take(7) ==
                                    "%04d-%02d".format(year, month.month) &&
                                    it.goal > 0 && it.steps >= it.goal
                            },
                            detailMonthLabel = Month.of(month.month)
                                .getDisplayName(TextStyle.FULL, locale) +
                                " " + formatPlainInt(year, arabic)
                        )
                    } ?: emptyList(),
                totalSteps = elapsedTotalSteps,
                totalKm = elapsedKm,
                totalKcal = elapsedKcal,
                goalDays = elapsedGoalDays,
                daysCount = report?.months?.sumOf { month ->
                    month.days.count { it.date <= todayStr }
                } ?: 0,
                totalActiveMin = elapsedActiveMin,
                totalWalks = elapsedWalks
            )
        }
        else -> {
            val report = weekReport
            base.copy(
                periodLabel = shortWeekLabel(viewedWeekStart, viewedWeekStart.plusDays(6), arabic),
                canPrev = viewedWeekStart > LocalDate.of(2020, 1, 1),
                canNext = viewedWeekStart < Dates.weekStart(today),
                bars = report?.days?.filter { it.date <= todayStr }?.map {
                    dayBar(
                        it.date, it.steps, it.goal,
                        Dates.parse(it.date).dayOfWeek
                            .getDisplayName(TextStyle.SHORT, locale),
                        Dates.parse(it.date).dayOfWeek
                            .getDisplayName(TextStyle.NARROW, locale)
                    )
                } ?: emptyList(),
                goal = report?.days?.firstOrNull()?.goal,
                totalSteps = elapsedTotalSteps,
                totalKm = elapsedKm,
                totalKcal = elapsedKcal,
                goalDays = elapsedGoalDays,
                daysCount = report?.days?.count { it.date <= todayStr } ?: 0,
                totalActiveMin = elapsedActiveMin,
                totalWalks = elapsedWalks
            )
        }
    }
}

@Composable
fun ReportContent(
    state: ReportState,
    callbacks: ReportCallbacks = ReportCallbacks()
) {
    val colors = LocalMashyColors.current
    val arabic = state.arabic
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
                text = stringResource(
                    when (state.period) {
                        "month" -> R.string.rep_title_month
                        "year" -> R.string.rep_title_year
                        else -> R.string.rep_title_week
                    }
                ),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (state.isSample) {
                LabelChip(stringResource(R.string.design_catalog_example))
            }
        }
        val periods = listOf("week", "month", "year")
        SegmentedTabs(
            options = listOf(
                stringResource(R.string.rep_period_week),
                stringResource(R.string.rep_period_month),
                stringResource(R.string.rep_period_year)
            ),
            selectedIndex = periods.indexOf(state.period).coerceAtLeast(0),
            onSelect = { callbacks.onSelectPeriod(periods[it]) }
        )
        run {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (state.period == "year") {
                    TextButton(
                        text = "−" + formatNum(10, arabic),
                        onClick = { callbacks.onShiftYear10(-10) },
                        enabled = state.canPrev
                    )
                }
                IconButton(onClick = { callbacks.onShift(-1) }, enabled = state.canPrev) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(
                            when (state.period) {
                                "month" -> R.string.rep_month_prev
                                "year" -> R.string.rep_year_prev
                                else -> R.string.period_prev
                            }
                        ),
                        tint = colors.onSurface
                    )
                }
                FitText(
                    text = if (state.period == "week" &&
                        state.periodLabel.isNotBlank()
                    ) {
                        stringResource(R.string.rep_week_of_fmt, state.periodLabel)
                    } else {
                        state.periodLabel
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { callbacks.onShift(1) }, enabled = state.canNext) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = stringResource(
                            when (state.period) {
                                "month" -> R.string.rep_month_next
                                "year" -> R.string.rep_year_next
                                else -> R.string.period_next
                            }
                        ),
                        tint = colors.onSurface
                    )
                }
                if (state.period == "year") {
                    TextButton(
                        text = "+" + formatNum(10, arabic),
                        onClick = { callbacks.onShiftYear10(10) },
                        enabled = state.canNext
                    )
                }
            }
        when {
            state.loadError -> StateView(
                kind = StateKind.ERROR,
                title = stringResource(R.string.rep_load_error),
                actionLabel = stringResource(R.string.common_retry),
                onAction = callbacks.onRetry
            )
            !state.loaded -> StateView(
                kind = StateKind.LOADING,
                title = stringResource(R.string.common_loading)
            )
            state.isEmpty -> StateView(
                kind = StateKind.EMPTY,
                title = stringResource(R.string.rep_no_data)
            )
            else -> {
                MetricHero(
                    value = formatNum(state.totalSteps, arabic),
                    unit = stringResource(R.string.steps_steps),
                    label = stringResource(R.string.rep_total_steps),
                    progressCaption = pluralStringResource(
                        R.plurals.rep_goal_days_fmt, state.goalDays,
                        formatNum(state.goalDays, arabic),
                        formatNum(state.daysCount, arabic)
                    ),
                    color = colors.metricSteps
                )
                DesignCard {
                    PeriodBarChart(
                        bars = state.bars.map { bar ->
                            bar.copy(
                                detailLabel = when {
                                    bar.detailMonthLabel != null ->
                                        if (bar.value == null) {
                                            stringResource(
                                                R.string.steps_month_no_data_fmt,
                                                bar.detailMonthLabel
                                            )
                                        } else {
                                            stringResource(
                                                R.string.steps_month_detail_fmt,
                                                bar.detailMonthLabel,
                                                formatNum(bar.value, arabic),
                                                formatNum(
                                                    bar.detailGoalDays ?: 0,
                                                    arabic
                                                )
                                            )
                                        }
                                    bar.detailDate != null ->
                                        if (bar.value == null) {
                                            stringResource(
                                                R.string.steps_day_no_data_fmt,
                                                formatDisplayDate(
                                                    bar.detailDate, arabic
                                                ),
                                                formatNum(
                                                    bar.detailGoal
                                                        ?: state.goal ?: 0,
                                                    arabic
                                                )
                                            )
                                        } else {
                                            stringResource(
                                                R.string.steps_day_detail_fmt,
                                                formatDisplayDate(
                                                    bar.detailDate, arabic
                                                ),
                                                formatNum(bar.value, arabic),
                                                formatNum(
                                                    bar.detailGoal
                                                        ?: state.goal ?: 0,
                                                    arabic
                                                )
                                            )
                                        }
                                    else -> bar.detailLabel
                                }
                            )
                        },
                        goal = state.goal,
                        goalLabel = state.goal?.let {
                            stringResource(R.string.steps_goal_fmt, formatNum(it, arabic))
                        },
                        labelStep = state.barLabelStep
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(MashySpacing.cardGap)) {
                    MetricTile(
                        icon = Icons.Outlined.Place,
                        value = formatKm(state.totalKm, arabic) + " " +
                            stringResource(R.string.common_km),
                        label = stringResource(R.string.rep_tiles_distance),
                        color = colors.metricDistance,
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        icon = Icons.Outlined.LocalFireDepartment,
                        value = formatKcal(state.totalKcal, arabic) + " " +
                            stringResource(R.string.common_kcal),
                        label = stringResource(R.string.rep_tiles_calories),
                        color = colors.metricCalories,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(MashySpacing.cardGap)) {
                    MetricTile(
                        icon = Icons.Outlined.Timer,
                        value = pluralStringResource(
                            R.plurals.act_min_fmt, state.totalActiveMin,
                            formatNum(state.totalActiveMin, arabic)
                        ),
                        label = stringResource(R.string.rep_tiles_active),
                        color = colors.metricActive,
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        icon = Icons.AutoMirrored.Filled.DirectionsWalk,
                        value = pluralStringResource(
                            R.plurals.rep_walks_fmt, state.totalWalks,
                            formatNum(state.totalWalks, arabic)
                        ),
                        label = stringResource(R.string.rep_tiles_walks),
                        color = colors.metricSteps,
                        modifier = Modifier.weight(1f)
                    )
                }
                state.bestStreak?.let { best ->
                    DesignCard {
                        FitText(
                            text = stringResource(
                                R.string.rep_best_streak_fmt,
                                pluralStringResource(
                                    R.plurals.home_day_streak, best,
                                    formatNum(best, arabic)
                                )
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface
                        )
                        state.streakNow?.let { now ->
                            Spacer(Modifier.height(MashySpacing.xs))
                            FitText(
                                text = pluralStringResource(
                                    if (state.streakIsCurrentPeriod) {
                                        R.plurals.rep_streak_now_fmt
                                    } else {
                                        R.plurals.rep_streak_period_end_fmt
                                    },
                                    now, formatNum(now, arabic)
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant
                            )
                        }
                        state.freezesLeft?.let { freezes ->
                            FitText(
                                text = pluralStringResource(
                                    R.plurals.home_freezes_left, freezes,
                                    formatNum(freezes, arabic)
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(MashySpacing.xs))
                        androidx.compose.material3.Text(
                            text = stringResource(R.string.rep_streak_freeze_explainer),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                        androidx.compose.material3.Text(
                            text = stringResource(R.string.rep_streak_freezes_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(MashySpacing.l))
    }
}
}

/** Screenshot sample state, clearly labelled مثال/Example. */
internal fun reportSampleState(arabic: Boolean): ReportState {
    // 12 elapsed days of December (today = Dec 12 in sample).
    val steps = listOf(
        8200, 10400, 6100, 12300, 9800, 7600,
        11200, 5400, 10100, 8900, 6700, 8420
    )
    return ReportState(
        arabic = arabic, loaded = true, period = "month",
        periodLabel = if (arabic) "ديسمبر ٢٠٢٦" else "December 2026",
        bars = steps.mapIndexed { index, value ->
            PeriodBar(
                label = formatPlainInt(index + 1, arabic),
                value = value, goalMet = value >= 10000,
                isToday = index == 11
            )
        },
        barLabelStep = 2, goal = 10000,
        totalSteps = steps.sum(), totalKm = 186.4, totalKcal = 11020.0,
        goalDays = 4, daysCount = 12, totalActiveMin = 640, totalWalks = 18,
        bestStreak = 6, streakNow = 4, freezesLeft = 2,
        canPrev = true, canNext = false, isSample = true
    )
}
