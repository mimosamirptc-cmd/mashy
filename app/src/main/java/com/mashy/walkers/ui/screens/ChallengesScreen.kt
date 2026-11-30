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
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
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
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatNum
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A weekly step total above this is not a plausible human week (50k/day). */
private const val MAX_WEEKLY_STEPS = 350_000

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

    // collectAsState(initial = null) (M18): the Flow's initial empty list
    // is indistinguishable from "no challenges", so a null initial lets us
    // show a loading state until the first emission instead of flashing
    // "You have not joined any challenges yet" on first paint.
    val challengesOrNull by features.challengesFlow().collectAsState(initial = null)
    val challenges = challengesOrNull ?: emptyList()
    val challengesLoaded = challengesOrNull != null
    val profile by repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"
    var customTitle by remember { mutableStateOf("") }
    var customMonthly by remember { mutableStateOf(false) }
    var customTarget by remember { mutableStateOf("") }
    var formErrorRes by remember { mutableStateOf<Int?>(null) }
    var formErrorArg by remember { mutableStateOf("") }
    var formStatus by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    // Presets whose last join failed: a SET of preset keys, not a single
    // bool (same shape as groupErrorIds) — with one bool, one preset's
    // success cleared another preset's join failure. Each error renders
    // under its own preset row below.
    val presetErrorKeys = remember { mutableStateSetOf<String>() }
    // Presets currently joining: a SET, not a single id (same shape as
    // CommunityScreen's busyGroupIds) — with one id, tapping Join on a
    // second preset overwrote the first's busy flag, and the first
    // coroutine's finally re-enabled the second button while its join
    // was still in flight, allowing a double-tap duplicate insert
    // (createChallenge upserts with a generated id, and the dedupe read
    // the not-yet-updated list).
    val busyPresetKeys = remember { mutableStateSetOf<String>() }
    var refreshError by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<ChallengeEntity?>(null) }
    // Challenges whose delete failed: a SET of ids (A3-D3, same shape
    // as CommunityScreen's postDeleteErrorIds) — with a single bool +
    // owner id, a second failure overwrote the first, so the first
    // challenge stayed in the list with its error hidden. Each error
    // renders under its own card below, and one challenge's delete
    // success clears only its own entry.
    val deleteErrorChallengeIds = remember { mutableStateSetOf<Long>() }
    // Challenges currently being deleted: a SET, not a single id — two
    // overlapping deletes must each hold their own indication (same
    // shape as CommunityScreen's deletingPostIds).
    val deletingChallengeIds = remember { mutableStateSetOf<Long>() }
    // Goal days already banked this month (A3-D2): days from month-start
    // up to yesterday on which the daily goal was met. Null while not
    // yet loaded — the impossible gate below counts it as 0 until then.
    var bankedGoalDays by remember { mutableStateOf<Int?>(null) }
    var thisWeekSteps by remember { mutableStateOf<Int?>(null) }
    var lastWeekSteps by remember { mutableStateOf<Int?>(null) }
    // Week-over-week comparison failed (a rangeSteps failure): the
    // comparison shows an error instead of "Loading…" forever. The
    // manual Refresh button below is the retry.
    var compareError by remember { mutableStateOf(false) }

    // Date state (R7-11): composition-time vals went stale across
    // midnight — the resume effect below refreshes currentDate, so
    // preset dedupe, impossible-day checks and sorting all derive
    // from the current day instead of yesterday's.
    var currentDate by remember { mutableStateOf(Dates.todayLocalDate()) }
    val today = currentDate
    val todayStr = Dates.format(today)
    val weekStart = Dates.weekStart(today)
    val monthStart = Dates.monthStart(today)
    val monthEnd = monthStart.plusMonths(1).minusDays(1)
    // Days still left in this month, today included (H4).
    val daysRemainingInMonth = monthEnd.dayOfMonth - today.dayOfMonth + 1

    // Refresh one challenge's progress; a single failure must not abort
    // the whole refresh (H11). Returns false when that challenge failed.
    suspend fun refreshOne(ch: ChallengeEntity): Boolean {
        return try {
            features.refreshChallengeProgress(ch.id)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    // Goal days banked so far this month (A3-D2): days from month-start
    // up to yesterday with steps >= that day's goal — the same
    // per-day test Features.refreshChallengeProgress uses, so a monthly
    // preset joined today credits them retroactively. Today is NOT
    // counted here: it is already inside daysRemainingInMonth, and
    // counting it twice would understate the gate. Dates are computed
    // inside (refreshWeekComparison's pattern) so a resume across
    // midnight lands in the right month. On the 1st there is no earlier
    // day in the month, so banked is 0. A load failure keeps the
    // previous value (null = 0 in the gate), so the gate falls back to
    // the old days-remaining-only check instead of hiding Join.
    suspend fun refreshBankedGoalDays() {
        val now = Dates.todayLocalDate()
        val start = Dates.monthStart(now)
        if (now == start) {
            bankedGoalDays = 0
            return
        }
        try {
            val rows = repository.daysInRange(
                Dates.format(start),
                Dates.format(now.minusDays(1))
            )
            bankedGoalDays = rows.count { it.steps >= it.goal }
        } catch (_: Exception) {
            // Keep the previous value (null on first load = 0 in gate).
        }
    }

    // Delete one challenge (A3-D4): shared by the Delete-confirm sheet
    // and the inline Retry on a failed card, so retry re-attempts the
    // delete directly without Delete + confirm again. The synchronous
    // add() guard (M-10 shape) makes a same-frame second tap return
    // before launching a second delete for the same challenge. Success
    // clears only this challenge's error entry (A3-D3); failure adds
    // only this challenge's id, so other cards' errors survive.
    fun deleteChallengeNow(id: Long) {
        if (!deletingChallengeIds.add(id)) return
        scope.launch {
            try {
                features.deleteChallenge(id)
                deleteErrorChallengeIds -= id
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                deleteErrorChallengeIds += id
            } finally {
                deletingChallengeIds -= id
            }
        }
    }

    // Week-over-week totals. A separate refresh path so both the load
    // effect and the resume effect recompute them: steps walked after
    // opening the screen must show when coming back, not only after
    // re-entry. Computed from the CURRENT day, so a resume across
    // midnight lands in the right week.
    suspend fun refreshWeekComparison() {
        try {
            val now = Dates.todayLocalDate()
            val start = Dates.weekStart(now)
            val lastStart = start.minusDays(7)
            // Compute both into locals first, then assign both only on
            // success: assigning this-week before fetching last-week
            // left a new this-week paired with a stale last-week when
            // the second call failed or was cancelled.
            val thisWeek = repository.rangeSteps(
                Dates.format(start),
                Dates.format(start.plusDays(6))
            )
            val lastWeek = repository.rangeSteps(
                Dates.format(lastStart),
                Dates.format(lastStart.plusDays(6))
            )
            thisWeekSteps = thisWeek
            lastWeekSteps = lastWeek
            compareError = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Week comparison is informational; a failure leaves the
            // comparison in an error state (not "Loading…" forever)
            // instead of breaking the screen. The values stay as they
            // were — null on a first-load failure, stale after a
            // success — and manual Refresh retries.
            compareError = true
        }
    }

    // Refresh every joined challenge's progress once when the list loads,
    // and load the week-over-week comparison. Each step is guarded so one
    // failure does not abort the rest (H11).
    LaunchedEffect(challenges.size, challengesLoaded) {
        if (!challengesLoaded) return@LaunchedEffect
        var anyFailed = false
        for (ch in challenges) {
            if (ch.joined && !refreshOne(ch)) anyFailed = true
        }
        refreshError = anyFailed
        refreshWeekComparison()
        refreshBankedGoalDays()
    }

    // Progress goes stale while the screen is open (steps walked after
    // opening don't update it) — refresh whenever the screen resumes, with
    // the CURRENT list, not the snapshot captured at first composition
    // (M18: rememberUpdatedState). Per-item guard (H11) + visible error.
    val challengesRef = rememberUpdatedState(challenges)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        scope.launch {
            // Recompute the date first (see currentDate above).
            currentDate = Dates.todayLocalDate()
            var anyFailed = false
            for (ch in challengesRef.value) {
                if (ch.joined && !refreshOne(ch)) anyFailed = true
            }
            refreshError = anyFailed
            // The week-over-week line is not part of challenge progress:
            // recompute it here too, or it stays frozen at the values
            // from when the screen first loaded.
            refreshWeekComparison()
            // Banked goal days change as days pass / steps land, and the
            // month can roll over while the screen is open: recompute
            // them on resume too, or the impossible gate below goes
            // stale.
            refreshBankedGoalDays()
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
            if (compareError) {
                // Reuses the refresh error string: manual Refresh below
                // retries the comparison along with challenge progress.
                Text(
                    stringResource(R.string.dt2_ch_refresh_error),
                    color = MaterialTheme.colorScheme.error
                )
            } else {
                Text(stringResource(R.string.common_loading))
            }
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
            if (compareError) {
                // Stale values from a previous successful load, with a
                // failed refresh behind them — say so rather than
                // presenting them as current.
                Text(
                    stringResource(R.string.dt2_ch_refresh_error),
                    color = MaterialTheme.colorScheme.error
                )
            }
        }

        // ---- Presets ---------------------------------------------------------
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.ch_presets),
            style = MaterialTheme.typography.titleMedium
        )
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
            // Language-independent stored title (H6, same approach as the
            // dedupe key): the DB stores "preset:weekly:<target>" and the
            // localised title is rendered at display time, so a preset
            // joined in EN does not keep an English title in the AR UI.
            val presetKey = "preset:weekly:$target"
            // Language-independent dedupe key (H6): kind + target +
            // startDate. The old check compared the LOCALISED title, so
            // switching language duplicated the preset.
            val already = joined.any {
                it.type == ChallengeType.WEEKLY.name && it.targetSteps == target &&
                    it.startDate == Dates.format(weekStart)
            }
            PresetRow(
                title = title,
                joined = already,
                busy = presetKey in busyPresetKeys,
                showError = presetKey in presetErrorKeys,
                onJoin = {
                    // Synchronous in-handler guard (M-10): the button
                    // disables only after recomposition, so a second tap
                    // in the same frame still ran onJoin. add() returns
                    // false when the key is already present, so the
                    // second tap returns here before launching a second
                    // createChallenge (same shape as Features.joinGroup's
                    // groupJoinBusy guard).
                    if (!busyPresetKeys.add(presetKey)) return@PresetRow
                    scope.launch {
                        try {
                            features.createChallenge(
                                title = presetKey,
                                type = ChallengeType.WEEKLY,
                                targetSteps = target,
                                targetGoalDays = 0,
                                startDate = Dates.format(weekStart),
                                endDate = Dates.format(weekStart.plusDays(6))
                            )
                            presetErrorKeys -= presetKey
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            presetErrorKeys += presetKey
                        } finally {
                            busyPresetKeys -= presetKey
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
            // Language-independent stored title, as for weekly presets.
            val presetKey = "preset:monthly:$target"
            // Language-independent dedupe key (H6), as above.
            val already = joined.any {
                it.type == ChallengeType.MONTHLY.name && it.targetGoalDays == target &&
                    it.startDate == Dates.format(monthStart)
            }
            // A monthly preset is impossible only when the goal days
            // already banked this month plus the days still remaining
            // cannot reach the target (H4, A3-D2): presets start at
            // month-start and count goal days banked BEFORE joining, so
            // days-remaining alone wrongly hid Join — e.g. on 30 Nov a
            // 15-day preset with 14 banked days needs just 1 more day.
            // While the banked count is still loading (null) it counts
            // as 0, i.e. the old gate. The custom-monthly gate below is
            // NOT changed: custom challenges start today, so they bank
            // nothing.
            val banked = bankedGoalDays ?: 0
            val impossible = !already && target > banked + daysRemainingInMonth
            PresetRow(
                title = title,
                joined = already,
                busy = presetKey in busyPresetKeys,
                showError = presetKey in presetErrorKeys,
                disabledReason = if (impossible) {
                    stringResource(
                        R.string.ch_preset_impossible_fmt,
                        formatNum(daysRemainingInMonth.toLong(), arabic)
                    )
                } else null,
                onJoin = {
                    // Synchronous in-handler guard (M-10), as for weekly
                    // presets above: add() returns false when the key is
                    // already present, so a same-frame second tap returns
                    // here before launching a second createChallenge.
                    if (!busyPresetKeys.add(presetKey)) return@PresetRow
                    scope.launch {
                        try {
                            features.createChallenge(
                                title = presetKey,
                                type = ChallengeType.MONTHLY,
                                targetSteps = 0,
                                targetGoalDays = target,
                                startDate = Dates.format(monthStart),
                                endDate = Dates.format(monthEnd)
                            )
                            presetErrorKeys -= presetKey
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            presetErrorKeys += presetKey
                        } finally {
                            busyPresetKeys -= presetKey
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
            // Clear any stale success/error when a field changes (M10).
            onValueChange = { customTitle = it; formErrorRes = null; formStatus = null },
            label = { Text(stringResource(R.string.ch_create_title)) },
            placeholder = { Text(stringResource(R.string.ch_title_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !customMonthly,
                onClick = { customMonthly = false; formErrorRes = null; formStatus = null },
                label = { Text(stringResource(R.string.ch_type_weekly)) }
            )
            FilterChip(
                selected = customMonthly,
                onClick = { customMonthly = true; formErrorRes = null; formStatus = null },
                label = { Text(stringResource(R.string.ch_type_monthly)) }
            )
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = customTarget,
            onValueChange = {
                // A3-19: only the digit ranges normaliseDigits
                // actually converts (ASCII + Arabic-Indic +
                // Extended Arabic-Indic). Char.isDigit() is true
                // for any Unicode digit — e.g. Devanagari — which
                // normaliseDigits leaves untouched, so toIntOrNull()
                // failed, the target parsed as 0, and Create always
                // hit ch_create_error.
                customTarget = it.filter { c ->
                    c in '0'..'9' || c in '٠'..'٩' || c in '۰'..'۹'
                }
                formErrorRes = null
                formStatus = null
            },
            label = {
                Text(
                    if (customMonthly) stringResource(R.string.ch_target_days_label)
                    else stringResource(R.string.ch_target_steps_label)
                )
            },
            // Hint matches the selected kind (M10): steps for weekly,
            // goal days for monthly — not a steps example under a days label.
            placeholder = {
                Text(
                    stringResource(
                        if (customMonthly) R.string.ch_target_hint_days
                        else R.string.ch_target_hint
                    )
                )
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth()
        )
        formErrorRes?.let { res ->
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (formErrorArg.isNotEmpty()) stringResource(res, formErrorArg)
                else stringResource(res),
                color = MaterialTheme.colorScheme.error
            )
        }
        Spacer(Modifier.height(12.dp))
        Button(
            enabled = !creating,
            onClick = {
                // Synchronous guard (L-18): enabled = !creating only takes
                // effect after recomposition, so a second tap in the same
                // frame ran the duplicate check below against the
                // not-yet-updated list and launched a second create.
                // creating is set synchronously further below, so the
                // second tap sees it here and returns.
                if (creating) return@Button
                // A3-D1: normalise Arabic-Indic / Extended Arabic-Indic
                // digits first — the field's filter keeps them
                // (Char.isDigit() is true for ٠-٩) but toIntOrNull()
                // only parses ASCII, so an Arabic-keyboard target parsed
                // as 0 and always hit ch_create_error. Same helper as
                // OnboardingScreen / ProfileScreen.
                val target = normaliseDigits(customTarget).toIntOrNull() ?: 0
                if (customTitle.isBlank() || target <= 0) {
                    formErrorRes = R.string.ch_create_error
                    formErrorArg = ""
                    // Clear any stale "created" success: an error and a
                    // success must never show together.
                    formStatus = null
                    return@Button
                }
                // Duplicate custom title or target (M10): same title
                // (case-insensitive) or the same kind + target in the
                // same window the new challenge would use.
                val trimmedTitle = customTitle.trim()
                val customStart = Dates.format(today)
                val duplicate = challenges.any {
                    it.title.trim().equals(trimmedTitle, ignoreCase = true) ||
                        (it.type == ChallengeType.CUSTOM.name &&
                            it.startDate == customStart &&
                            (if (customMonthly) it.targetGoalDays == target else it.targetSteps == target))
                }
                if (duplicate) {
                    formErrorRes = R.string.ch_create_duplicate
                    formErrorArg = ""
                    formStatus = null
                    return@Button
                }
                // Impossible / implausible targets (H4).
                if (customMonthly && target > daysRemainingInMonth) {
                    formErrorRes = R.string.ch_create_too_many_days_fmt
                    formErrorArg = formatNum(daysRemainingInMonth.toLong(), arabic)
                    formStatus = null
                    return@Button
                }
                if (!customMonthly && target > MAX_WEEKLY_STEPS) {
                    formErrorRes = R.string.ch_create_too_many_steps_fmt
                    formErrorArg = formatNum(MAX_WEEKLY_STEPS.toLong(), arabic)
                    formStatus = null
                    return@Button
                }
                creating = true
                scope.launch {
                    try {
                        // Custom challenges start on the CREATION day (M9):
                        // today, not the past Saturday / 1st of the month —
                        // otherwise they arrive with retroactive progress
                        // for days before they existed.
                        val id = if (customMonthly) {
                            features.createChallenge(
                                title = trimmedTitle,
                                type = ChallengeType.CUSTOM,
                                targetSteps = 0,
                                targetGoalDays = target,
                                startDate = Dates.format(today),
                                endDate = Dates.format(monthEnd)
                            )
                        } else {
                            features.createChallenge(
                                title = trimmedTitle,
                                type = ChallengeType.CUSTOM,
                                targetSteps = target,
                                targetGoalDays = 0,
                                startDate = Dates.format(today),
                                endDate = Dates.format(today.plusDays(6))
                            )
                        }
                        // The challenge exists now: clear the form and
                        // show success BEFORE the progress refresh below,
                        // so a cancelled refresh cannot leave the form
                        // dirty (the old title still showing, no
                        // success) — retrying from that state hit the
                        // duplicate-title error. The create itself
                        // already succeeded at this point.
                        customTitle = ""
                        customTarget = ""
                        formStatus = "created"
                        // The size-change refresh above will also pick the
                        // new challenge up; refresh it directly as well.
                        try {
                            features.refreshChallengeProgress(id)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // The next resume refresh will pick it up.
                        }
                    } catch (e: CancellationException) {
                        // The create may have been cancelled AFTER the DB
                        // insert landed (between insert and return): check
                        // — in a non-cancellable context, since this
                        // coroutine is cancelled — whether a challenge with
                        // this title now exists. If it does, the create
                        // effectively succeeded: clear the form and report
                        // success instead of leaving the old title in place
                        // to hit the duplicate-title error on retry. If it
                        // does not, or the check itself fails, rethrow and
                        // keep the form as-is.
                        val created = try {
                            withContext(NonCancellable) {
                                features.challengesFlow().first().any {
                                    it.title.trim().equals(trimmedTitle, ignoreCase = true)
                                }
                            }
                        } catch (_: Exception) {
                            false
                        }
                        if (created) {
                            customTitle = ""
                            customTarget = ""
                            formStatus = "created"
                        } else {
                            throw e
                        }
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
                    // Synchronous guard (L-18): enabled = !refreshing only
                    // takes effect after recomposition, so a second tap in
                    // the same frame started a second concurrent refresh
                    // loop. refreshing is set synchronously below, so the
                    // second tap sees it here and returns.
                    if (refreshing) return@OutlinedButton
                    refreshing = true
                    scope.launch {
                        // `refreshing` clears only after the week
                        // comparison finishes (in a finally, so a
                        // failure cannot leave the button stuck
                        // disabled): clearing it before the comparison
                        // let a second tap start a second concurrent
                        // refresh loop while the comparison still ran.
                        try {
                            // Per-item guard (H11): one failure does not abort
                            // the refresh of the remaining challenges.
                            var anyFailed = false
                            for (ch in joined) {
                                if (!refreshOne(ch)) anyFailed = true
                            }
                            refreshError = anyFailed
                            // The week-over-week line above is not challenge
                            // progress: refresh it too, or it stays stale
                            // after the user just walked and tapped Refresh.
                            refreshWeekComparison()
                            // Banked goal days are not challenge progress
                            // either, but the monthly gate reads them: a
                            // manual Refresh that skips them leaves the
                            // gate stale after the user just walked.
                            // The load and resume paths already do this.
                            refreshBankedGoalDays()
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
        if (!challengesLoaded) {
            // Loading until the Flow emits (M18) — never flash the empty
            // state on first paint.
            Text(stringResource(R.string.common_loading))
        } else if (joined.isEmpty()) {
            Text(stringResource(R.string.ch_no_joined))
        } else {
            // Grouped by kind with Completed / Expired labels (M8).
            val groups = listOf(
                stringResource(R.string.ch_weekly) to joined.filter { it.type == ChallengeType.WEEKLY.name },
                stringResource(R.string.ch_monthly) to joined.filter { it.type == ChallengeType.MONTHLY.name },
                stringResource(R.string.ch_group_custom) to joined.filter { it.type == ChallengeType.CUSTOM.name }
            )
            for ((groupTitle, groupChallenges) in groups) {
                if (groupChallenges.isEmpty()) continue
                Text(
                    text = groupTitle,
                    style = MaterialTheme.typography.labelLarge
                )
                Spacer(Modifier.height(8.dp))
                val sorted = groupChallenges.sortedWith(
                    compareBy<ChallengeEntity> { it.endDate < todayStr }
                        .thenBy { it.endDate }
                )
                for (ch in sorted) {
                    ChallengeCard(
                        ch = ch,
                        arabic = arabic,
                        todayStr = todayStr,
                        deleting = ch.id in deletingChallengeIds,
                        // The delete error belongs to this card (M-11):
                        // the global banner is gone, so a failed delete
                        // shows under its own challenge instead.
                        showDeleteError = ch.id in deleteErrorChallengeIds,
                        onDelete = { deleteTarget = ch },
                        onRetryDelete = { deleteChallengeNow(ch.id) }
                    )
                    Spacer(Modifier.height(8.dp))
                }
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
                // Guarded: a failed delete shows a visible error
                // instead of silently leaving the challenge in place.
                // The row dims + shows "Deleting…" until the delete
                // lands (or fails), and its Delete button disables,
                // so a second delete cannot start concurrently on
                // the same row. deleteChallengeNow is also the inline
                // Retry path (A3-D4) — same per-item error handling.
                deleteChallengeNow(target.id)
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null }
        )
    }
}

@Composable
private fun PresetRow(
    title: String,
    joined: Boolean,
    busy: Boolean = false,
    disabledReason: String? = null,
    showError: Boolean = false,
    onJoin: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, modifier = Modifier.weight(1f))
            if (joined) {
                Text(
                    text = stringResource(R.string.ch_joined),
                    color = MaterialTheme.colorScheme.primary
                )
            } else if (disabledReason != null) {
                // Impossible target (H4): explain instead of offering Join.
                Text(
                    text = disabledReason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f)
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
        // This preset's own join error (M-15): a per-preset flag, so one
        // preset's success never clears another preset's failure.
        if (showError) {
            Text(
                text = stringResource(R.string.dt2_ch_join_error),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

/**
 * Display title for a challenge. Presets are stored under a
 * language-independent key ("preset:weekly:<target>" /
 * "preset:monthly:<target>") and rendered localised here, from the
 * challenge's own target — so the title follows the current language.
 * Custom challenges keep their literal title. Presets stored before this
 * change already carry a localised title in the DB and display as stored.
 */
@Composable
private fun challengeDisplayTitle(ch: ChallengeEntity, arabic: Boolean): String {
    return when {
        ch.title.startsWith("preset:weekly:") -> stringResource(
            R.string.ch_preset_weekly_fmt,
            formatNum(ch.targetSteps.toLong(), arabic)
        )
        ch.title.startsWith("preset:monthly:") -> stringResource(
            R.string.ch_preset_monthly_fmt,
            formatNum(ch.targetGoalDays.toLong(), arabic)
        )
        else -> ch.title
    }
}

@Composable
private fun ChallengeCard(
    ch: ChallengeEntity,
    arabic: Boolean,
    todayStr: String,
    deleting: Boolean = false,
    showDeleteError: Boolean = false,
    onDelete: () -> Unit,
    // A3-D4: inline retry for a failed delete, re-attempting it without
    // Delete + confirm again. Null keeps the old text-only error.
    onRetryDelete: (() -> Unit)? = null
) {
    val isSteps = ch.targetSteps > 0
    val done = if (isSteps) ch.progressSteps else ch.goalDaysDone
    val target = if (isSteps) ch.targetSteps else ch.targetGoalDays
    // The bar is clamped to 1.0 for display, but the text below always
    // shows the real numbers, so over-achievement is never hidden (M8).
    val fraction = if (target > 0) (done.toFloat() / target).coerceIn(0f, 1f) else 0f
    val expired = ch.endDate < todayStr
    val completed = target > 0 && done >= target
    Card(modifier = Modifier.fillMaxWidth().alpha(if (deleting) 0.5f else 1f)) {
        Column(Modifier.padding(16.dp)) {
            if (deleting) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp))
                    Text(
                        text = stringResource(R.string.ch_deleting),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = challengeDisplayTitle(ch, arabic),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(onClick = onDelete, enabled = !deleting) {
                    Text(stringResource(R.string.common_delete))
                }
            }
            // Completed / Expired state (M8).
            if (completed || expired) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(
                        if (completed) R.string.ch_completed else R.string.ch_expired
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (completed) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.error
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(
                    R.string.ch_period_fmt,
                    formatDisplayDate(ch.startDate, arabic),
                    formatDisplayDate(ch.endDate, arabic)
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
            // This card's own delete error (M-11): the global banner is
            // gone, so a failed delete is shown here, on the challenge
            // that failed to delete, and nowhere else.
            if (showDeleteError) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.dt2_ch_delete_error),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f)
                    )
                    // A3-D4: inline Retry — re-attempts the delete for
                    // this challenge without going through Delete +
                    // confirm again. Reuses the existing common_retry
                    // string (both locales); disabled while a delete
                    // for this card is in flight.
                    if (onRetryDelete != null) {
                        OutlinedButton(
                            onClick = onRetryDelete,
                            enabled = !deleting
                        ) {
                            Text(stringResource(R.string.common_retry))
                        }
                    }
                }
            }
        }
    }
}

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
