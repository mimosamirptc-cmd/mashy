package com.mashy.walkers.ui.screens

import android.content.Context
import android.content.Intent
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
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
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
import com.mashy.walkers.data.LiveWalkSessionEntity
import com.mashy.walkers.data.WalkKind
import com.mashy.walkers.service.SosHelper
import com.mashy.walkers.service.TrackingService
import com.mashy.walkers.ui.ErrorText
import com.mashy.walkers.ui.SuccessText
import com.mashy.walkers.ui.formatDuration
import com.mashy.walkers.ui.formatKcal
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Send a control action to the tracking service (owned by the services agent). */
private fun sendServiceAction(context: Context, action: String) {
    val intent = Intent(context, TrackingService::class.java).setAction(action)
    context.startService(intent)
}

@Composable
fun LiveWalkScreen(onWalkFinished: () -> Unit) {
    val repository = AppContainer.repository
    val features = AppContainer.features
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val profile by repository.profileFlow().collectAsState(initial = null)
    val contacts by features.contactsFlow().collectAsState(initial = emptyList())
    val arabic = profile?.language == "ar"

    var session by remember { mutableStateOf<LiveWalkSessionEntity?>(null) }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    var finishing by remember { mutableStateOf(false) }
    var finishError by remember { mutableStateOf("") }
    var finishDone by remember { mutableStateOf(false) }
    var starting by remember { mutableStateOf(false) }
    var startError by remember { mutableStateOf("") }
    var sosOpen by remember { mutableStateOf(false) }
    var sosSentNames by remember { mutableStateOf("") }
    var sosSending by remember { mutableStateOf(false) }
    var sosError by remember { mutableStateOf("") }
    var drillResult by remember { mutableStateOf("") }
    var showStillWalking by remember { mutableStateOf(false) }
    var stillWalkingDismissedFor by remember { mutableStateOf<Long?>(null) }

    // Start a walk if none is running (Home / Buddy start the session before
    // navigating here; this covers opening the screen directly).
    LaunchedEffect(Unit) {
        val existing = repository.getLiveSession()
        if (existing == null) {
            starting = true
            try {
                repository.startLiveWalk(WalkKind.SOLO, null, null)
                TrackingService.start(context)
            } catch (e: Exception) {
                startError = e.message ?: ""
            } finally {
                starting = false
            }
        }
        session = repository.getLiveSession()
    }

    // 1-second tick: refresh the session and the timer.
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            nowMs = System.currentTimeMillis()
            session = repository.getLiveSession()
        }
    }

    // "Still walking?" — the service auto-pauses after ~60 s with no steps.
    // Show the dialog once per pause, only while the walk is paused.
    LaunchedEffect(session?.paused, session?.startedAt) {
        val s = session
        if (s != null && s.paused && stillWalkingDismissedFor != s.startedAt) {
            showStillWalking = true
        } else {
            showStillWalking = false
        }
    }

    fun finishWalk() {
        scope.launch {
            finishing = true
            finishError = ""
            try {
                val saved = repository.finishLiveWalk()
                if (saved != null) {
                    sendServiceAction(context, "STOP")
                    finishDone = true
                    onWalkFinished()
                } else {
                    finishError = "no-session"
                }
            } catch (e: Exception) {
                // The walk stays running and the steps stay safe: the user taps again.
                finishError = "failed"
            } finally {
                finishing = false
            }
        }
    }

    val s = session
    val elapsedSec = if (s != null) ((nowMs - s.startedAt) / 1000).coerceAtLeast(0) else 0L
    val steps = s?.steps ?: 0
    val hasGps = (s?.gpsKm ?: 0.0) > 0.0
    val distanceKm = if (hasGps) s!!.gpsKm else Constants.kmForSteps(steps)
    val kcal = Constants.kcalForSteps(steps, profile?.weightKg ?: Constants.DEFAULT_WEIGHT_KG)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = stringResource(R.string.live_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.fillMaxWidth()
        )

        if (starting) {
            Spacer(modifier = Modifier.height(24.dp))
            Text(stringResource(R.string.loading))
        } else if (s == null) {
            Spacer(modifier = Modifier.height(24.dp))
            Text(stringResource(R.string.live_no_session))
            Spacer(modifier = Modifier.height(16.dp))
            Button(onClick = {
                scope.launch {
                    starting = true
                    try {
                        repository.startLiveWalk(WalkKind.SOLO, null, null)
                        TrackingService.start(context)
                        session = repository.getLiveSession()
                    } catch (e: Exception) {
                        startError = e.message ?: ""
                    } finally {
                        starting = false
                    }
                }
            }) { Text(stringResource(R.string.live_start)) }
            if (startError.isNotBlank()) ErrorText(startError)
        } else {
            Spacer(modifier = Modifier.height(16.dp))

            if (s.paused) {
                Text(
                    text = stringResource(R.string.live_paused),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }

            // Live steps + timer
            Text(
                text = formatNum(steps, arabic),
                style = MaterialTheme.typography.displayMedium,
                fontWeight = FontWeight.Bold
            )
            Text(stringResource(R.string.live_steps), style = MaterialTheme.typography.bodyMedium)
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = formatDuration(elapsedSec, arabic),
                style = MaterialTheme.typography.headlineMedium
            )
            Text(stringResource(R.string.live_time), style = MaterialTheme.typography.bodyMedium)

            Spacer(modifier = Modifier.height(16.dp))

            // Distance: GPS km when present, otherwise estimated km.
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = if (hasGps) stringResource(R.string.live_gps_distance)
                        else stringResource(R.string.live_estimated_distance),
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = formatKm(distanceKm, arabic) + " " +
                            stringResource(R.string.common_km),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Calories burned so far, at 0.044 kcal/step (weight-scaled).
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.live_calories),
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = formatKcal(kcal, arabic) + " " +
                            stringResource(R.string.common_kcal),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Pause / Resume
            Row(modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            if (s.paused) {
                                repository.setLivePaused(false)
                                sendServiceAction(context, "RESUME")
                            } else {
                                repository.setLivePaused(true)
                                sendServiceAction(context, "PAUSE")
                            }
                            session = repository.getLiveSession()
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        if (s.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                        contentDescription = null
                    )
                    Text(
                        if (s.paused) stringResource(R.string.live_resume)
                        else stringResource(R.string.live_pause)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Finish, with a visible pending state and a clear error if it fails.
            Button(
                onClick = { finishWalk() },
                enabled = !finishing,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    if (finishing) stringResource(R.string.live_finishing)
                    else stringResource(R.string.live_finish)
                )
            }
            if (finishError == "failed") {
                ErrorText(stringResource(R.string.live_finish_error))
            } else if (finishError == "no-session") {
                ErrorText(stringResource(R.string.live_no_session))
            }
            if (finishDone) SuccessText(stringResource(R.string.live_finish_done))

            Spacer(modifier = Modifier.height(16.dp))

            // SOS
            OutlinedButton(
                onClick = { sosOpen = true; sosSentNames = ""; sosError = ""; drillResult = "" },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Filled.Warning, contentDescription = null)
                Text(stringResource(R.string.live_sos))
            }

            if (sosOpen) {
                Spacer(modifier = Modifier.height(12.dp))
                SosCard(
                    contacts = contacts,
                    sosSentNames = sosSentNames,
                    sosSending = sosSending,
                    sosError = sosError,
                    drillResult = drillResult,
                    onDrill = {
                        drillResult = "done"
                    },
                    onDrillResultChange = { drillResult = it },
                    onSendSos = {
                        scope.launch {
                            sosSending = true
                            sosError = ""
                            // Real SOS: an SMS to every trusted contact via
                            // SosHelper — never just a local notification
                            // claiming it was sent.
                            when (val result = SosHelper.sendSos(context)) {
                                is SosHelper.Result.Sent -> {
                                    sosSentNames = result.names.joinToString(", ")
                                }
                                SosHelper.Result.NoContacts -> {
                                    sosError = "no_contact"
                                }
                                SosHelper.Result.PermissionMissing -> {
                                    sosError = "no_permission"
                                }
                                is SosHelper.Result.Failed -> {
                                    sosError = if (result.sent.isNotEmpty()) {
                                        "partial:${result.sent.joinToString(", ")}"
                                    } else {
                                        "failed"
                                    }
                                }
                            }
                            sosSending = false
                        }
                    },
                    onAddContact = { name, phone ->
                        features.addContact(name, phone)
                    },
                    onClose = { sosOpen = false }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Live share — labelled as a demo, never presented as a real link.
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Filled.Share, contentDescription = null)
                    Text(
                        text = stringResource(R.string.live_share_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
                Text(
                    text = stringResource(R.string.live_share_demo),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp)
                )
            }
        }
    }

    // "Still walking?" dialog on auto-pause.
    if (showStillWalking && s != null) {
        AlertDialog(
            onDismissRequest = {
                showStillWalking = false
                stillWalkingDismissedFor = s.startedAt
            },
            title = { Text(stringResource(R.string.live_still_walking_title)) },
            text = { Text(stringResource(R.string.live_still_walking_body)) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        repository.setLivePaused(false)
                        sendServiceAction(context, "RESUME")
                        session = repository.getLiveSession()
                    }
                    showStillWalking = false
                    stillWalkingDismissedFor = s.startedAt
                }) { Text(stringResource(R.string.live_still_walking_yes)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showStillWalking = false
                    stillWalkingDismissedFor = s.startedAt
                    finishWalk()
                }) { Text(stringResource(R.string.live_still_walking_no)) }
            }
        )
    }
}

@Composable
private fun SosCard(
    contacts: List<com.mashy.walkers.data.TrustedContactEntity>,
    sosSentNames: String,
    sosSending: Boolean,
    sosError: String,
    drillResult: String,
    onDrill: () -> Unit,
    onDrillResultChange: (String) -> Unit,
    onSendSos: () -> Unit,
    onAddContact: suspend (String, String) -> Result<Long>,
    onClose: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.live_sos_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(8.dp))

            if (contacts.isEmpty()) {
                // No trusted contacts: inline add-contact form inside the SOS card.
                Text(stringResource(R.string.live_sos_no_contact))
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.setup_contact_name)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text(stringResource(R.string.setup_contact_phone)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                if (drillResult == "contact-error") {
                    ErrorText(stringResource(R.string.setup_contact_error))
                }
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = {
                        scope.launch {
                            val result = onAddContact(name, phone)
                            if (result.isSuccess) {
                                name = ""
                                phone = ""
                            } else {
                                onDrillResultChange("contact-error")
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(R.string.setup_add_contact)) }
            } else {
                // Contacts exist: show exactly who would be alerted.
                Text(stringResource(R.string.live_sos_would_alert))
                contacts.forEach { contact ->
                    Text("• ${contact.name} (${contact.phone})")
                }
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(onClick = onDrill, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.live_sos_drill))
                }
                if (drillResult == "done") {
                    SuccessText(
                        stringResource(
                            R.string.live_sos_drill_result,
                            contacts.joinToString(", ") { it.name }
                        )
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = onSendSos,
                    enabled = !sosSending,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (sosSending) stringResource(R.string.dt2_live_sos_sending)
                        else stringResource(R.string.live_sos_send)
                    )
                }
                if (sosSentNames.isNotBlank()) {
                    SuccessText(
                        stringResource(R.string.dt2_live_sos_sent_fmt, sosSentNames)
                    )
                }
                if (sosError.isNotBlank()) {
                    ErrorText(
                        when {
                            sosError == "no_contact" -> stringResource(R.string.live_sos_no_contact)
                            sosError == "no_permission" -> stringResource(R.string.dt2_live_sos_no_permission)
                            sosError == "failed" -> stringResource(R.string.dt2_live_sos_failed)
                            sosError.startsWith("partial:") -> stringResource(
                                R.string.dt2_live_sos_partial_fmt,
                                sosError.removePrefix("partial:")
                            )
                            else -> ""
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            TextButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.close))
            }
        }
    }
}
