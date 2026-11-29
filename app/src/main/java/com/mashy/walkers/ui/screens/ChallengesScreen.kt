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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.ChallengeEntity
import com.mashy.walkers.data.ChallengeType
import com.mashy.walkers.data.Dates
import com.mashy.walkers.ui.ConfirmSheet
import com.mashy.walkers.ui.formatNum
import kotlinx.coroutines.launch

/**
 * Weekly + monthly challenge presets, a custom-challenge form, the list of
 * joined challenges with progress (refreshed from dated daily steps), create
 * + delete (delete only after a confirm sheet), and a week-over-week line.
 */
@Composable
fun ChallengesScreen(navController: NavController) {
    val repository = AppContainer.repository
    val features = AppContainer.features
    val scope = rememberCoroutineScope()

    val challenges by features.challengesFlow().collectAsState(initial = emptyList())
    val profile by repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"
    var customTitle by remember { mutableStateOf("") }
    var customMonthly by remember { mutableStateOf(false) }
    var customTarget by remember { mutableStateOf("") }
    var formError by remember { mutableStateOf(false) }
    var formStatus by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var presetError by remember { mutableStateOf(false) }
    var joiningPreset by remember { mutableStateOf<String?>(null) }
    var refreshError by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<ChallengeEntity?>(null) }
    var thisWeekSteps by remember { mutableStateOf<Int?>(null) }
    var lastWeekSteps by remember { mutableStateOf<Int?>(null) }

    val today = Dates.todayLocalDate()
    val weekStart = Dates.weekStart(today)
    val monthStart = Dates.monthStart(today)
    val monthEnd = monthStart.plusMonths(1).minusDays(1)

    // Refresh every joined challenge's progress once when the list loads,
    // and load the week-over-week comparison.
    LaunchedEffect(challenges.size) {
        for (ch in challenges) {
            if (ch.joined) features.refreshChallengeProgress(ch.id)
        }
        val thisStart = Dates.format(weekStart)
        val thisEnd = Dates.format(weekStart.plusDays(6))
        val lastStartDate = weekStart.minusDays(7)
        thisWeekSteps = repository.rangeSteps(thisStart, thisEnd)
        lastWeekSteps = repository.rangeSteps(
            Dates.format(lastStartDate),
            Dates.format(lastStartDate.plusDays(6))
        )
    }

    // Progress goes stale while the screen is open (steps walked after
    // opening don't update it) — refresh whenever the screen resumes.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        scope.launch {
            for (ch in challenges) {
                if (ch.joined) features.refreshChallengeProgress(ch.id)
            }
        }
    }

    val weeklyPresets = listOf(35_000, 56_000, 70_000)
    val monthlyPresets = listOf(15, 20, 25)
    val joined = challenges.filter { it.joined }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(
            text = stringResource(R.string.ch_title),
            style = MaterialTheme.typography.headlineMedium
        )
        Spacer(Modifier.height(16.dp))

        // ---- Week over week -------------------------------------------------
        Text(
            text = stringResource(R.string.ch_compare_title),
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.height(8.dp))
        if (thisWeekSteps == null || lastWeekSteps == null) {
            Text(stringResource(R.string.common_loading))
        } else {
            val diff = thisWeekSteps!! - lastWeekSteps!!
            Text(
                text = stringResource(R.string.ch_compare_this_week) + ": " +
                    formatNum(thisWeekSteps!!.toLong(), arabic) + " " +
                    stringResource(R.string.common_steps)
            )
            Text(
                text = stringResource(R.string.ch_compare_last_week) + ": " +
                    formatNum(lastWeekSteps!!.toLong(), arabic) + " " +
                    stringResource(R.string.common_steps)
            )
            Text(
                text = when {
                    diff > 0 -> stringResource(
                        R.string.ch_compare_more_fmt,
                        formatNum(diff.toLong(), arabic)
                    )
                    diff < 0 -> stringResource(
                        R.string.ch_compare_less_fmt,
                        formatNum((-diff).toLong(), arabic)
                    )
                    else -> stringResource(R.string.ch_compare_same)
                },
                style = MaterialTheme.typography.bodyMedium
            )
        }

        // ---- Presets ---------------------------------------------------------
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.ch_presets),
            style = MaterialTheme.typography.titleMedium
        )
        if (presetError) {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.dt2_ch_join_error),
                color = MaterialTheme.colorScheme.error
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.ch_weekly),
            style = MaterialTheme.typography.labelLarge
        )
        for (target in weeklyPresets) {
            val title = stringResource(
                R.string.ch_preset_weekly_fmt,
                formatNum(target.toLong(), arabic)
            )
            val already = joined.any {
                it.type == ChallengeType.WEEKLY.name && it.title == title &&
                    it.startDate == Dates.format(weekStart)
            }
            PresetRow(
                title = title,
                joined = already,
                busy = joiningPreset == title,
                onJoin = {
                    joiningPreset = title
                    scope.launch {
                        try {
                            features.createChallenge(
                                title = title,
                                type = ChallengeType.WEEKLY,
                                targetSteps = target,
                                targetGoalDays = 0,
                                startDate = Dates.format(weekStart),
                                endDate = Dates.format(weekStart.plusDays(6))
                            )
                            presetError = false
                        } catch (e: Exception) {
                            presetError = true
                        } finally {
                            joiningPreset = null
                        }
                    }
                }
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.ch_monthly),
            style = MaterialTheme.typography.labelLarge
        )
        for (target in monthlyPresets) {
            val title = stringResource(
                R.string.ch_preset_monthly_fmt,
                formatNum(target.toLong(), arabic)
            )
            val already = joined.any {
                it.type == ChallengeType.MONTHLY.name && it.title == title &&
                    it.startDate == Dates.format(monthStart)
            }
            PresetRow(
                title = title,
                joined = already,
                busy = joiningPreset == title,
                onJoin = {
                    joiningPreset = title
                    scope.launch {
                        try {
                            features.createChallenge(
                                title = title,
                                type = ChallengeType.MONTHLY,
                                targetSteps = 0,
                                targetGoalDays = target,
                                startDate = Dates.format(monthStart),
                                endDate = Dates.format(monthEnd)
                            )
                            presetError = false
                        } catch (e: Exception) {
                            presetError = true
                        } finally {
                            joiningPreset = null
                        }
                    }
                }
            )
        }

        // ---- Custom challenge ------------------------------------------------
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.ch_custom),
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = customTitle,
            onValueChange = { customTitle = it; formError = false },
            label = { Text(stringResource(R.string.ch_create_title)) },
            placeholder = { Text(stringResource(R.string.ch_title_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !customMonthly,
                onClick = { customMonthly = false },
                label = { Text(stringResource(R.string.ch_type_weekly)) }
            )
            FilterChip(
                selected = customMonthly,
                onClick = { customMonthly = true },
                label = { Text(stringResource(R.string.ch_type_monthly)) }
            )
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = customTarget,
            onValueChange = {
                customTarget = it.filter { c -> c.isDigit() }
                formError = false
            },
            label = {
                Text(
                    if (customMonthly) stringResource(R.string.ch_target_days_label)
                    else stringResource(R.string.ch_target_steps_label)
                )
            },
            placeholder = { Text(stringResource(R.string.ch_target_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth()
        )
        if (formError) {
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.ch_create_error),
                color = MaterialTheme.colorScheme.error
            )
        }
        formStatus?.let {
            Spacer(Modifier.height(8.dp))
            Text(it)
        }
        Spacer(Modifier.height(12.dp))
        Button(
            enabled = !creating,
            onClick = {
                val target = customTarget.toIntOrNull() ?: 0
                if (customTitle.isBlank() || target <= 0) {
                    formError = true
                    return@Button
                }
                creating = true
                scope.launch {
                    try {
                        val id = if (customMonthly) {
                            val start = monthStart
                            val end = monthStart.plusMonths(1).minusDays(1)
                            features.createChallenge(
                                title = customTitle.trim(),
                                type = ChallengeType.CUSTOM,
                                targetSteps = 0,
                                targetGoalDays = target,
                                startDate = Dates.format(start),
                                endDate = Dates.format(end)
                            )
                        } else {
                            features.createChallenge(
                                title = customTitle.trim(),
                                type = ChallengeType.CUSTOM,
                                targetSteps = target,
                                targetGoalDays = 0,
                                startDate = Dates.format(weekStart),
                                endDate = Dates.format(weekStart.plusDays(6))
                            )
                        }
                        features.refreshChallengeProgress(id)
                        customTitle = ""
                        customTarget = ""
                        formStatus = "created"
                    } catch (e: Exception) {
                        formStatus = "failed"
                    } finally {
                        creating = false
                    }
                }
            }
        ) {
            if (creating) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(18.dp)
                        .padding(end = 8.dp)
                )
                Text(stringResource(R.string.ch_creating))
            } else {
                Text(stringResource(R.string.ch_create))
            }
        }
        if (formStatus == "created") {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.ch_create_success))
        }
        if (formStatus == "failed") {
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.dt2_ch_create_failed),
                color = MaterialTheme.colorScheme.error
            )
        }

        // ---- Joined challenges ----------------------------------------------
        Spacer(Modifier.height(24.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = stringResource(R.string.ch_my_challenges),
                style = MaterialTheme.typography.titleMedium
            )
            OutlinedButton(
                enabled = !refreshing,
                onClick = {
                    refreshing = true
                    scope.launch {
                        try {
                            for (ch in joined) features.refreshChallengeProgress(ch.id)
                            refreshError = false
                        } catch (e: Exception) {
                            refreshError = true
                        } finally {
                            refreshing = false
                        }
                    }
                }
            ) {
                Text(
                    if (refreshing) stringResource(R.string.ch_refreshing)
                    else stringResource(R.string.ch_refresh)
                )
            }
        }
        if (refreshError) {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.dt2_ch_refresh_error),
                color = MaterialTheme.colorScheme.error
            )
        }
        Spacer(Modifier.height(8.dp))
        if (joined.isEmpty()) {
            Text(stringResource(R.string.ch_no_joined))
        } else {
            for (ch in joined) {
                ChallengeCard(ch = ch, arabic = arabic, onDelete = { deleteTarget = ch })
                Spacer(Modifier.height(8.dp))
            }
        }
        Spacer(Modifier.height(16.dp))
    }

    deleteTarget?.let { target ->
        ConfirmSheet(
            title = stringResource(R.string.ch_delete_title),
            message = stringResource(R.string.ch_delete_msg),
            confirmLabel = stringResource(R.string.common_delete),
            onConfirm = {
                scope.launch { features.deleteChallenge(target.id) }
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null }
        )
    }
}

@Composable
private fun PresetRow(title: String, joined: Boolean, busy: Boolean = false, onJoin: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, modifier = Modifier.weight(1f))
        if (joined) {
            Text(
                text = stringResource(R.string.ch_joined),
                color = MaterialTheme.colorScheme.primary
            )
        } else {
            // Disabled while the join is running: without this, a double-tap
            // inserts the same challenge twice (createChallenge upserts
            // with a generated id, so each tap is a new row).
            OutlinedButton(onClick = onJoin, enabled = !busy) {
                Text(stringResource(R.string.ch_join))
            }
        }
    }
}

@Composable
private fun ChallengeCard(ch: ChallengeEntity, arabic: Boolean, onDelete: () -> Unit) {
    val isSteps = ch.targetSteps > 0
    val done = if (isSteps) ch.progressSteps else ch.goalDaysDone
    val target = if (isSteps) ch.targetSteps else ch.targetGoalDays
    val fraction = if (target > 0) (done.toFloat() / target).coerceIn(0f, 1f) else 0f
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = ch.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(onClick = onDelete) {
                    Text(stringResource(R.string.common_delete))
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(
                    R.string.ch_period_fmt,
                    ch.startDate,
                    ch.endDate
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (isSteps) {
                    stringResource(
                        R.string.ch_progress_steps_fmt,
                        formatNum(done.toLong(), arabic),
                        formatNum(target.toLong(), arabic)
                    )
                } else {
                    stringResource(
                        R.string.ch_progress_days_fmt,
                        formatNum(done.toLong(), arabic),
                        formatNum(target.toLong(), arabic)
                    )
                }
            )
        }
    }
}
