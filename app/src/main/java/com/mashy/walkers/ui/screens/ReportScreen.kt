package com.mashy.walkers.ui.screens

import androidx.compose.foundation.Canvas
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.MashyFeatures
import com.mashy.walkers.ui.formatKcal
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale

/**
 * Report for a period from the nav arg: "week" | "month" | "year".
 * Weekly: 7 day bars, totals, goal days. Monthly: per-day bars, totals.
 * Yearly: 12 month bars with a year selector (2000–2100).
 * All numbers come from features.weekReport / monthReport / yearReport.
 */
@Composable
fun ReportScreen(navController: NavController, period: String = "week") {
    val repository = AppContainer.repository
    val features = AppContainer.features
    val profile by repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"

    val today = Dates.todayLocalDate()
    var year by remember { mutableIntStateOf(today.year) }
    var weekReport by remember { mutableStateOf<MashyFeatures.WeekReport?>(null) }
    var monthReport by remember { mutableStateOf<MashyFeatures.MonthReport?>(null) }
    var yearReport by remember { mutableStateOf<MashyFeatures.YearReport?>(null) }
    var streakText by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(period, year) {
        loading = true
        try {
            when (period) {
                "month" -> monthReport = features.monthReport(today.year, today.monthValue)
                "year" -> yearReport = features.yearReport(year)
                else -> weekReport = features.weekReport(Dates.weekStart(today))
            }
            val streak = repository.computeStreak()
            streakText = "streak:${streak.currentStreak}:${streak.longestStreak}:${streak.freezesLeft}"
        } finally {
            loading = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(
            text = stringResource(
                when (period) {
                    "month" -> R.string.rep_title_month
                    "year" -> R.string.rep_title_year
                    else -> R.string.rep_title_week
                }
            ),
            style = MaterialTheme.typography.headlineMedium
        )
        Spacer(Modifier.height(16.dp))

        if (loading) {
            Text(stringResource(R.string.common_loading))
            return@Column
        }

        when (period) {
            "week" -> {
                val report = weekReport
                if (report == null || report.totalSteps == 0) {
                    Text(stringResource(R.string.rep_no_data))
                } else {
                    Text(stringResource(R.string.rep_week_of_fmt, report.weekStart))
                    Spacer(Modifier.height(12.dp))
                    BarChart(
                        values = report.days.map { it.steps.toFloat() },
                        labels = report.days.map { it.date.substring(8) }
                    )
                    Spacer(Modifier.height(16.dp))
                    TotalsBlock(
                        totalSteps = report.totalSteps,
                        totalKm = report.totalKm,
                        totalKcal = report.totalKcal,
                        goalDays = report.goalDays,
                        daysCount = report.days.size,
                        arabic = arabic
                    )
                }
            }
            "month" -> {
                val report = monthReport
                if (report == null || report.totalSteps == 0) {
                    Text(stringResource(R.string.rep_no_data))
                } else {
                    Text(
                        stringResource(
                            R.string.rep_month_title_fmt,
                            Month.of(report.month).getDisplayName(
                                TextStyle.FULL,
                                Locale(if (arabic) "ar" else "en")
                            ),
                            formatNum(report.year.toLong(), arabic)
                        )
                    )
                    Spacer(Modifier.height(12.dp))
                    BarChart(
                        values = report.days.map { it.steps.toFloat() },
                        labels = report.days.map { it.date.substring(8) }
                    )
                    Spacer(Modifier.height(16.dp))
                    TotalsBlock(
                        totalSteps = report.totalSteps,
                        totalKm = report.totalKm,
                        totalKcal = report.totalKcal,
                        goalDays = report.goalDays,
                        daysCount = report.days.size,
                        arabic = arabic
                    )
                }
            }
            else -> {
                // Year selector, clamped to 2000–2100.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        enabled = year > 2000,
                        onClick = { year -= 1 }
                    ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null) }
                    Text(
                        text = stringResource(R.string.rep_year_label) + ": " +
                            formatNum(year.toLong(), arabic)
                    )
                    OutlinedButton(
                        enabled = year < 2100,
                        onClick = { year += 1 }
                    ) { Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null) }
                }
                Spacer(Modifier.height(12.dp))
                val report = yearReport
                if (report == null || report.months.sumOf { it.totalSteps } == 0) {
                    Text(stringResource(R.string.rep_no_data))
                } else {
                    BarChart(
                        values = report.months.map { it.totalSteps.toFloat() },
                        labels = report.months.map {
                            Month.of(it.month).getDisplayName(
                                TextStyle.SHORT,
                                Locale(if (arabic) "ar" else "en")
                            )
                        }
                    )
                    Spacer(Modifier.height(16.dp))
                    TotalsBlock(
                        totalSteps = report.months.sumOf { it.totalSteps },
                        totalKm = report.months.sumOf { it.totalKm },
                        totalKcal = report.months.sumOf { it.totalKcal },
                        goalDays = report.months.sumOf { it.goalDays },
                        daysCount = report.months.sumOf { it.days.size },
                        arabic = arabic
                    )
                }
            }
        }

        // Streak explanation line (same on every period).
        streakText?.let { raw ->
            val parts = raw.removePrefix("streak:").split(":")
            if (parts.size == 3) {
                Spacer(Modifier.height(24.dp))
                Text(
                    text = stringResource(
                        R.string.rep_streak_line_fmt,
                        parts[0].toIntOrNull() ?: 0,
                        parts[1].toIntOrNull() ?: 0,
                        parts[2].toIntOrNull() ?: 0
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Button(onClick = { navController.popBackStack() }) {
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
    arabic: Boolean
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(R.string.rep_total_steps) + ": " +
                formatNum(totalSteps.toLong(), arabic)
        )
        Text(
            text = stringResource(R.string.rep_total_km) + ": " +
                formatKm(totalKm, arabic) + " " +
                stringResource(R.string.common_km)
        )
        Text(
            text = stringResource(R.string.rep_total_kcal) + ": " +
                formatKcal(totalKcal, arabic) + " " +
                stringResource(R.string.common_kcal)
        )
        Text(
            stringResource(
                R.string.rep_goal_days_fmt,
                formatNum(goalDays.toLong(), arabic),
                formatNum(daysCount.toLong(), arabic)
            )
        )
    }
}

/** Simple bar chart drawn on a Canvas; labels are day/month numbers. */
@Composable
private fun BarChart(values: List<Float>, labels: List<String>) {
    val max = (values.maxOrNull() ?: 0f).coerceAtLeast(1f)
    val barColor = MaterialTheme.colorScheme.primary
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    Column {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp)
        ) {
            val barWidth = size.width / values.size * 0.6f
            val gap = size.width / values.size * 0.4f
            values.forEachIndexed { index, value ->
                val h = size.height * (value / max)
                val x = index * (barWidth + gap) + gap / 2f
                drawRect(
                    color = barColor,
                    topLeft = Offset(x, size.height - h),
                    size = androidx.compose.ui.geometry.Size(barWidth, h)
                )
            }
        }
        // One label slot per bar, each the same width as a bar slot and
        // centred under its bar. Previously the shown labels were spread
        // with SpaceEvenly, so in the month view (every 5th label) the day
        // numbers sat between bars instead of under them.
        Row(modifier = Modifier.fillMaxWidth()) {
            // Show at most every label for a month; all 7 / 12 otherwise.
            val step = if (labels.size > 12) 5 else 1
            labels.forEachIndexed { index, label ->
                Text(
                    text = if (index % step == 0) label else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = labelColor,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
