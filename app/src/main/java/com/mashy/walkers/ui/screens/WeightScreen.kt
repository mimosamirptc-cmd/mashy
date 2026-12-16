package com.mashy.walkers.ui.screens

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.BmiCategory
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.HealthMath
import com.mashy.walkers.data.WeightEntryEntity
import com.mashy.walkers.ui.design.AppBottomSheet
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.InlineBanner
import com.mashy.walkers.ui.design.BannerTone
import com.mashy.walkers.ui.design.LabelChip
import com.mashy.walkers.ui.design.LineChart
import com.mashy.walkers.ui.design.MetricHero
import com.mashy.walkers.ui.design.PrimaryButton
import com.mashy.walkers.ui.design.SecondaryButton
import com.mashy.walkers.ui.design.SegmentedTabs
import com.mashy.walkers.ui.design.StateKind
import com.mashy.walkers.ui.design.StateView
import com.mashy.walkers.ui.design.TextButton
import com.mashy.walkers.ui.design.ConfirmSheet as DesignConfirmSheet
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatPlainInt
import com.mashy.walkers.ui.navigation.Routes
import com.mashy.walkers.ui.parseStrictIsoDate
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashySpacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate

private const val SAVE_TIMEOUT_MS = 10_000L

/** FINAL-3: what the trend-chart card shows for [pointsInRange]
 * entries. One entry is NOT "no entries yet" — it needs a
 * second entry before a line can be drawn, and the text must
 * say so. */
internal enum class WeightChartState { NO_ENTRIES, NEED_TWO, CHART }

internal fun weightChartState(pointsInRange: Int): WeightChartState =
    when {
        pointsInRange <= 0 -> WeightChartState.NO_ENTRIES
        pointsInRange == 1 -> WeightChartState.NEED_TWO
        else -> WeightChartState.CHART
    }

data class WeightHistoryItem(
    val id: Long,
    val date: String,
    val weightKg: Double
)

/**
 * R4b Weight & BMI (design 5.12): hero last weight + 30-day
 * change, BMI coloured band + category text (never colour
 * only), missing height prompt, LineChart 30/90/365 days,
 * log-weight sheet inline beside the weight row. BMI only when
 * weight AND height exist — no invented height. Stateless
 * [WeightContent] + thin wrapper on existing reads.
 */
data class WeightState(
    val arabic: Boolean = false,
    val loaded: Boolean = false,
    val loadError: Boolean = false,
    val currentWeightKg: Double? = null,
    val heightCm: Int? = null,
    val entries: List<WeightHistoryItem> = emptyList(),
    val today: LocalDate = LocalDate.of(2026, 12, 12),
    val saving: Boolean = false,
    val weightError: Boolean = false,
    val saveStatus: String? = null,
    val deletingIds: Set<Long> = emptySet(),
    val deleteErrorIds: Set<Long> = emptySet(),
    val isSample: Boolean = false
) {
    val bmi: Double?
        get() = currentWeightKg?.let { HealthMath.bmi(it, heightCm) }
    val change30Kg: Double?
        get() {
            // Only when the hero weight IS the latest entry and
            // that entry is recent — never a stale "30-day" claim.
            val latest = entries.maxByOrNull { it.date } ?: return null
            val latestDate = parseStrictIsoDate(latest.date) ?: return null
            if (latestDate.isBefore(today.minusDays(7))) return null
            val current = currentWeightKg ?: return null
            if (kotlin.math.abs(current - latest.weightKg) > 0.001) {
                return null
            }
            return weightDelta30(entries.map { it.date to it.weightKg })
        }
}

data class WeightCallbacks(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onOpenProfile: () -> Unit = {},
    val onSaveWeight: (weightText: String) -> Unit = {},
    val onDeleteEntry: (Long) -> Unit = {},
    val onRetryDelete: (Long) -> Unit = {}
)

@Composable
fun WeightScreen(navController: NavController) {
    val repository = AppContainer.repository
    val scope = rememberCoroutineScope()
    val profile by repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"

    var entries by remember { mutableStateOf<List<WeightEntryEntity>>(emptyList()) }
    var latest by remember { mutableStateOf<WeightEntryEntity?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf(false) }
    var reloadToken by remember { mutableIntStateOf(0) }
    val deleteErrorIds = remember { mutableStateOf(setOf<Long>()) }
    val deletingIds = remember { mutableStateOf(setOf<Long>()) }
    var weightError by remember { mutableStateOf(false) }
    var saveStatus by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(reloadToken) {
        try {
            latest = repository.latestWeight()
            entries = repository.weightHistory(400)
            loaded = true
            loadError = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            loadError = true
        }
    }

    fun deleteEntryNow(id: Long) {
        if (id in deletingIds.value) return
        deletingIds.value += id
        scope.launch {
            try {
                repository.deleteWeightEntry(id)
                entries = entries.filterNot { it.id == id }
                if (latest?.id == id) latest = entries.firstOrNull()
                deleteErrorIds.value -= id
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                deleteErrorIds.value += id
            } finally {
                deletingIds.value -= id
            }
        }
    }

    val currentWeight: Double? = latest?.weightKg
        ?: profile?.weightKg
            ?.takeIf { it != Constants.DEFAULT_WEIGHT_KG }
            ?.toDouble()

    WeightContent(
        state = WeightState(
            arabic = arabic,
            loaded = loaded,
            loadError = loadError,
            currentWeightKg = currentWeight,
            heightCm = profile?.heightCm,
            entries = entries.map {
                WeightHistoryItem(it.id, it.date, it.weightKg)
            },
            today = Dates.todayLocalDate(),
            saving = saving,
            weightError = weightError,
            saveStatus = saveStatus,
            deletingIds = deletingIds.value,
            deleteErrorIds = deleteErrorIds.value
        ),
        callbacks = WeightCallbacks(
            onBack = { navController.popBackStack() },
            onRetry = { loadError = false; loaded = false; reloadToken++ },
            onOpenProfile = { navController.navigate(Routes.PROFILE) },
            onSaveWeight = { weightText ->
                if (!saving) {
                    val normalised = normaliseDigits(weightText)
                        .replace('٫', '.').replace(',', '.').replace('،', '.')
                    val weight = normalised.toDoubleOrNull()
                    ?.let { kotlin.math.round(it * 10) / 10.0 }
                    if (weight == null || weight !in 30.0..300.0) {
                        weightError = true
                    } else {
                        weightError = false
                        saveStatus = null
                        saving = true
                        scope.launch {
                            try {
                                val saved = withTimeoutOrNull(SAVE_TIMEOUT_MS) {
                                    repository.logWeight(weight)
                                }
                                if (saved == null) {
                                    saveStatus = "error"
                                } else {
                                    saveStatus = "saved"
                                    latest = saved
                                    entries = repository.weightHistory(400)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                saveStatus = "error"
                            } finally {
                                saving = false
                            }
                        }
                    }
                }
            },
            onDeleteEntry = { deleteEntryNow(it) },
            onRetryDelete = { deleteEntryNow(it) }
        )
    )
}

@Composable
fun WeightContent(
    state: WeightState,
    callbacks: WeightCallbacks = WeightCallbacks()
) {
    val colors = LocalMashyColors.current
    val arabic = state.arabic
    var showLogSheet by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.saveStatus) {
        if (state.saveStatus == "saved") showLogSheet = false
    }
    var deleteItem by remember { mutableStateOf<WeightHistoryItem?>(null) }
    var rangeDays by rememberSaveable { mutableIntStateOf(90) }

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
                text = stringResource(R.string.wgt_title),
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
                title = stringResource(R.string.wgt_load_error),
                actionLabel = stringResource(R.string.common_retry),
                onAction = callbacks.onRetry
            )
            !state.loaded -> StateView(
                kind = StateKind.LOADING,
                title = stringResource(R.string.common_loading)
            )
            else -> {
                val current = state.currentWeightKg
                if (current == null) {
                    StateView(
                        kind = StateKind.EMPTY,
                        title = stringResource(R.string.wgt_no_weight)
                    )
                } else {
                    // Hero + log button inline beside the weight.
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(
                            MashySpacing.s
                        )
                    ) {
                        Box(Modifier.weight(1f)) {
                            MetricHero(
                                value = formatKg(current, arabic),
                                unit = stringResource(R.string.wgt_kg),
                                label = stringResource(
                                    R.string.wgt_current_weight
                                ),
                                progressCaption = state.change30Kg?.let {
                                    weightChangeText(it, arabic)
                                } ?: stringResource(
                                    R.string.wgt_no_change_30
                                ),
                                color = colors.metricWeight
                            )
                        }
                    }
                    PrimaryButton(
                        text = stringResource(R.string.wgt_log_weight),
                        onClick = { showLogSheet = true }
                    )
                    if (state.saveStatus == "saved") {
                        InlineBanner(stringResource(R.string.wgt_saved))
                    }
                    if (state.saveStatus == "error") {
                        InlineBanner(
                            stringResource(R.string.dt2_prof_save_error),
                            tone = BannerTone.ERROR
                        )
                    }

                    // BMI band + category text, or height prompt.
                    DesignCard {
                        val bmi = state.bmi
                        if (bmi != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                FitText(
                                    text = stringResource(R.string.wgt_bmi),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                FitText(
                                    text = formatOneDecimal(bmi, arabic),
                                    style = MaterialTheme.typography.titleLarge,
                                    color = colors.metricWeight
                                )
                            }
                            val category = HealthMath.bmiCategory(bmi)
                            if (category != null) {
                                Spacer(Modifier.height(MashySpacing.xs))
                                FitText(
                                    text = stringResource(
                                        bmiCategoryRes(category)
                                    ),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = colors.onSurface
                                )
                            }
                            Spacer(Modifier.height(MashySpacing.m))
                            BmiBand(bmi = bmi)
                            Spacer(Modifier.height(MashySpacing.s))
                            BmiLegend(arabic = arabic)
                        } else {
                            FitText(
                                text = stringResource(
                                    R.string.wgt_bmi_need_height
                                ),
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.onSurface,
                                minScale = 0.6f
                            )
                            Spacer(Modifier.height(MashySpacing.s))
                            SecondaryButton(
                                text = stringResource(R.string.wgt_add_height),
                                onClick = callbacks.onOpenProfile
                            )
                        }
                    }
                }

                if (current == null) {
                    PrimaryButton(
                        text = stringResource(R.string.wgt_log_weight),
                        onClick = { showLogSheet = true }
                    )
                }

                // Trend chart, 30 / 90 / 365 days.
                FitText(
                    text = stringResource(R.string.wgt_chart_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface
                )
                val ranges = listOf(30, 90, 365)
                SegmentedTabs(
                    options = listOf(
                        stringResource(R.string.wgt_range_30),
                        stringResource(R.string.wgt_range_90),
                        stringResource(R.string.wgt_range_365)
                    ),
                    selectedIndex = ranges.indexOf(rangeDays)
                        .coerceAtLeast(0),
                    onSelect = { rangeDays = ranges[it] }
                )
                DesignCard {
                    val from = state.today.minusDays(rangeDays - 1L)
                    val points = state.entries
                        .mapNotNull { entry ->
                            parseStrictIsoDate(entry.date)?.let {
                                it to entry.weightKg
                            }
                        }
                        .filter { (date, _) ->
                            !date.isBefore(from) &&
                                !date.isAfter(state.today)
                        }
                        .sortedBy { it.first }
                    if (weightChartState(points.size) !=
                        WeightChartState.CHART
                    ) {
                        FitText(
                            text = stringResource(
                                if (weightChartState(points.size) ==
                                    WeightChartState.NEED_TWO
                                ) {
                                    R.string.wgt_chart_need_two
                                } else {
                                    R.string.wgt_no_history
                                }
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant
                        )
                    } else {
                        FitText(
                            text = formatKg(
                                points.minOf { it.second }, arabic
                            ) + " – " + formatKg(
                                points.maxOf { it.second }, arabic
                            ) + " " + stringResource(R.string.wgt_kg),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                        Spacer(Modifier.height(MashySpacing.s))
                        LineChart(
                            points = points.map { it.second.toFloat() },
                            color = colors.metricWeight,
                            contentDescription = stringResource(
                                R.string.wgt_chart_title
                            )
                        )
                        // Date axis: oldest left, newest right in
                        // both languages (chart never mirrors).
                        androidx.compose.runtime.CompositionLocalProvider(
                            LocalLayoutDirection provides
                                LayoutDirection.Ltr
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement =
                                    Arrangement.SpaceBetween
                            ) {
                                FitText(
                                    text = formatDisplayDate(
                                        points.first().first.toString(),
                                        arabic
                                    ),
                                    style = MaterialTheme.typography
                                        .bodySmall,
                                    color = colors.onSurfaceVariant
                                )
                                FitText(
                                    text = formatDisplayDate(
                                        points.last().first.toString(),
                                        arabic
                                    ),
                                    style = MaterialTheme.typography
                                        .bodySmall,
                                    color = colors.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // History with delete-behind-confirm.
                FitText(
                    text = stringResource(R.string.wgt_history),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface
                )
                if (state.entries.isEmpty()) {
                    FitText(
                        text = stringResource(R.string.wgt_no_history),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant
                    )
                } else {
                    DesignCard {
                        state.entries.forEachIndexed { index, item ->
                            if (index > 0) {
                                Spacer(Modifier.height(MashySpacing.s))
                            }
                            WeightHistoryRow(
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

    if (showLogSheet) {
        LogWeightSheet(
            state = state,
            onDismiss = { showLogSheet = false },
            onSave = { callbacks.onSaveWeight(it) }
        )
    }
    deleteItem?.let { item ->
        DesignConfirmSheet(
            title = stringResource(R.string.wgt_delete_title),
            body = stringResource(R.string.wgt_delete_msg),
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

/**
 * BMI coloured band (14..40 scale) with a marker. Category text
 * is rendered by the caller — never colour-only meaning.
 */
@Composable
private fun BmiBand(bmi: Double) {
    val colors = LocalMashyColors.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val segmentColors = listOf(
        colors.metricDistance,
        colors.primary,
        colors.warning,
        colors.error
    )
    val segments = bmiBandSegments()
    val fraction = bmiBandFraction(bmi)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(28.dp)
            .semantics {
                contentDescription = "BMI ${formatKg(bmi, false)}"
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(12.dp)
                .align(Alignment.Center)
                .clip(CircleShape)
        ) {
            segments.forEachIndexed { index, segment ->
                Box(
                    Modifier
                        .weight(segment)
                        .height(12.dp)
                        .background(segmentColors[index])
                )
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            val radius = 7.dp.toPx()
            val rawX = if (rtl) size.width * (1f - fraction)
            else size.width * fraction
            val x = rawX.coerceIn(radius, size.width - radius)
            drawCircle(
                color = colors.onSurface,
                radius = radius,
                center = Offset(x, size.height / 2f)
            )
            drawCircle(
                color = colors.surface,
                radius = 4.dp.toPx(),
                center = Offset(x, size.height / 2f)
            )
        }
    }
}


/**
 * R4b.1 BMI legend: two rows of two, each category under its
 * band segment with a colour dot and localized digits — the
 * old single line rendered Latin digits reversed in Arabic.
 * Row order matches the band (mirrors in RTL with it).
 */
@Composable
private fun BmiLegend(arabic: Boolean) {
    val colors = LocalMashyColors.current
    val items = listOf(
        Triple(
            colors.metricDistance,
            stringResource(R.string.wgt_bmi_underweight),
            "< " + formatOneDecimal(18.5, arabic)
        ),
        Triple(
            colors.primary,
            stringResource(R.string.wgt_bmi_normal),
            formatOneDecimal(18.5, arabic) + "–" +
                formatPlainInt(25, arabic)
        ),
        Triple(
            colors.warning,
            stringResource(R.string.wgt_bmi_overweight),
            formatPlainInt(25, arabic) + "–" +
                formatPlainInt(30, arabic)
        ),
        Triple(
            colors.error,
            stringResource(R.string.wgt_bmi_obese),
            "≥ " + formatPlainInt(30, arabic)
        )
    )
    Column(verticalArrangement = Arrangement.spacedBy(MashySpacing.xs)) {
        items.chunked(2).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(MashySpacing.s)
            ) {
                rowItems.forEach { (dot, label, range) ->
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(dot)
                        )
                        Spacer(Modifier.size(MashySpacing.xs))
                        FitText(
                            text = label + " " + range,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            minScale = 0.55f
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WeightHistoryRow(
    item: WeightHistoryItem,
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
            FitText(
                text = formatDisplayDate(item.date, arabic),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            FitText(
                text = formatKg(item.weightKg, arabic) + " " +
                    stringResource(R.string.wgt_kg),
                style = MaterialTheme.typography.titleMedium,
                color = colors.metricWeight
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

/** Log-weight sheet: numeric field, kg 1 decimal, 30..300.
 * Internal since R5: Me reuses this exact sheet beside the weight. */
@Composable
internal fun LogWeightSheet(
    state: WeightState,
    onDismiss: () -> Unit,
    onSave: (weightText: String) -> Unit
) {
    val colors = LocalMashyColors.current
    var weightText by rememberSaveable { mutableStateOf("") }
    AppBottomSheet(onDismiss = onDismiss) {
        FitText(
            text = stringResource(R.string.wgt_log_weight),
            style = MaterialTheme.typography.headlineMedium,
            color = colors.onSurface
        )
        Spacer(Modifier.height(MashySpacing.l))
        OutlinedTextField(
            value = weightText,
            onValueChange = {
                weightText = it.filter { c ->
                    isNormalisableDigit(c) || c == '.' || c == '٫'
                }
            },
            label = {
                FitText(
                    text = stringResource(R.string.wgt_current_weight),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            placeholder = {
                FitText(
                    text = stringResource(R.string.wgt_weight_hint),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Decimal
            ),
            modifier = Modifier.fillMaxWidth()
        )
        if (state.weightError) {
            Spacer(Modifier.height(MashySpacing.s))
            InlineBanner(
                stringResource(R.string.wgt_weight_error),
                tone = BannerTone.ERROR
            )
        }
        if (state.saveStatus == "error") {
            Spacer(Modifier.height(MashySpacing.s))
            InlineBanner(
                stringResource(R.string.dt2_prof_save_error),
                tone = BannerTone.ERROR
            )
        }
        Spacer(Modifier.height(MashySpacing.l))
        PrimaryButton(
            text = stringResource(R.string.common_save),
            onClick = { onSave(weightText) },
            loading = state.saving
        )
        Spacer(Modifier.height(MashySpacing.s))
        SecondaryButton(
            text = stringResource(R.string.common_cancel),
            onClick = onDismiss
        )
    }
}

private fun bmiCategoryRes(category: BmiCategory): Int = when (category) {
    BmiCategory.UNDERWEIGHT -> R.string.wgt_bmi_underweight
    BmiCategory.NORMAL -> R.string.wgt_bmi_normal
    BmiCategory.OVERWEIGHT -> R.string.wgt_bmi_overweight
    BmiCategory.OBESE -> R.string.wgt_bmi_obese
}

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

/** Screenshot sample states, clearly labelled مثال/Example. */
internal fun weightSampleState(
    arabic: Boolean,
    withHeight: Boolean = true
): WeightState {
    val today = LocalDate.of(2026, 12, 12)
    fun entry(id: Long, daysAgo: Long, kg: Double) = WeightHistoryItem(
        id = id,
        date = Dates.format(today.minusDays(daysAgo)),
        weightKg = kg
    )
    return WeightState(
        arabic = arabic,
        loaded = true,
        currentWeightKg = 75.0,
        heightCm = if (withHeight) 175 else null,
        entries = listOf(
            entry(6, 0, 75.0),
            entry(5, 7, 75.4),
            entry(4, 14, 75.9),
            entry(3, 21, 76.2),
            entry(2, 30, 76.5),
            entry(1, 60, 77.8)
        ),
        today = today,
        isSample = true
    )
}

/** One decimal always (BMI 24.96 must not read "25"). */
private fun formatOneDecimal(value: Double, arabic: Boolean): String {
    val text = "%.1f".format(java.util.Locale.US, value)
    return if (arabic) {
        com.mashy.walkers.ui.toArabicDigits(text.replace('.', '٫'))
    } else {
        text
    }
}
