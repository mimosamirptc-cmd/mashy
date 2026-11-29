package com.mashy.walkers.ui.screens

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Message
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.RequestKind
import com.mashy.walkers.data.RequestStatus
import com.mashy.walkers.data.WalkKind
import com.mashy.walkers.data.WalkRequestEntity
import com.mashy.walkers.data.WalkerEntity
import com.mashy.walkers.service.PlannedAcceptWorker
import com.mashy.walkers.service.TrackingService
import com.mashy.walkers.ui.ConfirmSheet
import com.mashy.walkers.ui.ErrorText
import com.mashy.walkers.ui.SuccessText
import com.mashy.walkers.ui.decodeStringList
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatDisplayTime
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.navigation.Routes
import com.mashy.walkers.ui.navigation.navigateToChat
import kotlinx.coroutines.launch
import java.util.Calendar

@Composable
fun BuddyScreen(navController: NavController) {
    val repository = AppContainer.repository
    val features = AppContainer.features
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val profile by repository.profileFlow().collectAsState(initial = null)
    val walkers by features.walkersFlow().collectAsState(initial = emptyList())
    val routes by features.routesFlow().collectAsState(initial = emptyList())
    val arabic = profile?.language == "ar"

    var tab by remember { mutableStateOf(0) } // 0 = Quick, 1 = Scheduled
    var requests by remember { mutableStateOf<List<WalkRequestEntity>>(emptyList()) }
    var blockedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loadError by remember { mutableStateOf("") }
    var startFailed by remember { mutableStateOf(false) }

    fun refresh() {
        scope.launch {
            try {
                requests = features.requestsPage(100, 0)
                blockedIds = walkers.mapNotNull { w ->
                    if (features.isBlocked(w.id)) w.id else null
                }.toSet()
                loadError = ""
            } catch (e: Exception) {
                loadError = e.message ?: ""
            }
        }
    }

    LaunchedEffect(Unit) { refresh() }
    LaunchedEffect(walkers) { refresh() }

    val visibleWalkers = walkers
        .filter { it.id !in blockedIds }
        .sortedBy { it.distanceKm }

    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = stringResource(R.string.buddy_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(16.dp)
        )
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }) {
                Text(stringResource(R.string.buddy_tab_quick), modifier = Modifier.padding(12.dp))
            }
            Tab(selected = tab == 1, onClick = { tab = 1 }) {
                Text(stringResource(R.string.buddy_tab_scheduled), modifier = Modifier.padding(12.dp))
            }
        }
        if (tab == 0) {
            QuickTab(
                arabic = arabic,
                walkers = visibleWalkers,
                requests = requests,
                routes = routes,
                onRefresh = { refresh() },
                onOpenChat = { chatId, isGroup, title ->
                    navController.navigateToChat(chatId, isGroup, title)
                },
                onStartBuddyWalk = { buddyId, requestId ->
                    scope.launch {
                        try {
                            repository.startLiveWalk(WalkKind.BUDDY, buddyId, requestId)
                            TrackingService.start(context)
                            startFailed = false
                            navController.navigate(Routes.LIVE_WALK)
                        } catch (e: Exception) {
                            // Never leave the tap silent: starting the walk
                            // failed, so the user stays here with an error.
                            startFailed = true
                        }
                    }
                }
            )
        } else {
            ScheduledTab(
                arabic = arabic,
                area = profile?.city ?: Constants.DEFAULT_CITY,
                requests = requests.filter { it.kind == "PLANNED" },
                routes = routes,
                onRefresh = { refresh() },
                onOpenChat = { chatId, isGroup, title ->
                    navController.navigateToChat(chatId, isGroup, title)
                },
                onStartBuddyWalk = { buddyId, requestId ->
                    scope.launch {
                        try {
                            repository.startLiveWalk(WalkKind.BUDDY, buddyId, requestId)
                            TrackingService.start(context)
                            startFailed = false
                            navController.navigate(Routes.LIVE_WALK)
                        } catch (e: Exception) {
                            startFailed = true
                        }
                    }
                }
            )
        }
        if (loadError.isNotBlank()) {
            ErrorText(loadError, modifier = Modifier.padding(horizontal = 16.dp))
        }
        if (startFailed) {
            ErrorText(
                stringResource(R.string.dt2_buddy_start_error),
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
    }
}

// ------------------------------------------------------------------ Quick tab

@Composable
private fun QuickTab(
    arabic: Boolean,
    walkers: List<WalkerEntity>,
    requests: List<WalkRequestEntity>,
    routes: List<com.mashy.walkers.data.RouteEntity>,
    onRefresh: () -> Unit,
    onOpenChat: (String, Boolean, String) -> Unit,
    onStartBuddyWalk: (String, Long) -> Unit
) {
    val features = AppContainer.features
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var rangeKm by remember { mutableStateOf(Constants.DEFAULT_WALK_NOW_RANGE_KM) }
    var fallbackOn by remember { mutableStateOf(true) } // default ON
    var fallbackDate by remember { mutableStateOf(Dates.addDays(Dates.today(), 1)) }
    var fallbackTime by remember { mutableStateOf("18:00") }
    var sending by remember { mutableStateOf(false) }
    var sendResult by remember { mutableStateOf("") }
    var sendError by remember { mutableStateOf("") }
    var blockTarget by remember { mutableStateOf<WalkerEntity?>(null) }
    var cancelTarget by remember { mutableStateOf<WalkRequestEntity?>(null) }
    var archiveExpanded by remember { mutableStateOf(false) }
    var blockNotice by remember { mutableStateOf("") }
    var blockError by remember { mutableStateOf(false) }
    var cancelError by remember { mutableStateOf(false) }

    val myNowRequests = requests.filter { it.kind == "NOW" }
    val acceptedNow = myNowRequests.firstOrNull { it.status == RequestStatus.ACCEPTED.name }
    val openNow = myNowRequests.filter { it.status == RequestStatus.OPEN.name }
    val cancelled = requests.filter { it.status == RequestStatus.CANCELLED.name }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Walk Now card
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.buddy_walk_now),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(stringResource(R.string.buddy_range))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Constants.WALK_NOW_RANGES.forEach { km ->
                            FilterChip(
                                selected = rangeKm == km,
                                onClick = { rangeKm = km },
                                label = {
                                    Text(stringResource(R.string.buddy_range_km, formatNum(km, arabic)))
                                }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.buddy_fallback),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(checked = fallbackOn, onCheckedChange = { fallbackOn = it })
                    }
                    if (fallbackOn) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                showDatePicker(context, fallbackDate) { fallbackDate = it }
                            }) {
                                Text("${stringResource(R.string.buddy_fallback_date)}: ${formatDisplayDate(fallbackDate, arabic)}")
                            }
                            OutlinedButton(onClick = {
                                showTimePicker(context, fallbackTime) { fallbackTime = it }
                            }) {
                                Text("${stringResource(R.string.buddy_fallback_time)}: ${formatDisplayTime(fallbackTime, arabic)}")
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = {
                            scope.launch {
                                sending = true
                                sendResult = ""
                                sendError = ""
                                try {
                                    val result = features.createWalkNow(
                                        rangeKm = rangeKm,
                                        fallbackEnabled = fallbackOn,
                                        fallbackDate = if (fallbackOn) fallbackDate else null,
                                        fallbackTime = if (fallbackOn) fallbackTime else null
                                    )
                                    // The fallback returns the NEW PLANNED request (status
                                    // OPEN), not the cancelled NOW request — so "scheduled"
                                    // must be decided by kind, not by CANCELLED status.
                                    // A cancelled NOW request (nobody in range, no
                                    // fallback) is "none".
                                    sendResult = when {
                                        result.status == RequestStatus.ACCEPTED.name -> {
                                            val name = features.getWalker(result.acceptedBy ?: "")
                                                ?.name ?: ""
                                            "accepted:$name"
                                        }
                                        result.kind == RequestKind.PLANNED.name -> "scheduled"
                                        else -> "none"
                                    }
                                    onRefresh()
                                } catch (e: Exception) {
                                    sendError = "failed"
                                } finally {
                                    sending = false
                                }
                            }
                        },
                        enabled = !sending,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (sending) stringResource(R.string.buddy_sending)
                            else stringResource(R.string.buddy_send_request)
                        )
                    }
                    when {
                        sendResult.startsWith("accepted:") -> SuccessText(
                            stringResource(
                                R.string.buddy_sent_accepted,
                                sendResult.removePrefix("accepted:")
                            )
                        )
                        sendResult == "scheduled" -> SuccessText(
                            stringResource(
                                R.string.buddy_sent_scheduled,
                                formatDisplayDate(fallbackDate, arabic),
                                formatDisplayTime(fallbackTime, arabic)
                            )
                        )
                        sendResult == "none" -> ErrorText(
                            stringResource(R.string.buddy_sent_no_one, formatNum(rangeKm, arabic))
                        )
                        sendError == "failed" -> ErrorText(stringResource(R.string.buddy_send_error))
                    }
                }
            }
        }

        // Accepted panel
        acceptedNow?.let { req ->
            item {
                AcceptedRequestCard(
                    request = req,
                    arabic = arabic,
                    routes = routes,
                    onMessage = { walkerId, name -> onOpenChat(walkerId, false, name) },
                    onStartWalk = { walkerId -> onStartBuddyWalk(walkerId, req.id) },
                    onCancel = { cancelTarget = req }
                )
            }
        }

        // Open (waiting) requests
        items(openNow) { req ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.buddy_waiting),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text("${req.date} ${req.time} · ${req.area}")
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(onClick = { cancelTarget = req }) {
                        Text(stringResource(R.string.buddy_cancel_request))
                    }
                }
            }
        }

        // Near-you walker cards
        item {
            Text(
                text = stringResource(R.string.buddy_near_you),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
        if (walkers.isEmpty()) {
            item { Text(stringResource(R.string.buddy_no_walkers)) }
        }
        items(walkers) { walker ->
            WalkerCard(
                walker = walker,
                arabic = arabic,
                onMessage = { onOpenChat(walker.id, false, walker.name) },
                onBlock = { blockTarget = walker }
            )
        }

        // Cancelled requests archive (collapsed)
        if (cancelled.isNotEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.buddy_cancelled_archive),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = { archiveExpanded = !archiveExpanded }) {
                                Icon(
                                    if (archiveExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                    contentDescription = null
                                )
                            }
                        }
                        if (archiveExpanded) {
                            cancelled.forEach { req ->
                                Text("${req.date} ${req.time} · ${req.area} · ${req.kind}")
                            }
                        }
                    }
                }
            }
        }

        if (blockNotice.isNotBlank()) {
            item { SuccessText(stringResource(R.string.buddy_blocked, blockNotice)) }
        }
        if (blockError) {
            item { ErrorText(stringResource(R.string.dt2_buddy_block_error)) }
        }
        if (cancelError) {
            item { ErrorText(stringResource(R.string.dt2_buddy_cancel_error)) }
        }
    }

    // Block confirm sheet
    blockTarget?.let { walker ->
        ConfirmSheet(
            title = stringResource(R.string.buddy_block_title, walker.name),
            message = stringResource(R.string.buddy_block_message, walker.name),
            confirmLabel = stringResource(R.string.buddy_block),
            onConfirm = {
                scope.launch {
                    try {
                        features.blockWalker(walker.id)
                        blockNotice = walker.name
                        blockError = false
                        blockTarget = null
                        onRefresh()
                    } catch (e: Exception) {
                        blockTarget = null
                        blockError = true
                    }
                }
            },
            onDismiss = { blockTarget = null }
        )
    }
    // Cancel confirm sheet
    cancelTarget?.let { req ->
        ConfirmSheet(
            title = stringResource(R.string.buddy_cancel_title),
            message = stringResource(R.string.buddy_cancel_message),
            confirmLabel = stringResource(R.string.buddy_cancel_request),
            onConfirm = {
                scope.launch {
                    try {
                        features.cancelRequest(req.id)
                        cancelError = false
                        cancelTarget = null
                        onRefresh()
                    } catch (e: Exception) {
                        cancelTarget = null
                        cancelError = true
                    }
                }
            },
            onDismiss = { cancelTarget = null }
        )
    }
}

@Composable
private fun AcceptedRequestCard(
    request: WalkRequestEntity,
    arabic: Boolean,
    routes: List<com.mashy.walkers.data.RouteEntity>,
    onMessage: (String, String) -> Unit,
    onStartWalk: (String) -> Unit,
    onCancel: () -> Unit
) {
    val features = AppContainer.features
    var accepter by remember { mutableStateOf<WalkerEntity?>(null) }
    var actionError by remember { mutableStateOf(false) }
    LaunchedEffect(request.acceptedBy) {
        accepter = request.acceptedBy?.let { features.getWalker(it) }
    }
    val name = accepter?.name ?: request.acceptedBy ?: ""
    // Suggested meeting points: seeded routes in the request area, else any routes.
    val meetingPoints = remember(routes, request.area) {
        val inArea = routes.filter { it.area == request.area }
        (if (inArea.isNotEmpty()) inArea else routes).take(3)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.buddy_accepted_by, name),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text("${request.date} ${request.time} · ${request.area}")
            if (meetingPoints.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.buddy_meeting_points),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                meetingPoints.forEach { route ->
                    Text("• ${route.name} (${formatKm(route.distanceKm, arabic)} km)")
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    val id = request.acceptedBy
                    if (id != null) onMessage(id, name) else actionError = true
                }) { Text(stringResource(R.string.buddy_message)) }
                OutlinedButton(onClick = onCancel) {
                    Text(stringResource(R.string.buddy_cancel_request))
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = {
                    val id = request.acceptedBy
                    if (id != null) onStartWalk(id) else actionError = true
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.buddy_start_with, name))
            }
            if (actionError) {
                Spacer(modifier = Modifier.height(8.dp))
                ErrorText(stringResource(R.string.dt2_buddy_action_error))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WalkerCard(
    walker: WalkerEntity,
    arabic: Boolean,
    onMessage: () -> Unit,
    onBlock: () -> Unit
) {
    val features = AppContainer.features
    var lifetimeSteps by remember { mutableStateOf(0L) }
    LaunchedEffect(walker.id) {
        lifetimeSteps = features.lifetimeSteps(walker, System.currentTimeMillis())
    }
    val achievements = decodeStringList(walker.achievementsJson)
    val badges = decodeStringList(walker.badgesJson)

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(walker.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("${walker.area} · ${stringResource(R.string.buddy_distance_away, formatKm(walker.distanceKm, arabic))}")
            Text(
                stringResource(
                    R.string.buddy_total_walked,
                    formatNum(lifetimeSteps, arabic),
                    formatKm(lifetimeSteps * Constants.KM_PER_STEP, arabic)
                ),
                style = MaterialTheme.typography.bodySmall
            )
            if (walker.ratingCount > 0) {
                Text(
                    stringResource(
                        R.string.buddy_rating,
                        "%.1f".format(walker.rating),
                        formatNum(walker.ratingCount, arabic)
                    ),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            // Achievements and badges are display-only tags, not buttons:
            // they used to be tappable chips whose tap did nothing.
            if (achievements.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    achievements.forEach { DisplayTag(it) }
                }
            }
            if (badges.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    badges.forEach { DisplayTag(it) }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onMessage) {
                    Icon(Icons.Filled.Message, contentDescription = null)
                    Text(stringResource(R.string.buddy_message))
                }
                OutlinedButton(onClick = onBlock) {
                    Icon(Icons.Filled.Block, contentDescription = null)
                    Text(stringResource(R.string.buddy_block))
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Scheduled tab

/** A plain, non-clickable tag for achievements and badges. */
@Composable
private fun DisplayTag(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    )
}

@Composable
private fun ScheduledTab(
    arabic: Boolean,
    area: String,
    requests: List<WalkRequestEntity>,
    routes: List<com.mashy.walkers.data.RouteEntity>,
    onRefresh: () -> Unit,
    onOpenChat: (String, Boolean, String) -> Unit,
    onStartBuddyWalk: (String, Long) -> Unit
) {
    val features = AppContainer.features
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var date by remember { mutableStateOf(Dates.addDays(Dates.today(), 1)) }
    var time by remember { mutableStateOf("18:00") }
    var durationMin by remember { mutableStateOf(45) }
    var publishing by remember { mutableStateOf(false) }
    var publishResult by remember { mutableStateOf("") }
    var cancelTarget by remember { mutableStateOf<WalkRequestEntity?>(null) }
    var cancelError by remember { mutableStateOf(false) }

    val openPlanned = requests.filter { it.status == RequestStatus.OPEN.name }
    val acceptedPlanned = requests.filter { it.status == RequestStatus.ACCEPTED.name }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.buddy_schedule_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("${stringResource(R.string.buddy_schedule_area)}: $area")
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            showDatePicker(context, date) { date = it }
                        }) {
                            Text("${stringResource(R.string.buddy_schedule_date)}: $date")
                        }
                        OutlinedButton(onClick = {
                            showTimePicker(context, time) { time = it }
                        }) {
                            Text("${stringResource(R.string.buddy_schedule_time)}: $time")
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(stringResource(R.string.buddy_schedule_duration))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(30, 45, 60).forEach { mins ->
                            FilterChip(
                                selected = durationMin == mins,
                                onClick = { durationMin = mins },
                                label = { Text(formatNum(mins, arabic)) }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = {
                            scope.launch {
                                publishing = true
                                publishResult = ""
                                try {
                                    val req = features.createPlanned(date, time, durationMin)
                                    PlannedAcceptWorker.enqueue(context, req.id)
                                    publishResult = "ok"
                                    onRefresh()
                                } catch (e: Exception) {
                                    publishResult = "failed"
                                } finally {
                                    publishing = false
                                }
                            }
                        },
                        enabled = !publishing,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (publishing) stringResource(R.string.buddy_publishing)
                            else stringResource(R.string.buddy_publish)
                        )
                    }
                    if (publishResult == "ok") SuccessText(stringResource(R.string.buddy_published))
                    if (publishResult == "failed") ErrorText(stringResource(R.string.buddy_publish_error))
                }
            }
        }

        if (acceptedPlanned.isNotEmpty() || openPlanned.isNotEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.buddy_scheduled_list),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        if (cancelError) {
            item { ErrorText(stringResource(R.string.dt2_buddy_cancel_error)) }
        }
        // Accepted scheduled walks get the same Message / Start / Cancel
        // panel as accepted Walk Now requests — previously they only had
        // Cancel, so an accepted walk was a dead end.
        items(acceptedPlanned) { req ->
            AcceptedRequestCard(
                request = req,
                arabic = arabic,
                routes = routes,
                onMessage = { walkerId, name -> onOpenChat(walkerId, false, name) },
                onStartWalk = { walkerId -> onStartBuddyWalk(walkerId, req.id) },
                onCancel = { cancelTarget = req }
            )
        }
        items(openPlanned) { req ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("${req.date} ${req.time} · ${req.area}", fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.buddy_waiting))
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(onClick = { cancelTarget = req }) {
                        Text(stringResource(R.string.buddy_cancel_request))
                    }
                }
            }
        }
    }

    cancelTarget?.let { req ->
        ConfirmSheet(
            title = stringResource(R.string.buddy_cancel_title),
            message = stringResource(R.string.buddy_cancel_message),
            confirmLabel = stringResource(R.string.buddy_cancel_request),
            onConfirm = {
                scope.launch {
                    try {
                        features.cancelRequest(req.id)
                        cancelError = false
                        cancelTarget = null
                        onRefresh()
                    } catch (e: Exception) {
                        cancelTarget = null
                        cancelError = true
                    }
                }
            },
            onDismiss = { cancelTarget = null }
        )
    }
}

// ------------------------------------------------------------------ pickers

private fun showDatePicker(context: Context, current: String, onPicked: (String) -> Unit) {
    val parts = current.split("-")
    val y = parts.getOrNull(0)?.toIntOrNull() ?: Calendar.getInstance().get(Calendar.YEAR)
    val m = (parts.getOrNull(1)?.toIntOrNull() ?: 1) - 1
    val d = parts.getOrNull(2)?.toIntOrNull() ?: 1
    DatePickerDialog(context, { _, year, month, day ->
        onPicked("%04d-%02d-%02d".format(year, month + 1, day))
    }, y, m, d).show()
}

private fun showTimePicker(context: Context, current: String, onPicked: (String) -> Unit) {
    val parts = current.split(":")
    val h = parts.getOrNull(0)?.toIntOrNull() ?: 18
    val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
    TimePickerDialog(context, { _, hour, minute ->
        onPicked("%02d:%02d".format(hour, minute))
    }, h, m, true).show()
}
