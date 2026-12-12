package com.mashy.walkers.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.CancellationException
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.MashyFeatures
import com.mashy.walkers.data.Streak
import com.mashy.walkers.ui.MashyCard
import com.mashy.walkers.ui.MashyScreenSidePadding
import com.mashy.walkers.ui.MashySectionGap
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatKcal
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.formatPlainInt
import com.mashy.walkers.ui.parseStrictIsoDate
import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale

private val KNOWN_PERIODS = setOf("week", "month", "year")

private fun normalisePeriod(period: String): String =
    if (period in KNOWN_PERIODS) period else "week"

/** Earliest month the month/year selectors can reach (the 2020 clamp). */
private val MIN_MONTH = LocalDate.of(2020, 1, 1)

/**
 * Step a viewed (year, month) by [deltaMonths], clamped to Jan 2020–
 * the current month (N4, same clamp logic as the year selector: the
 * step itself is clamped, not just the button state, so a same-frame
 * double-tap at a boundary cannot overshoot — see L-17 on the year
 * selector). Returns the clamped (year, month).
 */
private fun stepMonth(year: Int, month: Int, deltaMonths: Long, today: LocalDate): Pair<Int, Int> {
    val stepped = LocalDate.of(year, month, 1).plusMonths(deltaMonths)
    val clamped = stepped.coerceIn(MIN_MONTH, LocalDate.of(today.year, today.monthValue, 1))
    return clamped.year to clamped.monthValue
}

/**
 * Report for a period: "week" | "month" | "year".
 * Weekly: 7 day bars, totals, goal days. Monthly: per-day bars, totals,
 * with a month selector (Jan 2020–current month, ±1 step).
 * Yearly: 12 month bars with a year selector (2020–current year, ±1 and ±10 steps).
 * All numbers come from features.weekReport / monthReport / yearReport.
 *
 * The period switcher lives on this screen (H2), so month/year reports are
 * reachable from here, not only via the Profile entry point that passes
 * Routes.report("week"). An unknown nav-arg period falls back to "week"
 * (M13) so the title and body can never disagree. Back is always reachable:
 * loading / error states never hide it.
 */
@Composable
fun ReportScreen(navController: NavController, period: String = "week") {
    val repository = AppContainer.repository
    val features = AppContainer.features
    val profile by repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"

    // Date state (R7-11): composition-time vals went stale across
    // midnight — the load effect below is keyed on currentDate and the
    // resume effect refreshes it, so a resume on a new day reloads
    // the report for that day instead of showing yesterday's week/month.
    var currentDate by remember { mutableStateOf(Dates.todayLocalDate()) }
    val today = currentDate
    val todayStr = Dates.format(today)
    // rememberSaveable (L8): the year selector must survive rotation.
    // mutableStateOf (not mutableIntStateOf): primitive MutableState
    // has a built-in saver, so rememberSaveable needs no explicit
    // saver for it.
    var year by rememberSaveable { mutableStateOf(today.year) }
    // rememberSaveable (N4): the month selector must survive rotation,
    // like the year selector above. Viewed month, Jan 2020–current month.
    var viewedMonthYear by rememberSaveable { mutableStateOf(today.year) }
    var viewedMonth by rememberSaveable { mutableStateOf(today.monthValue) }
    var selectedPeriod by rememberSaveable { mutableStateOf(normalisePeriod(period)) }
    // Last nav-arg period actually applied. The effect below follows the
    // nav arg ONLY when it changes from outside: on rotation the effect
    // re-runs but lastNavPeriod (rememberSaveable) already equals the arg,
    // so a user tab switch is never reset back to the nav arg.
    var lastNavPeriod by rememberSaveable { mutableStateOf(normalisePeriod(period)) }
    var weekReport by remember { mutableStateOf<MashyFeatures.WeekReport?>(null) }
    var monthReport by remember { mutableStateOf<MashyFeatures.MonthReport?>(null) }
    var yearReport by remember { mutableStateOf<MashyFeatures.YearReport?>(null) }
    // Streak for the VIEWED period (L8), kept as a data class — never as an
    // encoded "streak:a:b:c" string that can silently mis-parse.
    var periodStreak by remember { mutableStateOf<Streak.Result?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf(false) }
    // Load generation token (same pattern as HistoryScreen's loadGen):
    // each effect run captures the generation it started under, and only
    // the current generation may write loading/loadError. Without this,
    // a cancelled effect's finally/catch landed after the new effect's
    // start-clear and flashed "No data" or a stale error while the new
    // load was still running.
    var loadGen by remember { mutableIntStateOf(0) }
    var reloadToken by remember { mutableIntStateOf(0) }

    // If the nav arg changes under us, follow it (normalised) — but only
    // when it actually changed from outside, never after a user tab
    // switch or a rotation (see lastNavPeriod above).
    LaunchedEffect(period) {
        val normalised = normalisePeriod(period)
        if (normalised != lastNavPeriod) {
            lastNavPeriod = normalised
            selectedPeriod = normalised
        }
    }

    // Recompute "today" on resume (see currentDate above).
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val now = Dates.todayLocalDate()
        // Advance the year selector when it was showing the old
        // current year: a resume across New Year must not leave the
        // selector on the old year. A year the user deliberately
        // selected (older than the current year) is left alone.
        if (year == currentDate.year) year = now.year
        // Advance the month selector the same way: a resume across a
        // month boundary must not leave it on the old current month.
        // A month the user deliberately selected is left alone.
        if (viewedMonthYear == currentDate.year && viewedMonth == currentDate.monthValue) {
            viewedMonthYear = now.year
            viewedMonth = now.monthValue
        }
        currentDate = now
    }

    LaunchedEffect(selectedPeriod, year, viewedMonthYear, viewedMonth, reloadToken, currentDate) {
        val gen = loadGen + 1
        loadGen = gen
        // Clear stale reports on entry / period change (H10): never show
        // last period's numbers under this period's title while loading.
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
                else -> weekReport = features.weekReport(Dates.weekStart(today))
            }
            // Streak for the viewed period only (L8): from the period's own
            // daily rows, ending at the period end (or today, whichever is
            // earlier — a current-month/year period has no future days).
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
                    periodStart = Dates.weekStart(today)
                    periodEnd = minOf(periodStart.plusDays(6), today)
                }
            }
            // Round 25 LOW-4 residual: a bad-date row from a
            // pre-round-22 backup (e.g. "2026-02-30") sorts inside
            // the period window in the SQL BETWEEN. Streak.fromDailySteps
            // filters bad dates itself, but the "any data at all" gate
            // below sums these rows directly — an all-zero period with
            // one bad-date row carrying steps would wrongly show a
            // streak line under "No data". Filter Kotlin-side with
            // the strict validator before both uses.
            val rows = repository.daysInRange(Dates.format(periodStart), Dates.format(periodEnd))
                .filter { parseStrictIsoDate(it.date) != null }
            // Streak from the PERIOD start (periodStart), so the
            // simulation starts at the period start rather than the first
            // recorded row. Leading unrecorded days before the first
            // goal-met day consume no freeze — no streak exists yet to
            // protect; only a gap after a streak has started consumes a
            // freeze or breaks it (see Streak.simulate).
            // A period with no data at all —
            // or rows that are all zero steps — shows NO streak line
            // (null), not "0 days, 2 freezes left" under "No data".
            // Round 31 residual (item 3): clamp legacy negative-steps
            // rows to >= 0 in the gate sum too — a period whose only
            // rows are negative must count as no data, not render a
            // streak line under "No data".
            periodStreak = if (rows.isEmpty() || rows.sumOf { it.steps.coerceAtLeast(0) } == 0) null else Streak.fromDailySteps(
                rows,
                startingFreezes = 1,
                // B1 / QA #4: today is the real today (in progress,
                // never a missed day); periodEnd is the viewed
                // period's last day, so a past period still
                // simulates its final day as complete.
                today = today,
                periodStart = periodStart,
                periodEnd = periodEnd
            )
            // Success clears a stale error: a cancelled earlier effect's
            // catch could land after this effect's start-clear, so the
            // success path itself must reset loadError, or the error
            // screen shows instead of the loaded report until Retry.
            // Guarded by generation: a stale effect's late success must
            // not clear the current effect's genuine error.
            if (loadGen == gen) loadError = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (loadGen == gen) loadError = true
        } finally {
            if (loadGen == gen) loading = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MashyScreenSidePadding, vertical = 16.dp)
    ) {
        // Defect 8: bold one-line screen title (D12), like the other
        // detail screens.
        Text(
            text = stringResource(
                when (selectedPeriod) {
                    "month" -> R.string.rep_title_month
                    "year" -> R.string.rep_title_year
                    else -> R.string.rep_title_week
                }
            ),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(12.dp))

        // Period switcher (H2) — always visible, even while loading/error.
        // A3-Low-2: horizontal scroll so the Year chip is never pushed
        // off-screen at an enlarged font scale.
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = selectedPeriod == "week",
                onClick = { selectedPeriod = "week" },
                label = { Text(stringResource(R.string.rep_period_week)) }
            )
            FilterChip(
                selected = selectedPeriod == "month",
                onClick = { selectedPeriod = "month" },
                label = { Text(stringResource(R.string.rep_period_month)) }
            )
            FilterChip(
                selected = selectedPeriod == "year",
                onClick = { selectedPeriod = "year" },
                label = { Text(stringResource(R.string.rep_period_year)) }
            )
        }
        Spacer(Modifier.height(MashySectionGap))

        if (loading) {
            CircularProgressIndicator()
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.common_loading))
        } else if (loadError) {
            // Error state with Retry (H10); no stale report is shown here —
            // the reports were cleared when loading started.
            Text(
                stringResource(R.string.rep_load_error),
                color = MaterialTheme.colorScheme.error
            )
            Spacer(Modifier.height(12.dp))
            Button(onClick = { reloadToken++ }) {
                Text(stringResource(R.string.common_retry))
            }
        } else {
            when (selectedPeriod) {
                "week" -> {
                    val report = weekReport
                    if (report == null || (report.totalSteps == 0 && report.totalWalks == 0)) {
                        Text(stringResource(R.string.rep_no_data))
                    } else {
                        Text(
                            stringResource(
                                R.string.rep_week_of_fmt,
                                formatDisplayDate(report.weekStart, arabic)
                            )
                        )
                        Spacer(Modifier.height(12.dp))
                        BarChart(
                            values = report.days.map { it.steps.toFloat() },
                            // Weekday labels (M14): Sat, Sun, … in locale.
                            labels = report.days.map {
                                Dates.parse(it.date).dayOfWeek.getDisplayName(
                                    TextStyle.SHORT,
                                    Locale(if (arabic) "ar" else "en")
                                )
                            },
                            arabic = arabic
                        )
                        Spacer(Modifier.height(16.dp))
                        TotalsBlock(
                            totalSteps = report.totalSteps,
                            totalKm = report.totalKm,
                            totalKcal = report.totalKcal,
                            goalDays = report.goalDays,
                            // Elapsed days only (H7): a week that has only
                            // run 3 days so far is "x of 3", not "x of 7".
                            daysCount = report.days.count { it.date <= todayStr },
                            totalActiveMin = report.totalActiveMin,
                            totalWalks = report.totalWalks,
                            arabic = arabic
                        )
                    }
                }
                "month" -> {
                    // Month selector, clamped to Jan 2020–current month,
                    // ±1 step (N4): same clamp logic as the year selector
                    // below — future months have no data and must not be
                    // selectable, and the step itself is clamped (L-17)
                    // so a same-frame double-tap at a boundary cannot
                    // overshoot. Only ±1: no ±12 jump — the year
                    // selector already covers jumping years.
                    // The selector sits above the no-data check, like the
                    // year selector, so an empty month can still be left.
                    // Its label is the month title itself (rep_month_title_fmt),
                    // so the old separate title Text below is gone.
                    val viewedMonthDate = LocalDate.of(viewedMonthYear, viewedMonth, 1)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            enabled = viewedMonthDate > MIN_MONTH,
                            onClick = {
                                val (y, m) = stepMonth(viewedMonthYear, viewedMonth, -1, today)
                                viewedMonthYear = y
                                viewedMonth = m
                            }
                        ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.rep_month_prev)) }
                        Text(
                            stringResource(
                                R.string.rep_month_title_fmt,
                                Month.of(viewedMonth).getDisplayName(
                                    TextStyle.FULL,
                                    Locale(if (arabic) "ar" else "en")
                                ),
                                // D2 (round 50): a year is not a count —
                                // formatNum's grouping turned 2026 into "2,026".
                                formatPlainInt(viewedMonthYear, arabic)
                            )
                        )
                        OutlinedButton(
                            enabled = viewedMonthDate < LocalDate.of(today.year, today.monthValue, 1),
                            onClick = {
                                val (y, m) = stepMonth(viewedMonthYear, viewedMonth, 1, today)
                                viewedMonthYear = y
                                viewedMonth = m
                            }
                        ) { Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = stringResource(R.string.rep_month_next)) }
                    }
                    Spacer(Modifier.height(12.dp))
                    val report = monthReport
                    if (report == null || (report.totalSteps == 0 && report.totalWalks == 0)) {
                        Text(stringResource(R.string.rep_no_data))
                    } else {
                        BarChart(
                            values = report.days.map { it.steps.toFloat() },
                            // Day numbers, locale-formatted (M4/M14).
                            labels = report.days.map {
                                formatNum(Dates.parse(it.date).dayOfMonth, arabic)
                            },
                            arabic = arabic
                        )
                        Spacer(Modifier.height(16.dp))
                        TotalsBlock(
                            totalSteps = report.totalSteps,
                            totalKm = report.totalKm,
                            totalKcal = report.totalKcal,
                            goalDays = report.goalDays,
                            // Elapsed days only (H7): mid-month is "x of
                            // days so far", not "x of 31".
                            daysCount = report.days.count { it.date <= todayStr },
                            totalActiveMin = report.totalActiveMin,
                            totalWalks = report.totalWalks,
                            arabic = arabic
                        )
                    }
                }
                else -> {
                    // Year selector, clamped to 2020–current year, ±1 and
                    // ±10 (L10): future years have no data and must not be
                    // selectable. Horizontally scrollable (A3-D5): five
                    // children in a plain Row are ~378 dp vs ~412 dp on
                    // the M51, so at an enlarged font/display size the
                    // row clipped instead of reaching the +10 button.
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            enabled = year > 2020,
                            // Clamp to 2020: from 2030 the old plain
                            // "-10" could never reach 2020 in one tap
                            // despite the 2020-current clamp.
                            onClick = { year = (year - 10).coerceAtLeast(2020) }
                        ) { Text("−" + formatNum(10, arabic)) }
                        OutlinedButton(
                            enabled = year > 2020,
                            // L-17: clamp the step itself, not just the
                            // enabled state — a same-frame double-tap at
                            // the boundary used to reach 2019 (both taps
                            // ran before recomposition disabled the button).
                            onClick = { year = (year - 1).coerceAtLeast(2020) }
                        ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.rep_year_prev)) }
                        Text(
                            text = stringResource(R.string.rep_year_label) + ": " +
                                // D2 (round 50): a year is not a count —
                                // formatNum's grouping turned 2026 into "2,026".
                                formatPlainInt(year, arabic)
                        )
                        OutlinedButton(
                            enabled = year < today.year,
                            // L-17: same boundary clamp as −1 — a
                            // same-frame double-tap at the current year
                            // used to reach next year (no data there).
                            onClick = { year = (year + 1).coerceAtMost(today.year) }
                        ) { Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = stringResource(R.string.rep_year_next)) }
                        OutlinedButton(
                            // Clamp to the current year: from 2017 the old
                            // plain "+10" was disabled (2017 + 10 > 2026)
                            // even though jumping to 2026 would be valid —
                            // the user had to tap +1 nine times. Enabled
                            // whenever a later year exists, like −10 is
                            // enabled whenever an earlier year exists.
                            enabled = year < today.year,
                            onClick = { year = minOf(year + 10, today.year) }
                        ) { Text("+" + formatNum(10, arabic)) }
                    }
                    Spacer(Modifier.height(12.dp))
                    val report = yearReport
                    if (report == null || (report.months.sumOf { it.totalSteps } == 0 && report.months.sumOf { it.totalWalks } == 0)) {
                        Text(stringResource(R.string.rep_no_data))
                    } else {
                        BarChart(
                            values = report.months.map { it.totalSteps.toFloat() },
                            labels = report.months.map {
                                Month.of(it.month).getDisplayName(
                                    TextStyle.SHORT,
                                    Locale(if (arabic) "ar" else "en")
                                )
                            },
                            arabic = arabic
                        )
                        Spacer(Modifier.height(16.dp))
                        TotalsBlock(
                            totalSteps = report.months.sumOf { it.totalSteps },
                            totalKm = report.months.sumOf { it.totalKm },
                            totalKcal = report.months.sumOf { it.totalKcal },
                            goalDays = report.months.sumOf { it.goalDays },
                            // Elapsed days only (H7): for the current year
                            // this counts days up to today, not all 365.
                            daysCount = report.months.sumOf { month ->
                                month.days.count { it.date <= todayStr }
                            },
                            totalActiveMin = report.months.sumOf { it.totalActiveMin },
                            totalWalks = report.months.sumOf { it.totalWalks },
                            arabic = arabic
                        )
                    }
                }
            }

            // Streak line for the VIEWED period (L8) — not the current
            // streak repeated on every period. R16: split so each
            // quantity governs its own noun — one count cannot select
            // three plural forms. The freezes figure is the viewed
            // period's own simulation (fromDailySteps starting at 1,
            // +1 per month in the period), NOT the stored/current
            // balance: profile.streakFreezes is the *lifetime*
            // simulation's end balance (refreshed daily), so it is not
            // a period figure either and is never shown here.
            periodStreak?.let { streak ->
                Spacer(Modifier.height(MashySectionGap))
                // Defect 8: the streak summary lives in a card, like
                // Google Fit's "Your daily goals" card.
                MashyCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    // A3-2 (R17): periodStreak is simulated with
                    // periodEnd = the period's last day, so on a past month/year the streak is
                    // the streak AS OF the end of the viewed period, not
                    // the user's live current streak. "Current streak"
                    // is only correct when the viewed period contains
                    // today (the week always does); otherwise label it
                    // as the period-end streak.
                    val isCurrentPeriod = when (selectedPeriod) {
                        "month" -> viewedMonthYear == today.year &&
                            viewedMonth == today.monthValue
                        "year" -> year == today.year
                        else -> true
                    }
                    Text(
                        text = pluralStringResource(
                            if (isCurrentPeriod) R.plurals.rep_streak_now_fmt
                            else R.plurals.rep_streak_period_end_fmt,
                            streak.currentStreak,
                            formatNum(streak.currentStreak.toLong(), arabic)
                        ),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = pluralStringResource(
                            R.plurals.rep_streak_longest_fmt,
                            streak.longestStreak,
                            formatNum(streak.longestStreak.toLong(), arabic)
                        ),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        // Reuses home_freezes_left: the freezes-left
                        // count (0–3) selects the freeze form. Shown
                        // even at 0, as before — 0 left at the end of
                        // the period is itself the information.
                        text = pluralStringResource(
                            R.plurals.home_freezes_left,
                            streak.freezesLeft,
                            formatNum(streak.freezesLeft.toLong(), arabic)
                        ),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = stringResource(R.string.rep_streak_freeze_explainer),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = stringResource(R.string.rep_streak_freezes_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        // Back is always rendered (M13): loading / error never hide it.
        // Defect 8: a full-width 56dp primary button, like Home's.
        Button(
            onClick = { navController.popBackStack() },
            modifier = Modifier.fillMaxWidth().height(56.dp)
        ) {
            Text(stringResource(R.string.common_back))
        }
    }
}

@Composable
private fun TotalsBlock(
    totalSteps: Int,
    totalKm: Double,
    totalKcal: Double,
    goalDays: Int,
    daysCount: Int,
    totalActiveMin: Int,
    totalWalks: Int,
    arabic: Boolean
) {
    // Defect 8: totals live in a card, with the total steps as the
    // hero number (Google Fit's big-value style).
    MashyCard(modifier = Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(R.string.rep_total_steps) + ": " +
                formatNum(totalSteps.toLong(), arabic),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = stringResource(R.string.rep_total_km) + ": " +
                formatKm(totalKm, arabic) + " " +
                stringResource(R.string.common_km),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = stringResource(R.string.rep_total_kcal) + ": " +
                formatKcal(totalKcal, arabic) + " " +
                stringResource(R.string.common_kcal),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        // H1: rep_goal_days_fmt is %1$s/%2$s — the formatted (possibly
        // Arabic-Indic) strings must NOT be passed to %1$d, which crashed.
        Text(
            // R15 sweep: plurals — the achieved goal-days count
            // governs (the total is the second arg).
            pluralStringResource(
                R.plurals.rep_goal_days_fmt,
                goalDays,
                formatNum(goalDays.toLong(), arabic),
                formatNum(daysCount.toLong(), arabic)
            ),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        // D12: one line, shrink/ellipsis instead of wrapping.
        Text(
            text = pluralStringResource(
                R.plurals.rep_active_min_fmt,
                totalActiveMin,
                formatNum(totalActiveMin.toLong(), arabic)
            ),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = pluralStringResource(
                R.plurals.rep_walks_fmt,
                totalWalks,
                formatNum(totalWalks.toLong(), arabic)
            ),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
    }
}

/**
 * Simple bar chart drawn on a Canvas, with a max/axis line (M1): the
 * highest value is shown above the chart, each bar's value is drawn above
 * it (every bar for week/year, every 5th for a month), and a baseline is
 * drawn under the bars. Labels sit centred under their bar.
 */
@Composable
private fun BarChart(values: List<Float>, labels: List<String>, arabic: Boolean) {
    // Empty guard: size.width / values.size below is Infinity geometry
    // for an empty list. Current call sites are all guarded by a
    // non-zero total, but a future caller with no values must draw
    // nothing instead of dividing by zero.
    if (values.isEmpty()) return
    val max = (values.maxOrNull() ?: 0f).coerceAtLeast(1f)
    val barColor = MaterialTheme.colorScheme.primary
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val labelColorInt = labelColor.toArgb()
    Column {
        Text(
            // R15 sweep: plurals — the max-steps count governs.
            text = pluralStringResource(
                R.plurals.rep_max_fmt,
                max.toInt(),
                formatNum(max.toLong(), arabic)
            ),
            style = MaterialTheme.typography.bodySmall,
            color = labelColor
        )
        Spacer(Modifier.height(4.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp)
        ) {
            // Bars use only the bottom 88% of the canvas: the top 12% is
            // headroom so a value label always sits ABOVE its bar — the
            // tallest bar's label previously drew over the bar itself.
            val plotH = size.height * 0.88f
            val barWidth = size.width / values.size * 0.6f
            val gap = size.width / values.size * 0.4f
            values.forEachIndexed { index, value ->
                val h = plotH * (value / max)
                val x = index * (barWidth + gap) + gap / 2f
                // Defect 8: pill-rounded bars, like Samsung Health's
                // weekly chart — same values, same scale.
                drawRoundRect(
                    color = barColor,
                    topLeft = androidx.compose.ui.geometry.Offset(x, size.height - h),
                    size = androidx.compose.ui.geometry.Size(barWidth, h),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                )
            }
            // Baseline axis.
            drawLine(
                color = labelColor,
                start = androidx.compose.ui.geometry.Offset(0f, size.height - 1f),
                end = androidx.compose.ui.geometry.Offset(size.width, size.height - 1f),
                strokeWidth = 2f
            )
            // Value labels above the bars.
            val paint = android.graphics.Paint().apply {
                color = labelColorInt
                textSize = 11.sp.toPx()
                textAlign = android.graphics.Paint.Align.CENTER
            }
            val valueStep = if (values.size > 12) 5 else 1
            values.forEachIndexed { index, value ->
                if (value > 0 && index % valueStep == 0) {
                    val h = plotH * (value / max)
                    val x = index * (barWidth + gap) + gap / 2f + barWidth / 2f
                    // Above the bar (headroom above guarantees room even
                    // for the tallest bar), never drawn over it.
                    val y = (size.height - h - 8f).coerceAtLeast(paint.textSize)
                    // Clamp the centred label inside the canvas: the
                    // first/last bars sit near the edges, so an
                    // unclamped wide value would overhang and clip
                    // its leading/trailing digits (month + year views).
                    val label = formatNum(value.toLong(), arabic)
                    val halfW = paint.measureText(label) / 2f
                    val cx = x.coerceIn(halfW, size.width - halfW)
                    drawContext.canvas.nativeCanvas.drawText(
                        label,
                        cx,
                        y,
                        paint
                    )
                }
            }
        }
        // One label slot per bar, each the same width as a bar slot and
        // centred under its bar. Month view shows every 2nd day (M14):
        // every-5th labels were unreadable as a scale, and all 31 day
        // numbers do not fit side by side at a readable size.
        Row(modifier = Modifier.fillMaxWidth()) {
            val step = if (labels.size > 12) 2 else 1
            labels.forEachIndexed { index, label ->
                Text(
                    text = if (index % step == 0) label else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = labelColor,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
