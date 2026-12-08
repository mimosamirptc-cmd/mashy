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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.BmiCategory
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.HealthMath
import com.mashy.walkers.data.WeightEntryEntity
import com.mashy.walkers.ui.ConfirmSheet
import com.mashy.walkers.ui.ErrorText
import com.mashy.walkers.ui.MashyCard
import com.mashy.walkers.ui.MashyScreenSidePadding
import com.mashy.walkers.ui.MashySectionGap
import com.mashy.walkers.ui.SectionTitle
import com.mashy.walkers.ui.SuccessText
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.navigation.Routes
import com.mashy.walkers.ui.parseStrictIsoDate
import com.mashy.walkers.ui.toArabicDigits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/** Save timeout: Profile's weight Save has none, so this screen adds a
 * 10 s bound — a hung write surfaces an error and re-enables Save
 * instead of spinning forever. */
private const val SAVE_TIMEOUT_MS = 10_000L

/**
 * Weight & BMI (Phase 1 health feature): current weight + BMI card, a
 * log-weight form, a bar chart of the logged weights, and the history
 * list with delete-behind-confirm.
 *
 * Honesty rules: BMI is shown only when a weight AND a height both
 * exist — no default height is ever invented. The chart shows only
 * logged entries, never interpolated days. Loading / error+retry /
 * empty are separate states, like HistoryScreen / WalkDetailScreen.
 */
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
    var deleteEntry by remember { mutableStateOf<WeightEntryEntity?>(null) }
    // Per-row delete state (HistoryScreen shape): a SET of ids, so a
    // second failed delete never overwrites the first row's error.
    val deleteErrorIds = remember { mutableStateOf(setOf<Long>()) }
    val deletingIds = remember { mutableStateOf(setOf<Long>()) }

    // Log form state. Plain remember for the in-flight flag (transient);
    // rememberSaveable for the field / error / status (survive rotation).
    var weightText by rememberSaveable { mutableStateOf("") }
    var weightError by rememberSaveable { mutableStateOf(false) }
    var saveStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(reloadToken) {
        try {
            latest = repository.latestWeight()
            entries = repository.weightHistory()
            loaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            loadError = true
        }
    }

    fun deleteEntryNow(entry: WeightEntryEntity) {
        // Synchronous guard: the contains check + add run BEFORE the
        // launch, so a same-frame second tap returns without launching
        // a second delete for the same entry.
        if (entry.id in deletingIds.value) return
        deletingIds.value += entry.id
        scope.launch {
            try {
                repository.deleteWeightEntry(entry.id)
                entries = entries.filterNot { it.id == entry.id }
                // The deleted entry was the latest: the newest
                // remaining entry is the current weight now.
                if (latest?.id == entry.id) latest = entries.firstOrNull()
                deleteErrorIds.value -= entry.id
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                deleteErrorIds.value += entry.id
            } finally {
                deletingIds.value -= entry.id
            }
        }
    }

    fun saveWeight() {
        // Busy guard against double-tap, set synchronously on tap.
        if (saving) return
        // Arabic-Indic digits normalised, Arabic decimal separator
        // converted to "." — toDoubleOrNull() understands neither.
        val normalised = normaliseDigits(weightText).replace('٫', '.')
        val weight = normalised.toDoubleOrNull()
        if (weight == null || weight !in 30.0..300.0) {
            // Invalid input shows the error and never saves.
            weightError = true
            return
        }
        weightError = false
        saveStatus = null
        saving = true
        scope.launch {
            try {
                val saved = withTimeoutOrNull(SAVE_TIMEOUT_MS) {
                    repository.logWeight(weight)
                }
                if (saved == null) {
                    // Timed out: the write may or may not have landed,
                    // so say only that the save failed and let the user
                    // retry — never claim success on a timeout.
                    saveStatus = "error"
                } else {
                    saveStatus = "saved"
                    latest = saved
                    entries = repository.weightHistory()
                    weightText = ""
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

    // Current weight: latest logged entry first, else the profile
    // weight when set (0 = unset, Constants.DEFAULT_WEIGHT_KG).
    // Never a default — no entry and no profile weight means none.
    val currentWeight: Double? = latest?.weightKg
        ?: profile?.weightKg
            ?.takeIf { it != Constants.DEFAULT_WEIGHT_KG }
            ?.toDouble()
    val heightCm: Int? = profile?.heightCm
    // BMI needs BOTH a weight and a height, or it is not shown.
    val bmi: Double? = if (currentWeight != null && heightCm != null) {
        HealthMath.bmi(currentWeight, heightCm)
    } else {
        null
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MashyScreenSidePadding)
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
                text = stringResource(R.string.wgt_title),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }
        when {
            loadError -> {
                ErrorText(stringResource(R.string.wgt_load_error))
                Spacer(Modifier.height(8.dp))
                Button(onClick = { loadError = false; loaded = false; reloadToken++ }) {
                    Text(
                        stringResource(R.string.common_retry),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            !loaded -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    Text(
                        stringResource(R.string.common_loading),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            else -> {
                // ---- current weight + BMI card -----------------------
                // Defect 8: the shared MashyCard (24dp corners, soft
                // elevation, 20dp padding) in place of the default card.
                MashyCard(modifier = Modifier.fillMaxWidth()) {
                        if (currentWeight == null) {
                            Text(
                                text = stringResource(R.string.wgt_no_weight),
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.wgt_current_weight),
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = formatOneDecimal(currentWeight, arabic),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            if (bmi != null) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = stringResource(R.string.wgt_bmi),
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = formatOneDecimal(bmi, arabic),
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                // bmiCategory is null for a non-finite BMI:
                                // no category line is shown rather than an
                                // invented one (bmi itself is null-guarded
                                // above, so this is unreachable in practice).
                                val category = HealthMath.bmiCategory(bmi)
                                if (category != null) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = stringResource(bmiCategoryRes(category)),
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                // D12: shrink to fit one line instead of
                                // truncating (same loop as the Profile BMI
                                // ranges line — the same string truncated
                                // here too). Measured: 381 dp at 12sp,
                                // 318 dp at 10sp, 254 dp at 8sp vs ~331 dp
                                // card inner on the M51 — settles ~9.7sp
                                // there, ~8.7sp at 360 dp. Floor 8sp.
                                val bmiRangesText = stringResource(R.string.wgt_bmi_ranges)
                                var bmiRangesFontSize by remember(bmiRangesText) { mutableStateOf(12.sp) }
                                Text(
                                    text = bmiRangesText,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontSize = bmiRangesFontSize,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    onTextLayout = { result ->
                                        if (result.hasVisualOverflow) {
                                            bmiRangesFontSize = maxOf(bmiRangesFontSize.value * 0.9f, 8f).sp
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                // Height missing: honest prompt + a button
                                // to Profile, where height is edited.
                                Text(
                                    text = stringResource(R.string.wgt_bmi_need_height),
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(8.dp))
                                OutlinedButton(
                                    onClick = { navController.navigate(Routes.PROFILE) }
                                ) {
                                    Text(
                                        stringResource(R.string.prof_title),
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                }
                Spacer(Modifier.height(MashySectionGap))
                // ---- log form ----------------------------------------
                // Defect 8: the shared SectionTitle scale.
                SectionTitle(
                    text = stringResource(R.string.wgt_log_weight),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = weightText,
                    onValueChange = {
                        weightText = it.filter { c -> isNormalisableDigit(c) || c == '.' || c == '٫' }
                        weightError = false
                        saveStatus = null
                    },
                    label = {
                        Text(
                            stringResource(R.string.wgt_current_weight),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    placeholder = {
                        Text(
                            stringResource(R.string.wgt_weight_hint),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    enabled = !saving,
                    onClick = { saveWeight() },
                    modifier = Modifier.fillMaxWidth().height(56.dp)
                ) {
                    if (saving) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        stringResource(R.string.common_save),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (weightError) {
                    Spacer(Modifier.height(4.dp))
                    ErrorText(stringResource(R.string.wgt_weight_error))
                }
                if (saveStatus == "saved") {
                    Spacer(Modifier.height(4.dp))
                    SuccessText(stringResource(R.string.wgt_saved))
                }
                if (saveStatus == "error") {
                    Spacer(Modifier.height(4.dp))
                    ErrorText(stringResource(R.string.dt2_prof_save_error))
                }
                Spacer(Modifier.height(MashySectionGap))
                // ---- history + chart ---------------------------------
                SectionTitle(
                    text = stringResource(R.string.wgt_history),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                if (entries.isEmpty()) {
                    Text(
                        text = stringResource(R.string.wgt_no_history),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    if (entries.size >= 2) {
                        // Chart only with 2+ entries; with 0-1 the
                        // values show below without a chart.
                        WeightChart(entries = entries, arabic = arabic)
                        Spacer(Modifier.height(12.dp))
                    }
                    entries.forEach { entry ->
                        WeightHistoryRow(
                            entry = entry,
                            arabic = arabic,
                            isDeleting = entry.id in deletingIds.value,
                            deleteError = entry.id in deleteErrorIds.value,
                            onDelete = { deleteEntry = entry },
                            onRetryDelete = { deleteEntryNow(entry) }
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(MashySectionGap))
    }

    deleteEntry?.let { entry ->
        ConfirmSheet(
            title = stringResource(R.string.wgt_delete_title),
            message = stringResource(R.string.wgt_delete_msg),
            confirmLabel = stringResource(R.string.common_delete),
            onConfirm = {
                deleteEntryNow(entry)
                deleteEntry = null
            },
            onDismiss = { deleteEntry = null }
        )
    }
}

@Composable
private fun WeightHistoryRow(
    entry: WeightEntryEntity,
    arabic: Boolean,
    isDeleting: Boolean = false,
    deleteError: Boolean = false,
    onDelete: () -> Unit,
    onRetryDelete: () -> Unit = {}
) {
    // Defect 8: deliberate list-row card — 20dp corners, soft
    // 1dp elevation, 16dp padding, like Google Fit's list rows.
    // This is a documented variant, NOT the shared MashyCard
    // (24dp corners, 2dp elevation, 20dp padding): list rows use
    // the tighter Google Fit row scale so a long history list stays
    // compact, while content cards keep the shared system.
    Card(
        modifier = Modifier.fillMaxWidth().alpha(if (isDeleting) 0.6f else 1f),
        shape = RoundedCornerShape(20.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = formatDisplayDate(entry.date, arabic),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = formatOneDecimal(entry.weightKg, arabic),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                IconButton(
                    enabled = !isDeleting,
                    onClick = onDelete
                ) {
                    if (isDeleting) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp))
                    } else {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = stringResource(R.string.common_delete)
                        )
                    }
                }
            }
            // The delete error is attached to its row, not a global
            // banner — the user sees which entry failed, and Retry
            // re-attempts the delete directly (already confirmed once).
            if (deleteError) {
                Spacer(Modifier.height(8.dp))
                ErrorText(stringResource(R.string.dt2_prof_save_error))
                TextButton(
                    onClick = onRetryDelete,
                    enabled = !isDeleting
                ) {
                    Text(
                        stringResource(R.string.common_retry),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Simple bar chart of logged weights, adapted from ReportScreen's
 * BarChart: a max/axis line, each bar's value drawn above it, labels
 * centred under their bar. Two weight-specific differences: the bars
 * scale from the minimum logged weight (a from-zero scale would hide
 * every change between e.g. 75 and 82 kg), and the range line above
 * the chart shows that min and max explicitly, so the truncated axis
 * is never misleading. Only logged entries are drawn, oldest first —
 * no interpolated days. A flat history (all entries equal) draws all
 * bars at half height instead of dividing by a zero span.
 */
@Composable
private fun WeightChart(entries: List<WeightEntryEntity>, arabic: Boolean) {
    if (entries.isEmpty()) return
    // Chronological order: the repository returns newest first, the
    // chart reads oldest → newest, left to right.
    val ordered = entries.reversed()
    val values = ordered.map { it.weightKg.toFloat() }
    val min = values.minOrNull() ?: return
    val max = values.maxOrNull() ?: return
    val barColor = MaterialTheme.colorScheme.primary
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val labelColorInt = labelColor.toArgb()
    Column {
        // Range line: min first, then max — the axis is truncated at
        // the min, so both ends are stated here, never implied.
        Text(
            text = formatOneDecimal(min.toDouble(), arabic) +
                " – " + formatOneDecimal(max.toDouble(), arabic),
            style = MaterialTheme.typography.bodySmall,
            color = labelColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(4.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp)
        ) {
            // Bars use only the bottom 88% of the canvas: the top 12% is
            // headroom so a value label always sits ABOVE its bar.
            val plotH = size.height * 0.88f
            val barWidth = size.width / values.size * 0.6f
            val gap = size.width / values.size * 0.4f
            fun fraction(value: Float): Float =
                if (max > min) (value - min) / (max - min) else 0.5f
            values.forEachIndexed { index, value ->
                val h = plotH * fraction(value)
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
                if (index % valueStep == 0) {
                    val h = plotH * fraction(value)
                    val x = index * (barWidth + gap) + gap / 2f + barWidth / 2f
                    val y = (size.height - h - 8f).coerceAtLeast(paint.textSize)
                    val label = formatOneDecimal(value.toDouble(), arabic)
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
        // centred under its bar. Day numbers, like the ReportScreen
        // month view; every 2nd day when there are more than 12 bars.
        Row(modifier = Modifier.fillMaxWidth()) {
            val step = if (ordered.size > 12) 2 else 1
            ordered.forEachIndexed { index, entry ->
                Text(
                    text = if (index % step == 0) {
                        parseStrictIsoDate(entry.date)?.dayOfMonth
                            ?.let { formatNum(it, arabic) } ?: entry.date
                    } else {
                        ""
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = labelColor,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/** BMI category → its localised label. Never the raw enum name. */
private fun bmiCategoryRes(category: BmiCategory): Int = when (category) {
    BmiCategory.UNDERWEIGHT -> R.string.wgt_bmi_underweight
    BmiCategory.NORMAL -> R.string.wgt_bmi_normal
    BmiCategory.OVERWEIGHT -> R.string.wgt_bmi_overweight
    BmiCategory.OBESE -> R.string.wgt_bmi_obese
}

/** One decimal, locale digits (Arabic-Indic + ٫ separator in AR). */
private fun formatOneDecimal(value: Double, arabic: Boolean): String {
    val text = "%.1f".format(Locale.US, value)
    return if (arabic) toArabicDigits(text.replace('.', '٫')) else text
}

/** Digits normaliseDigits actually converts: ASCII, Arabic-Indic and
 * Extended Arabic-Indic. Any other Unicode digit is NOT converted, so
 * the input filter must reject it at the door — Char.isDigit() accepts
 * it, normaliseDigits leaves it, and toDoubleOrNull() then fails. */
private fun isNormalisableDigit(c: Char): Boolean =
    c in '0'..'9' || c in '٠'..'٩' || c in '۰'..'۹'

/** Convert Arabic-Indic / Extended Arabic-Indic digits to Latin digits. */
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
