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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Dates
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.LabelChip
import com.mashy.walkers.ui.design.PeriodBar
import com.mashy.walkers.ui.design.PeriodBarChart
import com.mashy.walkers.ui.design.ProgressRing
import com.mashy.walkers.ui.design.StateKind
import com.mashy.walkers.ui.design.StateView
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashySpacing
import com.mashy.walkers.ui.theme.displayNumberStyle
import kotlinx.coroutines.CancellationException
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/**
 * R4b Active minutes (design 5.13): weekly ring (Google Fit
 * style) + day bars + list of days. Minutes come from finished
 * saved walks plus approximate time for real steps outside a
 * saved walk (Repository.activeMinutesForDate).
 * Stateless [ActiveContent] + thin wrapper.
 */
data class ActiveState(
    val arabic: Boolean = false,
    val loaded: Boolean = false,
    val loadError: Boolean = false,
    val days: List<ActiveDay> = emptyList(),
    val today: LocalDate = LocalDate.of(2026, 12, 12),
    val isSample: Boolean = false
) {
    val weekTotal: Int get() = days.sumOf { it.minutes ?: 0 }
    val todayMinutes: Int?
        get() = days.lastOrNull { it.date == today }?.minutes
}

data class ActiveCallbacks(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {}
)

@Composable
fun ActiveScreen(navController: NavController) {
    val repository = AppContainer.repository
    val profile by repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"
    var state by remember { mutableStateOf(ActiveState()) }
    var reloadToken by remember { mutableIntStateOf(0) }

    LaunchedEffect(reloadToken) {
        try {
            val today = Dates.todayLocalDate()
            val days = (6 downTo 0).map { offset ->
                val date = today.minusDays(offset.toLong())
                ActiveDay(
                    date = date,
                    minutes = repository.activeMinutesForDate(
                        Dates.format(date)
                    )
                )
            }
            state = ActiveState(
                arabic = arabic,
                loaded = true,
                days = days,
                today = today
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            state = state.copy(loadError = true)
        }
    }

    ActiveContent(
        state = state.copy(arabic = arabic),
        callbacks = ActiveCallbacks(
            onBack = { navController.popBackStack() },
            onRetry = { reloadToken++ }
        )
    )
}

@Composable
fun ActiveContent(
    state: ActiveState,
    callbacks: ActiveCallbacks = ActiveCallbacks()
) {
    val colors = LocalMashyColors.current
    val arabic = state.arabic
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
                text = stringResource(R.string.health_active_title),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (state.isSample) {
                LabelChip(stringResource(R.string.design_catalog_example))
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
            state.weekTotal == 0 -> {
                StateView(
                    kind = StateKind.EMPTY,
                    title = stringResource(R.string.act_empty_title),
                    body = stringResource(R.string.act_empty_body)
                )
                ActiveDaysCard(state, locale)
            }
            else -> {
                DesignCard {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        ProgressRing(
                            progress = activeWeekProgress(state.weekTotal),
                            color = colors.metricActive,
                            size = 180.dp,
                            contentDescription = stringResource(
                                R.string.act_ring_desc,
                                formatNum(state.weekTotal, arabic)
                            )
                        ) {
                            Column(
                                horizontalAlignment =
                                    Alignment.CenterHorizontally
                            ) {
                                FitText(
                                    text = formatNum(
                                        state.weekTotal, arabic
                                    ),
                                    style = displayNumberStyle(arabic),
                                    color = colors.metricActive,
                                    modifier = Modifier.padding(
                                        horizontal = MashySpacing.m
                                    )
                                )
                                FitText(
                                    text = stringResource(
                                        R.string.act_min_unit
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(Modifier.height(MashySpacing.s))
                        FitText(
                            text = stringResource(
                                R.string.act_ring_ref_fmt,
                                formatNum(150, arabic)
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                            minScale = 0.6f
                        )
                        FitText(
                            text = stringResource(R.string.act_week_total),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface
                        )
                        FitText(
                            text = stringResource(R.string.act_today) +
                                ": " + pluralStringResource(
                                    R.plurals.act_min_fmt,
                                    state.todayMinutes ?: 0,
                                    formatNum(state.todayMinutes ?: 0, arabic)
                                ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                            minScale = 0.6f
                        )
                    }
                }
                DesignCard {
                    PeriodBarChart(
                        bars = state.days.map { day ->
                            PeriodBar(
                                label = day.date.dayOfWeek.getDisplayName(
                                    TextStyle.SHORT, locale
                                ),
                                value = day.minutes,
                                goalMet = true,
                                isToday = day.date == state.today,
                                narrowLabel = day.date.dayOfWeek
                                    .getDisplayName(
                                        TextStyle.NARROW, locale
                                    ),
                                detailLabel = formatDisplayDate(
                                    Dates.format(day.date), arabic
                                ) + " · ≈ " + pluralStringResource(
                                    R.plurals.act_min_fmt,
                                    day.minutes ?: 0,
                                    formatNum(day.minutes ?: 0, arabic)
                                )
                            )
                        },
                        goal = null,
                        color = colors.metricActive
                    )
                }
                FitText(
                    text = stringResource(R.string.act_estimate_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
                ActiveDaysCard(state, locale)
            }
        }
    }
}

@Composable
private fun ActiveDaysCard(state: ActiveState, locale: Locale) {
    val colors = LocalMashyColors.current
    val arabic = state.arabic
    FitText(
        text = stringResource(R.string.act_last_7),
        style = MaterialTheme.typography.titleMedium,
        color = colors.onSurface
    )
    DesignCard {
        state.days.reversed().forEachIndexed { index, day ->
            if (index > 0) Spacer(Modifier.height(MashySpacing.s))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FitText(
                    text = day.date.dayOfWeek.getDisplayName(
                        TextStyle.FULL, locale
                    ) + " · " + formatDisplayDate(
                        Dates.format(day.date), arabic
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                    minScale = 0.6f
                )
                FitText(
                    text = if ((day.minutes ?: 0) > 0) {
                        pluralStringResource(
                            R.plurals.act_min_fmt,
                            day.minutes ?: 0,
                            formatNum(day.minutes ?: 0, arabic)
                        )
                    } else if (day.date == state.today) {
                        // R4b.1: "لسه" is today only; a past
                        // day with no walk says so plainly.
                        stringResource(R.string.health_none_yet)
                    } else {
                        stringResource(R.string.act_no_walk_past)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = if ((day.minutes ?: 0) > 0) {
                        colors.metricActive
                    } else {
                        colors.onSurfaceVariant
                    },
                    minScale = 0.6f
                )
            }
        }
    }
}

/** Screenshot sample state, clearly labelled مثال/Example. */
internal fun activeSampleState(arabic: Boolean): ActiveState {
    val today = LocalDate.of(2026, 12, 12)
    val minutes = listOf(20, 0, 35, 15, 0, 45, 25)
    return ActiveState(
        arabic = arabic,
        loaded = true,
        days = (6 downTo 0).map { offset ->
            ActiveDay(
                date = today.minusDays(offset.toLong()),
                minutes = minutes[6 - offset]
            )
        },
        today = today,
        isSample = true
    )
}
