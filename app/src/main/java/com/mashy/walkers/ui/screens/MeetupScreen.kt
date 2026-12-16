package com.mashy.walkers.ui.screens

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.mashy.walkers.data.AccountSwitchPolicy
import com.mashy.walkers.data.RequestStatus
import com.mashy.walkers.data.StartTogetherPolicy
import com.mashy.walkers.data.WalkKind
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatDisplayTime
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import kotlin.math.roundToInt
import com.mashy.walkers.service.TrackingService
import com.mashy.walkers.ui.ConfirmSheet
import com.mashy.walkers.ui.ErrorText
import com.mashy.walkers.ui.MashyScreenSidePadding
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.PrimaryButton
import com.mashy.walkers.ui.design.SecondaryButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Meet-on-map screen opened after a Buddy accept. The map opens
 * immediately, but exact location is shared only after the explicit
 * Share tap in [LiveLocationControls]. At <=100 m with fresh,
 * accurate fixes, the proximity prompt asks “Did you find them?”:
 * Yes starts the walk together, No opens the request chat.
 */
@Composable
fun MeetupScreen(
    requestId: String,
    onBack: () -> Unit,
    onOpenChat: (String, String) -> Unit,
    onStartWalk: () -> Unit,
    onSignIn: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val authUser by AppContainer.authRepository.currentUser.collectAsState()
    val profile by AppContainer.repository.profileFlow()
        .collectAsState(initial = null)
    val arabic = profile?.language == "ar"
    val myUid = authUser?.uid?.takeIf { uid ->
        profile?.let {
            AccountSwitchPolicy.canUseCloud(it.firebaseUid, uid)
        } == true
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.back)
                )
            }
            FitText(
                text = stringResource(R.string.buddy_meet_on_map),
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontWeight = FontWeight.Bold
                ),
                modifier = Modifier.weight(1f)
            )
        }

        // All hooks run unconditionally before any early return, so
        // auth/profile loading can never change hook order. The
        // session is disabled until a linked uid exists.
        val session = rememberLiveLocationSession(
            requestId = requestId,
            myUid = myUid ?: "",
            proximityEnabled = true,
            autoResumeConsent = true,
            enabled = myUid != null
        )
        var starting by remember { mutableStateOf(false) }
        var startError by remember { mutableStateOf(false) }
        var cancelError by remember { mutableStateOf(false) }
        var showCancelConfirm by remember { mutableStateOf(false) }
        val partnerName = session.partnerName.ifBlank {
            stringResource(R.string.chat_walker_fallback)
        }

        if (authUser != null && profile == null) {
            Box(
                Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
            return@Column
        }
        if (myUid == null) {
            SignInGateBox(onSignIn = onSignIn)
            return@Column
        }

        // Start-together gate: planned window + known distance.
        val startGate = session.request?.let { req ->
            StartTogetherPolicy.gate(
                kind = req.kind,
                plannedAtMs = req.plannedAt,
                durationMin = req.durationMin,
                nowMs = session.nowMs,
                knownDistanceM = session.distanceM
            )
        } ?: StartTogetherPolicy.Gate.OK

        fun startWalkTogether(fromPrompt: Boolean) {
            if (starting) return
            if (startGate != StartTogetherPolicy.Gate.OK) {
                if (fromPrompt) session.onPromptStartFailed()
                return
            }
            val partnerUid = session.partnerUid
            if (partnerUid.isNullOrBlank() ||
                session.request?.status != RequestStatus.ACCEPTED.name
            ) {
                startError = true
                if (fromPrompt) session.onPromptStartFailed()
                return
            }
            starting = true
            startError = false
            scope.launch {
                try {
                    val liveSession = AppContainer.repository
                        .startLiveWalk(WalkKind.BUDDY, partnerUid, null)
                    if (liveSession.buddyId != partnerUid ||
                        liveSession.requestId != null
                    ) {
                        startError = true
                        if (fromPrompt) session.onPromptStartFailed()
                        return@launch
                    }
                    context.getSharedPreferences(
                        BUDDY_PREFS_NAME, Context.MODE_PRIVATE
                    ).edit()
                        .putString(KEY_LIVE_CLOUD_REQUEST_ID, requestId)
                        .putLong(
                            KEY_LIVE_CLOUD_REQUEST_STARTED_AT,
                            liveSession.startedAt
                        )
                        .apply()
                    TrackingService.start(context, liveWalk = true)
                    // Consent/sharing carries into Live Walk; its
                    // controls can stop it and finish/discard deletes
                    // the exact-location document.
                    session.prepareHandoffToWalk()
                    onStartWalk()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    startError = true
                    if (fromPrompt) session.onPromptStartFailed()
                } finally {
                    starting = false
                }
            }
        }

        fun openChat() {
            // Opening chat pauses exact-location sharing; returning
            // to the map asks for a fresh Share tap.
            session.stopSharing(clearConsent = true)
            onOpenChat(requestId, partnerName)
        }

        if (!session.requestLoaded) {
            Box(
                Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.meetup_loading))
                }
            }
            return@Column
        }
        if (session.request == null || session.requestError) {
            Column(
                Modifier.fillMaxSize()
                    .padding(horizontal = MashyScreenSidePadding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                ErrorText(stringResource(R.string.meetup_unavailable))
                Spacer(Modifier.height(12.dp))
                SecondaryButton(
                    text = stringResource(R.string.back),
                    onClick = onBack
                )
            }
            return@Column
        }

        FitText(
            text = stringResource(R.string.meetup_title, partnerName),
            style = MaterialTheme.typography.titleLarge.copy(
                fontWeight = FontWeight.Bold
            ),
            modifier = Modifier.padding(
                horizontal = MashyScreenSidePadding
            )
        )
        Spacer(Modifier.height(8.dp))

        LiveLocationMap(
            session = session,
            fallbackCenter = remember { lastKnownMapCenter(context) },
            modifier = Modifier.fillMaxWidth().weight(1f)
        )

        Column(
            modifier = Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    horizontal = MashyScreenSidePadding,
                    vertical = 12.dp
                ),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            LiveLocationControls(
                session = session,
                arabic = arabic,
                onPromptYes = { startWalkTogether(fromPrompt = true) },
                onPromptNo = { openChat() }
            )
            if (startError) {
                ErrorText(stringResource(R.string.meetup_start_error))
            }
            if (cancelError) {
                ErrorText(stringResource(R.string.dt2_buddy_cancel_error))
            }
            if (!session.terminal) {
                if (startGate != StartTogetherPolicy.Gate.OK &&
                    session.request?.status ==
                    RequestStatus.ACCEPTED.name
                ) {
                    Text(
                        text = when (startGate) {
                            StartTogetherPolicy.Gate.TOO_EARLY ->
                                stringResource(
                                    R.string.start_together_too_early_fmt,
                                    formatDisplayDate(
                                        session.request?.date.orEmpty(),
                                        arabic
                                    ) + " " + formatDisplayTime(
                                        session.request?.time.orEmpty(),
                                        arabic
                                    )
                                )
                            StartTogetherPolicy.Gate.TOO_LATE ->
                                stringResource(
                                    R.string.start_together_too_late
                                )
                            else -> stringResource(
                                R.string.start_together_too_far_fmt,
                                (session.distanceM ?: 0.0).let { d ->
                                    if (d < 1000.0) {
                                        formatNum(d.roundToInt(), arabic) +
                                            " " + stringResource(
                                                R.string.unit_m
                                            )
                                    } else {
                                        formatKm(d / 1000.0, arabic) +
                                            " " + stringResource(
                                                R.string.unit_km
                                            )
                                    }
                                }
                            )
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme
                            .onSurfaceVariant
                    )
                }
                PrimaryButton(
                    text = stringResource(R.string.chat_start_together),
                    enabled = !starting && !session.blocked &&
                        startGate == StartTogetherPolicy.Gate.OK &&
                        session.request?.status ==
                        RequestStatus.ACCEPTED.name,
                    loading = starting,
                    onClick = { startWalkTogether(fromPrompt = false) }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        SecondaryButton(
                            text = stringResource(R.string.buddy_message),
                            onClick = { openChat() }
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        SecondaryButton(
                            text = stringResource(R.string.chat_cancel_walk),
                            onClick = { showCancelConfirm = true }
                        )
                    }
                }
            } else {
                SecondaryButton(
                    text = stringResource(R.string.back),
                    onClick = onBack
                )
            }
        }

        if (showCancelConfirm) {
            ConfirmSheet(
                title = stringResource(R.string.chat_end_confirm_title),
                message = stringResource(R.string.chat_end_confirm_body),
                confirmLabel = stringResource(R.string.chat_cancel_walk),
                onConfirm = {
                    showCancelConfirm = false
                    val uid = myUid
                    scope.launch {
                        try {
                            session.stopSharing(clearConsent = true)
                            val ok = AppContainer.firestoreRepository
                                .cancelRequest(requestId, uid)
                            if (ok) {
                                session.clearSessionPrefs()
                                onBack()
                            } else {
                                cancelError = true
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            cancelError = true
                        }
                    }
                },
                onDismiss = { showCancelConfirm = false }
            )
        }
    }
}
