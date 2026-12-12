package com.mashy.walkers.ui.screens

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.SleepEntryEntity
import com.mashy.walkers.service.HealthConnectManager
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
import com.mashy.walkers.ui.parseStrictIsoDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

/** Save timeout: same 10 s bound as WeightScreen.saveWeight — a hung
 * write surfaces an error and re-enables Save instead of spinning
 * forever. */
private const val SAVE_TIMEOUT_MS = 10_000L

/** Nights shown in the chart, including today. */
private const val CHART_NIGHTS = 7

/** Manual history window, in days back from today. */
private const val HISTORY_DAYS = 90L

/** Manual-log bounds, minutes — same bounds the Repository enforces. */
private const val MIN_SLEEP_MIN = 30
private const val MAX_SLEEP_MIN = 20 * 60

/**
 * One night's sleep, merged from both sources.
 *
 * Merge rule: for each night, a MANUAL entry wins; Health Connect
 * fills nights with no manual entry. Night date = Cairo date of
 * (bedtime − 12 h) (B1 / QA #6, Dates.nightDateOf). HC sessions are
 * read live on screen open (and on
 * manual refresh / reload token); they are never stored. A night with
 * no data at all has durationMin == null — a missing night is not a
 * 0-minute night, and the chart draws a gap for it, never a zero bar.
 */
private data class MergedNight(
    val nightDate: String,
    val bedtimeMs: Long,
    val wakeMs: Long,
    val durationMin: Int?,
    val manual: Boolean
)

/**
 * Sleep tracking (Phase 2 health feature): last night's sleep, a
 * 7-night bar chart, the sleep goal, a manual log form, and the
 * history list with delete-behind-confirm.
 *
 * Honesty rules: the last-night card and the chart show only real
 * nights — manual entries and live Health Connect sessions, merged
 * per the rule above. No sleep is ever invented: a night with no
 * data shows an honest empty state, never a 0. Loading / error+retry
 * / empty are separate states, like WeightScreen. Health Connect is
 * best-effort: when its permission is missing or the provider cannot
 * be reached, the manual entries still render.
 */
@Composable
fun SleepScreen(navController: NavController) {
    val repository = AppContainer.repository
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val profile by repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"
    val goalMin = profile?.sleepGoalMin ?: 480
    // The goal drives the chart scale; guard a corrupt 0/negative
    // profile value so the chart never divides by zero.
    val safeGoalMin = goalMin.coerceAtLeast(60)

    var todayDate by remember { mutableStateOf(Dates.todayLocalDate()) }
    var entries by remember { mutableStateOf<List<SleepEntryEntity>>(emptyList()) }
    var hcSessions by remember { mutableStateOf<List<HealthConnectManager.SleepSession>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf(false) }
    var reloadToken by remember { mutableIntStateOf(0) }
    // Health Connect probe state: null = not probed yet.
    var hcProbe by remember { mutableStateOf<HealthConnectManager.PermissionProbe?>(null) }
    // B1: a failed HC sleep read is an error state, not "no sleep".
    var hcReadError by remember { mutableStateOf(false) }
    var deleteEntry by remember { mutableStateOf<SleepEntryEntity?>(null) }
    // Per-row delete state (WeightScreen shape): a SET of ids, so a
    // second failed delete never overwrites the first row's error.
    val deleteErrorIds = remember { mutableStateOf(setOf<Long>()) }
    val deletingIds = remember { mutableStateOf(setOf<Long>()) }

    // Goal editing (4..12 h), same shape as WaterScreen's goal Save:
    // busy guard, success/error lines, field seeded from the profile.
    var goalText by rememberSaveable { mutableStateOf("") }
    var goalSeeded by remember { mutableStateOf(false) }
    var goalBusy by remember { mutableStateOf(false) }
    var goalError by remember { mutableStateOf(false) }
    var goalStatus by remember { mutableStateOf<String?>(null) }

    // Manual log form state. Plain remember for the in-flight flag
    // (transient); rememberSaveable for the fields / error / status
    // (survive rotation). Bedtime defaults to last night, 23:00–07:00.
    var bedDate by rememberSaveable {
        mutableStateOf(Dates.format(Dates.todayLocalDate().minusDays(1)))
    }
    var bedTime by rememberSaveable { mutableStateOf("23:00") }
    var wakeTime by rememberSaveable { mutableStateOf("07:00") }
    var logError by rememberSaveable { mutableStateOf(false) }
    var logStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var logging by remember { mutableStateOf(false) }

    // Health Connect permission sheet: the Sleep screen requests the
    // sleep permission itself (it is not part of the steps linking
    // flow). A grant reloads the screen so the sessions appear; a
    // denial keeps the manual-only view.
    val hcPermissionLauncher = rememberLauncherForActivityResult(
        HealthConnectManager.permissionContract()
    ) { granted ->
        if (HealthConnectManager.hasSleepPermission(granted)) {
            reloadToken++
        } else {
            hcProbe = HealthConnectManager.PermissionProbe.NotGranted
        }
    }

    // Refresh on return: a screen left open across midnight must switch
    // to the new day, not yesterday's (WaterScreen's pattern).
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val resumedDate = Dates.todayLocalDate()
        if (resumedDate != todayDate) {
            todayDate = resumedDate
            reloadToken++
        }
    }

    // Seed the goal field once, when the profile first arrives — a
    // later profile emission (e.g. after a save) must not overwrite
    // text the user is typing.
    LaunchedEffect(profile) {
        if (!goalSeeded && profile != null) {
            goalText = formatGoalHours(profile!!.sleepGoalMin)
            goalSeeded = true
        }
    }

    LaunchedEffect(reloadToken) {
        try {
            val today = Dates.todayLocalDate()
            val from = Dates.format(today.minusDays(HISTORY_DAYS - 1))
            entries = repository.sleepEntriesInRange(from, Dates.format(today))
            loaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            loadError = true
        }
        // Health Connect is best-effort: a failure here never blocks
        // the manual entries above, and a missing permission never
        // launches anything on its own — the user taps the connect
        // button to grant it.
        try {
            val probe = HealthConnectManager.sleepPermissionProbe(context)
            hcProbe = probe
            if (probe == HealthConnectManager.PermissionProbe.Granted) {
                val today = Dates.todayLocalDate()
                val from = today.minusDays((CHART_NIGHTS - 1).toLong())
                    .atStartOfDay(Dates.CAIRO).toInstant()
                when (val result = HealthConnectManager.readSleepSessions(context, from, Instant.now())) {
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

    // Merged nights, oldest first: manual wins per night, Health
    // Connect fills the gaps. Several HC sessions in one night (a nap
    // plus the night's sleep) collapse to the longest one — the night
    // shows one sleep, not a sum of fragments.
    val mergedNights: List<MergedNight> = remember(entries, hcSessions, todayDate) {
        val nights = (CHART_NIGHTS - 1 downTo 0).map { todayDate.minusDays(it.toLong()) }
        // Newest log wins if a night somehow holds two manual rows
        // (v13→v14 recompute); the repository already dedupes, this
        // keeps the merge correct regardless of entry order.
        val manualByNight = entries
            .groupBy { it.nightDate }
            .mapValues { (_, list) -> list.maxWithOrNull(compareBy({ it.time }, { it.id }))!! }
        val hcByNight = hcSessions
            .groupBy { Dates.nightDateOf(it.bedtimeMs) }
            .mapValues { (_, list) -> list.maxByOrNull { it.durationMin }!! }
        nights.map { night ->
            val dateStr = Dates.format(night)
            val manual = manualByNight[dateStr]
            if (manual != null) {
                MergedNight(
                    nightDate = dateStr,
                    bedtimeMs = manual.bedtimeMs,
                    wakeMs = manual.wakeMs,
                    durationMin = ((manual.wakeMs - manual.bedtimeMs) / 60_000L)
                        .toInt().coerceAtLeast(0),
                    manual = true
                )
            } else {
                val hc = hcByNight[dateStr]
                if (hc != null) {
                    MergedNight(
                        nightDate = dateStr,
                        bedtimeMs = hc.bedtimeMs,
                        wakeMs = hc.wakeMs,
                        durationMin = hc.durationMin,
                        manual = false
                    )
                } else {
                    MergedNight(
                        nightDate = dateStr,
                        bedtimeMs = 0L,
                        wakeMs = 0L,
                        durationMin = null,
                        manual = false
                    )
                }
            }
        }
    }
    // Last night = the most recent night in the window that has data.
    val lastNight = mergedNights.lastOrNull { it.durationMin != null }

    fun deleteEntryNow(entry: SleepEntryEntity) {
        // Synchronous guard: the contains check + add run BEFORE the
        // launch, so a same-frame second tap returns without launching
        // a second delete for the same entry.
        if (entry.id in deletingIds.value) return
        deletingIds.value += entry.id
        scope.launch {
            try {
                repository.deleteSleepEntry(entry.id)
                entries = entries.filterNot { it.id == entry.id }
                deleteErrorIds.value -= entry.id
                // The chart and last-night card merge from entries, so
                // a delete refreshes them too.
                reloadToken++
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
        // Arabic-Indic digits normalised, Arabic decimal separator
        // converted to "." — toDoubleOrNull() understands neither.
        val normalised = normaliseDigits(goalText).replace('٫', '.')
        val hours = normalised.toDoubleOrNull()
        if (hours == null || hours < 4.0 || hours > 12.0) {
            goalError = true
            return
        }
        // Repository clamps 240..720 min too; the clamp here keeps the
        // saved value exactly what the field showed.
        val minutes = (hours * 60).roundToInt().coerceIn(240, 720)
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

    fun saveSleep() {
        // Busy guard against double-tap, set synchronously on tap.
        if (logging) return
        val bedLocalDate = parseStrictIsoDate(bedDate)
        if (bedLocalDate == null) {
            logError = true
            return
        }
        val bedMinutes = Dates.minutesOf(bedTime)
        val wakeMinutes = Dates.minutesOf(wakeTime)
        // Wake is the next morning when it is not later than bedtime
        // on the same day (23:00 → 07:00). A sleep longer than 20 h
        // cannot be expressed this way, and is rejected below anyway.
        val wakeLocalDate = if (wakeMinutes <= bedMinutes) {
            bedLocalDate.plusDays(1)
        } else {
            bedLocalDate
        }
        val bedtimeMs = bedLocalDate.atTime(bedMinutes / 60, bedMinutes % 60)
            .atZone(Dates.CAIRO).toInstant().toEpochMilli()
        val wakeMs = wakeLocalDate.atTime(wakeMinutes / 60, wakeMinutes % 60)
            .atZone(Dates.CAIRO).toInstant().toEpochMilli()
        val durationMin = ((wakeMs - bedtimeMs) / 60_000L).toInt()
        if (wakeMs <= bedtimeMs || durationMin !in MIN_SLEEP_MIN..MAX_SLEEP_MIN) {
            // Invalid input shows the error and never saves.
            logError = true
            return
        }
        logError = false
        logStatus = null
        logging = true
        scope.launch {
            try {
                val saved = withTimeoutOrNull(SAVE_TIMEOUT_MS) {
                    repository.logSleepEntry(bedtimeMs, wakeMs)
                }
                if (saved == null) {
                    // Timed out: the write may or may not have landed,
                    // so say only that the save failed and let the user
                    // retry — never claim success on a timeout.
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MashyScreenSidePadding),
        verticalArrangement = Arrangement.spacedBy(MashySectionGap)
    ) {
        // Header with back — same pattern as HistoryScreen/WeightScreen.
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
                text = stringResource(R.string.slp_title),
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
                ErrorText(stringResource(R.string.slp_load_error))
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
                // ---- last night ------------------------------------
                MashyCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.slp_last_night),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    if (lastNight == null) {
                        Text(
                            text = stringResource(R.string.slp_no_sleep),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.slp_no_sleep_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        val durationMin = lastNight.durationMin!!
                        Text(
                            text = formatSleepDuration(durationMin, arabic),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.slp_bedtime),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = formatDisplayTime(
                                    Dates.timeOfDay(lastNight.bedtimeMs), arabic
                                ),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.slp_wake),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = formatDisplayTime(
                                    Dates.timeOfDay(lastNight.wakeMs), arabic
                                ),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = when {
                                durationMin >= safeGoalMin ->
                                    stringResource(R.string.slp_goal_reached)
                                else -> stringResource(
                                    R.string.slp_remaining_fmt,
                                    formatSleepDuration(safeGoalMin - durationMin, arabic)
                                )
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(
                                R.string.slp_of_goal_fmt,
                                formatSleepDuration(durationMin, arabic),
                                formatSleepDuration(safeGoalMin, arabic)
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(
                                if (lastNight.manual) R.string.slp_source_manual
                                else R.string.slp_source_hc
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                // ---- Health Connect --------------------------------
                // Shown only when sleep reading is not working: not
                // granted (offer the connect button) or the provider
                // cannot be reached. When granted, the sessions simply
                // appear in the card and chart above, labelled by
                // source — no extra card is needed.
                if (hcReadError) {
                    // B1: the HC read failed — say so (error text may
                    // wrap) and offer retry; manual entries above and
                    // below still render. Never a fake empty state.
                    MashyCard(modifier = Modifier.fillMaxWidth()) {
                        ErrorText(stringResource(R.string.slp_hc_read_error))
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { hcReadError = false; reloadToken++ }) {
                            Text(
                                stringResource(R.string.common_retry),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                when (hcProbe) {
                    HealthConnectManager.PermissionProbe.NotGranted -> {
                        // D11 (decided silent 2026-12-08): no "denied"
                        // state is shown at all — only the connect
                        // button remains, same as the steps flow.
                        MashyCard(modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = {
                                    hcPermissionLauncher.launch(
                                        HealthConnectManager.sleepPermissions()
                                    )
                                },
                                modifier = Modifier.fillMaxWidth().height(56.dp)
                            ) {
                                Text(
                                    stringResource(R.string.slp_hc_connect),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    HealthConnectManager.PermissionProbe.ProviderBroken -> {
                        MashyCard(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = stringResource(R.string.slp_hc_unavailable),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    else -> { /* Granted, or still probing: no card. */ }
                }
                // ---- 7-night chart ---------------------------------
                SectionTitle(
                    text = stringResource(R.string.slp_chart_title),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = stringResource(
                        R.string.slp_goal_fmt,
                        formatSleepDuration(safeGoalMin, arabic)
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                if (mergedNights.none { it.durationMin != null }) {
                    Text(
                        text = stringResource(R.string.slp_no_sleep),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    SleepChart(
                        nights = mergedNights,
                        goalMin = safeGoalMin,
                        arabic = arabic
                    )
                }
                // ---- sleep goal ------------------------------------
                MashyCard(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = goalText,
                        onValueChange = {
                            goalText = it.filter { c ->
                                isNormalisableDigit(c) || c == '.' || c == '٫'
                            }
                            goalError = false
                            goalStatus = null
                        },
                        label = {
                            Text(
                                stringResource(R.string.slp_goal),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        placeholder = {
                            Text(
                                stringResource(R.string.slp_goal_hint),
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
                        onClick = { saveGoal() },
                        enabled = !goalBusy,
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) {
                        if (goalBusy) {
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
                    if (goalError) {
                        Spacer(Modifier.height(4.dp))
                        ErrorText(stringResource(R.string.slp_goal_error))
                    }
                    if (goalStatus == "saved") {
                        Spacer(Modifier.height(4.dp))
                        SuccessText(stringResource(R.string.slp_goal_saved))
                    }
                    if (goalStatus == "error") {
                        Spacer(Modifier.height(4.dp))
                        ErrorText(stringResource(R.string.dt2_prof_save_error))
                    }
                }
                // ---- manual log form -------------------------------
                SectionTitle(
                    text = stringResource(R.string.slp_log_sleep),
                    modifier = Modifier.fillMaxWidth()
                )
                MashyCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.slp_bedtime_date),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = { showDatePicker(context, bedDate) { bedDate = it } },
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) {
                        Text(
                            text = formatDisplayDate(bedDate, arabic),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.slp_bedtime_time),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = { showTimePicker(context, bedTime) { bedTime = it } },
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) {
                        Text(
                            text = formatDisplayTime(bedTime, arabic),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = stringResource(R.string.slp_wake_time),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = { showTimePicker(context, wakeTime) { wakeTime = it } },
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) {
                        Text(
                            text = formatDisplayTime(wakeTime, arabic),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    // The wake time is the next morning whenever it is
                    // not later than bedtime — say so, so 23:00 → 07:00
                    // is never misread as a 16-hour backwards sleep.
                    if (Dates.minutesOf(wakeTime) <= Dates.minutesOf(bedTime)) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.slp_wake_next_day),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Button(
                        enabled = !logging,
                        onClick = { saveSleep() },
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) {
                        if (logging) {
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
                    if (logError) {
                        Spacer(Modifier.height(4.dp))
                        ErrorText(stringResource(R.string.slp_sleep_error))
                    }
                    if (logStatus == "saved") {
                        Spacer(Modifier.height(4.dp))
                        SuccessText(stringResource(R.string.slp_saved))
                    }
                    if (logStatus == "error") {
                        Spacer(Modifier.height(4.dp))
                        ErrorText(stringResource(R.string.dt2_prof_save_error))
                    }
                }
                // ---- history ---------------------------------------
                SectionTitle(
                    text = stringResource(R.string.slp_history),
                    modifier = Modifier.fillMaxWidth()
                )
                if (entries.isEmpty()) {
                    Text(
                        text = stringResource(R.string.slp_no_history),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    entries.sortedByDescending { it.bedtimeMs }.forEach { entry ->
                        SleepHistoryRow(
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
            title = stringResource(R.string.slp_delete_title),
            message = stringResource(R.string.slp_delete_msg),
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
private fun SleepHistoryRow(
    entry: SleepEntryEntity,
    arabic: Boolean,
    isDeleting: Boolean = false,
    deleteError: Boolean = false,
    onDelete: () -> Unit,
    onRetryDelete: () -> Unit = {}
) {
    // Deliberate list-row card — 20dp corners, soft 1dp elevation,
    // 16dp padding, like WeightScreen's history rows: a long history
    // list stays compact, while content cards keep the shared system.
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
                    text = formatDisplayDate(entry.nightDate, arabic),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = formatSleepDuration(
                        ((entry.wakeMs - entry.bedtimeMs) / 60_000L).toInt().coerceAtLeast(0),
                        arabic
                    ),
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
            Spacer(Modifier.height(4.dp))
            Text(
                text = formatDisplayTime(Dates.timeOfDay(entry.bedtimeMs), arabic) +
                    " – " + formatDisplayTime(Dates.timeOfDay(entry.wakeMs), arabic),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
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
 * Bar chart of the last 7 nights, adapted from WeightScreen's
 * WeightChart: pill-rounded bars, each night's duration drawn above
 * its bar, day numbers centred under their bar. Two sleep-specific
 * differences: the bars scale 0..max(goal, longest night) with a goal
 * line across the chart, and a night with no data draws NO bar at
 * all — a gap, never a zero bar, because a missing night is not a
 * 0-minute night.
 */
@Composable
private fun SleepChart(nights: List<MergedNight>, goalMin: Int, arabic: Boolean) {
    if (nights.isEmpty()) return
    val values = nights.map { it.durationMin }
    if (values.none { it != null }) return
    val maxValue = maxOf(goalMin, values.filterNotNull().maxOrNull() ?: goalMin)
    val barColor = MaterialTheme.colorScheme.primary
    val goalColor = MaterialTheme.colorScheme.tertiary
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val labelColorInt = labelColor.toArgb()
    Column {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp)
        ) {
            // Bars use only the bottom 88% of the canvas: the top 12% is
            // headroom so a value label always sits ABOVE its bar.
            val plotH = size.height * 0.88f
            val slotW = size.width / values.size
            val barWidth = slotW * 0.6f
            val gap = slotW * 0.4f
            fun fraction(minutes: Int): Float = minutes.toFloat() / maxValue
            // Goal line across the chart, at the goal's height.
            val goalY = size.height - plotH * fraction(goalMin)
            drawLine(
                color = goalColor,
                start = Offset(0f, goalY),
                end = Offset(size.width, goalY),
                strokeWidth = 2f
            )
            values.forEachIndexed { index, minutes ->
                // No data for this night: no bar, a gap.
                if (minutes != null) {
                    val h = plotH * fraction(minutes)
                    val x = index * slotW + gap / 2f
                    // Defect 8: pill-rounded bars, like Samsung Health's
                    // weekly chart — same values, same scale.
                    drawRoundRect(
                        color = barColor,
                        topLeft = Offset(x, size.height - h),
                        size = Size(barWidth, h),
                        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                    )
                }
            }
            // Baseline axis.
            drawLine(
                color = labelColor,
                start = Offset(0f, size.height - 1f),
                end = Offset(size.width, size.height - 1f),
                strokeWidth = 2f
            )
            // Value labels above the bars.
            val paint = android.graphics.Paint().apply {
                color = labelColorInt
                textSize = 11.sp.toPx()
                textAlign = android.graphics.Paint.Align.CENTER
            }
            values.forEachIndexed { index, minutes ->
                if (minutes != null) {
                    val h = plotH * fraction(minutes)
                    val x = index * slotW + gap / 2f + barWidth / 2f
                    val y = (size.height - h - 8f).coerceAtLeast(paint.textSize)
                    val label = formatSleepDuration(minutes, arabic)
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
        // One label slot per night, each the same width as a bar slot
        // and centred under its bar. Day numbers, like the WeightChart
        // month view.
        Row(modifier = Modifier.fillMaxWidth()) {
            nights.forEach { night ->
                Text(
                    text = parseStrictIsoDate(night.nightDate)?.dayOfMonth
                        ?.let { formatNum(it, arabic) } ?: night.nightDate,
                    style = MaterialTheme.typography.bodySmall,
                    color = labelColor,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/** Sleep duration as "7h 20m" ("7h" when the minutes are 0), locale digits in AR. */
private fun formatSleepDuration(totalMin: Int, arabic: Boolean): String {
    val h = totalMin / 60
    val m = totalMin % 60
    val hText = formatNum(h, arabic)
    return if (m == 0) {
        if (arabic) "$hText س" else "$hText h"
    } else {
        val mText = formatNum(m, arabic)
        if (arabic) "$hText س $mText د" else "$hText h $mText m"
    }
}

/** Goal minutes as the hours the user types, e.g. 480 → "8", 450 → "7.5". */
private fun formatGoalHours(goalMin: Int): String {
    return if (goalMin % 60 == 0) {
        (goalMin / 60).toString()
    } else {
        "%.1f".format(Locale.US, goalMin / 60.0)
    }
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

// ND-1 (round 18): both pickers emit machine-readable ISO values
// (yyyy-MM-dd / HH:mm) that Dates.parse / Dates.minutesOf read as
// ASCII-only, so the digits must be locale-independent: Locale.US in
// both .format calls, like formatNum/formatKm already do. Without it
// an Arabic-default-locale device emits Arabic-Indic digits
// ("٢٠٢٦-١٢-٠١" / "١٨:٠٠"), misread as past / immediately expired.
// Same helpers as BuddyScreen's — private copies, because those are
// private to BuddyScreen.
private fun showDatePicker(context: Context, current: String, onPicked: (String) -> Unit) {
    val parts = current.split("-")
    val y = parts.getOrNull(0)?.toIntOrNull() ?: Calendar.getInstance().get(Calendar.YEAR)
    val m = (parts.getOrNull(1)?.toIntOrNull() ?: 1) - 1
    val d = parts.getOrNull(2)?.toIntOrNull() ?: 1
    DatePickerDialog(context, { _, year, month, day ->
        onPicked("%04d-%02d-%02d".format(Locale.US, year, month + 1, day))
    }, y, m, d).show()
}

private fun showTimePicker(context: Context, current: String, onPicked: (String) -> Unit) {
    val parts = current.split(":")
    val h = parts.getOrNull(0)?.toIntOrNull() ?: 18
    val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
    TimePickerDialog(context, { _, hour, minute ->
        onPicked("%02d:%02d".format(Locale.US, hour, minute))
    }, h, m, true).show()
}
