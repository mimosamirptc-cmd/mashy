package com.mashy.walkers.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.Levels
import com.mashy.walkers.data.StepSource
import com.mashy.walkers.data.TrustedContactEntity
import com.mashy.walkers.data.WalkEntity
import com.mashy.walkers.service.HealthConnectManager
import com.mashy.walkers.service.HealthConnectManager.SyncResult
import com.mashy.walkers.ui.ConfirmSheet
import com.mashy.walkers.ui.formatKcal
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.navigation.Routes
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val HISTORY_PAGE = 20

/**
 * Profile, in this order: header (level + progress from lifetime km),
 * badges grid, walk history (paginated, delete with confirm sheet),
 * settings (language, goal presets + slider, weight), Step source,
 * trusted contacts (+ SOS drill), notification preferences, block list,
 * backup (export / import / undo), clear test walks, app version.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileScreen(navController: NavController) {
    val context = LocalContext.current
    val repository = AppContainer.repository
    val features = AppContainer.features
    val scope = rememberCoroutineScope()

    val profile by repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"
    val contacts by features.contactsFlow().collectAsState(initial = emptyList())
    val walkers by features.walkersFlow().collectAsState(initial = emptyList())

    // ---- lifetime stats (loaded once, reloaded after a walk is deleted) -------
    var lifetimeKm by remember { mutableStateOf(0.0) }
    var totalWalks by remember { mutableIntStateOf(0) }
    var streakNow by remember { mutableIntStateOf(0) }
    var streakLongest by remember { mutableIntStateOf(0) }
    var statsLoaded by remember { mutableStateOf(false) }
    var statsVersion by remember { mutableIntStateOf(0) }

    LaunchedEffect(statsVersion) {
        val rows = repository.daysInRange("2000-01-01", Dates.today())
        lifetimeKm = rows.sumOf { it.steps } * Constants.KM_PER_STEP
        totalWalks = repository.walksPage(10_000, 0).size
        val streak = repository.computeStreak()
        streakNow = streak.currentStreak
        streakLongest = streak.longestStreak
        statsLoaded = true
    }

    // ---- walk history (paginated) ---------------------------------------------
    var history by remember { mutableStateOf<List<WalkEntity>>(emptyList()) }
    var historyOffset by remember { mutableIntStateOf(0) }
    var historyHasMore by remember { mutableStateOf(true) }
    var historyLoading by remember { mutableStateOf(false) }
    var deleteWalk by remember { mutableStateOf<WalkEntity?>(null) }
    var historyStatus by remember { mutableStateOf<Int?>(null) }
    var historyLoadError by remember { mutableStateOf(false) }

    fun loadHistory(reset: Boolean) {
        scope.launch {
            historyLoading = true
            try {
                val offset = if (reset) 0 else historyOffset
                val page = repository.walksPage(HISTORY_PAGE, offset)
                history = if (reset) page else history + page
                historyOffset = offset + page.size
                historyHasMore = page.size == HISTORY_PAGE
                historyLoadError = false
            } catch (e: Exception) {
                historyLoadError = true
            } finally {
                historyLoading = false
            }
        }
    }

    LaunchedEffect(Unit) { loadHistory(reset = true) }

    // ---- settings state ---------------------------------------------------------
    var goalState by remember { mutableIntStateOf(Constants.DEFAULT_GOAL) }
    var goalSlider by remember { mutableFloatStateOf(Constants.DEFAULT_GOAL.toFloat()) }
    var weightText by remember { mutableStateOf("") }
    var settingsSeeded by remember { mutableStateOf(false) }
    var settingsStatus by remember { mutableStateOf<String?>(null) }
    var weightError by remember { mutableStateOf(false) }
    val currentProfile = profile
    if (currentProfile != null && !settingsSeeded) {
        settingsSeeded = true
        goalState = currentProfile.goal
        goalSlider = currentProfile.goal.toFloat()
        weightText = currentProfile.weightKg.toString()
    }

    fun saveGoal(newGoal: Int) {
        goalState = newGoal
        goalSlider = newGoal.toFloat()
        scope.launch {
            try {
                val p = repository.getProfile()
                repository.updateProfile(p.copy(goal = newGoal))
                settingsStatus = "saved"
            } catch (e: Exception) {
                settingsStatus = "error"
            }
        }
    }

    // ---- step source -------------------------------------------------------------
    var selectedApp by remember { mutableStateOf<String?>(null) }
    var syncBusy by remember { mutableStateOf(false) }
    var syncStatus by remember { mutableStateOf<String?>(null) }
    // App key of the last link attempt, so error states can offer a retry.
    var lastAttemptKey by remember { mutableStateOf<String?>(null) }
    val healthApps = listOf(
        R.string.prof_app_samsung to "Samsung Health",
        R.string.prof_app_google_fit to "Google Fit",
        R.string.prof_app_health_connect to "Health Connect",
        R.string.prof_app_other to "Other"
    )

    // Runs after the Steps permission is granted: record the source, then
    // import today's total and report exactly what happened.
    suspend fun finishConnect(appKey: String) {
        syncBusy = true
        try {
            repository.setStepSource(StepSource.HEALTH, appKey)
            syncStatus = when (val result = HealthConnectManager.syncTodayDetailed(context, appKey)) {
                is SyncResult.Added -> "added:${result.steps}"
                SyncResult.NoNewSteps -> "none"
                SyncResult.Unavailable -> "hc_unavailable"
                SyncResult.NoPermission -> "denied"
                SyncResult.Failed -> "failed"
            }
        } catch (_: Exception) {
            syncStatus = "failed"
        } finally {
            syncBusy = false
        }
    }

    // Health Connect permission sheet. This is what the old code never did:
    // it called syncToday() directly, which silently returns 0 without the
    // permission — so every Connect tap looked dead.
    val healthPermissionLauncher = rememberLauncherForActivityResult(
        HealthConnectManager.permissionContract()
    ) { granted ->
        val attemptKey = lastAttemptKey
        if (attemptKey == null) {
            syncBusy = false
            return@rememberLauncherForActivityResult
        }
        if (HealthConnectManager.hasStepsPermission(granted)) {
            scope.launch { finishConnect(attemptKey) }
        } else {
            syncBusy = false
            syncStatus = "denied"
        }
    }

    fun connectApp(appKey: String) {
        // Google Fit has no linkable API any more: Google closed Fit to new
        // sign-ups in 2024 and discontinued its APIs. Say so plainly instead
        // of running a Health Connect sync and labelling it "Google Fit".
        if (appKey == "Google Fit") {
            lastAttemptKey = null
            syncStatus = "fit_unavailable"
            return
        }
        lastAttemptKey = appKey
        syncBusy = true
        scope.launch {
            var handedOff = false
            try {
                if (!HealthConnectManager.isAvailable(context)) {
                    syncStatus = "hc_unavailable"
                    return@launch
                }
                if (HealthConnectManager.hasStepsPermission(context)) {
                    finishConnect(appKey)
                    return@launch
                }
                // No permission yet: ask the user through Health Connect.
                // The launcher callback above finishes the link.
                healthPermissionLauncher.launch(HealthConnectManager.requiredPermissions())
                handedOff = true
            } catch (_: Exception) {
                syncStatus = "failed"
            } finally {
                // finishConnect manages syncBusy itself; the launcher callback
                // resolves it after the user answers the permission sheet.
                if (!handedOff) syncBusy = false
            }
        }
    }

    fun syncNow() {
        val app = profile?.healthApp ?: selectedApp ?: "Health Connect"
        syncBusy = true
        scope.launch {
            try {
                // A previously linked source can lose its permission (revoked
                // in Health Connect). Report that instead of "no new steps".
                if (!HealthConnectManager.hasStepsPermission(context)) {
                    lastAttemptKey = app
                    syncStatus = "denied"
                    return@launch
                }
                syncStatus = when (val result = HealthConnectManager.syncTodayDetailed(context, app)) {
                    is SyncResult.Added -> "added:${result.steps}"
                    SyncResult.NoNewSteps -> "none"
                    SyncResult.Unavailable -> "hc_unavailable"
                    SyncResult.NoPermission -> "denied"
                    SyncResult.Failed -> "failed"
                }
            } catch (_: Exception) {
                syncStatus = "failed"
            } finally {
                syncBusy = false
            }
        }
    }

    // ---- trusted contacts --------------------------------------------------------
    var contactName by remember { mutableStateOf("") }
    var contactPhone by remember { mutableStateOf("") }
    var contactBusy by remember { mutableStateOf(false) }
    var contactStatus by remember { mutableStateOf<String?>(null) }
    var deleteContact by remember { mutableStateOf<TrustedContactEntity?>(null) }
    var contactDeleteError by remember { mutableStateOf(false) }
    var drillStatus by remember { mutableStateOf<String?>(null) }

    // ---- blocked walkers -----------------------------------------------------------
    var blockedIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var blockError by remember { mutableStateOf(false) }
    var unblockNotice by remember { mutableStateOf("") }
    var notifError by remember { mutableStateOf(false) }
    LaunchedEffect(walkers) {
        blockedIds = walkers.filter { features.isBlocked(it.id) }.map { it.id }
    }

    // ---- backup ----------------------------------------------------------------------
    var backupBusy by remember { mutableStateOf(false) }
    var backupStatus by remember { mutableStateOf<String?>(null) }
    var pendingImport by remember { mutableStateOf<String?>(null) }
    var importBusy by remember { mutableStateOf(false) }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val text = context.contentResolver.openInputStream(uri)
                    ?.bufferedReader()?.readText()
                if (text.isNullOrBlank()) {
                    backupStatus = "import_error"
                } else {
                    pendingImport = text
                }
            } catch (_: Exception) {
                backupStatus = "import_error"
            }
        }
    }

    // ---- clear test walks --------------------------------------------------------------
    var clearArmed by remember { mutableStateOf(false) }
    var clearBusy by remember { mutableStateOf(false) }
    var clearStatus by remember { mutableStateOf<String?>(null) }

    val level = Levels.levelFor(lifetimeKm)
    val nextLevel = Levels.nextLevelFor(lifetimeKm)
    val levelFraction = if (nextLevel.thresholdKm > level.thresholdKm) {
        ((lifetimeKm - level.thresholdKm) /
            (nextLevel.thresholdKm - level.thresholdKm)).toFloat().coerceIn(0f, 1f)
    } else 0f
    val earnedBadges = if (statsLoaded) {
        Levels.badgesFor(lifetimeKm, streakLongest, streakNow, totalWalks)
    } else emptyList()
    val earnedIds = earnedBadges.map { it.id }.toSet()
    val allBadges = Levels.allFixedBadges()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(
            text = stringResource(R.string.prof_title),
            style = MaterialTheme.typography.headlineMedium
        )
        Spacer(Modifier.height(16.dp))

        // ---- header ------------------------------------------------------------------
        val p = profile
        if (p == null) {
            Text(stringResource(R.string.common_loading))
        } else {
            Text(p.name, style = MaterialTheme.typography.titleLarge)
            Text(p.city, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(
                    R.string.prof_level_fmt,
                    level.index + 1,
                    level.name
                )
            )
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { levelFraction },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(
                    R.string.prof_level_progress_fmt,
                    formatKm(lifetimeKm, arabic),
                    formatKm(nextLevel.thresholdKm, arabic),
                    nextLevel.name
                ),
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                text = stringResource(
                    R.string.prof_total_km_fmt,
                    formatKm(lifetimeKm, arabic)
                ) + " · " + stringResource(R.string.prof_total_walks_fmt, totalWalks) +
                    " · " + stringResource(R.string.prof_streak_fmt, streakNow),
                style = MaterialTheme.typography.bodySmall
            )
        }

        // ---- badges ------------------------------------------------------------------
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.prof_badges),
            style = MaterialTheme.typography.titleMedium
        )
        Text(
            stringResource(
                R.string.prof_badges_earned_fmt,
                earnedIds.size,
                allBadges.size
            ),
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(8.dp))
        for (row in allBadges.chunked(3)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                for (badge in row) {
                    val earned = badge.id in earnedIds
                    Card(
                        modifier = Modifier
                            .weight(1f)
                            .padding(vertical = 4.dp)
                    ) {
                        Column(Modifier.padding(8.dp)) {
                            Text(
                                badge.name,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (earned) MaterialTheme.colorScheme.onSurface
                                else Color.Gray
                            )
                            Text(
                                if (earned) badge.description
                                else stringResource(R.string.prof_locked),
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.Gray
                            )
                        }
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }

        // ---- walk history -------------------------------------------------------------
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.prof_history),
            style = MaterialTheme.typography.titleMedium
        )
        historyStatus?.let {
            Spacer(Modifier.height(4.dp))
            Text(stringResource(it))
        }
        if (historyLoadError) {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.dt2_his_load_error),
                color = MaterialTheme.colorScheme.error
            )
        }
        Spacer(Modifier.height(8.dp))
        if (history.isEmpty() && !historyLoading) {
            Text(stringResource(R.string.prof_no_walks))
        }
        for (walk in history) {
            HistoryRow(
                walk = walk,
                arabic = arabic,
                weightKg = profile?.weightKg ?: Constants.DEFAULT_WEIGHT_KG,
                onDelete = { deleteWalk = walk }
            )
            Spacer(Modifier.height(8.dp))
        }
        if (historyHasMore) {
            OutlinedButton(
                enabled = !historyLoading,
                onClick = { loadHistory(reset = false) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.common_load_more))
            }
        }
        // Full History and Report screens exist but had no entry point
        // anywhere in the app — these buttons open them.
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { navController.navigate(Routes.HISTORY) },
                modifier = Modifier.weight(1f)
            ) {
                Text(stringResource(R.string.prof_view_history))
            }
            OutlinedButton(
                onClick = { navController.navigate(Routes.report("week")) },
                modifier = Modifier.weight(1f)
            ) {
                Text(stringResource(R.string.prof_view_reports))
            }
        }

        // ---- settings -------------------------------------------------------------------
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.prof_settings),
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.prof_language), style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = profile?.language == "en",
                onClick = {
                    scope.launch {
                        try {
                            repository.updateProfile(repository.getProfile().copy(language = "en"))
                            settingsStatus = "saved"
                        } catch (e: Exception) {
                            settingsStatus = "error"
                        }
                    }
                },
                label = { Text(stringResource(R.string.ob_lang_en)) }
            )
            FilterChip(
                selected = profile?.language == "ar",
                onClick = {
                    scope.launch {
                        try {
                            repository.updateProfile(repository.getProfile().copy(language = "ar"))
                            settingsStatus = "saved"
                        } catch (e: Exception) {
                            settingsStatus = "error"
                        }
                    }
                },
                label = { Text(stringResource(R.string.ob_lang_ar)) }
            )
        }
        Text(
            stringResource(R.string.prof_lang_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.prof_goal) + ": " +
                formatNum(goalState.toLong(), arabic),
            style = MaterialTheme.typography.labelLarge
        )
        // Goal presets wrap like the Onboarding chips (FlowRow):
        // five chips in one Row overflowed on narrow screens.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (preset in Constants.GOAL_PRESETS) {
                FilterChip(
                    selected = goalState == preset,
                    onClick = { saveGoal(preset) },
                    label = { Text(formatNum(preset.toLong(), arabic)) }
                )
            }
        }
        Slider(
            value = goalSlider,
            onValueChange = {
                goalSlider = it
                goalState = (it / 1000).toInt() * 1000
            },
            onValueChangeFinished = { saveGoal(goalState) },
            valueRange = 3000f..20000f,
            steps = 16,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = weightText,
            onValueChange = {
                weightText = it.filter { c -> c.isDigit() }
                weightError = false
            },
            label = { Text(stringResource(R.string.prof_weight)) },
            placeholder = { Text(stringResource(R.string.prof_weight_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = {
                val weight = weightText.toIntOrNull()
                if (weight != null && weight in 30..300) {
                    scope.launch {
                        try {
                            repository.updateProfile(
                                repository.getProfile().copy(weightKg = weight)
                            )
                            settingsStatus = "saved"
                            weightError = false
                        } catch (e: Exception) {
                            settingsStatus = "error"
                        }
                    }
                } else {
                    // Was a silent dead tap: invalid weight did nothing.
                    weightError = true
                }
            }
        ) {
            Text(stringResource(R.string.common_save))
        }
        if (weightError) {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.dt2_prof_weight_error),
                color = MaterialTheme.colorScheme.error
            )
        }
        if (settingsStatus == "saved") {
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.prof_saved))
        }
        if (settingsStatus == "error") {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.dt2_prof_save_error),
                color = MaterialTheme.colorScheme.error
            )
        }

        // ---- step source ------------------------------------------------------------------
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.prof_step_source),
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.height(8.dp))
        val source = profile?.stepSource ?: StepSource.BUILTIN.name
        for ((labelRes, noteRes, value) in listOf(
            Triple(
                R.string.prof_source_builtin,
                R.string.prof_source_builtin_note,
                StepSource.BUILTIN.name
            ),
            Triple(
                R.string.prof_source_health,
                R.string.prof_source_health_note,
                StepSource.HEALTH.name
            ),
            Triple(
                R.string.prof_source_manual,
                R.string.prof_source_manual_note,
                StepSource.MANUAL.name
            )
        )) {
            FilterChip(
                selected = source == value,
                onClick = {
                    if (value == StepSource.HEALTH.name) {
                        // Health needs an app + a sync; the app cards below do it.
                        selectedApp = profile?.healthApp
                    } else {
                        scope.launch { repository.setStepSource(StepSource.valueOf(value)) }
                    }
                },
                label = { Text(stringResource(labelRes)) }
            )
            Text(
                stringResource(noteRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
        }
        Text(
            text = stringResource(R.string.prof_health_app),
            style = MaterialTheme.typography.labelLarge
        )
        Spacer(Modifier.height(8.dp))
        for ((appRes, appKey) in healthApps) {
            val appLabel = stringResource(appRes)
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(appLabel, modifier = Modifier.weight(1f))
                        if (profile?.healthApp == appKey && profile?.healthConnected == true) {
                            Text(
                                stringResource(R.string.prof_connected_short),
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else {
                            Button(
                                enabled = !syncBusy,
                                onClick = {
                                    selectedApp = appKey
                                    connectApp(appKey)
                                }
                            ) {
                                Text(stringResource(R.string.prof_connect_app_fmt, appLabel))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        if (profile?.healthConnected == true) {
            val lastSync = profile?.healthLastSync ?: 0L
            Text(
                stringResource(
                    R.string.prof_connected_fmt,
                    if (lastSync > 0) {
                        SimpleDateFormat("d MMM yyyy, HH:mm", Locale(if (arabic) "ar" else "en"))
                            .format(Date(lastSync))
                    } else "-"
                )
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !syncBusy, onClick = { syncNow() }) {
                    Text(
                        if (syncBusy) stringResource(R.string.prof_syncing)
                        else stringResource(R.string.prof_sync_now)
                    )
                }
                OutlinedButton(
                    onClick = {
                        scope.launch { repository.disconnectHealth() }
                    }
                ) {
                    Text(stringResource(R.string.prof_disconnect))
                }
            }
        } else if ((profile?.healthLastSync ?: 0L) > 0L) {
            Text(stringResource(R.string.prof_connected_before))
            Text(
                stringResource(
                    R.string.prof_last_sync_fmt,
                    SimpleDateFormat("d MMM yyyy, HH:mm", Locale(if (arabic) "ar" else "en"))
                        .format(Date(profile!!.healthLastSync))
                ),
                style = MaterialTheme.typography.bodySmall
            )
        }
        syncStatus?.let { status ->
            Spacer(Modifier.height(8.dp))
            val isError = status == "failed" || status == "denied" ||
                status == "hc_unavailable" || status == "fit_unavailable"
            Text(
                when {
                    status.startsWith("added:") -> stringResource(
                        R.string.prof_synced_fmt,
                        formatNum(status.removePrefix("added:").toLongOrNull() ?: 0L, arabic)
                    )
                    status == "none" -> stringResource(R.string.prof_sync_no_new)
                    status == "failed" -> stringResource(R.string.prof_sync_failed)
                    status == "denied" -> stringResource(R.string.prof_hc_denied)
                    status == "hc_unavailable" -> stringResource(R.string.prof_hc_unavailable)
                    status == "fit_unavailable" -> stringResource(R.string.prof_fit_unavailable)
                    else -> ""
                },
                color = if (isError) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurface
            )
            // Linked but nothing new arrived from Samsung Health: the usual
            // cause is that Samsung Health is not sharing with Health
            // Connect yet — that switch lives inside Samsung Health.
            if (status == "none" && lastAttemptKey == "Samsung Health") {
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.prof_hc_samsung_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (status == "hc_unavailable") {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { HealthConnectManager.openHealthConnectInPlayStore(context) }
                    ) {
                        Text(stringResource(R.string.prof_hc_install))
                    }
                    OutlinedButton(
                        enabled = lastAttemptKey != null,
                        onClick = { lastAttemptKey?.let { connectApp(it) } }
                    ) {
                        Text(stringResource(R.string.common_retry))
                    }
                }
            } else if (status == "denied" || status == "failed") {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    enabled = lastAttemptKey != null,
                    onClick = { lastAttemptKey?.let { connectApp(it) } }
                ) {
                    Text(stringResource(R.string.common_retry))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.prof_sync_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // ---- trusted contacts ---------------------------------------------------------------
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.prof_contacts),
            style = MaterialTheme.typography.titleMedium
        )
        if (contacts.isEmpty()) {
            Text(stringResource(R.string.prof_no_contacts))
        }
        for (contact in contacts) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(contact.name)
                    Text(
                        contact.phone,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(onClick = { deleteContact = contact }) {
                    Text(stringResource(R.string.common_delete))
                }
            }
        }
        if (contactDeleteError) {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.dt2_prof_delete_error),
                color = MaterialTheme.colorScheme.error
            )
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = contactName,
            onValueChange = { contactName = it; contactStatus = null },
            label = { Text(stringResource(R.string.prof_contact_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = contactPhone,
            onValueChange = { contactPhone = it; contactStatus = null },
            label = { Text(stringResource(R.string.prof_contact_phone)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        Button(
            enabled = !contactBusy,
            onClick = {
                contactBusy = true
                scope.launch {
                    try {
                        val result = features.addContact(contactName, contactPhone)
                        if (result.isSuccess) {
                            contactName = ""
                            contactPhone = ""
                            contactStatus = null
                        } else {
                            contactStatus = "error"
                        }
                    } finally {
                        contactBusy = false
                    }
                }
            }
        ) {
            Text(
                if (contactBusy) stringResource(R.string.prof_adding)
                else stringResource(R.string.prof_add)
            )
        }
        if (contactStatus == "error") {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.prof_contact_error),
                color = MaterialTheme.colorScheme.error
            )
        }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(
            onClick = {
                if (contacts.isEmpty()) {
                    drillStatus = "no_contact"
                } else {
                    scope.launch {
                        features.notify(
                            "sos_drill",
                            "SOS drill",
                            "Test SOS drill — no real alert was sent."
                        )
                        drillStatus = "done"
                    }
                }
            }
        ) {
            Text(stringResource(R.string.prof_sos_drill))
        }
        drillStatus?.let {
            Spacer(Modifier.height(4.dp))
            Text(
                if (it == "done") stringResource(R.string.prof_sos_drill_done)
                else stringResource(R.string.prof_sos_drill_no_contact)
            )
        }

        // ---- notification preferences ------------------------------------------------------------
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.prof_notifications),
            style = MaterialTheme.typography.titleMedium
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(R.string.prof_mute_friends),
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = profile?.muteFriendNotifications == true,
                onCheckedChange = { checked ->
                    scope.launch {
                        try {
                            repository.updateProfile(
                                repository.getProfile().copy(muteFriendNotifications = checked)
                            )
                            notifError = false
                        } catch (e: Exception) {
                            notifError = true
                        }
                    }
                }
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(R.string.prof_mute_requests),
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = profile?.muteRequestNotifications == true,
                onCheckedChange = { checked ->
                    scope.launch {
                        try {
                            repository.updateProfile(
                                repository.getProfile().copy(muteRequestNotifications = checked)
                            )
                            notifError = false
                        } catch (e: Exception) {
                            notifError = true
                        }
                    }
                }
            )
        }
        if (notifError) {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.dt2_prof_save_error),
                color = MaterialTheme.colorScheme.error
            )
        }

        // ---- block list ------------------------------------------------------------------------------
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.prof_block_list),
            style = MaterialTheme.typography.titleMedium
        )
        if (blockedIds.isEmpty()) {
            Text(stringResource(R.string.prof_no_blocks))
        }
        if (blockError) {
            Text(
                stringResource(R.string.dt2_prof_unblock_error),
                color = MaterialTheme.colorScheme.error
            )
        }
        if (unblockNotice.isNotBlank()) {
            Text(stringResource(R.string.prof_unblocked_fmt, unblockNotice))
        }
        for (walkerId in blockedIds) {
            val walker = walkers.firstOrNull { it.id == walkerId }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(walker?.name ?: walkerId, modifier = Modifier.weight(1f))
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            try {
                                features.unblockWalker(walkerId)
                                blockedIds = blockedIds - walkerId
                                blockError = false
                                unblockNotice = walker?.name ?: walkerId
                            } catch (e: Exception) {
                                blockError = true
                            }
                        }
                    }
                ) {
                    Text(stringResource(R.string.prof_unblock))
                }
            }
        }

        // ---- backup --------------------------------------------------------------------------------------
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.prof_backup),
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !backupBusy,
                onClick = {
                    backupBusy = true
                    scope.launch {
                        try {
                            val json = repository.exportBackupJson()
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "application/json"
                                putExtra(Intent.EXTRA_SUBJECT, "mashy-backup.json")
                                putExtra(Intent.EXTRA_TEXT, json)
                            }
                            context.startActivity(
                                Intent.createChooser(intent, "mashy-backup.json")
                            )
                        } catch (e: Exception) {
                            backupStatus = "export_error"
                        } finally {
                            backupBusy = false
                        }
                    }
                }
            ) {
                Text(
                    if (backupBusy) stringResource(R.string.prof_exporting)
                    else stringResource(R.string.prof_export)
                )
            }
            OutlinedButton(onClick = { importLauncher.launch("application/json") }) {
                Text(stringResource(R.string.prof_import))
            }
        }
        backupStatus?.let {
            Spacer(Modifier.height(8.dp))
            Text(
                when (it) {
                    "import_error" -> stringResource(R.string.prof_import_error)
                    "import_done" -> stringResource(R.string.prof_import_done)
                    "undo_done" -> stringResource(R.string.prof_undo_done)
                    "undo_error" -> stringResource(R.string.prof_undo_error)
                    "export_error" -> stringResource(R.string.dt2_prof_export_error)
                    else -> ""
                },
                color = if (it == "import_error" || it == "undo_error" || it == "export_error") {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = {
                scope.launch {
                    val result = repository.undoLastImport()
                    backupStatus = if (result.isSuccess) "undo_done" else "undo_error"
                    if (result.isSuccess) statsVersion += 1
                }
            }
        ) {
            Text(stringResource(R.string.prof_undo_import))
        }

        // ---- clear test walks -------------------------------------------------------------------------------
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.prof_clear_test),
            style = MaterialTheme.typography.titleMedium
        )
        Text(
            stringResource(R.string.prof_clear_test_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        clearStatus?.let {
            Spacer(Modifier.height(4.dp))
            Text(it)
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            enabled = !clearBusy,
            onClick = {
                if (!clearArmed) {
                    clearArmed = true
                    clearStatus = null
                    return@OutlinedButton
                }
                clearArmed = false
                clearBusy = true
                scope.launch {
                    try {
                        val removed = repository.clearTestWalks()
                        clearStatus = if (removed > 0) "removed:$removed" else "none"
                        if (removed > 0) {
                            statsVersion += 1
                            loadHistory(reset = true)
                        }
                    } catch (e: Exception) {
                        clearStatus = "error"
                    } finally {
                        clearBusy = false
                    }
                }
            }
        ) {
            Text(
                if (clearArmed) stringResource(R.string.prof_clear_test_armed)
                else stringResource(R.string.prof_clear_test)
            )
        }
        if (clearStatus != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                when {
                    clearStatus!!.startsWith("removed:") -> stringResource(
                        R.string.prof_clear_test_done_fmt,
                        clearStatus!!.removePrefix("removed:").toIntOrNull() ?: 0
                    )
                    clearStatus == "none" -> stringResource(R.string.prof_clear_test_none)
                    clearStatus == "error" -> stringResource(R.string.dt2_prof_clear_test_error)
                    else -> ""
                }
            )
        }

        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.prof_version),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(16.dp))
    }

    // ---- confirm sheets (only after an explicit tap) ------------------------------------------------------
    deleteWalk?.let { walk ->
        ConfirmSheet(
            title = stringResource(R.string.prof_delete_walk_title),
            message = stringResource(R.string.prof_delete_walk_msg),
            confirmLabel = stringResource(R.string.common_delete),
            onConfirm = {
                scope.launch {
                    if (repository.deleteWalk(walk.id)) {
                        historyStatus = R.string.prof_walk_deleted
                        statsVersion += 1
                        loadHistory(reset = true)
                    } else {
                        historyStatus = R.string.dt2_prof_walk_delete_error
                    }
                }
                deleteWalk = null
            },
            onDismiss = { deleteWalk = null }
        )
    }
    deleteContact?.let { contact ->
        ConfirmSheet(
            title = stringResource(R.string.prof_contact_delete_title),
            message = stringResource(R.string.prof_contact_delete_msg),
            confirmLabel = stringResource(R.string.common_delete),
            onConfirm = {
                scope.launch {
                    try {
                        features.deleteContact(contact)
                        contactDeleteError = false
                    } catch (e: Exception) {
                        contactDeleteError = true
                    }
                }
                deleteContact = null
            },
            onDismiss = { deleteContact = null }
        )
    }
    pendingImport?.let { raw ->
        ConfirmSheet(
            title = stringResource(R.string.prof_import_confirm_title),
            message = stringResource(R.string.prof_import_confirm_msg),
            confirmLabel = stringResource(R.string.common_confirm),
            onConfirm = {
                pendingImport = null
                importBusy = true
                scope.launch {
                    try {
                        val result = repository.importBackupJson(raw)
                        backupStatus = if (result.isSuccess) {
                            "import_done"
                        } else {
                            "import_error"
                        }
                        if (result.isSuccess) statsVersion += 1
                    } finally {
                        importBusy = false
                    }
                }
            },
            onDismiss = { pendingImport = null }
        )
    }
    // The import result is reported through backupStatus above.
}

@Composable
private fun HistoryRow(walk: WalkEntity, arabic: Boolean, weightKg: Int, onDelete: () -> Unit) {
    val dateText = remember(walk.startedAt) {
        SimpleDateFormat("d MMM yyyy, HH:mm", Locale(if (arabic) "ar" else "en")).format(Date(walk.startedAt))
    }
    val km = walk.gpsKm ?: Constants.kmForSteps(walk.steps)
    // A walk under a minute used to read "0 min" — show at least 1 min.
    val mins = if (walk.durationSec > 0) (walk.durationSec / 60).coerceAtLeast(1) else 0
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(dateText, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = onDelete) {
                    Text(stringResource(R.string.common_delete))
                }
            }
            Text(
                text = stringResource(
                    R.string.his_steps_fmt,
                    formatNum(walk.steps.toLong(), arabic)
                ) + " · " + stringResource(
                    R.string.his_duration_fmt,
                    mins
                ) + " · " + stringResource(
                    R.string.his_distance_fmt,
                    formatKm(km, arabic)
                ) + " · " + stringResource(
                    R.string.his_kcal_fmt,
                    formatKcal(Constants.kcalForSteps(walk.steps, weightKg), arabic)
                ),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
