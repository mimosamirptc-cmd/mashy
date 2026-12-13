package com.mashy.walkers.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.MonitorWeight
import androidx.compose.material.icons.outlined.RestaurantMenu
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Calories
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.Dates
import com.mashy.walkers.service.HealthConnectManager
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.LabelChip
import com.mashy.walkers.ui.design.ListRow
import com.mashy.walkers.ui.design.StateKind
import com.mashy.walkers.ui.design.StateView
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashySpacing
import kotlinx.coroutines.CancellationException
import java.time.Instant
import kotlin.math.roundToInt

/**
 * R4a Health hub (design R4): header "صحتي", sections of
 * ListRows showing today's real value inline. Honest empty
 * values ("لسه مفيش") — never invented numbers. Stateless
 * [HealthHubContent] + thin wrapper on existing Repository
 * reads (sleep merged manual + Health Connect exactly like
 * Today / SleepScreen).
 */
data class HealthHubState(
    val arabic: Boolean = false,
    val loaded: Boolean = false,
    val loadError: Boolean = false,
    val stepsToday: Int? = null,
    val stepsGoal: Int = Constants.DEFAULT_GOAL,
    val sleepMinutes: Int? = null,
    val weightKg: Double? = null,
    /** Signed 30-day change, null when no older entry. */
    val weightChange30Kg: Double? = null,
    val waterMl: Int? = null,
    val waterGoalMl: Int = 2000,
    val activeMinutesWeek: Int? = null,
    val walksThisMonth: Int? = null,
    /** P3: today's food kcal in (null = not loaded yet). */
    val foodKcalIn: Int? = null,
    /** P3: داخل / خارج (تقديري) / الفرق tile state. */
    val calories: CaloriesUiState = CaloriesUiState(),
    val isSample: Boolean = false
)

data class HealthHubCallbacks(
    val onOpenSteps: () -> Unit = {},
    val onOpenSleep: () -> Unit = {},
    val onOpenWeight: () -> Unit = {},
    val onOpenWater: () -> Unit = {},
    val onOpenActive: () -> Unit = {},
    val onOpenFood: () -> Unit = {},
    val onOpenReports: () -> Unit = {},
    val onOpenHistory: () -> Unit = {},
    val onRetry: () -> Unit = {}
)

@Composable
fun HealthHubScreen(
    onOpenSteps: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSleep: () -> Unit,
    onOpenWeight: () -> Unit,
    onOpenWater: () -> Unit,
    onOpenReports: () -> Unit,
    onOpenActive: () -> Unit = onOpenSteps,
    onOpenFood: () -> Unit = {}
) {
    val repository = AppContainer.repository
    val context = LocalContext.current
    val profile by repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"
    var state by remember { mutableStateOf(HealthHubState()) }
    var reloadToken by remember { mutableStateOf(0) }

    LaunchedEffect(
        profile?.language, profile?.birthYear, profile?.sex,
        profile?.heightCm, profile?.weightKg, reloadToken
    ) {
        val todayLocal = Dates.todayLocalDate()
        val todayStr = Dates.format(todayLocal)
        try {
            val today = repository.today()
            // Last night's sleep: manual wins per night, Health
            // Connect fills gaps (same merge as Today).
            val sleepFrom = Dates.format(todayLocal.minusDays(7))
            val manualByNight = repository
                .sleepEntriesInRange(sleepFrom, todayStr)
                .associateBy { it.nightDate }
            val hcByNight = try {
                if (HealthConnectManager.sleepPermissionProbe(context) ==
                    HealthConnectManager.PermissionProbe.Granted
                ) {
                    val from = todayLocal.minusDays(7)
                        .atStartOfDay(Dates.CAIRO).toInstant()
                    when (val result = HealthConnectManager
                        .readSleepSessions(context, from, Instant.now())
                    ) {
                        is HealthConnectManager.SleepReadResult.Success ->
                            result.sessions
                                .groupBy { Dates.nightDateOf(it.bedtimeMs) }
                                .mapValues { (_, list) ->
                                    list.maxByOrNull { it.durationMin }!!
                                }
                        HealthConnectManager.SleepReadResult.Failure ->
                            emptyMap()
                    }
                } else {
                    emptyMap()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyMap()
            }
            // Last 7 nights: today-7..today-1, never tonight.
            val sleepMinutes = (1..7).firstNotNullOfOrNull { back ->
                val night = Dates.format(todayLocal.minusDays(back.toLong()))
                val manual = manualByNight[night]
                when {
                    manual != null ->
                        ((manual.wakeMs - manual.bedtimeMs) / 60_000L)
                            .toInt().coerceAtLeast(0)
                    hcByNight[night] != null ->
                        hcByNight.getValue(night).durationMin
                    else -> null
                }
            }
            // Weight: latest + change vs the entry closest to
            // 30 days ago (only when an older entry exists).
            val weights = repository.weightHistory(120)
            val latestWeight = weights.maxByOrNull { it.date }
            // Comparison entry must actually be ~30 days old
            // (21..45 day window), never months old.
            val windowStart = Dates.format(todayLocal.minusDays(45))
            val windowEnd = Dates.format(todayLocal.minusDays(21))
            val older = weights
                .filter { it.date in windowStart..windowEnd }
                .maxByOrNull { it.date }
            val weekStart = Dates.weekStart(todayLocal)
            val monthStart = todayLocal.withDayOfMonth(1)
            val foodKcalIn = repository.foodKcalForDate(todayStr)
            state = HealthHubState(
                arabic = arabic,
                loaded = true,
                loadError = false,
                stepsToday = today.steps.coerceAtLeast(0),
                stepsGoal = today.goal,
                sleepMinutes = sleepMinutes,
                weightKg = latestWeight?.weightKg,
                weightChange30Kg = if (
                    latestWeight != null && older != null &&
                    older.date != latestWeight.date
                ) {
                    latestWeight.weightKg - older.weightKg
                } else {
                    null
                },
                waterMl = repository.waterToday(todayStr),
                waterGoalMl = profile?.waterGoalMl ?: 2000,
                activeMinutesWeek = repository.activeMinutesInRange(
                    Dates.format(weekStart), todayStr
                ),
                walksThisMonth = repository.walksFinishedInRange(
                    Dates.format(monthStart), todayStr
                ).size,
                foodKcalIn = foodKcalIn,
                calories = caloriesUiState(
                    Calories.summary(
                        kcalIn = foodKcalIn,
                        steps = today.steps.coerceAtLeast(0),
                        weightKg = profile?.weightKg ?: 0,
                        heightCm = profile?.heightCm,
                        birthYear = profile?.birthYear,
                        sex = profile?.sex,
                        nowMs = System.currentTimeMillis()
                    )
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            state = state.copy(arabic = arabic, loadError = true)
        }
    }

    HealthHubContent(
        state = state.copy(arabic = arabic),
        callbacks = HealthHubCallbacks(
            onOpenSteps = onOpenSteps,
            onOpenSleep = onOpenSleep,
            onOpenWeight = onOpenWeight,
            onOpenWater = onOpenWater,
            onOpenActive = onOpenActive,
            onOpenFood = onOpenFood,
            onOpenReports = onOpenReports,
            onOpenHistory = onOpenHistory,
            onRetry = { reloadToken++ }
        )
    )
}

@Composable
fun HealthHubContent(
    state: HealthHubState,
    callbacks: HealthHubCallbacks = HealthHubCallbacks()
) {
    val colors = LocalMashyColors.current
    val arabic = state.arabic
    val noneYet = stringResource(R.string.health_none_yet)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(rememberScrollState())
            .padding(MashySpacing.screenMargin)
    ) {
        Row {
            FitText(
                text = stringResource(R.string.health_hub_title),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (state.isSample) {
                LabelChip(stringResource(R.string.design_catalog_example))
            }
        }
        Spacer(Modifier.height(MashySpacing.l))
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
            else -> {
                // P3 calories tile: داخل / خارج (تقديري) / الفرق,
                // or the age/sex card until both are given.
                CaloriesTileContent(
                    state = state.calories,
                    arabic = arabic,
                    onOpenFood = callbacks.onOpenFood
                )
                Spacer(Modifier.height(MashySpacing.l))
                SectionTitle(stringResource(R.string.health_section_today))
                DesignCard {
                    HealthRow(
                        icon = Icons.Outlined.DirectionsWalk,
                        title = stringResource(R.string.steps_title),
                        value = state.stepsToday?.let {
                            stringResource(
                                R.string.health_steps_value_fmt,
                                formatNum(it, arabic),
                                formatNum(state.stepsGoal, arabic)
                            )
                        } ?: noneYet,
                        onClick = callbacks.onOpenSteps
                    )
                    HealthDivider()
                    HealthRow(
                        icon = Icons.Outlined.RestaurantMenu,
                        title = stringResource(R.string.p3_food_title),
                        value = state.foodKcalIn?.takeIf { it > 0 }?.let {
                            stringResource(
                                R.string.p3_food_today_value_fmt,
                                formatNum(it, arabic)
                            )
                        } ?: noneYet,
                        onClick = callbacks.onOpenFood
                    )
                    HealthDivider()
                    HealthRow(
                        icon = Icons.Outlined.Bedtime,
                        title = stringResource(R.string.slp_title),
                        value = state.sleepMinutes?.let {
                            formatSleepMinutes(it, arabic)
                        } ?: noneYet,
                        onClick = callbacks.onOpenSleep
                    )
                    HealthDivider()
                    HealthRow(
                        icon = Icons.Outlined.WaterDrop,
                        title = stringResource(R.string.wtr_title),
                        value = state.waterMl?.takeIf { it > 0 }?.let {
                            stringResource(
                                R.string.today_water_fmt,
                                formatNum(it, arabic),
                                formatNum(state.waterGoalMl, arabic)
                            )
                        } ?: noneYet,
                        onClick = callbacks.onOpenWater
                    )
                    HealthDivider()
                    HealthRow(
                        icon = Icons.Outlined.Timer,
                        title = stringResource(R.string.health_active_title),
                        value = state.activeMinutesWeek?.takeIf { it > 0 }?.let {
                            stringResource(
                                R.string.health_active_value_fmt,
                                pluralStringResource(
                                    R.plurals.act_min_fmt, it,
                                    formatNum(it, arabic)
                                )
                            )
                        } ?: noneYet,
                        onClick = callbacks.onOpenActive
                    )
                }
                Spacer(Modifier.height(MashySpacing.l))
                SectionTitle(stringResource(R.string.health_section_more))
                DesignCard {
                    HealthRow(
                        icon = Icons.Outlined.MonitorWeight,
                        title = stringResource(R.string.wgt_title),
                        value = state.weightKg?.let { kg ->
                            val base = stringResource(
                                R.string.health_weight_value_fmt,
                                formatKg(kg, arabic)
                            )
                            val change = state.weightChange30Kg
                            if (change != null) {
                                base + " · " +
                                    weightChangeText(change, arabic)
                            } else {
                                base
                            }
                        } ?: noneYet,
                        onClick = callbacks.onOpenWeight
                    )
                    HealthDivider()
                    HealthRow(
                        icon = Icons.Outlined.Assessment,
                        title = stringResource(R.string.health_reports),
                        value = stringResource(R.string.health_reports_desc),
                        onClick = callbacks.onOpenReports
                    )
                    HealthDivider()
                    HealthRow(
                        icon = Icons.Outlined.History,
                        title = stringResource(R.string.his_title),
                        value = state.walksThisMonth?.takeIf { it > 0 }?.let {
                            pluralStringResource(
                                R.plurals.health_walks_month_fmt, it,
                                formatNum(it, arabic)
                            )
                        } ?: noneYet,
                        onClick = callbacks.onOpenHistory
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    FitText(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        color = LocalMashyColors.current.onSurfaceVariant
    )
    Spacer(Modifier.height(MashySpacing.s))
}

@Composable
private fun HealthRow(
    icon: ImageVector,
    title: String,
    value: String,
    onClick: () -> Unit
) {
    val colors = LocalMashyColors.current
    ListRow(
        title = title,
        subtitle = value,
        icon = icon,
        onClick = onClick,
        trailing = {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                tint = colors.onSurfaceVariant
            )
        }
    )
}

@Composable
private fun HealthDivider() {
    HorizontalDivider(color = LocalMashyColors.current.outlineVariant)
}

/** R4b.1: zero parts dropped ("٨ س", "٢٥ د", "8h", "25m"). */
internal fun formatSleepMinutes(totalMin: Int, arabic: Boolean): String =
    formatHoursMinutes(totalMin, arabic)

/**
 * R4b.1: 30-day weight change in words ("نزلت ١٫٥ كجم في
 * ٣٠ يوم" / "Down 1.5 kg in 30 days") — a signed number flips
 * under bidi in Arabic. Shared by the hub and Weight screen.
 */
@Composable
internal fun weightChangeText(deltaKg: Double, arabic: Boolean): String =
    when (weightChangeKind(deltaKg)) {
        WeightChangeKind.DOWN -> stringResource(
            R.string.health_weight_down_fmt,
            formatKg(kotlin.math.abs(deltaKg), arabic)
        )
        WeightChangeKind.UP -> stringResource(
            R.string.health_weight_up_fmt,
            formatKg(kotlin.math.abs(deltaKg), arabic)
        )
        WeightChangeKind.SAME ->
            stringResource(R.string.health_weight_same_30)
    }

internal fun formatKg(kg: Double, arabic: Boolean): String {
    val rounded = (kg * 10).roundToInt() / 10.0
    val text = if (rounded == rounded.roundToInt().toDouble()) {
        rounded.roundToInt().toString()
    } else {
        rounded.toString()
    }
    return if (arabic) {
        com.mashy.walkers.ui.toArabicDigits(text.replace('.', '٫'))
    } else {
        text
    }
}


/** Screenshot sample state, clearly labelled مثال/Example. */
internal fun healthHubSampleState(arabic: Boolean) = HealthHubState(
    arabic = arabic,
    loaded = true,
    stepsToday = 8420,
    stepsGoal = 10000,
    sleepMinutes = 440,
    weightKg = 75.0,
    weightChange30Kg = -1.2,
    waterMl = 1250,
    waterGoalMl = 2000,
    activeMinutesWeek = 96,
    walksThisMonth = 9,
    foodKcalIn = 1450,
    calories = caloriesSampleState(),
    isSample = true
)
