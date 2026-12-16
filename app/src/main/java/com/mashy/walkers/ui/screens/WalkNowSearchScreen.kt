package com.mashy.walkers.ui.screens

import com.mashy.walkers.findActivity

import com.mashy.walkers.startActivityFromUi

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.AccountSwitchPolicy
import com.mashy.walkers.data.FirestoreRepository.CloudWalkRequest
import com.mashy.walkers.BuildConfig
import com.mashy.walkers.data.GeoHash
import com.mashy.walkers.data.PushPolicy
import com.mashy.walkers.data.RequestKind
import com.mashy.walkers.data.RequestStatus
import com.mashy.walkers.service.PushNotifier
import com.mashy.walkers.service.PushTopics
import com.mashy.walkers.ui.ConfirmSheet
import com.mashy.walkers.ui.SearchAreaMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * How long the screen searches before saying nobody has accepted yet.
 * The request stays OPEN — this only changes what the screen shows,
 * never the request itself.
 */
private const val SEARCH_TIMEOUT_MS = 90_000L

/** The other party's display name, never blank and never a raw id —
 * the same rule as BuddyScreen's otherName. */
private fun CloudWalkRequest.otherDisplayName(myUid: String, fallback: String): String {
    val raw = if (creatorUid == myUid) accepterName else creatorName
    return raw.takeIf { it.isNotBlank() } ?: fallback
}

/**
 * D7 — the Walk Now searching screen (Uber/inDrive-like): after the
 * user sends a Walk Now request, this screen shows their position on a
 * real OSM map with the chosen radius, and the request's live status.
 *
 * Contract (agreed with the Navigation agent, who owns Nav.kt):
 * `WalkNowSearchScreen(requestId, onBack, onOpenChat, onSignIn)` —
 * onOpenChat receives the requestId; navigation maps it to the existing
 * chat destination. onSignIn is required — Nav always wires it to
 * Routes.login in sign-in mode (Nav.kt:532) — and serves only the
 * signed-out branch.
 * The screen observes the real Firestore request the same way
 * BuddyScreen's "Waiting for someone to accept…" card does
 * (observeMyRequests), so every state below is honest:
 * - searching: "Waiting for someone to accept your request…" with a
 *   visible spinner;
 * - accepted: the accepter's REAL name + an "Open chat" button;
 * - no one found after [SEARCH_TIMEOUT_MS]: an honest message with
 *   Try again (keeps observing the same still-OPEN request) or Cancel;
 * - cancelled / expired / completed: the real terminal state + Back;
 * - leaving this screen while the request is still OPEN auto-cancels
 *   it (BZ / QA #10) — except on rotation, and never once accepted;
 * - load failure: a visible error with Retry; map failure: the map's
 *   own honest error with Retry.
 * - signed out: sign-in instead of a dead Retry — the request
 *   collector returns early while signed out, so Retry could never
 *   reload anything (A-L4).
 * NEVER shows fake walkers and NEVER simulates an accepter. Cancelling
 * is the user's own action (confirm sheet, then the real cancelRequest).
 * The screen never navigates on its own — Back and Open chat are the
 * only exits, both driven by the user.
 */
@Composable
fun WalkNowSearchScreen(
    requestId: String,
    onBack: () -> Unit,
    onOpenChat: (String) -> Unit,
    // A-L4: sign-in action for the signed-out branch. Nav wires it to
    // Routes.login in sign-in mode; required (non-null) since round 3,
    // L-3 removed the old onSignIn == null fallback branch.
    onSignIn: () -> Unit,
    // Accepted (manual, mutual, or creator sees accept) opens the
    // consented meetup map. Default keeps screenshot/sample callers
    // compiling; Nav always wires it.
    onAccepted: (String) -> Unit = {}
) {
    val firestore = AppContainer.firestoreRepository
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val authUser by AppContainer.authRepository.currentUser.collectAsState()
    val walkerFallback = stringResource(R.string.chat_walker_fallback)
    val profile by AppContainer.repository.profileFlow().collectAsState(initial = null)
    // B1.1 / B1-1: cloud actions (observe/cancel this request)
    // require the local profile linked to the signed-in account.
    // While an account switch awaits the user's choice the profile
    // is unlinked but Firebase is signed in as the new account, so
    // myUid stays null and the signed-out gate shows instead.
    val myUid = authUser?.uid?.takeIf { uid ->
        profile?.let { AccountSwitchPolicy.canUseCloud(it.firebaseUid, uid) } == true
    }
    val arabic = profile?.language == "ar"

    // Live request, same source as BuddyScreen's waiting card. Null =
    // not loaded yet (distinct from a genuinely missing request, which
    // is the "gone" state below once the first emission lands).
    var request by remember { mutableStateOf<CloudWalkRequest?>(null) }
    var requestLoaded by remember { mutableStateOf(false) }
    var requestError by remember { mutableStateOf(false) }
    var requestRetryNonce by remember { mutableIntStateOf(0) }
    var effectiveRequestId by remember(requestId) { mutableStateOf(requestId) }
    var mutualClaimInFlight by remember { mutableStateOf(false) }
    var mutualAttemptedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(myUid, requestRetryNonce) {
        val uid = myUid ?: return@LaunchedEffect
        requestLoaded = false
        request = null
        requestError = false
        try {
            firestore.observeMyRequests(uid).collect { result ->
                result.onSuccess { list ->
                    // Mutual-match race: my own request turning
                    // CANCELLED and the matched request turning
                    // ACCEPTED arrive together; the match must
                    // win over my cancelled request, otherwise
                    // this phone stays on the wrong screen.
                    val selected = BuddyViewModel.selectSearchRequest(
                        requests = list,
                        ownRequestId = requestId,
                        effectiveRequestId = effectiveRequestId,
                        mutualAttemptedIds = mutualAttemptedIds,
                        myUid = uid
                    )
                    if (selected != null && selected.id != effectiveRequestId) {
                        effectiveRequestId = selected.id
                    }
                    request = selected
                    requestLoaded = true
                    requestError = false
                }.onFailure {
                    requestError = true
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            requestError = true
        }
    }

    // Mutual Walk Now: if another searching walker is already
    // waiting, the later requester atomically accepts the earlier
    // request and cancels their own. The earlier phone simply sees
    // its request become ACCEPTED.
    LaunchedEffect(myUid, request?.id, request?.status, request?.geohash6) {
        val uid = myUid ?: return@LaunchedEffect
        val mine = request ?: return@LaunchedEffect
        if (mine.id != requestId || mine.creatorUid != uid ||
            mine.kind != RequestKind.NOW.name ||
            mine.status != RequestStatus.OPEN.name ||
            mine.geohash6.length != 6 || !GeoHash.isValid(mine.geohash6)
        ) return@LaunchedEffect
        val blockedIds = try {
            AppContainer.features.allBlockedIds().toSet()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return@LaunchedEffect
        }
        val cells = GeoHash.cellsCoveringRadius(mine.geohash6, 5.0)
        try {
            firestore.observeIncomingRequests(RequestKind.NOW.name, cells)
                .collect { result ->
                    val incoming = result.getOrNull() ?: return@collect
                    if (mutualClaimInFlight) return@collect
                    val candidate = BuddyViewModel.mutualClaimCandidate(
                        mine = mine,
                        incoming = incoming.filter { it.id !in mutualAttemptedIds },
                        myUid = uid,
                        blockedIds = blockedIds,
                        nowMs = System.currentTimeMillis()
                    ) ?: return@collect
                    mutualClaimInFlight = true
                    mutualAttemptedIds = mutualAttemptedIds + candidate.id
                    // Non-interruptible: this effect restarts when
                    // my request status changes (the claim itself
                    // cancels it), which used to cancel the claim
                    // coroutine before it could switch screens.
                    // The composition scope outlives effect restarts.
                    scope.launch {
                        try {
                            val matched = firestore.claimMutualMatch(
                                myRequestId = mine.id,
                                otherRequestId = candidate.id,
                                uid = uid,
                                name = mine.creatorName,
                                district = mine.district
                            )
                            if (matched) {
                                effectiveRequestId = candidate.id
                                PushNotifier.requestAccepted(candidate.id, uid)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Keep searching; attempted id prevents a tight retry loop.
                        } finally {
                            mutualClaimInFlight = false
                        }
                    }
                }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Incoming observation failure leaves normal searching intact.
        }
    }

    // BZ auto-cancel: leaving the search screen without an accept
    // cancels my still-OPEN Walk Now request, so it cannot linger
    // OPEN for other walkers. Rotation is NOT leaving (the activity
    // is changing configurations) and an accepted request is never
    // touched — the repository transaction re-checks OPEN + NOW +
    // creator, so a race with an accept resolves honestly. The
    // composition scope dies with the screen, so the cancel runs on
    // an IO scope that outlives disposal.
    val latestRequest by rememberUpdatedState(request)
    val latestUid by rememberUpdatedState(myUid)
    // Capture the uid at entry too: signing out / switching account
    // before leaving must not silently skip the auto-cancel (the
    // transaction + rules still only cancel my own OPEN NOW).
    var entryUid by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(myUid) {
        if (entryUid == null && myUid != null) entryUid = myUid
    }
    // 1 s tick: searching timer + an OPEN request flips to
    // the expired state while this screen stays open past
    // its 30-minute expiry.
    var nowTickMs by remember { mutableStateOf(System.currentTimeMillis()) }
    // R3a offline state (re-checked on the tick + resume).
    var online by remember { mutableStateOf(isOnlineNow(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            nowTickMs = System.currentTimeMillis()
            online = isOnlineNow(context)
        }
    }
    // BP push opt-in (re-read on resume; switch in Profile,
    // default off).
    var pushOptedIn by remember {
        mutableStateOf(PushTopics.isOptedIn(context))
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        online = isOnlineNow(context)
        pushOptedIn = PushTopics.isOptedIn(context)
    }
    DisposableEffect(requestId) {
        onDispose {
            val activity = context.findActivity()
            if (activity?.isChangingConfigurations == true) return@onDispose
            val uid = latestUid ?: entryUid ?: return@onDispose
            val req = latestRequest
            if (req != null && req.status != RequestStatus.OPEN.name) return@onDispose
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    firestore.autoCancelOwnNowRequest(requestId, uid)
                } catch (_: Exception) {
                    // Best-effort: expiry (30 min) is the backstop.
                }
            }
        }
    }

    // User position for the map: the same fresh-fix rule as the Walk
    // Now gate (last-known fix first, else a live acquisition). A null
    // centre is the honest "location unavailable" state, never a
    // guessed position.
    var centre by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var locating by remember { mutableStateOf(true) }
    var locationFailed by remember { mutableStateOf(false) }
    var locationRetryNonce by remember { mutableIntStateOf(0) }
    LaunchedEffect(locationRetryNonce) {
        locating = true
        locationFailed = false
        centre = null
        try {
            val fix = acquireFreshFix(context)
            if (fix != null) centre = fix.latitude to fix.longitude
            else locationFailed = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            locationFailed = true
        } finally {
            locating = false
        }
    }

    // "Nobody yet" timer, only while the request is OPEN: after
    // SEARCH_TIMEOUT_MS the screen says so and offers Try again
    // (re-arms the timer, keeps observing the same request) or Cancel.
    // Any status change restarts the effect and clears the flag.
    var searchTimedOut by remember { mutableStateOf(false) }
    var timeoutNonce by remember { mutableIntStateOf(0) }
    LaunchedEffect(request?.status, timeoutNonce) {
        if (request?.status == RequestStatus.OPEN.name) {
            delay(SEARCH_TIMEOUT_MS)
            searchTimedOut = true
        } else {
            searchTimedOut = false
        }
    }

    // Cancel (the user's own action): confirm sheet, then the real
    // cancelRequest. On success the live flow flips the request to
    // CANCELLED and the screen shows the cancelled state — no
    // navigation surprise, and the failure is a visible error.
    var showCancelConfirm by remember { mutableStateOf(false) }
    // Back while searching must confirm before cancelling —
    // the same sheet as the Cancel button, never a silent
    // auto-cancel trap.
    var cancelThenLeave by remember { mutableStateOf(false) }
    val searchingOpen = request?.status == RequestStatus.OPEN.name &&
        request?.id == requestId &&
        (request?.expiresAt ?: 0L) > nowTickMs
    fun requestLeave() {
        if (searchingOpen) {
            cancelThenLeave = true
            showCancelConfirm = true
        } else {
            onBack()
        }
    }
    BackHandler(enabled = searchingOpen) { requestLeave() }
    var cancelling by remember { mutableStateOf(false) }
    var cancelError by remember { mutableStateOf(false) }
    var cancelBannerNonce by remember { mutableStateOf(0L) }
    fun touchCancelBanner() { cancelBannerNonce = System.currentTimeMillis() }
    LaunchedEffect(cancelError, cancelBannerNonce) {
        if (cancelError) { delay(8000); cancelError = false }
    }

    // R3a: stateless design content; this wrapper keeps
    // Firestore observation, location, auto-cancel on leave
    // and the cancel transaction.
    val req = request
    val cardState = req?.let {
        walkNowCardState(it.status, it.expiresAt, nowTickMs, searchTimedOut)
    }
    val phase = when {
        myUid == null -> WalkNowPhase.SIGN_IN
        requestError && !online -> WalkNowPhase.OFFLINE
        requestError -> WalkNowPhase.LOAD_ERROR
        !requestLoaded && !online -> WalkNowPhase.OFFLINE
        !requestLoaded -> WalkNowPhase.LOADING
        req == null || cardState == null -> WalkNowPhase.GONE
        locationFailed && (cardState == WalkNowCardState.SEARCHING ||
            cardState == WalkNowCardState.NO_ONE_YET) ->
            WalkNowPhase.LOCATION_UNAVAILABLE
        else -> when (cardState) {
            WalkNowCardState.SEARCHING -> WalkNowPhase.SEARCHING
            WalkNowCardState.NO_ONE_YET -> WalkNowPhase.NO_ONE_YET
            WalkNowCardState.ACCEPTED -> WalkNowPhase.ACCEPTED
            WalkNowCardState.EXPIRED -> WalkNowPhase.EXPIRED
            WalkNowCardState.CANCELLED -> WalkNowPhase.CANCELLED
            WalkNowCardState.COMPLETED -> WalkNowPhase.COMPLETED
            WalkNowCardState.GONE -> WalkNowPhase.GONE
        }
    }
    // BZ2: accepter district + rounded distance come from
    // the participants-only private/match doc, never from
    // req.geohash6/district (the creator's own). Missing doc
    // (old request) = name only.
    val matchInfo = rememberMatchInfo(
        effectiveRequestId,
        enabled = req?.status == RequestStatus.ACCEPTED.name
    )
    val matchLine = req?.let {
        BuddyViewModel.acceptedMatchLine(it, myUid ?: "", matchInfo)
    }
    // Accept -> meetup map, once per accepted request. The map
    // itself asks for live-location consent; nothing exact is
    // shared by this navigation alone.
    var acceptedOpenedId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(req?.id, req?.status) {
        val accepted = req
        if (accepted != null &&
            accepted.status == RequestStatus.ACCEPTED.name &&
            acceptedOpenedId != accepted.id
        ) {
            acceptedOpenedId = accepted.id
            onAccepted(accepted.id)
        }
    }

    WalkNowContent(
        state = WalkNowState(
            arabic = arabic,
            phase = phase,
            rangeKm = req?.rangeKm ?: 3,
            searchingElapsedSec = if (req != null && req.createdAt > 0L) {
                ((nowTickMs - req.createdAt) / 1000L).coerceAtLeast(0L)
            } else {
                0L
            },
            accepterName = req?.otherDisplayName(
                myUid ?: "", walkerFallback
            ) ?: "",
            district = matchLine?.district ?: "",
            approxDistanceKm = matchLine?.approxDistanceKm,
            pushOptedIn = pushOptedIn,
            pushConfigured = PushPolicy.isPushConfigured(
                BuildConfig.PUSH_WORKER_URL
            ),
            // Same gate as BuddyScreen (Claude d89ea53): below
            // API 33 notifications need no runtime permission.
            // Read during composition; the per-second tick
            // recomposes, so granting in Settings is picked up.
            notificationsGranted =
                Build.VERSION.SDK_INT < 33 ||
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED,
            cancelling = cancelling,
            offline = !online,
            cancelError = cancelError,
            viewerIsCreator = req != null &&
                !myUid.isNullOrBlank() &&
                req.creatorUid == myUid
        ),
        callbacks = WalkNowCallbacks(
            onBack = { requestLeave() },
            onOpenChat = { onOpenChat(effectiveRequestId) },
            onCancelRequest = {
                cancelThenLeave = false
                showCancelConfirm = true
            },
            onTryAgain = {
                if (phase == WalkNowPhase.EXPIRED) {
                    // Expired requests cannot revive: back to
                    // Buddy to send a fresh one.
                    onBack()
                } else {
                    searchTimedOut = false
                    timeoutNonce++
                }
            },
            onRetryLoad = {
                online = isOnlineNow(context)
                requestRetryNonce++
            },
            onRetryLocation = { locationRetryNonce++ },
            onOpenLocationSettings = {
                context.startActivityFromUi(
                    Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                )
            },
            onSignIn = onSignIn
        ),
        mapContent = {
            val mapCentre = centre
            when {
                locating -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            stringResource(
                                R.string.buddy_getting_location
                            ),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                locationFailed || mapCentre == null -> Box(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(
                            R.string.buddy_search_location_unavailable
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme
                            .onSurfaceVariant
                    )
                }
                else -> SearchAreaMap(
                    centerLat = mapCentre.first,
                    centerLng = mapCentre.second,
                    radiusKm = req?.rangeKm ?: 3,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    )

    // Cancel confirm sheet: names nothing (an OPEN request has no other
    // party yet) — the generic message, same as Buddy's cancel sheet.
    if (showCancelConfirm) {
        ConfirmSheet(
            title = stringResource(R.string.buddy_cancel_title),
            message = stringResource(R.string.buddy_cancel_message),
            confirmLabel = stringResource(R.string.buddy_cancel_request),
            onConfirm = {
                // Close synchronously, before the coroutine runs: the
                // sheet otherwise stays open with a permanently disabled
                // Confirm if the coroutine hangs or is cancelled.
                showCancelConfirm = false
                val uid = myUid ?: return@ConfirmSheet
                cancelling = true
                scope.launch {
                    try {
                        // cancelRequest returns false when the request
                        // is already gone or terminal — a plain failure,
                        // never a fake success. On success the live
                        // flow flips the request to CANCELLED and the
                        // screen shows the cancelled state.
                        if (!firestore.cancelRequest(requestId, uid)) {
                            cancelError = true
                            touchCancelBanner()
                        } else if (cancelThenLeave) {
                            onBack()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        cancelError = true
                        touchCancelBanner()
                    } finally {
                        cancelling = false
                    }
                }
            },
            onDismiss = {
                showCancelConfirm = false
                cancelThenLeave = false
            }
        )
    }
}

/** R3a: honest offline check for the Walk Now error state. */
private fun isOnlineNow(context: Context): Boolean = try {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE)
        as? ConnectivityManager
    val network = manager?.activeNetwork
    val caps = network?.let { manager.getNetworkCapabilities(it) }
    caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
} catch (_: Exception) {
    true
}
