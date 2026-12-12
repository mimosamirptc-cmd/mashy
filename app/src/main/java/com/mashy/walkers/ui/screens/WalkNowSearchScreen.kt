package com.mashy.walkers.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import android.app.Activity
import android.content.ContextWrapper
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.AccountSwitchPolicy
import com.mashy.walkers.data.FirestoreRepository.CloudWalkRequest
import com.mashy.walkers.data.RequestStatus
import com.mashy.walkers.ui.ConfirmSheet
import com.mashy.walkers.ui.ErrorText
import com.mashy.walkers.ui.MashyCard
import com.mashy.walkers.ui.MashyScreenSidePadding
import com.mashy.walkers.ui.SearchAreaMap
import com.mashy.walkers.ui.formatNum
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
    onSignIn: () -> Unit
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
    LaunchedEffect(myUid, requestRetryNonce) {
        val uid = myUid ?: return@LaunchedEffect
        requestLoaded = false
        request = null
        requestError = false
        try {
            firestore.observeMyRequests(uid).collect { result ->
                result.onSuccess { list ->
                    request = list.firstOrNull { it.id == requestId }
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
    // Minute tick so an OPEN request flips to the expired state
    // while this screen stays open past its 30-minute expiry.
    var nowTickMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            nowTickMs = System.currentTimeMillis()
        }
    }
    DisposableEffect(requestId) {
        onDispose {
            val activity = generateSequence(context) {
                (it as? ContextWrapper)?.baseContext
            }.filterIsInstance<Activity>().firstOrNull()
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
    var cancelling by remember { mutableStateOf(false) }
    var cancelError by remember { mutableStateOf(false) }
    var cancelBannerNonce by remember { mutableStateOf(0L) }
    fun touchCancelBanner() { cancelBannerNonce = System.currentTimeMillis() }
    LaunchedEffect(cancelError, cancelBannerNonce) {
        if (cancelError) { delay(8000); cancelError = false }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Top bar, same shape as Buddy's header.
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.back)
                )
            }
            Text(
                text = stringResource(R.string.buddy_search_title),
                // Defect 8: the shared headlineMedium screen title,
                // like the other detail screens.
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
        when {
            myUid == null -> {
                // A-L4: signed out mid-search — Retry is dead here
                // (the collector above returns early while myUid is
                // null, so bumping the nonce reloads nothing), so the
                // branch offers sign-in instead of a button that does
                // nothing. Nav always wires onSignIn (Nav.kt:532), so
                // the shared SignInGate is the only path here. The old
                // onSignIn == null fallback — a "Back to sign in"
                // button back to Buddy — was dead code and is removed
                // (round 3, L-3), along with its string.
                SignInGate(onSignIn = onSignIn)
            }
            requestError -> {
                // The listener failed: an honest error with Retry and
                // Back — never a fake searching state for a request
                // that cannot be read.
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = MashyScreenSidePadding),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ErrorText(stringResource(R.string.buddy_search_load_error))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { requestRetryNonce++ }) {
                            Text(
                                stringResource(R.string.retry),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(onClick = onBack) {
                            Text(
                                stringResource(R.string.back),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            !requestLoaded -> {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = MashyScreenSidePadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    Text(
                        stringResource(R.string.loading),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            request == null -> {
                // The first emission landed without this id: the
                // request is gone (deleted, or never mine) — said
                // plainly, with Back.
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = MashyScreenSidePadding),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        stringResource(R.string.buddy_search_gone),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    OutlinedButton(onClick = onBack) {
                        Text(
                            stringResource(R.string.back),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            else -> {
                val req = request!!
                // Full-bleed map + floating bottom card (Uber's
                // searching-screen shape). DELIBERATE EXCEPTION to the
                // "16dp map frames everywhere" rule (D-L5): the map
                // fills the whole area under the top bar edge-to-edge,
                // and the status lives in a card floating over its
                // bottom — the 320dp framed map left half the screen
                // empty black (Mahmoud, build 33). The top bar stays
                // as it is above the map; the attribution sits at the
                // map's TOP (see SearchAreaMap) so the card can never
                // cover it. Visual finish only: every state below is
                // the same content as before, just re-laid-out.
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) {
                    // Map layer: user position + chosen radius,
                    // full-bleed. The map has its own loading / error
                    // states (see SearchAreaMap).
                    val mapCentre = centre
                    Box(
                        modifier = Modifier.fillMaxSize()
                    ) {
                        when {
                            locating -> {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(20.dp))
                                        Text(
                                            stringResource(R.string.buddy_getting_location),
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            locationFailed || mapCentre == null -> {
                                Box(
                                    modifier = Modifier.fillMaxSize().padding(16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = stringResource(R.string.buddy_search_location_unavailable),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        OutlinedButton(onClick = { locationRetryNonce++ }) {
                                            Text(
                                                stringResource(R.string.retry),
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                            else -> {
                                // mapCentre is non-null here (the branch
                                // above covers null); the check keeps the
                                // compiler from relying on the when's
                                // disjunction to prove it.
                                val c = mapCentre
                                if (c != null) {
                                    SearchAreaMap(
                                        centerLat = c.first,
                                        centerLng = c.second,
                                        radiusKm = req.rangeKm,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        }
                    }
                    // Bottom card overlay: range + live status +
                    // actions, floating over the map's bottom. The
                    // card scrolls internally only if its content ever
                    // outgrows the map area (very large fonts). Its
                    // height is capped at 75% of the map area so the
                    // attribution pill at the map's top (4–23dp band)
                    // can never be covered, even when the card's
                    // content is at its tallest.
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .fillMaxHeight(0.75f)
                            .padding(horizontal = 16.dp, vertical = 16.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        MashyCard {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = stringResource(
                                        R.string.buddy_search_range,
                                        formatNum(req.rangeKm, arabic)
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                                when {
                                    // BZ: OPEN on the server but past
                                    // its expiry reads as expired here
                                    // (the flip to EXPIRED is cleanup).
                                    req.status == RequestStatus.OPEN.name &&
                                        com.mashy.walkers.data.WalkRequestTiming.isExpired(
                                            req.expiresAt, nowTickMs
                                        ) -> {
                                        Text(
                                            text = stringResource(R.string.buddy_search_expired),
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        OutlinedButton(
                                            onClick = onBack,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                stringResource(R.string.back),
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    req.status == RequestStatus.OPEN.name -> {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            CircularProgressIndicator(modifier = Modifier.size(20.dp))
                                            Text(
                                                text = stringResource(R.string.buddy_search_searching),
                                                // Defect 8: status lines use the shared
                                                // titleLarge scale.
                                                style = MaterialTheme.typography.titleLarge,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                        Text(
                                            text = stringResource(R.string.buddy_search_leave_cancels),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (searchTimedOut) {
                                            Text(
                                                text = stringResource(R.string.buddy_search_no_one_yet),
                                                style = MaterialTheme.typography.bodyMedium,
                                            )
                                            // R50: stacked full-width buttons, not a
                                            // Row — the labels crush at a large font.
                                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                OutlinedButton(
                                                    onClick = {
                                                        searchTimedOut = false
                                                        timeoutNonce++
                                                    },
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Text(
                                                        stringResource(R.string.retry),
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                OutlinedButton(
                                                    onClick = { showCancelConfirm = true },
                                                    enabled = !cancelling,
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Text(
                                                        stringResource(R.string.buddy_cancel_request),
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        } else {
                                            OutlinedButton(
                                                onClick = { showCancelConfirm = true },
                                                enabled = !cancelling,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text(
                                                    stringResource(R.string.buddy_cancel_request),
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                    req.status == RequestStatus.ACCEPTED.name -> {
                                        // The accepter's real name, straight from the
                                        // cloud row — never a placeholder.
                                        Text(
                                            text = stringResource(
                                                R.string.buddy_search_accepted,
                                                req.otherDisplayName(myUid ?: "", walkerFallback)
                                            ),
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        // Defect 8: the primary action is a full-width
                                        // 56dp button, like Home's.
                                        Button(
                                            onClick = { onOpenChat(requestId) },
                                            modifier = Modifier.fillMaxWidth().height(56.dp)
                                        ) {
                                            Text(
                                                stringResource(R.string.buddy_search_open_chat),
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = onBack,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                stringResource(R.string.back),
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    req.status == RequestStatus.CANCELLED.name -> {
                                        Text(
                                            text = stringResource(R.string.buddy_search_cancelled),
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        OutlinedButton(
                                            onClick = onBack,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                stringResource(R.string.back),
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    req.status == RequestStatus.EXPIRED.name -> {
                                        Text(
                                            text = stringResource(R.string.buddy_search_expired),
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        OutlinedButton(
                                            onClick = onBack,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                stringResource(R.string.back),
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    req.status == RequestStatus.COMPLETED.name -> {
                                        Text(
                                            text = stringResource(R.string.buddy_search_completed),
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        OutlinedButton(
                                            onClick = onBack,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                stringResource(R.string.back),
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    else -> {
                                        // An unknown status is not a searching state.
                                        Text(
                                            stringResource(R.string.buddy_search_gone),
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        OutlinedButton(
                                            onClick = onBack,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                stringResource(R.string.back),
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                                if (cancelError) {
                                    ErrorText(stringResource(R.string.dt2_buddy_cancel_error))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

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
            onDismiss = { showCancelConfirm = false }
        )
    }
}
