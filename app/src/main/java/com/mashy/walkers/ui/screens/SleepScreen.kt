package com.mashy.walkers.ui.screens

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.SleepEntryEntity
import com.mashy.walkers.service.HealthConnectManager
import com.mashy.walkers.ui.design.AppBottomSheet
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.InlineBanner
import com.mashy.walkers.ui.design.BannerTone
import com.mashy.walkers.ui.design.LabelChip
import com.mashy.walkers.ui.design.MashyChip
import com.mashy.walkers.ui.design.MetricHero
import com.mashy.walkers.ui.design.MetricSource
import com.mashy.walkers.ui.design.PeriodBar
import com.mashy.walkers.ui.design.PeriodBarChart
import com.mashy.walkers.ui.design.PrimaryButton
import com.mashy.walkers.ui.design.SecondaryButton
import com.mashy.walkers.ui.design.SourceTag
import com.mashy.walkers.ui.design.StateKind
import com.mashy.walkers.ui.design.StateView
import com.mashy.walkers.ui.design.TextButton
import com.mashy.walkers.ui.design.ConfirmSheet as DesignConfirmSheet
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatDisplayTime
import com.mashy.walkers.ui.parseStrictIsoDate
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashySpacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

private const val SAVE_TIMEOUT_MS = 10_000L
private const val CHART_NIGHTS = 7
private const val HISTORY_DAYS = 90L

enum class SleepHcState { PROBING, CONNECTED, NOT_CONNECTED, UNAVAILABLE }

data class SleepHistoryItem(
    val id: Long,
    val night: SleepNight
)

/**
 * R4b Sleep (design 5.11): hero last night + bedtime→wake +
 * SourceTag, 7-night chart with goal line (missing nights are
 * gaps, never zero bars), log-sleep sheet (bedtime + wake only;
 * night derived by the bedtime−12 h rule, read-only, editable
 * only via "another night"), goal chip, HC card. D11: never
 * the word "denied". B1: HC read errors show with retry.
 * Stateless [SleepContent] + thin wrapper on existing reads.
 */
data class SleepState(
    val arabic: Boolean = false,
    val loaded: Boolean = false,
    val loadError: Boolean = false,
    val nights: List<SleepNight> = emptyList(),
    val history: List<SleepHistoryItem> = emptyList(),
    val goalMin: Int = 480,
    val hcState: SleepHcState = SleepHcState.PROBING,
    val hcReadError: Boolean = false,
    val today: LocalDate = LocalDate.of(2026, 12, 12),
    val logging: Boolean = false,
    val logError: Boolean = false,
    val logStatus: String? = null,
    val goalBusy: Boolean = false,
    val goalError: Boolean = false,
    val goalStatus: String? = null,
    val deletingIds: Set<Long> = emptySet(),
    val deleteErrorIds: Set<Long> = emptySet(),
    val showLogSheet: Boolean = false,
    val isSample: Boolean = false
) {
    val lastNight: SleepNight?
        get() = nights.lastOrNull { it.durationMin != null }
}

data class SleepCallbacks(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onConnectHc: () -> Unit = {},
    val onSaveSleep: (nightDateIso: String, bedTime: String, wakeTime: String) -> Unit = { _, _, _ -> },
    val onSaveGoal: (hoursText: String) -> Unit = {},
    val onDeleteEntry: (Long) -> Unit = {},
    val onRetryDelete: (Long) -> Unit = {},
    val onOpenLogSheet: () -> Unit = {}
)

@Composable
fun SleepScreen(navController: NavController) {
    val repository = AppContainer.repository
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val profile by repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"
    val goalMin = (profile?.sleepGoalMin ?: 480).coerceAtLeast(60)

    var todayDate by remember { mutableStateOf(Dates.todayLocalDate()) }
    var entries by remember { mutableStateOf<List<SleepEntryEntity>>(emptyList()) }
    var hcSessions by remember {
        mutableStateOf<List<HealthConnectManager.SleepSession>>(emptyList())
    }
    var loaded by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf(false) }
    var reloadToken by remember { mutableIntStateOf(0) }
    var hcProbe by remember {
        mutableStateOf<HealthConnectManager.PermissionProbe?>(null)
    }
    var hcReadError by remember { mutableStateOf(false) }
    val deleteErrorIds = remember { mutableStateOf(setOf<Long>()) }
    val deletingIds = remember { mutableStateOf(setOf<Long>()) }
    var goalBusy by remember { mutableStateOf(false) }
    var goalError by remember { mutableStateOf(false) }
    var goalStatus by remember { mutableStateOf<String?>(null) }
    var logError by remember { mutableStateOf(false) }
    var logStatus by remember { mutableStateOf<String?>(null) }
    var logging by remember { mutableStateOf(false) }

    val hcPermissionLauncher = rememberLauncherForActivityResult(
        HealthConnectManager.permissionContract()
    ) { granted ->
        if (HealthConnectManager.hasSleepPermission(granted)) {
            reloadToken++
        } else {
            hcProbe = HealthConnectManager.PermissionProbe.NotGranted
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val resumedDate = Dates.todayLocalDate()
        if (resumedDate != todayDate) {
            todayDate = resumedDate
            reloadToken++
        }
    }

    LaunchedEffect(reloadToken) {
        try {
            val today = Dates.todayLocalDate()
            val from = Dates.format(today.minusDays(HISTORY_DAYS - 1))
            entries = repository.sleepEntriesInRange(from, Dates.format(today))
            loaded = true
            loadError = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            loadError = true
        }
        try {
            val probe = HealthConnectManager.sleepPermissionProbe(context)
            hcProbe = probe
            if (probe == HealthConnectManager.PermissionProbe.Granted) {
                val today = Dates.todayLocalDate()
                // R4b.1: last 7 nights = today-7..today-1,
                // never tonight.
                val from = today.minusDays(CHART_NIGHTS.toLong())
                    .atStartOfDay(Dates.CAIRO).toInstant()
                when (val result = HealthConnectManager.readSleepSessions(
                    context, from, Instant.now()
                )) {
                    is HealthConnectManager.SleepReadResult.Success -> {
                        hcSessions = result.sessions
                        hcReadError = false
                    }
                    HealthConnectManager.SleepReadResult.Failure -> {
                        hcSessions = emptyList()
                        hcReadError = true
                    }
                }
            } else {
                hcSessions = emptyList()
                hcReadError = false
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            hcProbe = HealthConnectManager.PermissionProbe.ProviderBroken
            hcSessions = emptyList()
            hcReadError = false
        }
    }

    // Merge: manual wins per night, HC fills gaps, several HC
    // sessions in one night collapse to the longest (B1).
    val nights: List<SleepNight> = remember(entries, hcSessions, todayDate) {
        val manualByNight = entries
            .groupBy { it.nightDate }
            .mapValues { (_, list) ->
                list.maxWithOrNull(compareBy({ it.time }, { it.id }))!!
            }
        val hcByNight = hcSessions
            .groupBy { Dates.nightDateOf(it.bedtimeMs) }
            .mapValues { (_, list) -> list.maxByOrNull { it.durationMin }!! }
        (CHART_NIGHTS downTo 1).map { offset ->
            val dateStr = Dates.format(todayDate.minusDays(offset.toLong()))
            val manual = manualByNight[dateStr]
            val hc = hcByNight[dateStr]
            when {
                manual != null -> SleepNight(
                    nightDate = dateStr,
                    bedtimeMs = manual.bedtimeMs,
                    wakeMs = manual.wakeMs,
                    durationMin = ((manual.wakeMs - manual.bedtimeMs) / 60_000L)
                        .toInt().coerceAtLeast(0),
                    manual = true
                )
                hc != null -> SleepNight(
                    nightDate = dateStr,
                    bedtimeMs = hc.bedtimeMs,
                    wakeMs = hc.wakeMs,
                    durationMin = hc.durationMin,
                    manual = false
                )
                else -> SleepNight(nightDate = dateStr)
            }
        }
    }

    fun deleteEntryNow(id: Long) {
        if (id in deletingIds.value) return
        deletingIds.value += id
        scope.launch {
            try {
                repository.deleteSleepEntry(id)
                entries = entries.filterNot { it.id == id }
                deleteErrorIds.value -= id
                reloadToken++
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                deleteErrorIds.value += id
            } finally {
                deletingIds.value -= id
            }
        }
    }

    SleepContent(
        state = SleepState(
            arabic = arabic,
            loaded = loaded,
            loadError = loadError,
            nights = nights,
            history = entries.sortedByDescending { it.bedtimeMs }.map { entry ->
                SleepHistoryItem(
                    id = entry.id,
                    night = SleepNight(
                        nightDate = entry.nightDate,
                        bedtimeMs = entry.bedtimeMs,
                        wakeMs = entry.wakeMs,
                        durationMin = ((entry.wakeMs - entry.bedtimeMs) / 60_000L)
                            .toInt().coerceAtLeast(0),
                        manual = true
                    )
                )
            },
            goalMin = goalMin,
            hcState = when (hcProbe) {
                null -> SleepHcState.PROBING
                HealthConnectManager.PermissionProbe.Granted ->
                    SleepHcState.CONNECTED
                HealthConnectManager.PermissionProbe.NotGranted ->
                    SleepHcState.NOT_CONNECTED
                HealthConnectManager.PermissionProbe.ProviderBroken ->
                    SleepHcState.UNAVAILABLE
            },
            hcReadError = hcReadError,
            today = todayDate,
            logging = logging,
            logError = logError,
            logStatus = logStatus,
            goalBusy = goalBusy,
            goalError = goalError,
            goalStatus = goalStatus,
            deletingIds = deletingIds.value,
            deleteErrorIds = deleteErrorIds.value
        ),
        callbacks = SleepCallbacks(
            onBack = { navController.popBackStack() },
            onRetry = {
                loadError = false
                hcReadError = false
                reloadToken++
            },
            onConnectHc = {
                hcPermissionLauncher.launch(
                    HealthConnectManager.sleepPermissions()
                )
            },
            onSaveSleep = { nightDateIso, bedTime, wakeTime ->
                if (!logging) {
                    val draft = deriveSleepLogForNight(
                        nightDateIso, bedTime, wakeTime
                    )
                    if (draft == null) {
                        logError = true
                    } else {
                        logError = false
                        logStatus = null
                        logging = true
                        scope.launch {
                            try {
                                val saved = withTimeoutOrNull(SAVE_TIMEOUT_MS) {
                                    repository.logSleepEntry(
                                        draft.bedtimeMs, draft.wakeMs
                                    )
                                }
                                if (saved == null) {
                                    logStatus = "error"
                                } else {
                                    logStatus = "saved"
                                    reloadToken++
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                logStatus = "error"
                            } finally {
                                logging = false
                            }
                        }
                    }
                }
            },
            onSaveGoal = { hoursText ->
                if (!goalBusy) {
                    val normalised = normaliseDigits(hoursText)
                        .replace('٫', '.')
                    val hours = normalised.toDoubleOrNull()
                    if (hours == null || hours < 4.0 || hours > 12.0) {
                        goalError = true
                    } else {
                        val minutes = (hours * 60).roundToInt()
                            .coerceIn(240, 720)
                        goalError = false
                        goalBusy = true
                        goalStatus = null
                        scope.launch {
                            try {
                                repository.setSleepGoalMin(minutes)
                                goalStatus = "saved"
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                goalStatus = "error"
                            } finally {
                                goalBusy = false
                            }
                        }
                    }
                }
            },
            onDeleteEntry = { deleteEntryNow(it) },
            onRetryDelete = { deleteEntryNow(it) },
            onOpenLogSheet = {
                logError = false
                logStatus = null
            }
        )
    )
}

@Composable
fun SleepContent(
    state: SleepState,
    callbacks: SleepCallbacks = SleepCallbacks()
) {
    val colors = LocalMashyColors.current
    val arabic = state.arabic
    val locale = if (arabic) Locale("ar", "EG") else Locale.US
    var showLogSheet by rememberSaveable { mutableStateOf(state.showLogSheet) }
    var showGoalSheet by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.logStatus) {
        if (state.logStatus == "saved") showLogSheet = false
    }
    LaunchedEffect(state.goalStatus) {
        if (state.goalStatus == "saved") showGoalSheet = false
    }
    var deleteItem by remember { mutableStateOf<SleepHistoryItem?>(null) }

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
                text = stringResource(R.string.slp_title),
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
                title = stringResource(R.string.slp_load_error),
                actionLabel = stringResource(R.string.common_retry),
                onAction = callbacks.onRetry
            )
            !state.loaded -> StateView(
                kind = StateKind.LOADING,
                title = stringResource(R.string.common_loading)
            )
            else -> {
                val lastNight = state.lastNight
                if (lastNight == null) {
                    StateView(
                        kind = StateKind.EMPTY,
                        title = stringResource(R.string.slp_no_sleep),
                        // B12: never suggest Health Connect when it
                        // is unavailable (or not yet probed) — the
                        // manual log below is the honest next step.
                        body = stringResource(
                            if (state.hcState ==
                                SleepHcState.NOT_CONNECTED ||
                                state.hcState == SleepHcState.CONNECTED
                            ) {
                                R.string.slp_no_sleep_hint
                            } else {
                                R.string.qa_slp_no_sleep_hint_manual
                            }
                        )
                    )
                } else {
                    val durationMin = lastNight.durationMin!!
                    MetricHero(
                        value = formatSleepMinutes(durationMin, arabic),
                        unit = "",
                        label = stringResource(R.string.slp_last_night),
                        source = if (lastNight.manual) {
                            MetricSource.MANUAL
                        } else {
                            MetricSource.HEALTH_CONNECT
                        },
                        progress = durationMin.toFloat() / state.goalMin,
                        progressCaption = if (durationMin >= state.goalMin) {
                            stringResource(R.string.slp_goal_reached)
                        } else {
                            stringResource(
                                R.string.slp_remaining_fmt,
                                formatSleepMinutes(
                                    state.goalMin - durationMin, arabic
                                )
                            )
                        },
                        color = colors.metricSleep
                    )
                    DesignCard {
                        SleepTimeRow(
                            label = stringResource(R.string.slp_bedtime),
                            value = formatDisplayTime(
                                Dates.timeOfDay(lastNight.bedtimeMs), arabic
                            )
                        )
                        Spacer(Modifier.height(MashySpacing.s))
                        SleepTimeRow(
                            label = stringResource(R.string.slp_wake),
                            value = formatDisplayTime(
                                Dates.timeOfDay(lastNight.wakeMs), arabic
                            )
                        )
                        Spacer(Modifier.height(MashySpacing.s))
                        FitText(
                            text = stringResource(
                                R.string.slp_night_fmt,
                                formatDisplayDate(
                                    lastNight.nightDate, arabic
                                )
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                            minScale = 0.6f
                        )
                        Spacer(Modifier.height(MashySpacing.xs))
                        FitText(
                            text = stringResource(
                                R.string.slp_of_goal_fmt,
                                formatSleepMinutes(durationMin, arabic),
                                formatSleepMinutes(state.goalMin, arabic)
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                            minScale = 0.6f
                        )
                    }
                }

                // Goal chip + log button, always visible inline.
                Row(
                    horizontalArrangement = Arrangement.spacedBy(MashySpacing.s),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MashyChip(
                        label = stringResource(
                            R.string.slp_goal_chip_fmt,
                            formatSleepMinutes(state.goalMin, arabic)
                        ),
                        selected = false,
                        onClick = { showGoalSheet = true }
                    )
                }
                PrimaryButton(
                    text = stringResource(R.string.slp_log_sleep),
                    onClick = {
                        callbacks.onOpenLogSheet()
                        showLogSheet = true
                    }
                )
                if (state.goalStatus == "saved") {
                    InlineBanner(stringResource(R.string.slp_goal_saved))
                }
                if (state.logStatus == "saved") {
                    InlineBanner(stringResource(R.string.slp_saved))
                }
                if (state.logStatus == "error") {
                    InlineBanner(
                        stringResource(R.string.dt2_prof_save_error),
                        tone = BannerTone.ERROR
                    )
                }

                // B12: the chart section exists only when there
                // is a night to chart — no orphan "Last 7 nights"
                // title over an empty/absent chart. Missing
                // nights inside it are gaps, never zero bars.
                if (state.nights.any { it.durationMin != null }) {
                    FitText(
                        text = stringResource(R.string.slp_chart_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface
                    )
                    DesignCard {
                        PeriodBarChart(
                            bars = state.nights.map { night ->
                                val date = parseStrictIsoDate(night.nightDate)
                                PeriodBar(
                                    label = date?.dayOfWeek?.getDisplayName(
                                        TextStyle.SHORT, locale
                                    ) ?: night.nightDate,
                                    value = night.durationMin,
                                    goalMet = (night.durationMin ?: 0) >=
                                        state.goalMin,
                                    isToday = date == state.today.minusDays(1),
                                    narrowLabel = date?.dayOfWeek
                                        ?.getDisplayName(
                                            TextStyle.NARROW, locale
                                        ),
                                    detailLabel = if (
                                        night.durationMin == null
                                    ) {
                                        stringResource(
                                            R.string.sleep_day_no_data_fmt,
                                            formatDisplayDate(
                                                night.nightDate, arabic
                                            ),
                                            formatSleepMinutes(
                                                state.goalMin, arabic
                                            )
                                        )
                                    } else {
                                        stringResource(
                                            R.string.sleep_day_detail_fmt,
                                            formatDisplayDate(
                                                night.nightDate, arabic
                                            ),
                                            formatSleepMinutes(
                                                night.durationMin, arabic
                                            ),
                                            formatSleepMinutes(
                                                state.goalMin, arabic
                                            )
                                        )
                                    }
                                )
                            },
                            goal = state.goalMin,
                            goalLabel = stringResource(
                                R.string.slp_goal_fmt,
                                formatSleepMinutes(state.goalMin, arabic)
                            ),
                            color = colors.metricSleep
                        )
                    }
                }

                // Health Connect card (D11: never "denied").
                if (state.hcReadError) {
                    DesignCard {
                        InlineBanner(
                            stringResource(R.string.slp_hc_read_error),
                            tone = BannerTone.ERROR
                        )
                        Spacer(Modifier.height(MashySpacing.s))
                        SecondaryButton(
                            text = stringResource(R.string.common_retry),
                            onClick = callbacks.onRetry
                        )
                    }
                }
                when (state.hcState) {
                    SleepHcState.CONNECTED -> DesignCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Outlined.Bedtime,
                                contentDescription = null,
                                tint = colors.metricSleep,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(Modifier.size(MashySpacing.m))
                            Column(Modifier.weight(1f)) {
                                FitText(
                                    text = stringResource(
                                        R.string.slp_hc_connected
                                    ),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.onSurface
                                )
                                FitText(
                                    text = stringResource(
                                        R.string.slp_hc_connected_body
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurfaceVariant,
                                    minScale = 0.6f
                                )
                            }
                            SourceTag(MetricSource.HEALTH_CONNECT)
                        }
                    }
                    SleepHcState.NOT_CONNECTED -> DesignCard {
                        // R4b.1: say the state, not just a button.
                        FitText(
                            text = stringResource(
                                R.string.slp_hc_not_connected
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                            minScale = 0.6f
                        )
                        Spacer(Modifier.height(MashySpacing.s))
                        SecondaryButton(
                            text = stringResource(R.string.slp_hc_connect),
                            onClick = callbacks.onConnectHc
                        )
                    }
                    SleepHcState.UNAVAILABLE -> DesignCard {
                        FitText(
                            text = stringResource(R.string.slp_hc_unavailable),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                            minScale = 0.6f
                        )
                    }
                    SleepHcState.PROBING -> Unit
                }

                // Manual history with delete-behind-confirm.
                // B12: hidden when there is no sleep at all (the
                // empty state above already said so — no second
                // "no entries" section). Older-than-7-nights
                // history still shows via history.isNotEmpty().
                if (state.history.isNotEmpty() || lastNight != null) {
                    FitText(
                        text = stringResource(R.string.slp_history),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface
                    )
                    if (state.history.isEmpty()) {
                        FitText(
                            text = stringResource(R.string.slp_no_history),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant
                        )
                    } else {
                        DesignCard {
                            state.history.forEachIndexed { index, item ->
                                if (index > 0) {
                                    Spacer(Modifier.height(MashySpacing.s))
                                }
                                SleepHistoryRow(
                                    item = item,
                                    arabic = arabic,
                                    isDeleting = item.id in state.deletingIds,
                                    deleteError = item.id in state.deleteErrorIds,
                                    onDelete = { deleteItem = item },
                                    onRetryDelete = {
                                        callbacks.onRetryDelete(item.id)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showLogSheet && state.isSample) {
        // Screenshot sample: ModalBottomSheet is a separate
        // dialog window the capture cannot see, so the sample
        // renders the same sheet content inline in a card.
        DesignCard {
            LogSleepSheetContent(
                state = state,
                onDismiss = { showLogSheet = false },
                onSave = { nightDateIso, bedTime, wakeTime ->
                    callbacks.onSaveSleep(nightDateIso, bedTime, wakeTime)
                }
            )
        }
    }
    if (showLogSheet && !state.isSample) {
        LogSleepSheet(
            state = state,
            onDismiss = { showLogSheet = false },
            onSave = { nightDateIso, bedTime, wakeTime ->
                callbacks.onSaveSleep(nightDateIso, bedTime, wakeTime)
            }
        )
    }
    if (showGoalSheet) {
        SleepGoalSheet(
            state = state,
            onDismiss = { showGoalSheet = false },
            onSave = { callbacks.onSaveGoal(it) }
        )
    }
    deleteItem?.let { item ->
        DesignConfirmSheet(
            title = stringResource(R.string.slp_delete_title),
            body = stringResource(R.string.slp_delete_msg),
            confirmLabel = stringResource(R.string.common_delete),
            cancelLabel = stringResource(R.string.common_cancel),
            destructive = true,
            onConfirm = {
                callbacks.onDeleteEntry(item.id)
                deleteItem = null
            },
            onDismiss = { deleteItem = null }
        )
    }
}

@Composable
private fun SleepTimeRow(label: String, value: String) {
    val colors = LocalMashyColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FitText(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        FitText(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface
        )
    }
}

@Composable
private fun SleepHistoryRow(
    item: SleepHistoryItem,
    arabic: Boolean,
    isDeleting: Boolean,
    deleteError: Boolean,
    onDelete: () -> Unit,
    onRetryDelete: () -> Unit
) {
    val colors = LocalMashyColors.current
    Column(Modifier.alpha(if (isDeleting) 0.6f else 1f)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                FitText(
                    text = formatDisplayDate(item.night.nightDate, arabic),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurface
                )
                FitText(
                    text = formatDisplayTime(
                        Dates.timeOfDay(item.night.bedtimeMs), arabic
                    ) + " – " + formatDisplayTime(
                        Dates.timeOfDay(item.night.wakeMs), arabic
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    minScale = 0.6f
                )
            }
            FitText(
                text = formatSleepMinutes(
                    item.night.durationMin ?: 0, arabic
                ),
                style = MaterialTheme.typography.titleMedium,
                color = colors.metricSleep
            )
            IconButton(onClick = onDelete, enabled = !isDeleting) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = stringResource(R.string.common_delete),
                    tint = colors.onSurfaceVariant
                )
            }
        }
        if (deleteError) {
            InlineBanner(
                stringResource(R.string.dt2_prof_save_error),
                tone = BannerTone.ERROR
            )
            TextButton(
                text = stringResource(R.string.common_retry),
                onClick = onRetryDelete,
                enabled = !isDeleting
            )
        }
    }
}

/**
 * Log-sleep sheet (design 5.11): bedtime + wake only. The
 * night date (default yesterday) is shown read-only and is
 * editable only via the explicit "another night" control;
 * the bedtime calendar date derives from it (R4b.1), so an
 * after-midnight bedtime lands on the chosen night.
 */
@Composable
private fun LogSleepSheet(
    state: SleepState,
    onDismiss: () -> Unit,
    onSave: (nightDateIso: String, bedTime: String, wakeTime: String) -> Unit
) {
    AppBottomSheet(onDismiss = onDismiss) {
        LogSleepSheetContent(state, onDismiss, onSave)
    }
}

@Composable
private fun LogSleepSheetContent(
    state: SleepState,
    onDismiss: () -> Unit,
    onSave: (nightDateIso: String, bedTime: String, wakeTime: String) -> Unit
) {
    val colors = LocalMashyColors.current
    val context = LocalContext.current
    val arabic = state.arabic
    // R4b.1: the explicit control picks the NIGHT date
    // (default yesterday); the bedtime calendar date is
    // derived from it, so 01:30 belongs to that night.
    var nightDate by remember {
        mutableStateOf(Dates.format(state.today.minusDays(1)))
    }
    var bedTime by remember { mutableStateOf("23:00") }
    // B13: default wake is never in the future. Before 07:00 the
    // old 07:00 default (today) had not happened yet, so Save
    // was silently disabled on open; now it defaults to the
    // current time, which is <= now and loggable. Samples keep
    // the fixed 07:00 for deterministic screenshots.
    val nowMs = remember { System.currentTimeMillis() }
    var wakeTime by remember {
        mutableStateOf(
            if (state.isSample ||
                deriveSleepLogForNight(nightDate, "23:00", "07:00", nowMs) != null
            ) {
                "07:00"
            } else {
                Dates.timeOfDay(nowMs)
            }
        )
    }
    var showDate by remember { mutableStateOf(false) }
    // No error banner on first open: only after the user
    // changes a time/night or a save fails.
    var touched by remember { mutableStateOf(false) }
    val draft = deriveSleepLogForNight(nightDate, bedTime, wakeTime)
    // B13: why Save is disabled, specifically. A draft that is
    // valid ignoring "now" but whose wake is still ahead is a
    // future wake — say so inline under the wake field instead
    // of leaving a dead Save button (or the generic duration
    // error, which would be wrong here).
    val futureWake = draft == null && run {
        val ignoringNow = deriveSleepLogForNight(
            nightDate, bedTime, wakeTime, Long.MAX_VALUE
        )
        ignoringNow != null &&
            ignoringNow.wakeMs > System.currentTimeMillis()
    }
    val nightLabel = run {
        val date = parseStrictIsoDate(nightDate)
        val weekday = date?.dayOfWeek?.getDisplayName(
            TextStyle.FULL, if (arabic) Locale("ar", "EG") else Locale.US
        ) ?: ""
        stringResource(
            R.string.slp_night_fmt,
            weekday + " " + formatDisplayDate(nightDate, arabic)
        )
    }
    Column {
        FitText(
            text = stringResource(R.string.slp_log_sleep),
            style = MaterialTheme.typography.headlineMedium,
            color = colors.onSurface
        )
        Spacer(Modifier.height(MashySpacing.l))
        FitText(
            text = stringResource(R.string.slp_bedtime_time),
            style = MaterialTheme.typography.labelLarge,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(MashySpacing.xs))
        SecondaryButton(
            text = formatDisplayTime(bedTime, arabic),
            onClick = {
                showTimePicker(context, bedTime) {
                    bedTime = it
                    touched = true
                }
            }
        )
        Spacer(Modifier.height(MashySpacing.m))
        FitText(
            text = stringResource(R.string.slp_wake_time),
            style = MaterialTheme.typography.labelLarge,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(MashySpacing.xs))
        SecondaryButton(
            text = formatDisplayTime(wakeTime, arabic),
            onClick = {
                showTimePicker(context, wakeTime) {
                    wakeTime = it
                    touched = true
                }
            }
        )
        if (draft?.wakeNextDay == true) {
            Spacer(Modifier.height(MashySpacing.s))
            FitText(
                text = stringResource(R.string.slp_wake_next_day),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
        }
        if (futureWake) {
            Spacer(Modifier.height(MashySpacing.s))
            InlineBanner(
                stringResource(R.string.qa_slp_wake_future),
                tone = BannerTone.ERROR
            )
        }
        Spacer(Modifier.height(MashySpacing.m))
        LabelChip(nightLabel)
        Spacer(Modifier.height(MashySpacing.s))
        if (!showDate) {
            TextButton(
                text = stringResource(R.string.slp_another_night),
                onClick = { showDate = true }
            )
        } else {
            FitText(
                text = stringResource(R.string.slp_night_date),
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurfaceVariant
            )
            Spacer(Modifier.height(MashySpacing.xs))
            SecondaryButton(
                text = formatDisplayDate(nightDate, arabic),
                onClick = {
                    showDatePicker(context, nightDate) {
                        nightDate = it
                        touched = true
                    }
                }
            )
        }
        if (!futureWake && (state.logError || (touched && draft == null))) {
            Spacer(Modifier.height(MashySpacing.s))
            InlineBanner(
                stringResource(R.string.slp_sleep_error),
                tone = BannerTone.ERROR
            )
        }
        if (state.logStatus == "error") {
            Spacer(Modifier.height(MashySpacing.s))
            InlineBanner(
                stringResource(R.string.dt2_prof_save_error),
                tone = BannerTone.ERROR
            )
        }
        Spacer(Modifier.height(MashySpacing.l))
        PrimaryButton(
            text = stringResource(R.string.common_save),
            onClick = { onSave(nightDate, bedTime, wakeTime) },
            enabled = draft != null,
            loading = state.logging
        )
        Spacer(Modifier.height(MashySpacing.s))
        SecondaryButton(
            text = stringResource(R.string.common_cancel),
            onClick = onDismiss
        )
    }
}

@Composable
private fun SleepGoalSheet(
    state: SleepState,
    onDismiss: () -> Unit,
    onSave: (hoursText: String) -> Unit
) {
    val colors = LocalMashyColors.current
    var goalText by rememberSaveable {
        mutableStateOf(formatGoalHours(state.goalMin))
    }
    AppBottomSheet(onDismiss = onDismiss) {
      Column(Modifier.imePadding()) {
        FitText(
            text = stringResource(R.string.slp_goal),
            style = MaterialTheme.typography.headlineMedium,
            color = colors.onSurface
        )
        Spacer(Modifier.height(MashySpacing.l))
        OutlinedTextField(
            value = goalText,
            onValueChange = {
                goalText = it.filter { c ->
                    isNormalisableDigit(c) || c == '.' || c == '٫'
                }
            },
            label = {
                FitText(
                    text = stringResource(R.string.slp_goal),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            placeholder = {
                FitText(
                    text = stringResource(R.string.slp_goal_hint),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Decimal,
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(
                onDone = { if (!state.goalBusy) onSave(goalText) }
            ),
            modifier = Modifier.fillMaxWidth()
        )
        if (state.goalError) {
            Spacer(Modifier.height(MashySpacing.s))
            InlineBanner(
                stringResource(R.string.slp_goal_error),
                tone = BannerTone.ERROR
            )
        }
        if (state.goalStatus == "saved") {
            Spacer(Modifier.height(MashySpacing.s))
            InlineBanner(stringResource(R.string.slp_goal_saved))
        }
        if (state.goalStatus == "error") {
            Spacer(Modifier.height(MashySpacing.s))
            InlineBanner(
                stringResource(R.string.dt2_prof_save_error),
                tone = BannerTone.ERROR
            )
        }
        Spacer(Modifier.height(MashySpacing.l))
        PrimaryButton(
            text = stringResource(R.string.common_save),
            onClick = { onSave(goalText) },
            loading = state.goalBusy
        )
        Spacer(Modifier.height(MashySpacing.s))
        SecondaryButton(
            text = stringResource(R.string.common_cancel),
            onClick = onDismiss
        )
      }
    }
}

/** Goal minutes as the hours the user types, e.g. 480 → "8". */
private fun formatGoalHours(goalMin: Int): String =
    if (goalMin % 60 == 0) (goalMin / 60).toString()
    else "%.1f".format(Locale.US, goalMin / 60.0)

private fun isNormalisableDigit(c: Char): Boolean =
    c in '0'..'9' || c in '٠'..'٩' || c in '۰'..'۹'

private fun normaliseDigits(text: String): String {
    val sb = StringBuilder()
    for (c in text) {
        when (c) {
            in '٠'..'٩' -> sb.append('0' + (c - '٠'))
            in '۰'..'۹' -> sb.append('0' + (c - '۰'))
            else -> sb.append(c)
        }
    }
    return sb.toString()
}

// Pickers emit machine-readable ISO values (Locale.US digits).
private fun showDatePicker(
    context: Context,
    current: String,
    onPicked: (String) -> Unit
) {
    val parts = current.split("-")
    val y = parts.getOrNull(0)?.toIntOrNull()
        ?: Calendar.getInstance().get(Calendar.YEAR)
    val m = (parts.getOrNull(1)?.toIntOrNull() ?: 1) - 1
    val d = parts.getOrNull(2)?.toIntOrNull() ?: 1
    DatePickerDialog(context, { _, year, month, day ->
        onPicked("%04d-%02d-%02d".format(Locale.US, year, month + 1, day))
    }, y, m, d).show()
}

private fun showTimePicker(
    context: Context,
    current: String,
    onPicked: (String) -> Unit
) {
    val parts = current.split(":")
    val h = parts.getOrNull(0)?.toIntOrNull() ?: 18
    val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
    TimePickerDialog(context, { _, hour, minute ->
        onPicked("%02d:%02d".format(Locale.US, hour, minute))
    }, h, m, true).show()
}

/** Screenshot sample states, clearly labelled مثال/Example. */
internal fun sleepSampleState(
    arabic: Boolean,
    withData: Boolean = true,
    hcState: SleepHcState = SleepHcState.CONNECTED,
    showLogSheet: Boolean = false
): SleepState {
    val today = LocalDate.of(2026, 12, 12)
    fun night(offset: Long, durationMin: Int?, manual: Boolean): SleepNight {
        val date = today.minusDays(offset)
        if (durationMin == null) return SleepNight(Dates.format(date))
        val bed = date.atTime(23, 15).atZone(Dates.CAIRO)
            .toInstant().toEpochMilli()
        return SleepNight(
            nightDate = Dates.format(date),
            bedtimeMs = bed,
            wakeMs = bed + durationMin * 60_000L,
            durationMin = durationMin,
            manual = manual
        )
    }
    return SleepState(
        arabic = arabic,
        loaded = true,
        nights = if (withData) listOf(
            night(7, 420, true),
            night(6, null, false),
            night(5, 465, false),
            night(4, 390, true),
            night(3, 510, false),
            night(2, 430, true),
            // R4b.1: HC-not-connected sample must not carry an
            // HC tag — last night is manual there.
            night(
                1, 455,
                hcState == SleepHcState.NOT_CONNECTED
            )
        ) else emptyList(),
        history = if (withData) listOf(
            SleepHistoryItem(2L, night(2, 510, true)),
            SleepHistoryItem(1L, night(3, 390, true))
        ) else emptyList(),
        goalMin = 480,
        hcState = hcState,
        today = today,
        showLogSheet = showLogSheet,
        isSample = true
    )
}
