package com.mashy.walkers.ui.screens

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.MonitorWeight
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.Levels
import com.mashy.walkers.service.HealthConnectManager
import com.mashy.walkers.ui.design.AppBottomSheet
import com.mashy.walkers.ui.design.BannerTone
import com.mashy.walkers.ui.design.bringIntoViewOnFocus
import com.mashy.walkers.ui.design.ConfirmSheet
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.design.DesignProgressBar
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.InlineBanner
import com.mashy.walkers.ui.design.LabelChip
import com.mashy.walkers.ui.design.MetricHero
import com.mashy.walkers.ui.design.MetricSource
import com.mashy.walkers.ui.design.MetricTile
import com.mashy.walkers.ui.design.PrimaryButton
import com.mashy.walkers.ui.design.SecondaryButton
import com.mashy.walkers.ui.design.StateKind
import com.mashy.walkers.ui.design.StateView
import com.mashy.walkers.ui.design.TextButton
import com.mashy.walkers.ui.design.WeeklyDay
import com.mashy.walkers.ui.design.WeeklyGoalChart
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatDisplayTime
import com.mashy.walkers.ui.formatDuration
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatKcal
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.toArabicDigits
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashySpacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/**
 * R2 Today screen (design 5.2), replacing HomeScreen. Built only
 * from ui/design components (the quick-setup contact form keeps
 * Material text fields — the design system has no text field
 * yet). [TodayContent] is stateless over [TodayState] +
 * [TodayCallbacks] so screenshot tests render the exact screen
 * from a sample state; [TodayScreen] is the thin stateful
 * wrapper reading the existing Repository flows — no data or
 * service logic changes, and no fake values: a day with no row
 * is a gap in the chart (null), never a zero bar.
 *
 * B0 states are preserved exactly, in order: the activity
 * permission card first (MainActivity decides via
 * [TodayPermissionState]; the one-time Health Connect offer
 * still waits for activityPromptSettled), then the counting-off
 * banner when activity recognition is denied, the no-step-
 * sensor state, and the first-day empty ring + "ابدأ المشي".
 */

/** Which B0 activity-permission state Today shows. Computed by
 * MainActivity with the exact pre-R2 overlay conditions; Today
 * only renders it. */
enum class TodayPermissionState {
    NONE,

    /** Explanation card first: Allow / Later. */
    CARD,

    /** Counting-off banner; Allow re-launches the system dialog. */
    BANNER_ALLOW,

    /** Counting-off banner after a denial; action is Settings. */
    BANNER_SETTINGS
}

enum class TodayGreeting { MORNING, AFTERNOON, EVENING }

/** One chart day: [steps] null = no data row that day (a gap). */
data class TodayWeekDay(val date: LocalDate, val steps: Int?)

data class TodayDetected(
    val id: Long,
    val isRun: Boolean,
    val startedAtMs: Long,
    val steps: Int,
    val durationMin: Int,
    val km: Double,
    val kcal: Double,
    val saving: Boolean = false,
    val saved: Boolean = false,
    val saveError: Boolean = false,
    val discarding: Boolean = false,
    val discardError: Boolean = false
)

data class TodayLiveWalk(
    val paused: Boolean,
    val elapsedSec: Long,
    val km: Double,
    val gpsDistance: Boolean,
    val steps: Int,
    val isBuddy: Boolean,
    val buddyName: String?
)

data class TodaySetup(
    val contactsCount: Int,
    val healthConnected: Boolean,
    val healthLastSyncMs: Long,
    /** Dismissed with Later but not complete: small re-entry. */
    val dismissed: Boolean = false
)

data class TodayState(
    val loaded: Boolean = true,
    val loadError: Boolean = false,
    val retryEnabled: Boolean = true,
    val arabic: Boolean = true,
    val greeting: TodayGreeting = TodayGreeting.MORNING,
    val name: String = "",
    val date: LocalDate = LocalDate.of(2026, 12, 11),
    val city: String = "",
    val permissionState: TodayPermissionState = TodayPermissionState.NONE,
    /** null = not checked yet (no banner either way). */
    val sensorAvailable: Boolean? = true,
    val ladderBannerVisible: Boolean = false,
    val liveWalk: TodayLiveWalk? = null,
    val steps: Int = 0,
    val goal: Int = Constants.DEFAULT_GOAL,
    /** null = no steps yet, so no source to claim. */
    val source: MetricSource? = null,
    val firstDay: Boolean = false,
    val distanceKm: Double = 0.0,
    val kcal: Double = 0.0,
    /** null = not loaded yet (tile shows a dash, never a fake 0). */
    val activeMin: Int? = null,
    val activeEstimated: Boolean = false,
    val weekDays: List<TodayWeekDay> = emptyList(),
    val sleepMinutes: Int? = null,
    val sleepNightDate: String? = null,
    /** false until the first refresh lands: "no sleep" must not
     * flash before the read that could find one. */
    val sleepLoaded: Boolean = true,
    /** null = not loaded yet (dash, never a fake 0 ml). */
    val waterMl: Int? = null,
    val waterGoalMl: Int = 2000,
    val waterUndoVisible: Boolean = false,
    val waterBusy: Boolean = false,
    val waterError: Boolean = false,
    /** P3: داخل / خارج (تقديري) / الفرق tile, or the
     * missing-age/sex card until both are given. */
    val calories: CaloriesUiState = CaloriesUiState(),
    val lastWeightKg: Double? = null,
    val lastWeightDate: String? = null,
    val weightLoaded: Boolean = true,
    /** null = streak not loaded yet (card hidden, never a
     * flashed 0). */
    val streakDays: Int? = null,
    val freezesLeft: Int = 0,
    val detected: TodayDetected? = null,
    val weeklyChallengeProgress: Int? = null,
    val weeklyChallengeTarget: Int = 0,
    /** No joined weekly challenge: show the Challenges entry
     * card instead, so Challenges stays reachable (R5 moves it
     * under Me). False while challenges are still loading. */
    val challengesEntryVisible: Boolean = false,
    /** null = setup complete (or already hidden after completing). */
    val setup: TodaySetup? = null
)

data class TodayCallbacks(
    val onRetry: () -> Unit = {},
    val onAllowActivity: () -> Unit = {},
    val onLaterActivity: () -> Unit = {},
    val onOpenAppSettings: () -> Unit = {},
    val onDismissLadderBanner: () -> Unit = {},
    val onStartWalk: () -> Unit = {},
    val onOpenSteps: () -> Unit = {},
    val onOpenSleep: () -> Unit = {},
    val onOpenWater: () -> Unit = {},
    val onOpenFood: () -> Unit = {},
    val onOpenWeight: () -> Unit = {},
    val onOpenChallenges: () -> Unit = {},
    val onOpenLeaderboard: () -> Unit = {},
    val onAddWater250: () -> Unit = {},
    val onUndoWater: () -> Unit = {},
    val onSaveDetected: () -> Unit = {},
    val onDiscardDetected: () -> Unit = {},
    val onAddContact: suspend (String, String) -> Result<Long> =
        { _, _ -> Result.failure(IllegalStateException("unwired")) },
    val onOpenHealthConnectSection: () -> Unit = {},
    val onLaterSetup: () -> Unit = {},
    val onReopenSetup: () -> Unit = {}
)

/** Pure state-to-UI mapping, unit-tested in TodayMappingTest. */
object TodayMapping {
    fun remainingSteps(steps: Int, goal: Int): Int =
        (goal - steps).coerceAtLeast(0)

    fun goalMet(steps: Int, goal: Int): Boolean = goal > 0 && steps >= goal

    fun progress(steps: Int, goal: Int): Float =
        if (goal > 0) (steps.toFloat() / goal).coerceIn(0f, 1f) else 0f

    /** Average over days WITH data only; null when none. */
    fun averageSteps(days: List<TodayWeekDay>): Int? {
        val present = days.mapNotNull { it.steps }
        return if (present.isEmpty()) null
        else (present.sum().toFloat() / present.size).roundToInt()
    }

    /**
     * Last-7-days chart points ending at [today]: a date with no
     * daily row maps to null (gap), a row maps to its steps —
     * including a real 0. Rows outside the window are ignored.
     */
    fun weekDays(
        today: LocalDate,
        rowsByDate: Map<String, Int>
    ): List<TodayWeekDay> = (6 downTo 0).map { back ->
        val date = today.minusDays(back.toLong())
        TodayWeekDay(date, rowsByDate[Dates.format(date)])
    }

    fun setupComplete(contactsCount: Int, healthConnected: Boolean): Boolean =
        contactsCount > 0 && healthConnected

    /** First day: nothing recorded before today and nothing yet
     * today — empty ring + start prompt, never fake history. */
    fun isFirstDay(
        stepsToday: Int,
        hasPriorDayRow: Boolean,
        hasAnyWalk: Boolean
    ): Boolean = stepsToday == 0 && !hasPriorDayRow && !hasAnyWalk

    /**
     * Honest source for the hero tag, from today's per-source
     * buckets (their sum is the step total). One non-zero bucket
     * names that source; several name MIXED — claiming the phone
     * sensor for a total that is half manual / Health Connect
     * would be a false tag. No steps at all claims no source.
     */
    fun sourceFor(
        phoneSteps: Int,
        healthSteps: Int,
        manualSteps: Int
    ): MetricSource? {
        val present = listOf(
            MetricSource.PHONE_SENSOR to phoneSteps,
            MetricSource.HEALTH_CONNECT to healthSteps,
            MetricSource.MANUAL to manualSteps
        ).filter { it.second > 0 }
        return when (present.size) {
            0 -> null
            1 -> present.single().first
            else -> MetricSource.MIXED
        }
    }
}

@Composable
fun TodayContent(
    state: TodayState,
    callbacks: TodayCallbacks = TodayCallbacks(),
    modifier: Modifier = Modifier
) {
    val colors = LocalMashyColors.current
    val arabic = state.arabic
    var streakInfoOpen by rememberSaveable { mutableStateOf(false) }
    val locale = if (arabic) Locale("ar", "EG") else Locale.US
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(
                horizontal = MashySpacing.screenMargin,
                vertical = MashySpacing.l
            ),
        verticalArrangement = Arrangement.spacedBy(MashySpacing.cardGap)
    ) {
        if (!state.loaded) {
            // First load: spinner, or error + Retry once the
            // wrapper's stall guard / a failed refresh says so —
            // never a flashed "0 steps" (pre-R2 Home behaviour).
            if (state.loadError) {
                StateView(
                    kind = StateKind.ERROR,
                    title = stringResource(R.string.common_error),
                    actionLabel = stringResource(R.string.retry),
                    onAction = if (state.retryEnabled) callbacks.onRetry else null
                )
            } else {
                StateView(
                    kind = StateKind.LOADING,
                    title = stringResource(R.string.loading)
                )
            }
            return@Column
        }

        // Greeting + date + city (blank name/city render no hole).
        val greetingRes = when (state.greeting) {
            TodayGreeting.MORNING -> R.string.greeting_morning
            TodayGreeting.AFTERNOON -> R.string.greeting_afternoon
            TodayGreeting.EVENING -> R.string.greeting_evening
        }
        FitText(
            // R4a (R2 note 2): Arabic comma in the greeting.
            text = state.name.takeIf { it.isNotBlank() }
                ?.let {
                    stringResource(greetingRes) +
                        (if (arabic) "، " else ", ") + it
                }
                ?: stringResource(greetingRes),
            style = MaterialTheme.typography.headlineMedium,
            color = colors.onSurface,
            modifier = Modifier.fillMaxWidth()
        )
        FitText(
            // R4a (R2 note 2): Arabic-Indic digits + Arabic
            // comma in the Arabic date, like the rest of Today.
            text = state.date.format(
                DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", locale)
            ).let {
                if (arabic) toArabicDigits(it).replace(",", "،") else it
            },
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth()
        )
        if (state.city.isNotBlank()) {
            FitText(
                text = state.city,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth()
            )
        }

        // B0: the activity permission card comes FIRST, before
        // everything else on the screen (and before the Health
        // Connect offer, which the wrapper gates separately).
        // No step sensor: no count-steps CTA at all — allowing
        // the permission cannot count steps on this phone, so
        // the card/banner would contradict the no-sensor card
        // below (Claude d89ea53). MainActivity also resolves
        // the prompt so notifications/HC are not blocked.
        when (
            if (state.sensorAvailable == false) {
                TodayPermissionState.NONE
            } else {
                state.permissionState
            }
        ) {
            TodayPermissionState.CARD -> DesignCard {
                FitText(
                    text = stringResource(R.string.perm_activity_explain_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface
                )
                Spacer(Modifier.height(MashySpacing.s))
                // Explanation body may wrap (D12 label exception).
                Text(
                    text = stringResource(R.string.perm_activity_explain_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
                Spacer(Modifier.height(MashySpacing.m))
                Row(horizontalArrangement = Arrangement.spacedBy(MashySpacing.s)) {
                    Box(Modifier.weight(1f)) {
                        SecondaryButton(
                            text = stringResource(R.string.later),
                            onClick = callbacks.onLaterActivity
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        PrimaryButton(
                            text = stringResource(R.string.live_allow_steps),
                            onClick = callbacks.onAllowActivity
                        )
                    }
                }
            }
            TodayPermissionState.BANNER_ALLOW,
            TodayPermissionState.BANNER_SETTINGS -> DesignCard(
                containerColor = colors.surfaceContainerHigh
            ) {
                InlineBanner(
                    text = stringResource(R.string.perm_activity_title),
                    tone = BannerTone.ERROR
                )
                Spacer(Modifier.height(MashySpacing.s))
                if (state.permissionState ==
                    TodayPermissionState.BANNER_SETTINGS
                ) {
                    SecondaryButton(
                        text = stringResource(R.string.live_open_settings),
                        onClick = callbacks.onOpenAppSettings
                    )
                } else {
                    PrimaryButton(
                        text = stringResource(R.string.live_allow_steps),
                        onClick = callbacks.onAllowActivity
                    )
                }
            }
            TodayPermissionState.NONE -> Unit
        }

        // No step sensor on this phone: said plainly, never a
        // silent 0 that looks like not walking.
        if (state.sensorAvailable == false) {
            DesignCard {
                FitText(
                    text = stringResource(R.string.live_no_sensor_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface
                )
                Spacer(Modifier.height(MashySpacing.s))
                Text(
                    text = stringResource(R.string.live_no_sensor_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
            }
        }

        if (state.ladderBannerVisible) {
            DesignCard {
                Text(
                    text = stringResource(R.string.lvl_new_ladder_banner),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurface
                )
                TextButton(
                    text = stringResource(R.string.lvl_new_ladder_dismiss),
                    onClick = callbacks.onDismissLadderBanner,
                    modifier = Modifier.align(Alignment.End)
                )
            }
        }

        // Resume card while a walk is running (the centre Walk
        // button also opens Live walk; this keeps the elapsed /
        // distance / buddy detail Home showed).
        state.liveWalk?.let { live ->
            DesignCard(containerColor = colors.primaryContainer) {
                FitText(
                    text = stringResource(
                        if (live.paused) R.string.home_walk_paused
                        else R.string.home_walk_active
                    ),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onPrimaryContainer
                )
                Spacer(Modifier.height(MashySpacing.xs))
                FitText(
                    text = pluralStringResource(
                        R.plurals.home_walk_detail_fmt,
                        live.steps,
                        formatDuration(live.elapsedSec, arabic),
                        formatKm(live.km, arabic),
                        formatNum(live.steps, arabic)
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onPrimaryContainer
                )
                FitText(
                    text = stringResource(
                        when {
                            live.gpsDistance ->
                                R.string.live_gps_distance
                            // No sensor: the km is not estimated
                            // from steps (there are none), so
                            // label it plainly.
                            state.sensorAvailable == false ->
                                R.string.home_distance
                            else -> R.string.live_estimated_distance
                        }
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onPrimaryContainer
                )
                FitText(
                    text = if (live.isBuddy) {
                        stringResource(
                            R.string.home_walk_buddy_fmt,
                            live.buddyName
                                ?: stringResource(R.string.chat_walker_fallback)
                        )
                    } else {
                        stringResource(R.string.home_walk_solo)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onPrimaryContainer
                )
                Spacer(Modifier.height(MashySpacing.m))
                PrimaryButton(
                    // Only a paused walk is resumed; a running
                    // walk is opened (Claude d89ea53).
                    text = stringResource(
                        if (live.paused) {
                            R.string.home_resume_walk
                        } else {
                            R.string.home_open_walk
                        }
                    ),
                    onClick = callbacks.onStartWalk
                )
            }
        }

        // Hero: steps ring + remaining + source (design 5.2).
        MetricHero(
            value = formatNum(state.steps, arabic),
            unit = stringResource(R.string.today_step_unit),
            label = stringResource(R.string.design_catalog_steps_today),
            source = state.source,
            ringProgress = TodayMapping.progress(state.steps, state.goal),
            progressCaption = if (
                TodayMapping.goalMet(state.steps, state.goal)
            ) {
                stringResource(R.string.today_goal_met)
            } else {
                pluralStringResource(
                    R.plurals.today_steps_remaining,
                    TodayMapping.remainingSteps(state.steps, state.goal),
                    formatNum(
                        TodayMapping.remainingSteps(state.steps, state.goal),
                        arabic
                    )
                )
            },
            secondaryCaption = pluralStringResource(
                R.plurals.home_steps_of_goal,
                state.goal,
                formatNum(state.goal, arabic)
            ),
            color = colors.metricSteps
        )

        // First day: empty ring (above, 0 steps) + start prompt.
        if (state.firstDay && state.liveWalk == null) {
            PrimaryButton(
                text = stringResource(R.string.home_start_walk),
                onClick = callbacks.onStartWalk
            )
        }

        // 3 metric tiles: distance / calories / active minutes.
        Row(horizontalArrangement = Arrangement.spacedBy(MashySpacing.cardGap)) {
            MetricTile(
                icon = Icons.Outlined.Place,
                value = formatKm(state.distanceKm, arabic) + " " +
                    stringResource(R.string.common_km),
                label = stringResource(R.string.home_distance),
                color = colors.metricDistance,
                onClick = callbacks.onOpenSteps,
                modifier = Modifier.weight(1f)
            )
            MetricTile(
                icon = Icons.Outlined.LocalFireDepartment,
                value = formatKcal(state.kcal, arabic) + " " +
                    stringResource(R.string.common_kcal),
                label = stringResource(R.string.home_calories),
                color = colors.metricCalories,
                onClick = callbacks.onOpenSteps,
                modifier = Modifier.weight(1f)
            )
            MetricTile(
                icon = Icons.Outlined.Timer,
                value = state.activeMin?.let { active ->
                    (if (state.activeEstimated) "≈ " else "") +
                        pluralStringResource(
                            R.plurals.home_active_min,
                            active,
                            formatNum(active, arabic)
                        )
                } ?: "—",
                label = stringResource(R.string.home_active_time),
                color = colors.metricActive,
                onClick = callbacks.onOpenSteps,
                modifier = Modifier.weight(1f)
            )
        }

        // Detected-walk suggestion, moved up from History (which
        // keeps it too): save / dismiss, nothing auto-saved.
        state.detected?.let { detected ->
            DetectedCard(detected, arabic, callbacks)
        }

        // Weekly chart: real last 7 days, missing days as gaps.
        if (state.weekDays.isNotEmpty()) {
            DesignCard(onClick = callbacks.onOpenSteps) {
                FitText(
                    text = stringResource(R.string.today_week_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface
                )
                Spacer(Modifier.height(MashySpacing.m))
                WeeklyGoalChart(
                    days = state.weekDays.map { day ->
                        WeeklyDay(
                            label = day.date.dayOfWeek.getDisplayName(
                                TextStyle.SHORT, locale
                            ),
                            steps = day.steps,
                            isToday = day.date == state.date,
                            narrowLabel = day.date.dayOfWeek
                                .getDisplayName(TextStyle.NARROW, locale),
                            detailLabel = if (day.steps == null) {
                                stringResource(
                                    R.string.steps_day_no_data_fmt,
                                    formatDisplayDate(
                                        Dates.format(day.date), arabic
                                    ),
                                    formatNum(state.goal, arabic)
                                )
                            } else {
                                stringResource(
                                    R.string.steps_day_detail_fmt,
                                    formatDisplayDate(
                                        Dates.format(day.date), arabic
                                    ),
                                    formatNum(day.steps, arabic),
                                    formatNum(state.goal, arabic)
                                )
                            }
                        )
                    },
                    goal = state.goal,
                    averageText = TodayMapping.averageSteps(state.weekDays)
                        ?.let { average ->
                            stringResource(
                                R.string.design_weekly_average_fmt,
                                formatNum(average, arabic)
                            )
                        }
                )
            }
        }

        // Quick health row: last night's sleep, water (+250 ml
        // inline with 5 s undo), last weight.
        Row(horizontalArrangement = Arrangement.spacedBy(MashySpacing.cardGap)) {
            MetricTile(
                icon = Icons.Outlined.Bedtime,
                value = if (!state.sleepLoaded) {
                    "—"
                } else {
                    state.sleepMinutes?.let {
                        formatSleepDuration(it, arabic)
                    } ?: stringResource(R.string.slp_no_sleep_short)
                },
                label = stringResource(R.string.today_sleep_last_night),
                color = colors.metricSleep,
                onClick = callbacks.onOpenSleep,
                modifier = Modifier.weight(1f)
            )
            MetricTile(
                icon = Icons.Outlined.WaterDrop,
                value = state.waterMl?.let { water ->
                    stringResource(
                        R.string.today_water_fmt,
                        formatNum(water, arabic),
                        formatNum(state.waterGoalMl, arabic)
                    )
                } ?: "—",
                label = stringResource(R.string.today_water),
                color = colors.metricWater,
                onClick = callbacks.onOpenWater,
                modifier = Modifier.weight(1f),
                actionLabel = stringResource(R.string.today_water_add_water_fmt, formatNum(250, arabic)),
                onAction = callbacks.onAddWater250,
                actionEnabled = !state.waterBusy
            )
            MetricTile(
                icon = Icons.Outlined.MonitorWeight,
                value = if (!state.weightLoaded) {
                    "—"
                } else {
                    state.lastWeightKg?.let { kg ->
                        stringResource(
                            R.string.today_weight_kg_fmt,
                            formatWeightKg(kg, arabic)
                        )
                    } ?: stringResource(R.string.today_no_weight)
                },
                label = stringResource(R.string.today_weight),
                color = colors.metricWeight,
                onClick = callbacks.onOpenWeight,
                modifier = Modifier.weight(1f)
            )
        }
        if (state.waterUndoVisible) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    text = stringResource(R.string.today_undo),
                    onClick = callbacks.onUndoWater,
                    enabled = !state.waterBusy
                )
            }
        }
        if (state.waterUndoVisible) {
            FitText(
                text = stringResource(
                    R.string.today_water_added_fmt,
                    formatNum(250, arabic)
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.primary
            )
        }
        if (state.waterError) {
            InlineBanner(
                text = stringResource(R.string.today_water_error),
                tone = BannerTone.ERROR
            )
        }

        // P3 calories tile: داخل / خارج (تقديري) / الفرق, or
        // the age/sex card (opens أكلي) until both are given.
        CaloriesTileContent(
            state = state.calories,
            arabic = arabic,
            onOpenFood = callbacks.onOpenFood
        )

        // Streak: count + metal rank + freezes left. R4a
        // (R2 note 4): the explanation lives behind an (i)
        // sheet, not three lines on the card every day.
        state.streakDays?.let { streak ->
            DesignCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.LocalFireDepartment,
                        contentDescription = null,
                        tint = colors.metricCalories,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.width(MashySpacing.s))
                    FitText(
                        text = pluralStringResource(
                            R.plurals.home_day_streak,
                            streak,
                            formatNum(streak, arabic)
                        ),
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    val rankRes = Levels.streakMetalRankResId(streak)
                    LabelChip(
                        text = stringResource(
                            if (rankRes != 0) rankRes
                            else R.string.lvl_metal_none
                        )
                    )
                    IconButton(onClick = { streakInfoOpen = true }) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = stringResource(
                                R.string.today_streak_info
                            ),
                            tint = colors.onSurfaceVariant
                        )
                    }
                }
                Spacer(Modifier.height(MashySpacing.xs))
                FitText(
                    text = pluralStringResource(
                        R.plurals.home_freezes_left,
                        state.freezesLeft,
                        formatNum(state.freezesLeft, arabic)
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
            }
            if (streakInfoOpen) {
                AppBottomSheet(onDismiss = { streakInfoOpen = false }) {
                    FitText(
                        text = stringResource(R.string.today_streak_info),
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.onSurface
                    )
                    Spacer(Modifier.height(MashySpacing.s))
                    Text(
                        text = stringResource(R.string.home_streak_explained),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant
                    )
                    Spacer(Modifier.height(MashySpacing.s))
                    Text(
                        text = stringResource(R.string.home_freezes_explained),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant
                    )
                }
            }
        }

        // No joined weekly challenge: Challenges entry card, so
        // the screen stays reachable until R5 puts it under Me.
        if (state.weeklyChallengeProgress == null &&
            state.challengesEntryVisible
        ) {
            DesignCard(onClick = callbacks.onOpenChallenges) {
                FitText(
                    text = stringResource(R.string.nav_challenges),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface
                )
                Spacer(Modifier.height(MashySpacing.xs))
                Text(
                    text = stringResource(R.string.ch_no_joined),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
            }
        }

        // Ranking entry: daily / weekly / monthly by steps.
        DesignCard(onClick = callbacks.onOpenLeaderboard) {
            FitText(
                text = stringResource(R.string.lb_title),
                style = MaterialTheme.typography.titleLarge,
                color = colors.onSurface
            )
            Spacer(Modifier.height(MashySpacing.xs))
            Text(
                text = stringResource(R.string.lb_entry_sub),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
        }

        // Weekly challenge.
        state.weeklyChallengeProgress?.let { progressSteps ->
            DesignCard(onClick = callbacks.onOpenChallenges) {
                FitText(
                    text = stringResource(R.string.home_weekly_challenge),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface
                )
                Spacer(Modifier.height(MashySpacing.m))
                DesignProgressBar(
                    progress = if (state.weeklyChallengeTarget > 0) {
                        progressSteps.toFloat() / state.weeklyChallengeTarget
                    } else {
                        0f
                    }
                )
                Spacer(Modifier.height(MashySpacing.xs))
                FitText(
                    text = pluralStringResource(
                        R.plurals.home_weekly_progress,
                        progressSteps,
                        formatNum(progressSteps, arabic),
                        formatNum(state.weeklyChallengeTarget, arabic)
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
                if (state.weeklyChallengeTarget > 0 &&
                    progressSteps >= state.weeklyChallengeTarget
                ) {
                    Spacer(Modifier.height(MashySpacing.xs))
                    FitText(
                        text = stringResource(R.string.home_challenge_done),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.primary
                    )
                }
            }
        }

        // Quick setup: only until setup is complete (wrapper
        // passes null once complete); Later keeps a re-entry.
        state.setup?.let { setup ->
            if (setup.dismissed) {
                TextButton(
                    text = stringResource(R.string.home_quick_setup),
                    onClick = callbacks.onReopenSetup,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                QuickSetupCard(setup, arabic, callbacks)
            }
        }

        if (state.loadError) {
            InlineBanner(
                text = stringResource(R.string.common_error),
                tone = BannerTone.ERROR
            )
            TextButton(
                text = stringResource(R.string.retry),
                onClick = callbacks.onRetry,
                enabled = state.retryEnabled
            )
        }
    }
}

@Composable
private fun DetectedCard(
    detected: TodayDetected,
    arabic: Boolean,
    callbacks: TodayCallbacks
) {
    val colors = LocalMashyColors.current
    var confirmDiscard by rememberSaveable(detected.id) {
        mutableStateOf(false)
    }
    val busy = detected.saving || detected.discarding
    DesignCard {
        FitText(
            text = stringResource(R.string.wdt_title),
            style = MaterialTheme.typography.titleLarge,
            color = colors.onSurface
        )
        Spacer(Modifier.height(MashySpacing.xs))
        FitText(
            text = stringResource(
                if (detected.isRun) R.string.wdt_run else R.string.wdt_walk
            ) + " · " +
                formatDisplayDate(Dates.dateOf(detected.startedAtMs), arabic) +
                ", " + formatDisplayTime(
                    Dates.timeOfDay(detected.startedAtMs), arabic
                ),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant
        )
        FitText(
            text = pluralStringResource(
                R.plurals.his_steps_fmt,
                detected.steps,
                formatNum(detected.steps.toLong(), arabic)
            ) + " · " + pluralStringResource(
                R.plurals.his_duration_min_fmt,
                detected.durationMin,
                formatNum(detected.durationMin.toLong(), arabic)
            ) + " · " + stringResource(
                R.string.his_distance_fmt,
                formatKm(detected.km, arabic)
            ) + " · " + pluralStringResource(
                R.plurals.his_kcal_fmt,
                detected.kcal.roundToInt(),
                formatKcal(detected.kcal, arabic)
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant
        )
        FitText(
            text = stringResource(R.string.live_estimated_distance),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(MashySpacing.xs))
        // Honesty note wraps (message, not a label).
        Text(
            text = stringResource(R.string.wdt_detected_note),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(MashySpacing.m))
        Row(horizontalArrangement = Arrangement.spacedBy(MashySpacing.s)) {
            Box(Modifier.weight(1f)) {
                PrimaryButton(
                    text = stringResource(R.string.common_save),
                    onClick = callbacks.onSaveDetected,
                    enabled = !busy && !detected.saved,
                    loading = detected.saving
                )
            }
            Box(Modifier.weight(1f)) {
                SecondaryButton(
                    text = stringResource(R.string.wdt_discard),
                    onClick = { confirmDiscard = true },
                    enabled = !busy && !detected.saved,
                    loading = detected.discarding
                )
            }
        }
        if (detected.saved) {
            Spacer(Modifier.height(MashySpacing.s))
            FitText(
                text = stringResource(R.string.wdt_saved),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.primary
            )
        }
        if (detected.saveError) {
            Spacer(Modifier.height(MashySpacing.s))
            InlineBanner(
                text = stringResource(R.string.wdt_save_error),
                tone = BannerTone.ERROR
            )
            TextButton(
                text = stringResource(R.string.retry),
                onClick = callbacks.onSaveDetected,
                enabled = !busy && !detected.saved
            )
        }
        if (detected.discardError) {
            Spacer(Modifier.height(MashySpacing.s))
            InlineBanner(
                text = stringResource(R.string.wdt_discard_error),
                tone = BannerTone.ERROR
            )
            // Already confirmed once: Retry re-attempts directly.
            TextButton(
                text = stringResource(R.string.retry),
                onClick = callbacks.onDiscardDetected
            )
        }
    }
    if (confirmDiscard) {
        ConfirmSheet(
            title = stringResource(R.string.wdt_discard_title),
            body = stringResource(R.string.wdt_discard_msg),
            confirmLabel = stringResource(R.string.wdt_discard),
            cancelLabel = stringResource(R.string.common_cancel),
            onConfirm = {
                confirmDiscard = false
                callbacks.onDiscardDetected()
            },
            onDismiss = { confirmDiscard = false }
        )
    }
}

@Composable
private fun QuickSetupCard(
    setup: TodaySetup,
    arabic: Boolean,
    callbacks: TodayCallbacks
) {
    val colors = LocalMashyColors.current
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var contactName by rememberSaveable { mutableStateOf("") }
    var contactPhone by rememberSaveable { mutableStateOf("") }
    var contactError by remember { mutableStateOf(false) }
    var contactSuccess by remember { mutableStateOf(false) }
    var contactBusy by remember { mutableStateOf(false) }

    DesignCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FitText(
                text = stringResource(R.string.home_quick_setup),
                style = MaterialTheme.typography.titleLarge,
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = { expanded = !expanded }) {
                Icon(
                    imageVector = if (expanded) {
                        Icons.Filled.ExpandLess
                    } else {
                        Icons.Filled.ExpandMore
                    },
                    contentDescription = stringResource(
                        if (expanded) R.string.today_collapse_setup
                        else R.string.today_expand_setup
                    ),
                    tint = colors.onSurfaceVariant
                )
            }
        }
        if (!expanded) {
            // R4a (R2 note 6): collapsed by default, one-line
            // summary until the user opens it.
            Spacer(Modifier.height(MashySpacing.xs))
            FitText(
                text = if (setup.contactsCount > 0) {
                    stringResource(
                        R.string.setup_contacts_added_fmt,
                        formatNum(setup.contactsCount, arabic)
                    )
                } else {
                    stringResource(R.string.today_setup_summary)
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
            return@DesignCard
        }

        Spacer(Modifier.height(MashySpacing.m))
        FitText(
            text = stringResource(R.string.setup_trusted_contact),
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface
        )
        Text(
            text = stringResource(R.string.setup_trusted_contact_desc),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant
        )
        if (setup.contactsCount > 0) {
            FitText(
                text = stringResource(
                    R.string.setup_contacts_added_fmt,
                    formatNum(setup.contactsCount, arabic)
                ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(MashySpacing.s))
        OutlinedTextField(
            value = contactName,
            onValueChange = { contactName = it },
            label = {
                FitText(text = stringResource(R.string.setup_contact_name))
            },
            modifier = Modifier.fillMaxWidth()
                .bringIntoViewOnFocus(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Words,
                imeAction = androidx.compose.ui.text.input.ImeAction.Next
            )
        )
        Spacer(Modifier.height(MashySpacing.s))
        OutlinedTextField(
            value = contactPhone,
            onValueChange = { contactPhone = it },
            label = {
                FitText(text = stringResource(R.string.setup_contact_phone))
            },
            modifier = Modifier.fillMaxWidth()
                .bringIntoViewOnFocus(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Phone,
                imeAction = androidx.compose.ui.text.input.ImeAction.Done
            )
        )
        Spacer(Modifier.height(MashySpacing.s))
        SecondaryButton(
            text = stringResource(R.string.setup_add_contact),
            enabled = !contactBusy,
            loading = contactBusy,
            onClick = {
                if (contactBusy) return@SecondaryButton
                contactBusy = true
                scope.launch {
                    try {
                        contactError = false
                        contactSuccess = false
                        val result = try {
                            callbacks.onAddContact(contactName, contactPhone)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            contactError = true
                            return@launch
                        }
                        if (result.isSuccess) {
                            contactName = ""
                            contactPhone = ""
                            contactSuccess = true
                        } else {
                            contactError = true
                        }
                    } finally {
                        contactBusy = false
                    }
                }
            }
        )
        if (contactError) {
            Spacer(Modifier.height(MashySpacing.s))
            InlineBanner(
                text = stringResource(R.string.setup_contact_error),
                tone = BannerTone.ERROR
            )
        }
        if (contactSuccess) {
            Spacer(Modifier.height(MashySpacing.s))
            FitText(
                text = stringResource(R.string.setup_contact_added),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.primary
            )
        }

        Spacer(Modifier.height(MashySpacing.l))
        FitText(
            text = stringResource(R.string.setup_health),
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface
        )
        Text(
            text = stringResource(R.string.setup_health_desc),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant
        )
        FitText(
            text = stringResource(
                if (setup.healthConnected) R.string.setup_health_connected
                else R.string.setup_health_not_connected
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurface
        )
        if (setup.healthConnected && setup.healthLastSyncMs == 0L) {
            FitText(
                text = stringResource(R.string.setup_health_never_synced),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
        } else if (setup.healthConnected && setup.healthLastSyncMs > 0L) {
            FitText(
                text = stringResource(
                    R.string.setup_health_last_sync_fmt,
                    formatDisplayDate(
                        Dates.dateOf(setup.healthLastSyncMs), arabic
                    ) + " " + formatDisplayTime(
                        Dates.timeOfDay(setup.healthLastSyncMs), arabic
                    )
                ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
        }
        if (!setup.healthConnected) {
            Spacer(Modifier.height(MashySpacing.s))
            // Linking lives in Profile only (deep link, defect 3).
            SecondaryButton(
                text = stringResource(R.string.setup_health_connect),
                onClick = callbacks.onOpenHealthConnectSection
            )
        }
        Spacer(Modifier.height(MashySpacing.m))
        TextButton(
            text = stringResource(R.string.later),
            onClick = callbacks.onLaterSetup,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/** Sleep duration, zero parts dropped (R4b.1). */
private fun formatSleepDuration(totalMin: Int, arabic: Boolean): String =
    formatHoursMinutes(totalMin, arabic)

/** Weight with one decimal, locale digits + decimal separator. */
private fun formatWeightKg(kg: Double, arabic: Boolean): String {
    val text = "%.1f".format(Locale.US, kg)
    return if (arabic) {
        com.mashy.walkers.ui.toArabicDigits(text.replace('.', '٫'))
    } else {
        text
    }
}

/**
 * Stateful wrapper: reads the existing Repository flows and
 * builds [TodayState]. All loading guards (first-load stall,
 * refresh re-entrancy, hung-refresh cancel, midnight rollover,
 * live-walk tick) carry over from the pre-R2 HomeScreen
 * unchanged in behaviour; only the presentation is new.
 */
@Composable
fun TodayScreen(
    onStartWalk: () -> Unit,
    onOpenSteps: () -> Unit,
    onOpenWater: () -> Unit,
    onOpenFood: () -> Unit = {},
    onOpenSleep: () -> Unit,
    onOpenWeight: () -> Unit,
    onOpenChallenges: () -> Unit,
    onOpenLeaderboard: () -> Unit = {},
    onOpenHealthConnectSection: () -> Unit = {},
    // B0.1: true once MainActivity's activity-recognition prompt
    // is settled; the one-time Health Connect offer waits for it
    // so the activity card always comes first.
    activityPromptSettled: Boolean = false,
    permissionState: TodayPermissionState = TodayPermissionState.NONE,
    onAllowActivity: () -> Unit = {},
    onLaterActivity: () -> Unit = {},
    onOpenAppSettings: () -> Unit = {}
) {
    val repository = AppContainer.repository
    val features = AppContainer.features
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var flowEpoch by remember { mutableStateOf(0) }
    val profile by remember(flowEpoch) { repository.profileFlow() }
        .collectAsState(initial = null)
    var todayDate by remember { mutableStateOf(Dates.today()) }
    val today by remember(todayDate, flowEpoch) { repository.todayFlow() }
        .collectAsState(initial = null)
    // Null until the first emission: an empty list / 0 here would
    // flash a fake "no contacts" setup card, a fake 0 ml and a
    // fake challenge state before Room answers.
    val contacts by features.contactsFlow()
        .collectAsState(initial = null)
    val challenges by features.challengesFlow()
        .collectAsState(initial = null)
    val waterTodayMl by remember(todayDate) {
        repository.waterTodayFlow(todayDate)
    }.collectAsState(initial = null)
    val foodKcalToday by remember(todayDate) {
        repository.foodKcalFlow(todayDate)
    }.collectAsState(initial = null)

    val arabic = profile?.language == "ar"

    var streak by remember {
        mutableStateOf<com.mashy.walkers.data.Streak.Result?>(null)
    }
    var weekTotalSteps by remember { mutableStateOf<Int?>(null) }
    // Null until loaded: the chart hides instead of showing seven
    // fake "missing day" gaps.
    var weekRows by remember { mutableStateOf<Map<String, Int>?>(null) }
    var activeToday by remember {
        mutableStateOf<com.mashy.walkers.data.ActiveMinutesMath.Result?>(null)
    }
    // F5: today's GPS distance the step counter missed.
    var gpsExcessKmToday by remember { mutableStateOf(0.0) }
    var liveSession by remember {
        mutableStateOf<com.mashy.walkers.data.LiveWalkSessionEntity?>(null)
    }
    var buddyName by remember { mutableStateOf<String?>(null) }
    var lastSleepMinutes by remember { mutableStateOf<Int?>(null) }
    var lastSleepNight by remember { mutableStateOf<String?>(null) }
    var sleepLoaded by remember { mutableStateOf(false) }
    var weightLoaded by remember { mutableStateOf(false) }
    var historyLoaded by remember { mutableStateOf(false) }
    var lastWeight by remember {
        mutableStateOf<com.mashy.walkers.data.WeightEntryEntity?>(null)
    }
    var detected by remember {
        mutableStateOf<com.mashy.walkers.data.DetectedWorkoutEntity?>(null)
    }
    var detectedSaving by remember { mutableStateOf(false) }
    var detectedSaved by remember { mutableStateOf(false) }
    var detectedSaveError by remember { mutableStateOf(false) }
    var detectedDiscarding by remember { mutableStateOf(false) }
    var detectedDiscardError by remember { mutableStateOf(false) }
    var hasPriorDayRow by remember { mutableStateOf(false) }
    var hasAnyWalk by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf(false) }
    var firstLoadTimedOut by remember { mutableStateOf(false) }
    var loadAttempt by remember { mutableStateOf(0) }
    var retryBusy by remember { mutableStateOf(false) }
    var refreshBusy by remember { mutableStateOf(false) }
    var refreshJob by remember { mutableStateOf<Job?>(null) }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }

    // Water +250 ml with 5 s undo (design 5.2): the entry id is
    // kept only while undo is offered; a second add replaces it
    // (the previous entry stays logged).
    var waterUndoEntryId by remember { mutableStateOf<Long?>(null) }
    // Bumped when an undo attempt fails, restarting the 5 s
    // window so the user can retry instead of the offer expiring
    // under the error.
    var waterUndoNonce by remember { mutableStateOf(0) }
    var waterBusy by remember { mutableStateOf(false) }
    var waterError by remember { mutableStateOf(false) }
    LaunchedEffect(waterUndoEntryId, waterUndoNonce) {
        if (waterUndoEntryId != null) {
            delay(5_000L)
            waterUndoEntryId = null
        }
    }

    // Save/discard feedback belongs to one suggestion: a new
    // suggestion must not inherit the previous one's error.
    LaunchedEffect(detected?.id) {
        detectedSaveError = false
        detectedDiscardError = false
        detectedSaved = false
    }

    val sensorAvailable = remember {
        val sensorManager =
            context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        sensorManager?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null
    }

    val homePrefs = remember {
        context.getSharedPreferences("mashy_home", Context.MODE_PRIVATE)
    }
    var setupDismissed by remember {
        mutableStateOf(homePrefs.getBoolean("quick_setup_dismissed", false))
    }
    var ladderBannerDismissed by remember {
        mutableStateOf(homePrefs.getBoolean("l1_ladder_banner_dismissed", false))
    }
    // Quick setup shows only until setup is complete. Completing
    // it in-session keeps the card ~3 s so the add-contact
    // success feedback is seen; already-complete on load hides
    // it at once.
    val setupComplete = contacts?.let {
        TodayMapping.setupComplete(
            it.size, profile?.healthConnected == true
        )
    } ?: false
    var setupWasIncomplete by remember { mutableStateOf(false) }
    var setupHidden by remember { mutableStateOf(false) }
    LaunchedEffect(setupComplete, profile != null, contacts != null) {
        // Contacts not loaded yet is not "incomplete": deciding
        // here would flash the setup card at a complete user.
        if (profile == null || contacts == null) return@LaunchedEffect
        if (!setupComplete) {
            setupWasIncomplete = true
            setupHidden = false
        } else if (setupWasIncomplete) {
            delay(3_000L)
            setupHidden = true
        } else {
            setupHidden = true
        }
    }

    // One-time Health Connect offer, after the activity prompt
    // settles (B0.1 ordering preserved from Home).
    var hcOfferDismissed by remember {
        mutableStateOf(homePrefs.getBoolean("hc_offer_shown", false))
    }
    var hcOfferVisible by rememberSaveable { mutableStateOf(false) }
    var hcOfferLinkedThisSession by remember { mutableStateOf(false) }
    LaunchedEffect(
        profile?.onboardingDone,
        profile?.healthConnected,
        hcOfferDismissed,
        activityPromptSettled
    ) {
        if (profile?.onboardingDone == true &&
            profile?.healthConnected != true &&
            !hcOfferDismissed && activityPromptSettled
        ) {
            hcOfferVisible = true
        }
    }
    fun dismissHcOffer() {
        hcOfferVisible = false
        hcOfferDismissed = true
        homePrefs.edit().putBoolean("hc_offer_shown", true).apply()
    }

    fun refresh(): Boolean {
        if (refreshBusy) return false
        refreshBusy = true
        loadAttempt++
        val job = scope.launch {
            try {
                // Guarantee today's row exists so todayFlow emits
                // (same reasoning as pre-R2 Home refresh()).
                repository.today()
                streak = repository.computeStreak()
                val todayLocal = Dates.todayLocalDate()
                val todayStr = Dates.today()
                // Chart: real rows only — a missing date stays
                // absent from the map and renders as a gap.
                val weekFrom = todayLocal.minusDays(6)
                weekRows = repository.daysInRange(
                    Dates.format(weekFrom), todayStr
                ).associate { it.date to it.steps }
                // Weekly challenge progress keeps the Saturday-
                // start week total Home showed.
                val weekStart = Dates.weekStart(todayLocal)
                weekTotalSteps = features.weekReport(weekStart).totalSteps
                val recentWalks = repository.walksPage(500, 0)
                hasAnyWalk = recentWalks.isNotEmpty()
                val finishedToday = recentWalks.filter {
                    it.status ==
                        com.mashy.walkers.data.WalkStatus.FINISHED.name &&
                        it.date == todayStr
                }
                activeToday = repository
                    .activeMinutesResultForDate(todayStr)
                gpsExcessKmToday = finishedToday.sumOf {
                    Constants.gpsExcessKm(it.steps, it.gpsKm)
                }
                liveSession = repository.getLiveSession()
                val buddyId = liveSession?.buddyId
                buddyName = if (buddyId != null) {
                    features.getWalker(buddyId)?.name
                        ?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
                // Last night's sleep, merged exactly like the
                // Sleep screen: manual wins per night, Health
                // Connect fills the gaps (longest session per
                // night), most recent night with data wins. The
                // probe never prompts — no permission, no HC
                // sessions, manual only. Without this merge a
                // Samsung Health sleeper saw "no sleep" here
                // while the Sleep screen showed their night.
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
                val lastNight = (1..7).firstNotNullOfOrNull { back ->
                    val night = Dates.format(todayLocal.minusDays(back.toLong()))
                    val manual = manualByNight[night]
                    when {
                        manual != null -> night to
                            ((manual.wakeMs - manual.bedtimeMs) / 60_000L)
                                .toInt().coerceAtLeast(0)
                        hcByNight[night] != null ->
                            night to hcByNight.getValue(night).durationMin
                        else -> null
                    }
                }
                lastSleepNight = lastNight?.first
                lastSleepMinutes = lastNight?.second
                sleepLoaded = true
                lastWeight = repository.latestWeight()
                weightLoaded = true
                // First pending suggestion only; History keeps
                // the full list. A failed read keeps the last
                // known card rather than clearing it.
                try {
                    detected = repository.pendingDetectedWorkouts()
                        .firstOrNull()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
                hasPriorDayRow = repository.lifetimeDailySteps()
                    .any { it.date < todayStr }
                historyLoaded = true
                loadError = false
                if (profile != null && today != null) {
                    firstLoadTimedOut = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep last-known values under the error banner
                // instead of replacing them with fake zeros/gaps;
                // anything never loaded stays null/dash/hidden.
                loadError = true
            }
        }
        refreshJob = job
        job.invokeOnCompletion {
            if (refreshJob == job) {
                retryBusy = false
                refreshBusy = false
            }
        }
        return true
    }

    // First-load stall guard + hung-refresh cancel (unchanged
    // from Home: 10 s error, 30 s cancel with honest failure).
    LaunchedEffect(loadAttempt) {
        delay(10_000L)
        if (profile == null || today == null) firstLoadTimedOut = true
        retryBusy = false
        delay(20_000L)
        val job = refreshJob
        if (refreshBusy && job?.isActive == true) {
            job.cancel()
            try {
                job.join()
            } catch (_: CancellationException) {
            }
            if (job.isCancelled) loadError = true
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val resumedDate = Dates.today()
        if (resumedDate != todayDate) todayDate = resumedDate
        refresh()
    }

    // Midnight rollover while Today stays in the foreground.
    // The same minute tick refreshes the calories-out estimate.
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L)
            nowMs = System.currentTimeMillis()
            val nowDate = Dates.today()
            if (nowDate != todayDate) {
                todayDate = nowDate
                refresh()
            }
        }
    }

    // Live-walk elapsed tick + 5 s session reload.
    LaunchedEffect(liveSession != null) {
        var ticks = 0
        while (liveSession != null) {
            delay(1_000L)
            nowMs = System.currentTimeMillis()
            if (++ticks % 5 == 0) {
                try {
                    liveSession = repository.getLiveSession()
                    val buddyId = liveSession?.buddyId
                    buddyName = if (buddyId != null) {
                        features.getWalker(buddyId)?.name
                            ?.takeIf { it.isNotBlank() }
                    } else {
                        null
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
        }
    }

    val steps = today?.steps ?: 0
    val goal = today?.goal ?: profile?.goal ?: Constants.DEFAULT_GOAL
    val liveElapsedSec = liveSession?.let { session ->
        val openPausedMs = if (session.paused && session.pausedSinceMs > 0L) {
            (nowMs - session.pausedSinceMs).coerceIn(
                0L, (nowMs - session.startedAt).coerceAtLeast(0L)
            )
        } else {
            0L
        }
        ((nowMs - session.startedAt - session.totalPausedMs - openPausedMs) /
            1000).coerceAtLeast(0)
    } ?: 0L
    val activeMinToday = activeToday?.let {
        it.minutes + (liveElapsedSec / 60).toInt()
    }
    val hour = LocalDateTime.now(Dates.CAIRO).hour
    // D19: only a JOINED, currently-running weekly challenge is
    // shown as the user's challenge — an unjoined or expired row
    // must never render as participation.
    val weeklyChallenge = challenges?.filter {
        it.joined && it.type == "WEEKLY" &&
            it.startDate <= todayDate && it.endDate >= todayDate
    }?.minByOrNull { it.endDate }
    val loaded = profile != null && today != null

    val state = TodayState(
        loaded = loaded,
        loadError = loadError || (!loaded && firstLoadTimedOut),
        retryEnabled = !retryBusy && !refreshBusy,
        arabic = arabic,
        greeting = when (hour) {
            in 5..11 -> TodayGreeting.MORNING
            in 12..17 -> TodayGreeting.AFTERNOON
            else -> TodayGreeting.EVENING
        },
        name = profile?.name ?: "",
        date = Dates.parse(todayDate),
        city = profile?.city ?: "",
        permissionState = permissionState,
        sensorAvailable = sensorAvailable,
        // Claude 1182502: the ladder notice is for upgraders
        // who had the old ladder. A brand-new user (first day:
        // no steps, no prior day, no walk) never sees it, even
        // if onboarding was bypassed/restored without the
        // pre-dismiss flag onboarding normally writes.
        ladderBannerVisible = !ladderBannerDismissed &&
            historyLoaded &&
            !TodayMapping.isFirstDay(steps, hasPriorDayRow, hasAnyWalk),
        liveWalk = liveSession?.let { session ->
            TodayLiveWalk(
                paused = session.paused,
                elapsedSec = liveElapsedSec,
                km = if (session.gpsKm > 0) session.gpsKm
                else Constants.kmForSteps(session.steps),
                gpsDistance = session.gpsKm > 0,
                steps = session.steps,
                isBuddy = session.kind ==
                    com.mashy.walkers.data.WalkKind.BUDDY.name,
                buddyName = buddyName
            )
        },
        steps = steps,
        goal = goal,
        source = TodayMapping.sourceFor(
            phoneSteps = (today?.backgroundSteps ?: 0) +
                (today?.liveWalkSteps ?: 0),
            healthSteps = today?.healthSteps ?: 0,
            manualSteps = today?.manualSteps ?: 0
        ),
        // Gated on the history read: before it lands, a returning
        // user at 0 steps must not flash the first-day prompt.
        firstDay = historyLoaded &&
            TodayMapping.isFirstDay(steps, hasPriorDayRow, hasAnyWalk),
        distanceKm = Constants.kmForSteps(steps) + gpsExcessKmToday,
        kcal = Constants.kcalForSteps(
            steps, profile?.weightKg ?: Constants.DEFAULT_WEIGHT_KG
        ) + Constants.kcalForGpsExcessKm(gpsExcessKmToday),
        activeMin = activeMinToday,
        activeEstimated = activeToday?.estimated == true,
        weekDays = weekRows?.let {
            TodayMapping.weekDays(Dates.parse(todayDate), it)
        } ?: emptyList(),
        sleepMinutes = lastSleepMinutes,
        sleepNightDate = lastSleepNight,
        sleepLoaded = sleepLoaded,
        waterMl = waterTodayMl,
        waterGoalMl = profile?.waterGoalMl ?: 2000,
        waterUndoVisible = waterUndoEntryId != null,
        waterBusy = waterBusy,
        waterError = waterError,
        calories = if (profile == null || foodKcalToday == null) {
            CaloriesUiState()
        } else {
            caloriesUiState(
                com.mashy.walkers.data.Calories.summary(
                    kcalIn = foodKcalToday ?: 0,
                    steps = steps,
                    weightKg = profile?.weightKg
                        ?: Constants.DEFAULT_WEIGHT_KG,
                    heightCm = profile?.heightCm,
                    birthYear = profile?.birthYear,
                    sex = profile?.sex,
                    nowMs = nowMs
                )
            )
        },
        lastWeightKg = lastWeight?.weightKg,
        lastWeightDate = lastWeight?.date,
        weightLoaded = weightLoaded,
        streakDays = streak?.currentStreak,
        freezesLeft = streak?.freezesLeft ?: 0,
        detected = detected?.let { suggestion ->
            val durationSec = ((suggestion.endedAtMs -
                suggestion.startedAtMs) / 1000).toInt().coerceAtLeast(0)
            TodayDetected(
                id = suggestion.id,
                isRun = suggestion.kind == "RUN",
                startedAtMs = suggestion.startedAtMs,
                steps = suggestion.steps,
                durationMin = if (durationSec > 0) {
                    ((durationSec + 30) / 60).coerceAtLeast(1)
                } else {
                    0
                },
                km = Constants.kmForSteps(suggestion.steps),
                kcal = Constants.kcalForSteps(
                    suggestion.steps,
                    profile?.weightKg ?: Constants.DEFAULT_WEIGHT_KG
                ),
                saving = detectedSaving,
                saved = detectedSaved,
                saveError = detectedSaveError,
                discarding = detectedDiscarding,
                discardError = detectedDiscardError
            )
        },
        weeklyChallengeProgress = weeklyChallenge?.let { weekTotalSteps },
        weeklyChallengeTarget = weeklyChallenge?.targetSteps ?: 0,
        challengesEntryVisible = challenges != null &&
            weekTotalSteps != null && weeklyChallenge == null,
        setup = if (profile == null || contacts == null || setupHidden) {
            null
        } else {
            TodaySetup(
                contactsCount = contacts?.size ?: 0,
                healthConnected = profile?.healthConnected == true,
                healthLastSyncMs = profile?.healthLastSync ?: 0L,
                dismissed = setupDismissed
            )
        }
    )

    TodayContent(
        state = state,
        callbacks = TodayCallbacks(
            onRetry = {
                if (!retryBusy && refresh()) {
                    retryBusy = true
                    flowEpoch++
                }
            },
            onAllowActivity = onAllowActivity,
            onLaterActivity = onLaterActivity,
            onOpenAppSettings = onOpenAppSettings,
            onDismissLadderBanner = {
                ladderBannerDismissed = true
                homePrefs.edit()
                    .putBoolean("l1_ladder_banner_dismissed", true)
                    .apply()
            },
            onStartWalk = onStartWalk,
            onOpenSteps = onOpenSteps,
            onOpenSleep = onOpenSleep,
            onOpenWater = onOpenWater,
            onOpenFood = onOpenFood,
            onOpenWeight = onOpenWeight,
            onOpenChallenges = onOpenChallenges,
            onOpenLeaderboard = onOpenLeaderboard,
            onAddWater250 = {
                if (!waterBusy) {
                    waterBusy = true
                    waterError = false
                    scope.launch {
                        try {
                            val entry = repository.logWater(250)
                            waterUndoEntryId = entry.id
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            waterError = true
                        } finally {
                            waterBusy = false
                        }
                    }
                }
            },
            onUndoWater = {
                val entryId = waterUndoEntryId
                if (entryId != null && !waterBusy) {
                    waterBusy = true
                    waterError = false
                    scope.launch {
                        try {
                            repository.deleteWaterEntry(entryId)
                            // Only clear if this entry is still the
                            // undoable one (a newer add replaces it).
                            if (waterUndoEntryId == entryId) {
                                waterUndoEntryId = null
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            waterError = true
                            // Restart the 5 s window for a retry.
                            waterUndoNonce++
                        } finally {
                            waterBusy = false
                        }
                    }
                }
            },
            onSaveDetected = {
                val suggestion = detected
                if (suggestion != null && !detectedSaving) {
                    detectedSaving = true
                    scope.launch {
                        try {
                            detectedSaveError = false
                            val walkId =
                                repository.saveDetectedWorkout(suggestion.id)
                            if (walkId != null) {
                                detectedSaved = true
                                hasAnyWalk = true
                                delay(1_500L)
                            }
                            // Re-read suggestions directly (History
                            // parity): refresh() can be busy-guarded
                            // by a resume refresh, which would leave
                            // the saved card stuck on screen.
                            detected = repository.pendingDetectedWorkouts()
                                .firstOrNull()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            detectedSaveError = true
                        } finally {
                            detectedSaving = false
                        }
                    }
                }
            },
            onDiscardDetected = {
                val suggestion = detected
                if (suggestion != null && !detectedDiscarding) {
                    detectedDiscarding = true
                    scope.launch {
                        try {
                            detectedDiscardError = false
                            repository.discardDetectedWorkout(suggestion.id)
                            detected = repository.pendingDetectedWorkouts()
                                .firstOrNull()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            detectedDiscardError = true
                        } finally {
                            detectedDiscarding = false
                        }
                    }
                }
            },
            onAddContact = { name, phone ->
                val result = features.addContact(name, phone)
                if (result.isSuccess) refresh()
                result
            },
            onOpenHealthConnectSection = onOpenHealthConnectSection,
            onLaterSetup = {
                setupDismissed = true
                homePrefs.edit()
                    .putBoolean("quick_setup_dismissed", true)
                    .apply()
            },
            onReopenSetup = {
                setupDismissed = false
                homePrefs.edit()
                    .putBoolean("quick_setup_dismissed", false)
                    .apply()
            }
        )
    )

    if (hcOfferVisible &&
        (profile?.healthConnected != true || hcOfferLinkedThisSession)
    ) {
        HealthConnectOfferDialog(
            arabic = arabic,
            onDismiss = { dismissHcOffer() },
            onLinked = { hcOfferLinkedThisSession = true }
        )
    }
}

/** Sample state for screenshot tests: one state for every
 * variant (AR/EN x light/dark + fontScale), dates fixed so the
 * Friday / today chart semantics are deterministic. */
fun todaySampleState(
    arabic: Boolean = true,
    permissionState: TodayPermissionState = TodayPermissionState.NONE,
    firstDay: Boolean = false
): TodayState {
    val today = LocalDate.of(2026, 12, 11) // Friday
    return if (firstDay) {
        TodayState(
            arabic = arabic,
            name = if (arabic) "محمود" else "Mahmoud",
            date = today,
            city = if (arabic) "الهرم" else "Haram",
            permissionState = permissionState,
            steps = 0,
            goal = 10000,
            firstDay = true,
            activeMin = 0,
            waterMl = 0,
            calories = CaloriesUiState(
                loaded = true, kcalIn = 0, kcalOut = 850,
                missingAgeSex = false, isSample = true
            ),
            challengesEntryVisible = true,
            weekDays = TodayMapping.weekDays(today, emptyMap()),
            streakDays = 0,
            freezesLeft = 2,
            setup = TodaySetup(
                contactsCount = 0,
                healthConnected = false,
                healthLastSyncMs = 0L
            )
        )
    } else {
        TodayState(
            arabic = arabic,
            name = if (arabic) "محمود" else "Mahmoud",
            date = today,
            city = if (arabic) "الهرم" else "Haram",
            permissionState = permissionState,
            steps = 8420,
            goal = 10000,
            source = MetricSource.PHONE_SENSOR,
            distanceKm = Constants.kmForSteps(8420),
            kcal = Constants.kcalForSteps(8420, 75),
            activeMin = 64,
            weekDays = TodayMapping.weekDays(
                today,
                mapOf(
                    "2026-12-05" to 8200,
                    "2026-12-06" to 10400,
                    // 2026-12-07 missing: gap, not zero.
                    "2026-12-08" to 6100,
                    "2026-12-09" to 11200,
                    "2026-12-10" to 9300,
                    "2026-12-11" to 8420
                )
            ),
            sleepMinutes = 450,
            sleepNightDate = "2026-12-10",
            waterMl = 1250,
            waterGoalMl = 2000,
            calories = caloriesSampleState(),
            lastWeightKg = 75.0,
            lastWeightDate = "2026-12-10",
            streakDays = 9,
            freezesLeft = 2,
            detected = TodayDetected(
                id = 1L,
                isRun = false,
                startedAtMs = Dates.parse("2026-12-11")
                    .atTime(7, 30).atZone(Dates.CAIRO)
                    .toInstant().toEpochMilli(),
                steps = 1800,
                durationMin = 18,
                km = Constants.kmForSteps(1800),
                kcal = Constants.kcalForSteps(1800, 75)
            ),
            weeklyChallengeProgress = 42000,
            weeklyChallengeTarget = 60000,
            setup = TodaySetup(
                contactsCount = 0,
                healthConnected = false,
                healthLastSyncMs = 0L
            )
        )
    }
}
