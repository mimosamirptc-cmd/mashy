package com.mashy.walkers.ui.screens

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.WaterEntryEntity
import com.mashy.walkers.ui.ConfirmSheet
import com.mashy.walkers.ui.ErrorText
import com.mashy.walkers.ui.MashyCard
import com.mashy.walkers.ui.MashyScreenSidePadding
import com.mashy.walkers.ui.MashySectionGap
import com.mashy.walkers.ui.SectionTitle
import com.mashy.walkers.ui.SuccessText
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatDisplayTime
import com.mashy.walkers.ui.formatNum
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Water intake (Phase 1 health feature): today's total vs the daily
 * goal, quick-add buttons + a custom amount, goal editing, today's
 * entries with delete, and the last 7 days' totals. All numbers come
 * from the water tables only — a day with no entries shows 0 ml,
 * never an invented value.
 */
@Composable
fun WaterScreen(navController: NavController) {
    val repository = AppContainer.repository
    val scope = rememberCoroutineScope()
    val profile by repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"

    var todayDate by remember { mutableStateOf(Dates.todayLocalDate()) }
    val todayStr = Dates.format(todayDate)
    // Live total: the Flow keeps the card fresh after every add/delete
    // without a manual refresh.
    val waterTodayMl by remember(todayStr) {
        repository.waterTodayFlow(todayStr)
    }.collectAsState(initial = 0)
    val goalMl = profile?.waterGoalMl ?: 2000

    // Today's entries + last 7 days, loaded together; a reload token
    // (not a full-screen reload) refreshes them after an add/delete.
    var entries by remember { mutableStateOf<List<WaterEntryEntity>>(emptyList()) }
    var last7 by remember { mutableStateOf<List<Pair<String, Int>>>(emptyList()) }
    var listsLoaded by remember { mutableStateOf(false) }
    var listsError by remember { mutableStateOf(false) }
    var listsToken by remember { mutableIntStateOf(0) }

    // Add state: one busy flag guards every add path (quick buttons,
    // custom, retry) so a double-tap can never log twice.
    var addBusy by remember { mutableStateOf(false) }
    var addError by remember { mutableStateOf(false) }
    var addSaved by remember { mutableStateOf(false) }
    var lastFailedMl by remember { mutableStateOf<Int?>(null) }

    // Custom amount (50..1000 ml per add).
    var customText by rememberSaveable { mutableStateOf("") }
    var customError by remember { mutableStateOf(false) }

    // Goal editing (500..5000 ml), same shape as Profile's weight Save:
    // busy guard, success/error lines, field seeded from the profile.
    var goalText by rememberSaveable { mutableStateOf("") }
    var goalSeeded by remember { mutableStateOf(false) }
    var goalBusy by remember { mutableStateOf(false) }
    var goalError by remember { mutableStateOf(false) }
    var goalStatus by remember { mutableStateOf<String?>(null) }

    // Delete: one entry at a time, always behind a ConfirmSheet.
    var deleteEntry by remember { mutableStateOf<WaterEntryEntity?>(null) }
    val deletingIds = remember { mutableStateOf(setOf<Long>()) }
    val deleteErrorIds = remember { mutableStateOf(setOf<Long>()) }

    // Refresh on return: a screen left open across midnight must switch
    // to the new day, not yesterday's (StepsScreen's pattern).
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val resumedDate = Dates.todayLocalDate()
        if (resumedDate != todayDate) todayDate = resumedDate
    }

    // Seed the goal field once, when the profile first arrives — a
    // later profile emission (e.g. after a save) must not overwrite
    // text the user is typing.
    LaunchedEffect(profile) {
        if (!goalSeeded && profile != null) {
            goalText = profile!!.waterGoalMl.toString()
            goalSeeded = true
        }
    }

    // The "saved" line is brief: it clears itself after a few seconds.
    LaunchedEffect(addSaved) {
        if (addSaved) {
            delay(3000)
            addSaved = false
        }
    }

    fun loadLists() {
        scope.launch {
            try {
                entries = repository.waterEntriesToday(todayStr)
                // Last 7 calendar days, oldest first: group the range
                // by date in Kotlin; a day with no entries is 0.
                val from = todayDate.minusDays(6)
                val range = repository.waterEntriesInRange(
                    Dates.format(from),
                    todayStr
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
    }

    LaunchedEffect(todayDate, listsToken) { loadLists() }

    fun addWater(ml: Int) {
        // Synchronous guard: set before the launch, so a same-frame
        // second tap sees it and returns.
        if (addBusy) return
        addBusy = true
        addError = false
        addSaved = false
        lastFailedMl = null
        customError = false
        scope.launch {
            try {
                repository.logWater(ml)
                addSaved = true
                // The Flow updates the total live; the lists need an
                // explicit reload for the new entry + the 7-day totals.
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

    fun deleteEntryNow(entry: WaterEntryEntity) {
        if (entry.id in deletingIds.value) return
        deletingIds.value += entry.id
        scope.launch {
            try {
                repository.deleteWaterEntry(entry.id)
                // Remove the row at once and reload the lists, so a
                // load racing the delete cannot resurrect it on screen.
                entries = entries.filterNot { it.id == entry.id }
                deleteErrorIds.value -= entry.id
                listsToken++
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                deleteErrorIds.value += entry.id
            } finally {
                deletingIds.value -= entry.id
            }
        }
    }

    fun saveGoal() {
        if (goalBusy) return
        val goal = normaliseDigits(goalText).toIntOrNull()
        if (goal == null || goal !in 500..5000) {
            goalError = true
            return
        }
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

    val progress = if (goalMl > 0) (waterTodayMl.toFloat() / goalMl).coerceIn(0f, 1f) else 0f
    val remaining = (goalMl - waterTodayMl).coerceAtLeast(0)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MashyScreenSidePadding),
        // Defect 8: the shared 20dp section rhythm.
        verticalArrangement = Arrangement.spacedBy(MashySectionGap)
    ) {
        // Header with back — same pattern as HistoryScreen/StepsScreen.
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
                text = stringResource(R.string.wtr_title),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }

        // ---- Today progress ----
        // Defect 8: the shared MashyCard (24dp corners, soft elevation,
        // 20dp padding) in place of the default M3 card.
        MashyCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(
                        R.string.wtr_today_fmt,
                        formatNum(waterTodayMl, arabic),
                        formatNum(goalMl, arabic)
                    ),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(12.dp))
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = when {
                        waterTodayMl == 0 -> stringResource(R.string.wtr_nothing_yet)
                        remaining == 0 -> stringResource(R.string.wtr_goal_reached)
                        else -> stringResource(
                            R.string.wtr_remaining_fmt,
                            formatNum(remaining, arabic)
                        )
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
        }

        // ---- Quick add ----
        MashyCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { addWater(250) },
                        enabled = !addBusy,
                        modifier = Modifier.weight(1f).height(56.dp)
                    ) {
                        Text(
                            stringResource(R.string.wtr_add_glass),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Button(
                        onClick = { addWater(500) },
                        enabled = !addBusy,
                        modifier = Modifier.weight(1f).height(56.dp)
                    ) {
                        Text(
                            stringResource(R.string.wtr_add_bottle),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Button(
                        onClick = { addWater(100) },
                        enabled = !addBusy,
                        modifier = Modifier.weight(1f).height(56.dp)
                    ) {
                        Text(
                            stringResource(R.string.wtr_add_small),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = customText,
                        onValueChange = {
                            customText = it.filter { c -> isNormalisableDigit(c) }
                            customError = false
                            addError = false
                            addSaved = false
                        },
                        placeholder = {
                            Text(
                                stringResource(R.string.wtr_custom_hint),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            val amount = normaliseDigits(customText).toIntOrNull()
                            if (amount == null || amount !in 50..1000) {
                                customError = true
                            } else {
                                addWater(amount)
                            }
                        },
                        enabled = !addBusy,
                        modifier = Modifier.height(56.dp)
                    ) {
                        Text(
                            stringResource(R.string.wtr_add),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (customError) {
                    Spacer(modifier = Modifier.height(4.dp))
                    ErrorText(stringResource(R.string.wtr_amount_error))
                }
                if (addSaved) {
                    Spacer(modifier = Modifier.height(4.dp))
                    SuccessText(stringResource(R.string.wtr_saved))
                }
                if (addError) {
                    Spacer(modifier = Modifier.height(4.dp))
                    ErrorText(stringResource(R.string.common_error))
                    Spacer(modifier = Modifier.height(4.dp))
                    OutlinedButton(
                        enabled = !addBusy,
                        onClick = { lastFailedMl?.let { addWater(it) } }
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

        // ---- Daily goal ----
        // Defect 8: the shared MashyCard, like the other cards here.
        MashyCard(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = goalText,
                    onValueChange = {
                        goalText = it.filter { c -> isNormalisableDigit(c) }
                        goalError = false
                        goalStatus = null
                    },
                    label = {
                        Text(
                            stringResource(R.string.wtr_goal),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    placeholder = {
                        Text(
                            stringResource(R.string.wtr_goal_hint),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = { saveGoal() },
                    enabled = !goalBusy,
                    modifier = Modifier.fillMaxWidth().height(56.dp)
                ) {
                    Text(
                        stringResource(R.string.common_save),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (goalError) {
                    Spacer(modifier = Modifier.height(4.dp))
                    ErrorText(stringResource(R.string.wtr_goal_error))
                }
                if (goalStatus == "saved") {
                    Spacer(modifier = Modifier.height(4.dp))
                    SuccessText(stringResource(R.string.wtr_goal_saved))
                }
                if (goalStatus == "error") {
                    Spacer(modifier = Modifier.height(4.dp))
                    ErrorText(stringResource(R.string.common_error))
                }
        }

        // ---- Today's entries ----
        // Defect 8: the shared SectionTitle scale for section headers.
        SectionTitle(text = stringResource(R.string.wtr_today_entries))
        when {
            !listsLoaded && listsError -> {
                ErrorText(stringResource(R.string.common_error))
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    enabled = !addBusy,
                    onClick = { listsError = false; listsToken++ },
                    modifier = Modifier.fillMaxWidth().height(56.dp)
                ) {
                    Text(
                        stringResource(R.string.common_retry),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            !listsLoaded -> {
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
            entries.isEmpty() -> {
                Text(
                    stringResource(R.string.wtr_no_entries),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            else -> {
                entries.forEach { entry ->
                    val isDeleting = entry.id in deletingIds.value
                    // WaterEntryEntity.time is epoch ms (0 = unset, only
                    // from an old restored backup): show the real
                    // Cairo clock time, never a fabricated one — an
                    // unset time falls back to the entry's date.
                    val timeText = if (entry.time > 0) {
                        formatDisplayTime(Dates.timeOfDay(entry.time), arabic)
                    } else {
                        formatDisplayDate(entry.date, arabic)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = timeText,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = formatNum(entry.ml, arabic) + " ml",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (isDeleting) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp))
                        } else {
                            IconButton(
                                onClick = { deleteEntry = entry },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    Icons.Filled.Delete,
                                    contentDescription = stringResource(R.string.common_delete)
                                )
                            }
                        }
                    }
                    if (entry.id in deleteErrorIds.value) {
                        ErrorText(stringResource(R.string.common_error))
                        TextButton(
                            onClick = { deleteEntryNow(entry) },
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
                    Spacer(modifier = Modifier.height(4.dp))
                }
            }
        }

        // ---- Last 7 days ----
        SectionTitle(text = stringResource(R.string.wtr_last_7_days))
        if (listsLoaded) {
            // Defect 8: the shared MashyCard, like the other cards here.
            MashyCard(modifier = Modifier.fillMaxWidth()) {
                    last7.forEach { (date, total) ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = formatDisplayDate(date, arabic),
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = formatNum(total, arabic) + " ml",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                    }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }

    deleteEntry?.let { entry ->
        ConfirmSheet(
            title = stringResource(R.string.wtr_delete_title),
            message = stringResource(R.string.wtr_delete_msg),
            confirmLabel = stringResource(R.string.common_delete),
            onConfirm = {
                deleteEntryNow(entry)
                deleteEntry = null
            },
            onDismiss = { deleteEntry = null }
        )
    }
}

/** Digits normaliseDigits actually converts: ASCII, Arabic-Indic and
 * Extended Arabic-Indic (same as ProfileScreen's helpers). */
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
