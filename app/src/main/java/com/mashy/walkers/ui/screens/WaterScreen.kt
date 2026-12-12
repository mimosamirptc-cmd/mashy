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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.WaterEntryEntity
import com.mashy.walkers.ui.design.AppBottomSheet
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.InlineBanner
import com.mashy.walkers.ui.design.BannerTone
import com.mashy.walkers.ui.design.LabelChip
import com.mashy.walkers.ui.design.MashyChip
import com.mashy.walkers.ui.design.PrimaryButton
import com.mashy.walkers.ui.design.SecondaryButton
import com.mashy.walkers.ui.design.StateKind
import com.mashy.walkers.ui.design.StateView
import com.mashy.walkers.ui.design.TextButton
import com.mashy.walkers.ui.design.ConfirmSheet as DesignConfirmSheet
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatDisplayTime
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashySpacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate

data class WaterHistoryItem(
    val id: Long,
    val date: String,
    val ml: Int,
    val timeMs: Long
)

/**
 * R4b Water (design 5.13): a glass that fills to today's
 * total/goal, quick buttons +150/+250/+500 with a 5 s undo,
 * today's entries with delete, goal chip. Custom amount and
 * last-7-days kept from Phase 1. Stateless [WaterContent] +
 * thin wrapper on existing reads.
 */
data class WaterState(
    val arabic: Boolean = false,
    val loaded: Boolean = false,
    val loadError: Boolean = false,
    val todayMl: Int = 0,
    val goalMl: Int = 2000,
    val entries: List<WaterHistoryItem> = emptyList(),
    val last7: List<Pair<String, Int>> = emptyList(),
    val addBusy: Boolean = false,
    val addError: Boolean = false,
    val refreshError: Boolean = false,
    val undoError: Boolean = false,
    val customError: Boolean = false,
    val undoAmountMl: Int? = null,
    val goalBusy: Boolean = false,
    val goalError: Boolean = false,
    val goalStatus: String? = null,
    val deletingIds: Set<Long> = emptySet(),
    val deleteErrorIds: Set<Long> = emptySet(),
    val isSample: Boolean = false
)

data class WaterCallbacks(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onAdd: (ml: Int) -> Unit = {},
    val onUndoAdd: () -> Unit = {},
    val onSaveGoal: (goalText: String) -> Unit = {},
    val onDeleteEntry: (Long) -> Unit = {},
    val onRetryDelete: (Long) -> Unit = {}
)

@Composable
fun WaterScreen(navController: NavController) {
    val repository = AppContainer.repository
    val scope = rememberCoroutineScope()
    val profile by repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"

    var todayDate by remember { mutableStateOf(Dates.todayLocalDate()) }
    val todayStr = Dates.format(todayDate)
    val waterTodayMl by remember(todayStr) {
        repository.waterTodayFlow(todayStr)
    }.collectAsState(initial = 0)
    val goalMl = profile?.waterGoalMl ?: 2000

    var entries by remember { mutableStateOf<List<WaterEntryEntity>>(emptyList()) }
    var last7 by remember { mutableStateOf<List<Pair<String, Int>>>(emptyList()) }
    var listsLoaded by remember { mutableStateOf(false) }
    var listsError by remember { mutableStateOf(false) }
    var listsToken by remember { mutableIntStateOf(0) }

    var addBusy by remember { mutableStateOf(false) }
    var addError by remember { mutableStateOf(false) }
    var undoError by remember { mutableStateOf(false) }
    var customError by remember { mutableStateOf(false) }
    var lastFailedMl by remember { mutableStateOf<Int?>(null) }

    // 5 s undo (design 5.13): only the newest add is undoable.
    var undo by remember { mutableStateOf(WaterUndo()) }
    var undoNonce by remember { mutableIntStateOf(0) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(undo, undoNonce) {
        if (undo.entryId != null) {
            delay(WaterUndo.WINDOW_MS)
            undo = WaterUndo()
            nowMs = System.currentTimeMillis()
        }
    }

    var goalBusy by remember { mutableStateOf(false) }
    var goalError by remember { mutableStateOf(false) }
    var goalStatus by remember { mutableStateOf<String?>(null) }

    val deletingIds = remember { mutableStateOf(setOf<Long>()) }
    val deleteErrorIds = remember { mutableStateOf(setOf<Long>()) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val resumedDate = Dates.todayLocalDate()
        if (resumedDate != todayDate) todayDate = resumedDate
    }

    LaunchedEffect(todayDate, listsToken) {
        try {
            entries = repository.waterEntriesToday(todayStr)
            val from = todayDate.minusDays(6)
            val range = repository.waterEntriesInRange(
                Dates.format(from), todayStr
            )
            val byDate = range.groupBy { it.date }
                .mapValues { (_, list) -> list.sumOf { it.ml } }
            last7 = (0..6).map { offset ->
                val date = Dates.format(from.plusDays(offset.toLong()))
                date to (byDate[date] ?: 0)
            }
            listsLoaded = true
            listsError = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            listsError = true
        }
    }

    fun addWater(ml: Int) {
        if (addBusy) return
        addBusy = true
        addError = false
        lastFailedMl = null
        customError = false
        scope.launch {
            try {
                val entry = repository.logWater(ml)
                undo = WaterUndo.afterAdd(
                    entry.id, ml, System.currentTimeMillis()
                )
                nowMs = System.currentTimeMillis()
                listsToken++
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                addError = true
                lastFailedMl = ml
            } finally {
                addBusy = false
            }
        }
    }

    fun deleteEntryNow(id: Long) {
        if (id in deletingIds.value) return
        deletingIds.value += id
        scope.launch {
            try {
                repository.deleteWaterEntry(id)
                entries = entries.filterNot { it.id == id }
                if (undo.entryId == id) undo = WaterUndo()
                deleteErrorIds.value -= id
                listsToken++
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                deleteErrorIds.value += id
            } finally {
                deletingIds.value -= id
            }
        }
    }

    WaterContent(
        state = WaterState(
            arabic = arabic,
            loaded = listsLoaded,
            loadError = listsError && !listsLoaded,
            refreshError = listsError && listsLoaded,
            undoError = undoError,
            todayMl = waterTodayMl,
            goalMl = goalMl,
            entries = entries.map {
                WaterHistoryItem(it.id, it.date, it.ml, it.time)
            },
            last7 = last7,
            addBusy = addBusy,
            addError = addError,
            customError = customError,
            undoAmountMl = if (undo.isVisible(nowMs)) {
                undo.amountMl
            } else {
                null
            },
            goalBusy = goalBusy,
            goalError = goalError,
            goalStatus = goalStatus,
            deletingIds = deletingIds.value,
            deleteErrorIds = deleteErrorIds.value
        ),
        callbacks = WaterCallbacks(
            onBack = { navController.popBackStack() },
            onRetry = {
                listsError = false
                val failed = lastFailedMl
                if (failed != null) addWater(failed) else listsToken++
            },
            onAdd = { ml ->
                if (ml in 50..1000) addWater(ml) else customError = true
            },
            onUndoAdd = {
                val entryId = undo.entryId
                if (entryId != null && !addBusy) {
                    addBusy = true
                    scope.launch {
                        try {
                            repository.deleteWaterEntry(entryId)
                            undo = WaterUndo()
                            undoError = false
                            addError = false
                            listsToken++
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Keep undo offered; restart the window.
                            undo = WaterUndo.afterAdd(
                                entryId, undo.amountMl,
                                System.currentTimeMillis()
                            )
                            undoNonce++
                            nowMs = System.currentTimeMillis()
                            undoError = true
                        } finally {
                            addBusy = false
                        }
                    }
                }
            },
            onSaveGoal = { goalText ->
                if (!goalBusy) {
                    val goal = normaliseDigits(goalText).toIntOrNull()
                    if (goal == null || goal !in 500..5000) {
                        goalError = true
                    } else {
                        goalError = false
                        goalBusy = true
                        goalStatus = null
                        scope.launch {
                            try {
                                repository.setWaterGoalMl(goal)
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
            onRetryDelete = { deleteEntryNow(it) }
        )
    )
}

@Composable
fun WaterContent(
    state: WaterState,
    callbacks: WaterCallbacks = WaterCallbacks()
) {
    val colors = LocalMashyColors.current
    val arabic = state.arabic
    var showGoalSheet by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.goalStatus) {
        if (state.goalStatus == "saved") showGoalSheet = false
    }
    var deleteItem by remember { mutableStateOf<WaterHistoryItem?>(null) }
    var customText by rememberSaveable { mutableStateOf("") }
    val remaining = (state.goalMl - state.todayMl).coerceAtLeast(0)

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
                text = stringResource(R.string.wtr_title),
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
            else -> {
                // Glass + today total + goal chip.
                DesignCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        WaterGlass(
                            fraction = if (state.goalMl > 0) {
                                state.todayMl.toFloat() / state.goalMl
                            } else {
                                0f
                            },
                            contentDescription = stringResource(
                                R.string.wtr_glass_desc,
                                formatNum(state.todayMl, arabic),
                                formatNum(state.goalMl, arabic)
                            )
                        )
                        Spacer(Modifier.width(MashySpacing.l))
                        Column(Modifier.weight(1f)) {
                            FitText(
                                text = stringResource(
                                    R.string.wtr_today_fmt,
                                    formatNum(state.todayMl, arabic),
                                    formatNum(state.goalMl, arabic)
                                ),
                                style = MaterialTheme.typography.titleLarge,
                                color = colors.onSurface,
                                minScale = 0.55f
                            )
                            Spacer(Modifier.height(MashySpacing.xs))
                            FitText(
                                text = when {
                                    state.todayMl == 0 -> stringResource(
                                        R.string.wtr_nothing_yet
                                    )
                                    remaining == 0 -> stringResource(
                                        R.string.wtr_goal_reached
                                    )
                                    else -> stringResource(
                                        R.string.wtr_remaining_fmt,
                                        formatNum(remaining, arabic)
                                    )
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                                minScale = 0.6f
                            )
                            Spacer(Modifier.height(MashySpacing.s))
                            MashyChip(
                                label = stringResource(
                                    R.string.wtr_goal_chip_fmt,
                                    formatNum(state.goalMl, arabic)
                                ),
                                selected = false,
                                onClick = { showGoalSheet = true }
                            )
                        }
                    }
                }

                // Quick add +150/+250/+500 (design 5.13).
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(
                        MashySpacing.s
                    )
                ) {
                    listOf(150, 250, 500).forEach { amount ->
                        Box(Modifier.weight(1f)) {
                            PrimaryButton(
                                text = "+" + formatNum(amount, arabic) +
                                    " " + stringResource(R.string.wtr_ml),
                                onClick = { callbacks.onAdd(amount) },
                                enabled = !state.addBusy
                            )
                        }
                    }
                }
                if (state.undoAmountMl != null) {
                    DesignCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FitText(
                                text = stringResource(
                                    R.string.wtr_added_fmt,
                                    formatNum(state.undoAmountMl, arabic)
                                ),
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                text = stringResource(R.string.today_undo),
                                onClick = callbacks.onUndoAdd,
                                enabled = !state.addBusy
                            )
                        }
                    }
                }
                if (state.refreshError) {
                    InlineBanner(
                        stringResource(R.string.common_error),
                        tone = BannerTone.ERROR
                    )
                    SecondaryButton(
                        text = stringResource(R.string.common_retry),
                        onClick = callbacks.onRetry
                    )
                }
                if (state.goalStatus == "saved") {
                    InlineBanner(stringResource(R.string.wtr_goal_saved))
                }
                if (state.undoError) {
                    InlineBanner(
                        stringResource(R.string.common_error),
                        tone = BannerTone.ERROR
                    )
                    SecondaryButton(
                        text = stringResource(R.string.today_undo),
                        onClick = callbacks.onUndoAdd,
                        enabled = !state.addBusy
                    )
                }
                if (state.addError) {
                    InlineBanner(
                        stringResource(R.string.common_error),
                        tone = BannerTone.ERROR
                    )
                    SecondaryButton(
                        text = stringResource(R.string.common_retry),
                        onClick = callbacks.onRetry,
                        enabled = !state.addBusy
                    )
                }

                // Custom amount (kept from Phase 1).
                DesignCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(
                            MashySpacing.s
                        )
                    ) {
                        OutlinedTextField(
                            value = customText,
                            onValueChange = {
                                customText = it.filter { c ->
                                    isNormalisableDigit(c)
                                }
                            },
                            placeholder = {
                                FitText(
                                    text = stringResource(
                                        R.string.wtr_custom_hint
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    minScale = 0.6f
                                )
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Box(Modifier.width(120.dp)) {
                            PrimaryButton(
                                text = stringResource(R.string.wtr_add),
                                onClick = {
                                    val amount = normaliseDigits(customText)
                                        .toIntOrNull()
                                    if (amount != null) {
                                        callbacks.onAdd(amount)
                                        if (amount in 50..1000) {
                                            customText = ""
                                        }
                                    } else {
                                        callbacks.onAdd(0)
                                    }
                                },
                                enabled = !state.addBusy
                            )
                        }
                    }
                    if (state.customError) {
                        Spacer(Modifier.height(MashySpacing.s))
                        InlineBanner(
                            stringResource(R.string.wtr_amount_error),
                            tone = BannerTone.ERROR
                        )
                    }
                }

                // Today's entries with delete.
                FitText(
                    text = stringResource(R.string.wtr_today_entries),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface
                )
                if (state.entries.isEmpty()) {
                    FitText(
                        text = stringResource(R.string.wtr_no_entries),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant
                    )
                } else {
                    DesignCard {
                        state.entries.forEachIndexed { index, item ->
                            if (index > 0) {
                                Spacer(Modifier.height(MashySpacing.s))
                            }
                            WaterEntryRow(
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

                // Last 7 days (kept from Phase 1).
                FitText(
                    text = stringResource(R.string.wtr_last_7_days),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface
                )
                DesignCard {
                    state.last7.forEachIndexed { index, (date, total) ->
                        if (index > 0) {
                            Spacer(Modifier.height(MashySpacing.s))
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FitText(
                                text = formatDisplayDate(date, arabic),
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.onSurface,
                                modifier = Modifier.weight(1f),
                                minScale = 0.6f
                            )
                            FitText(
                                text = formatNum(total, arabic) + " " +
                                    stringResource(R.string.wtr_ml),
                                style = MaterialTheme.typography.titleMedium,
                                color = if (total > 0) {
                                    colors.metricWater
                                } else {
                                    colors.onSurfaceVariant
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showGoalSheet) {
        WaterGoalSheet(
            state = state,
            onDismiss = { showGoalSheet = false },
            onSave = { callbacks.onSaveGoal(it) }
        )
    }
    deleteItem?.let { item ->
        DesignConfirmSheet(
            title = stringResource(R.string.wtr_delete_title),
            body = stringResource(R.string.wtr_delete_msg),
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

/** A glass that fills to today's total/goal (design 5.13). */
@Composable
private fun WaterGlass(fraction: Float, contentDescription: String) {
    val colors = LocalMashyColors.current
    val fill = fraction.coerceIn(0f, 1f)
    Canvas(
        modifier = Modifier
            .size(width = 96.dp, height = 140.dp)
            .semantics { this.contentDescription = contentDescription }
    ) {
        val topW = size.width
        val bottomW = size.width * 0.72f
        val inset = (topW - bottomW) / 2f
        val glass = Path().apply {
            moveTo(0f, 0f)
            lineTo(topW, 0f)
            lineTo(topW - inset, size.height)
            lineTo(inset, size.height)
            close()
        }
        clipPath(glass) {
            drawRect(
                color = colors.surfaceContainer,
                size = size
            )
            val fillH = size.height * fill
            drawRect(
                color = colors.metricWater,
                topLeft = Offset(0f, size.height - fillH),
                size = Size(size.width, fillH)
            )
        }
        drawPath(
            path = glass,
            color = colors.outlineVariant,
            style = Stroke(width = 3.dp.toPx())
        )
    }
}

@Composable
private fun WaterEntryRow(
    item: WaterHistoryItem,
    arabic: Boolean,
    isDeleting: Boolean,
    deleteError: Boolean,
    onDelete: () -> Unit,
    onRetryDelete: () -> Unit
) {
    val colors = LocalMashyColors.current
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FitText(
                text = if (item.timeMs > 0) {
                    formatDisplayTime(Dates.timeOfDay(item.timeMs), arabic)
                } else {
                    formatDisplayDate(item.date, arabic)
                },
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            FitText(
                text = formatNum(item.ml, arabic) + " " +
                    stringResource(R.string.wtr_ml),
                style = MaterialTheme.typography.titleMedium,
                color = colors.metricWater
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
                stringResource(R.string.common_error),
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

@Composable
private fun WaterGoalSheet(
    state: WaterState,
    onDismiss: () -> Unit,
    onSave: (goalText: String) -> Unit
) {
    val colors = LocalMashyColors.current
    var goalText by rememberSaveable {
        mutableStateOf(state.goalMl.toString())
    }
    AppBottomSheet(onDismiss = onDismiss) {
        FitText(
            text = stringResource(R.string.wtr_goal),
            style = MaterialTheme.typography.headlineMedium,
            color = colors.onSurface
        )
        Spacer(Modifier.height(MashySpacing.l))
        OutlinedTextField(
            value = goalText,
            onValueChange = {
                goalText = it.filter { c -> isNormalisableDigit(c) }
            },
            label = {
                FitText(
                    text = stringResource(R.string.wtr_goal),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            placeholder = {
                FitText(
                    text = stringResource(R.string.wtr_goal_hint),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number
            ),
            modifier = Modifier.fillMaxWidth()
        )
        if (state.goalError) {
            Spacer(Modifier.height(MashySpacing.s))
            InlineBanner(
                stringResource(R.string.wtr_goal_error),
                tone = BannerTone.ERROR
            )
        }
        if (state.goalStatus == "saved") {
            Spacer(Modifier.height(MashySpacing.s))
            InlineBanner(stringResource(R.string.wtr_goal_saved))
        }
        if (state.goalStatus == "error") {
            Spacer(Modifier.height(MashySpacing.s))
            InlineBanner(
                stringResource(R.string.common_error),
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

/** Screenshot sample state, clearly labelled مثال/Example. */
internal fun waterSampleState(arabic: Boolean): WaterState {
    val today = LocalDate.of(2026, 12, 12)
    fun entry(id: Long, ml: Int, hour: Int) = WaterHistoryItem(
        id = id,
        date = Dates.format(today),
        ml = ml,
        timeMs = today.atTime(hour, 15).atZone(Dates.CAIRO)
            .toInstant().toEpochMilli()
    )
    return WaterState(
        arabic = arabic,
        loaded = true,
        todayMl = 1250,
        goalMl = 2000,
        entries = listOf(
            entry(3, 500, 13),
            entry(2, 500, 10),
            entry(1, 250, 8)
        ),
        last7 = (6 downTo 0).map { offset ->
            Dates.format(today.minusDays(offset.toLong())) to
                listOf(1500, 2000, 750, 1750, 2000, 1000, 1250)[6 - offset]
        },
        undoAmountMl = 500,
        isSample = true
    )
}
