package com.mashy.walkers.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.StepSource
import com.mashy.walkers.service.HealthConnectManager
import com.mashy.walkers.service.HealthConnectManager.SyncResult
import com.mashy.walkers.ui.ErrorText
import com.mashy.walkers.ui.StepRing
import com.mashy.walkers.ui.SuccessText
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatKcal
import com.mashy.walkers.ui.formatNum
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.Locale

@Composable
fun HomeScreen(
    onStartWalk: () -> Unit,
    onOpenBuddy: () -> Unit
) {
    val repository = AppContainer.repository
    val features = AppContainer.features
    val scope = rememberCoroutineScope()

    val profile by repository.profileFlow().collectAsState(initial = null)
    val today by repository.todayFlow().collectAsState(initial = null)
    val contacts by features.contactsFlow().collectAsState(initial = emptyList())
    val challenges by features.challengesFlow().collectAsState(initial = emptyList())

    val arabic = profile?.language == "ar"
    val locale = if (arabic) Locale("ar", "EG") else Locale.US

    var streak by remember { mutableStateOf<com.mashy.walkers.data.Streak.Result?>(null) }
    var weekTotalSteps by remember { mutableStateOf(0) }
    var walksThisWeek by remember { mutableStateOf(0) }
    var liveSession by remember { mutableStateOf<com.mashy.walkers.data.LiveWalkSessionEntity?>(null) }
    var loadError by remember { mutableStateOf("") }

    // Quick-setup strip: expanded by default, collapsible, dismissible with Later.
    var setupExpanded by remember { mutableStateOf(true) }
    var setupDismissed by remember { mutableStateOf(false) }

    fun refresh() {
        scope.launch {
            try {
                streak = repository.computeStreak()
                val weekStart = Dates.weekStart(Dates.todayLocalDate())
                val report = features.weekReport(weekStart)
                weekTotalSteps = report.totalSteps
                val weekEnd = Dates.format(weekStart.plusDays(6))
                walksThisWeek = repository.walksPage(500, 0)
                    .count { it.date >= Dates.format(weekStart) && it.date <= weekEnd }
                liveSession = repository.getLiveSession()
                loadError = ""
            } catch (e: Exception) {
                // Never show the raw exception text to the user.
                loadError = "failed"
            }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    val steps = today?.steps ?: 0
    val goal = today?.goal ?: profile?.goal ?: Constants.DEFAULT_GOAL
    val km = Constants.kmForSteps(steps)
    val kcal = Constants.kcalForSteps(steps, profile?.weightKg ?: Constants.DEFAULT_WEIGHT_KG)
    val progress = if (goal > 0) steps.toFloat() / goal else 0f

    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val greetingRes = when (hour) {
        in 5..11 -> R.string.greeting_morning
        in 12..17 -> R.string.greeting_afternoon
        else -> R.string.greeting_evening
    }
    val dateText = Dates.todayLocalDate()
        .format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", locale))

    val weeklyChallenge = challenges.firstOrNull { it.type == "WEEKLY" }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Greeting + date + city
        Text(
            text = "${stringResource(greetingRes)}, ${profile?.name ?: ""}",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = dateText,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = profile?.city ?: "",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(16.dp))

        // Step ring
        StepRing(
            progress = progress,
            centreTop = formatNum(steps, arabic),
            centreBottom = stringResource(R.string.home_steps_of_goal, formatNum(goal, arabic))
        )

        Spacer(modifier = Modifier.height(12.dp))

        // km + kcal
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = formatKm(km, arabic),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(stringResource(R.string.home_km), style = MaterialTheme.typography.bodySmall)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Filled.LocalFireDepartment,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary
                )
                Text(
                    text = formatKcal(kcal, arabic) + " " +
                        stringResource(R.string.common_kcal),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(stringResource(R.string.home_kcal), style = MaterialTheme.typography.bodySmall)
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Streak chip + explanation line — hidden until the streak loads,
        // so it never flashes a "0-day streak".
        streak?.let { current ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.LocalFireDepartment,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary
                )
                Text(
                    text = stringResource(
                        R.string.home_day_streak,
                        formatNum(current.currentStreak, arabic)
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = stringResource(R.string.home_streak_explained),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (current.freezesLeft > 0) {
                Text(
                    text = stringResource(R.string.home_freezes_left, formatNum(current.freezesLeft, arabic)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Resume banner (only when a live session exists)
        liveSession?.let { session ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.home_walk_in_progress),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(
                            R.string.home_walk_in_progress_steps,
                            formatNum(session.steps, arabic)
                        ),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(onClick = onStartWalk, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.home_resume_walk))
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }

        // Start walk — hidden while a walk is running (the Resume banner
        // above is the way back in, so the two buttons never compete).
        if (liveSession == null) {
            Button(
                onClick = onStartWalk,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Filled.DirectionsWalk, contentDescription = null)
                Text(stringResource(R.string.home_start_walk))
            }
        }
        TextButton(onClick = onOpenBuddy, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.home_find_buddy))
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Quick setup strip — BELOW the ring, collapsible, with Later dismiss.
        if (!setupDismissed && profile != null) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.home_quick_setup),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { setupExpanded = !setupExpanded }) {
                            Icon(
                                if (setupExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                contentDescription = null
                            )
                        }
                    }
                    if (setupExpanded) {
                        QuickSetupContent(
                            arabic = arabic,
                            contactsCount = contacts.size,
                            healthConnected = profile?.healthConnected == true,
                            healthLastSync = profile?.healthLastSync ?: 0L,
                            onAddContact = { name, phone ->
                                val result = features.addContact(name, phone)
                                if (result.isSuccess) refresh()
                                result
                            },
                            onConnectHealth = {
                                scope.launch {
                                    repository.setStepSource(StepSource.HEALTH)
                                    refresh()
                                }
                            },
                            onLater = { setupDismissed = true }
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        // Weekly challenge progress
        weeklyChallenge?.let { ch ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.home_weekly_challenge),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { if (ch.targetSteps > 0) (weekTotalSteps.toFloat() / ch.targetSteps).coerceIn(0f, 1f) else 0f },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(
                            R.string.home_weekly_progress,
                            formatNum(weekTotalSteps, arabic),
                            formatNum(ch.targetSteps, arabic)
                        ),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }

        // Walks this week
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = stringResource(R.string.home_walks_this_week),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (walksThisWeek > 0) formatNum(walksThisWeek, arabic)
                    else stringResource(R.string.home_no_walks_week),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        if (loadError.isNotBlank()) {
            Spacer(modifier = Modifier.height(12.dp))
            ErrorText(stringResource(R.string.common_error))
            TextButton(onClick = { refresh() }) { Text(stringResource(R.string.retry)) }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

@Composable
private fun QuickSetupContent(
    arabic: Boolean,
    contactsCount: Int,
    healthConnected: Boolean,
    healthLastSync: Long,
    onAddContact: suspend (String, String) -> Result<Long>,
    onConnectHealth: () -> Unit,
    onLater: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var contactName by remember { mutableStateOf("") }
    var contactPhone by remember { mutableStateOf("") }
    var contactError by remember { mutableStateOf("") }
    var contactSuccess by remember { mutableStateOf("") }
    var healthMessage by remember { mutableStateOf("") }
    var healthBusy by remember { mutableStateOf(false) }
    val context = LocalContext.current

    // Runs after the Steps permission is granted: import today's total and
    // report exactly what happened, then mark Health Connect as the source
    // (which refreshes the profile shown on this screen).
    suspend fun finishHomeConnect() {
        val result = HealthConnectManager.syncTodayDetailed(context, "Health Connect")
        onConnectHealth()
        healthMessage = when (result) {
            is SyncResult.Added -> "connected"
            SyncResult.NoNewSteps -> "connected"
            SyncResult.Unavailable -> "unavailable"
            SyncResult.NoPermission -> "denied"
            SyncResult.Failed -> "failed"
        }
    }

    // Health Connect permission sheet. The old button only set the step
    // source and showed a success message — no permission, no sync.
    val healthPermissionLauncher = rememberLauncherForActivityResult(
        HealthConnectManager.permissionContract()
    ) { granted ->
        scope.launch {
            healthBusy = true
            try {
                if (HealthConnectManager.hasStepsPermission(granted)) {
                    finishHomeConnect()
                } else {
                    healthMessage = "denied"
                }
            } finally {
                healthBusy = false
            }
        }
    }

    fun connectHealth() {
        scope.launch {
            var handedOff = false
            healthBusy = true
            try {
                if (!HealthConnectManager.isAvailable(context)) {
                    healthMessage = "unavailable"
                    return@launch
                }
                if (HealthConnectManager.hasStepsPermission(context)) {
                    finishHomeConnect()
                    return@launch
                }
                healthPermissionLauncher.launch(HealthConnectManager.requiredPermissions())
                handedOff = true
            } catch (_: Exception) {
                healthMessage = "failed"
            } finally {
                if (!handedOff) healthBusy = false
            }
        }
    }

    // Trusted-contact add form
    Text(
        text = stringResource(R.string.setup_trusted_contact),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold
    )
    Text(
        text = stringResource(R.string.setup_trusted_contact_desc),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    if (contactsCount > 0) {
        Text(
            text = stringResource(
                R.string.setup_contacts_added_fmt,
                formatNum(contactsCount, arabic)
            ),
            style = MaterialTheme.typography.bodySmall
        )
    }
    Spacer(modifier = Modifier.height(8.dp))
    OutlinedTextField(
        value = contactName,
        onValueChange = { contactName = it },
        label = { Text(stringResource(R.string.setup_contact_name)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true
    )
    OutlinedTextField(
        value = contactPhone,
        onValueChange = { contactPhone = it },
        label = { Text(stringResource(R.string.setup_contact_phone)) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true
    )
    ErrorText(contactError)
    SuccessText(contactSuccess)
    Spacer(modifier = Modifier.height(8.dp))
    OutlinedButton(
        onClick = {
            scope.launch {
                contactError = ""
                contactSuccess = ""
                val result = onAddContact(contactName, contactPhone)
                if (result.isSuccess) {
                    contactName = ""
                    contactPhone = ""
                    contactSuccess = "added"
                } else {
                    contactError = "invalid"
                }
            }
        },
        modifier = Modifier.fillMaxWidth()
    ) { Text(stringResource(R.string.setup_add_contact)) }
    if (contactError == "invalid") {
        ErrorText(stringResource(R.string.setup_contact_error))
    }
    if (contactSuccess == "added") {
        SuccessText(stringResource(R.string.setup_contact_added))
    }

    Spacer(modifier = Modifier.height(16.dp))

    // Health Connect connect card
    Text(
        text = stringResource(R.string.setup_health),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold
    )
    Text(
        text = stringResource(R.string.setup_health_desc),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Text(
        text = if (healthConnected) stringResource(R.string.setup_health_connected)
        else stringResource(R.string.setup_health_not_connected),
        style = MaterialTheme.typography.bodyMedium
    )
    if (healthConnected && healthLastSync == 0L) {
        Text(
            text = stringResource(R.string.setup_health_never_synced),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    Spacer(modifier = Modifier.height(8.dp))
    if (!healthConnected) {
        OutlinedButton(
            enabled = !healthBusy,
            onClick = { connectHealth() },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.setup_health_connect))
        }
    }
    when (healthMessage) {
        "connected" -> SuccessText(stringResource(R.string.setup_hc_connected))
        "denied" -> ErrorText(stringResource(R.string.setup_hc_denied))
        "unavailable" -> {
            ErrorText(stringResource(R.string.setup_hc_unavailable))
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = { HealthConnectManager.openHealthConnectInPlayStore(context) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.setup_hc_install))
            }
        }
        "failed" -> ErrorText(stringResource(R.string.setup_hc_failed))
    }

    Spacer(modifier = Modifier.height(12.dp))
    TextButton(onClick = onLater, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.later))
    }
}
