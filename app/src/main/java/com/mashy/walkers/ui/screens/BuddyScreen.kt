package com.mashy.walkers.ui.screens

import com.mashy.walkers.startActivityFromUi

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.AcceptGuardPolicy
import com.mashy.walkers.data.AccountSwitchPolicy
import com.mashy.walkers.data.FirestoreRepository.CloudProfile
import com.mashy.walkers.data.FirestoreRepository.ProfileStats
import com.mashy.walkers.data.FirestoreRepository.CloudWalkRequest
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.Dates
import com.mashy.walkers.BuildConfig
import com.mashy.walkers.data.FirestoreRepository.CreateRequestResult
import com.mashy.walkers.data.GeoHash
import com.mashy.walkers.data.BlockCancelPolicy
import com.mashy.walkers.data.PushPolicy
import com.mashy.walkers.data.StartTogetherPolicy
import com.mashy.walkers.data.WalkChatReadStore
import com.mashy.walkers.ui.rememberWalkChatUnreadCount
import com.mashy.walkers.data.WalkRequestTiming
import com.mashy.walkers.data.RequestKind
import com.mashy.walkers.data.RequestStatus
import com.mashy.walkers.data.WalkKind
import com.mashy.walkers.data.WalkRequestEntity
import com.mashy.walkers.data.WalkStatus
import com.mashy.walkers.service.DistrictResolver
import com.mashy.walkers.service.GpsTracker
import com.mashy.walkers.service.PushNotifier
import com.mashy.walkers.service.PushTopics
import com.mashy.walkers.service.TrackingService
import com.mashy.walkers.ui.ConfirmSheet
import com.mashy.walkers.ui.ErrorText
import com.mashy.walkers.ui.MashyCard
import com.mashy.walkers.ui.MashyCardGap
import com.mashy.walkers.ui.MashyCardShape
import com.mashy.walkers.ui.MashyScreenSidePadding
import com.mashy.walkers.ui.SectionTitle
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.StateKind
import com.mashy.walkers.ui.design.StateView
import com.mashy.walkers.ui.SuccessText
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatDisplayTime
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.navigation.Routes
import com.mashy.walkers.ui.navigation.navigateToChat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Calendar
import java.util.Locale
import kotlin.coroutines.resume

// T-1 (round 16): past-requests archive page size — the cap used by
// archived.take(...) / size checks and the "N more" note in both tabs.
private const val ARCHIVE_PAGE_SIZE = 50

// Pending cloud-request link for the live Buddy walk (m7): the live
// session row cannot hold a Firestore doc id (adding a column needs a
// DB version bump + migration, out of this batch), so the link is
// persisted here at walk start and resolved by
// reconcilePendingCloudRequest() when the walk ends. Same
// SharedPreferences file FirestoreRepository reads the FCM token from.
internal const val BUDDY_PREFS_NAME = "mashy_prefs"

/** Locally dismissed completed-walk cards / declined incoming
 * requests, per account. Dismissing hides the card here; the
 * walk itself stays in history/archive on the server. */
internal fun loadDismissedIds(
    context: android.content.Context, key: String
): Set<String> = context.getSharedPreferences(
    BUDDY_PREFS_NAME, android.content.Context.MODE_PRIVATE
).getStringSet(key, emptySet())?.toSet() ?: emptySet()

internal fun saveDismissedIds(
    context: android.content.Context, key: String, ids: Set<String>
) {
    context.getSharedPreferences(
        BUDDY_PREFS_NAME, android.content.Context.MODE_PRIVATE
    ).edit().putStringSet(key, ids).apply()
}
internal const val KEY_LIVE_CLOUD_REQUEST_ID = "live_cloud_request_id"
internal const val KEY_LIVE_CLOUD_REQUEST_STARTED_AT = "live_cloud_request_started_at"

// ------------------------------------------------------------------ cloud contract
// Buddy phase 1 reads/writes Firestore through AppContainer.firestoreRepository
// (FirestoreRepository) and signs in through AppContainer.authRepository.
// This file uses exactly these members:
//   firestoreRepository.observeProfiles(): Flow<Result<List<CloudProfile>>>
//   firestoreRepository.observeIncomingRequests(kind, cells):
//     Flow<Result<List<CloudWalkRequest>>> (BZ: OPEN + kind +
//     geohash5 in the viewer's 5 km cells + not expired)
//   firestoreRepository.observeMyRequests(uid): Flow<Result<List<CloudWalkRequest>>>
//   (Result: a listener failure — e.g. a missing composite index — is
//   emitted as Result.failure, never thrown and never an empty list;
//   callers keep the last-good list and show the error banner.)
//   firestoreRepository.createRequest(CloudWalkRequest):
//     CreateRequestResult (Success(id) / ClockSkew / Failed —
//     always checked here, BP)
//   firestoreRepository.acceptRequest(requestId, accepterUid,
//     accepterName, accepterDistrict, accepterGeohash6):
//     AcceptRequestResult (ACCEPTED/TAKEN/UNAVAILABLE/EXPIRED/
//     NEEDS_LOCATION/FAILED — M2/BZ2.1: TAKEN only when the
//     transaction read a non-OPEN status, PERMISSION_DENIED is
//     UNAVAILABLE, a blank/invalid own cell is NEEDS_LOCATION;
//     BZ2 writes private/match in the same transaction, the
//     accepter cell itself is never stored)
//   firestoreRepository.cancelRequest(requestId, uid): Boolean
//   authRepository.currentUser: StateFlow<FirebaseUser?> — collected
//     live, so a sign-out while Buddy is on the back stack shows the
//     sign-in gate instead of the stale signed-in tree (the uid is
//     derived per composition, never snapshotted once).
// Model fields (nested classes of FirestoreRepository, exactly as defined
// there — do not rename a field here without changing that file too):
//   CloudProfile: uid, name, city, goal (daily step goal, Int),
//     avatarIndex, fcmToken, updatedAt, stats (BZ: real rounded
//     totalKm/level/bestStreak/badges, null on pre-BZ profiles).
//     There is NO location on a cloud profile — the walker card
//     shows name, city, daily goal and stats when present.
//   CloudWalkRequest: id, creatorUid, creatorName, creatorCity, kind
//     ("NOW"/"PLANNED"), date (yyyy-MM-dd), time (HH:mm), area
//     (= district), durationMin, rangeKm, status ("OPEN"/"ACCEPTED"/
//     "CANCELLED"/"COMPLETED"/"EXPIRED"), accepterUid, accepterName,
//     createdAt, geohash6/geohash5 (coarse cell, never coordinates),
//     district, districtSource, expiresAt, plannedAt, schemaVersion.
//     The accepter fields are "" (not null) while unaccepted.
//   observeMyRequests(uid) returns requests the user created OR accepted.
//   FirestoreRepository never throws into the UI (except cancellation):
//   suspend calls return false / "" on failure and Flows emit an empty
//   list — so an empty list means "unknown / unavailable" as much as
//   "nobody exists" (e.g. a missing composite index). The empty states
//   below are the best the UI can show; logcat carries the real error.
// The local walk_requests table is NOT a discovery or request source
// anymore: legacy rows are shown only in the archive sections below.
// No seeded/fictional walkers are ever shown as real people.

/** The other party of a cloud request, relative to my uid. The accepter
 * fields are "" while unaccepted, so a blank accepterUid means "nobody". */
private fun CloudWalkRequest.otherUid(myUid: String): String? =
    if (creatorUid == myUid) {
        accepterUid.takeIf { it.isNotBlank() }
    } else {
        creatorUid.takeIf { it.isNotBlank() }
    }

/** The other party's display name, never blank and never a raw id. */
private fun CloudWalkRequest.otherName(myUid: String, fallback: String): String {
    val raw = if (creatorUid == myUid) accepterName else creatorName
    return raw?.takeIf { it.isNotBlank() } ?: fallback
}

/**
 * Companion trust stats by uid, from the cloud profiles ALREADY
 * streamed by observeProfiles() — no extra fetch,
 * and nothing invented: a uid is present only when that profile
 * carries real BZ [ProfileStats] (level + lifetime km, computed from
 * that walker's Room data and published on their profile). Absent
 * stats (pre-BZ profile, or the creator is outside the 50-profile
 * stream) simply omit the trust line on their card — never a
 * zero-filled or "new walker" guess. Self and blocked uids are
 * excluded, and malformed values (the write path coerces level >= 1
 * and km/streak/badges >= 0, so anything else is not a real stat)
 * are dropped rather than displayed or "fixed" into invented numbers.
 * Note ProfileStats carries no total-walks count, so the line shows
 * level + total km only.
 */
internal fun companionTrustStats(
    profiles: List<CloudProfile>,
    myUid: String,
    blockedIds: Set<String>
): Map<String, ProfileStats> = profiles.mapNotNull { profile ->
    val stats = profile.stats ?: return@mapNotNull null
    if (profile.uid.isBlank() || profile.uid == myUid ||
        profile.uid in blockedIds || !isValidTrustStats(stats)
    ) {
        null
    } else {
        profile.uid to stats
    }
}.toMap()

/** Real published stats only: level >= 1, km/streak/badges >= 0. */
internal fun isValidTrustStats(stats: ProfileStats): Boolean =
    stats.level >= 1 && stats.totalKm >= 0 &&
        stats.bestStreak >= 0 && stats.badges >= 0

/**
 * One trust line on a companion card: "Level 3 · 42 km walked in
 * total" / "المستوى ٣ · إجمالي المشي ٤٢ كم". Renders nothing when
 * [stats] is null or malformed — absence is honest, a placeholder
 * would invent a history the walker may not have.
 */
@Composable
internal fun CompanionTrustLine(stats: ProfileStats?, arabic: Boolean) {
    if (stats == null || !isValidTrustStats(stats)) return
    FitText(
        text = stringResource(
            R.string.fx_trust_level_km,
            formatNum(stats.level, arabic),
            formatNum(stats.totalKm, arabic)
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        minScale = 0.55f
    )
}

/**
 * Buddy (Walking Buddy) — cloud phase 1. Signed-out users see the
 * SignInGate instead of the tabs; steps/walks keep working, the gate
 * covers Buddy only. The signed-in tree lives in [BuddySignedIn] so the
 * hook order stays stable across the signed-out / signed-in branch.
 */
@Composable
fun BuddyScreen(
    navController: NavController,
    // R2: "quick" (centre Walk long-press / Walk Now) forces the
    // Quick tab; null keeps the remembered tab (notification and
    // bottom-tab entries are unchanged).
    initialTab: String? = null,
    // Called once the Quick-tab force has been applied, so Nav
    // can mark this entry consumed: a later tab-restore of the
    // same entry must keep the user's chosen tab instead of
    // forcing Quick again.
    onInitialTabConsumed: () -> Unit = {}
) {
    // Live Firebase user (ProfileScreen does the same): a snapshot
    // taken once per composition would keep the signed-in tree after
    // a sign-out while Buddy sits on the back stack.
    val authUser by AppContainer.authRepository.currentUser.collectAsState()
    // B1.1 / B1-1: Buddy is cloud-only, so it requires the local
    // profile to be linked to the signed-in account, not merely a
    // Firebase session. While an account switch awaits the user's
    // choice the profile is unlinked but Firebase is signed in as
    // the new account — requests would be written under the new
    // UID with the previous account's local name. Profile not
    // loaded yet = spinner, never a gate flash, never the tabs.
    val gateProfile by AppContainer.repository.profileFlow()
        .collectAsState(initial = null)
    val myUid = authUser?.uid?.takeIf { uid ->
        gateProfile?.let { AccountSwitchPolicy.canUseCloud(it.firebaseUid, uid) } == true
    }
    if (authUser != null && gateProfile == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
    } else if (myUid == null) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = MashyScreenSidePadding, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Defect 8: the shared headlineMedium screen title, one
                // line (D12).
                FitText(
                    text = stringResource(R.string.buddy_title),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold)
                )
            }
            SignInGateBox(onSignIn = { navController.navigate(Routes.login(Routes.LOGIN_MODE_SIGNIN)) })
        }
    } else {
        BuddySignedIn(
            navController = navController,
            myUid = myUid,
            initialTab = initialTab,
            onInitialTabConsumed = onInitialTabConsumed
        )
    }
}

@Composable
private fun BuddySignedIn(
    navController: NavController,
    myUid: String,
    initialTab: String? = null,
    onInitialTabConsumed: () -> Unit = {}
) {
    val repository = AppContainer.repository
    val features = AppContainer.features
    val firestore = AppContainer.firestoreRepository
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // R3b: cloud decisions (incoming filter, chats, accept
    // outcome) live in BuddyViewModel; same Firestore calls.
    val buddyViewModel = remember {
        BuddyViewModel(FirestoreBuddyRepository(firestore))
    }
    var buddyOnline by remember { mutableStateOf(isBuddyOnline(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        buddyOnline = isBuddyOnline(context)
    }
    // Offline banner follows the network live, not only on
    // resume: losing/regaining connectivity while Buddy is open
    // updates the banner at once.
    DisposableEffect(context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                buddyOnline = isBuddyOnline(context)
            }

            override fun onLost(network: Network) {
                buddyOnline = isBuddyOnline(context)
            }

            override fun onCapabilitiesChanged(
                network: Network,
                networkCapabilities: NetworkCapabilities
            ) {
                buddyOnline = isBuddyOnline(context)
            }
        }
        val registered = try {
            cm?.registerNetworkCallback(
                NetworkRequest.Builder()
                    .addCapability(
                        NetworkCapabilities.NET_CAPABILITY_INTERNET
                    )
                    .build(),
                callback
            )
            cm != null
        } catch (_: Exception) {
            false
        }
        onDispose {
            if (registered) {
                try {
                    cm?.unregisterNetworkCallback(callback)
                } catch (_: Exception) {
                }
            }
        }
    }
    val profile by repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"
    val myCity = profile?.city?.takeIf { it.isNotBlank() } ?: Constants.DEFAULT_CITY
    // Name written onto cloud requests as creator/accepter name. A blank
    // profile name never reaches Firestore as a blank — the generic
    // "Walking buddy" label, the same fallback the chat uses.
    val myName = profile?.name?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.chat_walker_fallback)
    // BP carry-over (REVIEW_BZ): a loaded profile with a blank name
    // can never create a request (rules: creatorName.size() > 0) —
    // block the create with "اكتب اسمك الأول" instead of letting
    // the fallback label above reach Firestore. Profile still
    // loading (null) is unknown, not blank.
    val profileNameBlank = profile.let { p -> p != null && !PushPolicy.canCreateWithName(p.name) }
    val routes by features.routesFlow().collectAsState(initial = emptyList())
    // Legacy local requests: archive/history ONLY. They are never a source
    // for the open / accepted / completed lists below — those observe
    // Firestore. Rows are never deleted and no new local rows are created.
    val legacyRequests by features.requestsFlow().collectAsState(initial = emptyList())

    // Cloud state: null = not loaded yet (distinct from a genuinely empty
    // list, same ND-3 reasoning the old local walker list used). Each
    // stream has its own error flag so one failing stream does not hide
    // behind another's success.
    var cloudProfiles by remember { mutableStateOf<List<CloudProfile>?>(null) }
    var myCloudRequests by remember { mutableStateOf<List<CloudWalkRequest>?>(null) }
    var directChats by remember {
        mutableStateOf<List<com.mashy.walkers.data.FirestoreRepository.DirectChatSummary>?>(null)
    }
    var directChatsError by remember { mutableStateOf(false) }
    var openCloudRequests by remember { mutableStateOf<List<CloudWalkRequest>?>(null) }
    var profilesError by remember { mutableStateOf(false) }
    var myRequestsError by remember { mutableStateOf(false) }
    var openRequestsError by remember { mutableStateOf(false) }
    // BZ: the viewer's own coarse cell, computed on-device from a
    // fresh fix and used ONLY as query input — never uploaded.
    // null + viewerLocationUnavailable = no fresh fix (permission
    // off, GPS off, or no fix yet): incoming stays empty with an
    // honest note instead of showing far-away requests.
    var viewerGeohash6 by remember { mutableStateOf<String?>(null) }
    // BZ2: my district from the same fix, for the private
    // match doc written when I accept. Resolved on-device
    // (geocoder, profile-city fallback); only the district
    // text is ever stored, in the participants-only doc.
    var viewerDistrict by remember { mutableStateOf("") }
    var viewerLocationUnavailable by remember { mutableStateOf(false) }
    var viewerLocationNonce by remember { mutableStateOf(0) }
    // Minute tick so requests expiring while Buddy is open drop out
    // of the lists without waiting for a new snapshot.
    var nowTickMs by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            nowTickMs = System.currentTimeMillis()
        }
    }
    LaunchedEffect(viewerLocationNonce) {
        viewerLocationUnavailable = false
        val fix = try {
            acquireFreshFix(context)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (fix != null) {
            val cell6 = GeoHash.encode(fix.latitude, fix.longitude, 6)
            viewerGeohash6 = cell6
            // Blank on city fallback: accept substitutes the
            // then-current profile city instead of a stale one.
            val resolved = DistrictResolver.resolve(
                context, fix.latitude, fix.longitude, myCity
            )
            viewerDistrict = if (
                resolved.source == DistrictResolver.SOURCE_GEOCODER
            ) {
                resolved.name
            } else {
                ""
            }
            // BP: foreground fresh fix moves the opt-in topic
            // subscription to this cell (no-op when opted out or
            // no Worker is configured; cell stays on-device).
            PushTopics.onFreshCell(context, cell6)
        } else {
            viewerGeohash6 = null
            viewerLocationUnavailable = true
        }
    }
    val cloudError = profilesError || myRequestsError || openRequestsError
    var cloudRetryNonce by remember { mutableStateOf(0) }
    LaunchedEffect(cloudRetryNonce) {
        // A Firestore failure must surface as a visible error, never
        // propagate out of LaunchedEffect and crash the app. The effect's
        // own scope is used (not the screen scope), so a retry cancels the
        // previous collectors instead of stacking duplicates.
        launch {
            try {
                firestore.observeProfiles().collect { result ->
                    result.onSuccess {
                        cloudProfiles = it
                        profilesError = false
                    }.onFailure {
                        // Keep the last-good list on screen: a failed
                        // listener (e.g. a missing composite index)
                        // must not blank the walkers already shown.
                        profilesError = true
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                profilesError = true
            }
        }
        launch {
            try {
                firestore.observeDirectChats(myUid).collect { result ->
                    result.onSuccess {
                        directChats = it
                        directChatsError = false
                    }.onFailure {
                        directChatsError = true
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                directChatsError = true
            }
        }
        launch {
            try {
                firestore.observeMyRequests(myUid).collect { result ->
                    result.onSuccess {
                        myCloudRequests = it
                        myRequestsError = false
                    }.onFailure {
                        myRequestsError = true
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                myRequestsError = true
            }
        }
    }
    // BZ incoming: one query per kind over the viewer's 5 km cells.
    // Re-subscribes when the cell changes or on retry; each kind
    // keeps its last-good list on error (same rule as above).
    var incomingNow by remember { mutableStateOf<List<CloudWalkRequest>?>(null) }
    var incomingPlanned by remember { mutableStateOf<List<CloudWalkRequest>?>(null) }
    var incomingNowError by remember { mutableStateOf(false) }
    var incomingPlannedError by remember { mutableStateOf(false) }
    LaunchedEffect(viewerGeohash6, cloudRetryNonce) {
        val cell = viewerGeohash6
        if (cell == null) {
            incomingNow = null
            incomingPlanned = null
            return@LaunchedEffect
        }
        val cells = GeoHash.cellsCoveringRadius(cell, 5.0)
        launch {
            try {
                firestore.observeIncomingRequests(RequestKind.NOW.name, cells).collect { result ->
                    result.onSuccess {
                        incomingNow = it
                        incomingNowError = false
                    }.onFailure {
                        incomingNowError = true
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                incomingNowError = true
            }
        }
        launch {
            try {
                firestore.observeIncomingRequests(RequestKind.PLANNED.name, cells).collect { result ->
                    result.onSuccess {
                        incomingPlanned = it
                        incomingPlannedError = false
                    }.onFailure {
                        incomingPlannedError = true
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                incomingPlannedError = true
            }
        }
    }
    LaunchedEffect(incomingNowError, incomingPlannedError) {
        openRequestsError = incomingNowError || incomingPlannedError
    }
    // Periodic re-subscribe so the query's expiresAt bound stays
    // fresh on a long-lived screen (expired docs must not pile up
    // at the head of the limit-50).
    LaunchedEffect(viewerGeohash6) {
        if (viewerGeohash6 == null) return@LaunchedEffect
        while (true) {
            delay(5 * 60_000L)
            cloudRetryNonce++
        }
    }
    LaunchedEffect(incomingNow, incomingPlanned) {
        val now = incomingNow
        val planned = incomingPlanned
        openCloudRequests = if (now == null && planned == null) {
            null
        } else {
            (now ?: emptyList()) + (planned ?: emptyList())
        }
    }

    // Saveable list form: on rotation blocked walkers must not flash back
    // into the list, tappable, until refresh() recompletes. The Set is
    // derived for lookups.
    var blockedIdList by rememberSaveable { mutableStateOf(listOf<String>()) }
    // A2-2: first-read latch for the list above. It starts empty and
    // is only populated when refresh() completes (async), so on first
    // entry a blocked walker's card was briefly visible and tappable.
    // Until this latch is set, visibleWalkers below is empty and the
    // "no walkers" text is suppressed (QuickTab) — a blank list area,
    // never a false empty state and never a tappable blocked card. Set
    // on completion of the first read, success or failure.
    var blockedLoaded by rememberSaveable { mutableStateOf(false) }
    // Plain derived value (recomputed on every recomposition): a local
    // property cannot have a custom getter in Kotlin — `val x get() = ...`
    // inside a function body is a compile error ("Unexpected tokens" at
    // `get`), which broke the CI builds for commits a7261533 and 0b9e3a35.
    val blockedIds: Set<String> = blockedIdList.toSet()
    var loadError by rememberSaveable { mutableStateOf("") }
    var startFailed by rememberSaveable { mutableStateOf(false) }
    // A different walk is already live: starting another one would
    // hijack it, so the tap is blocked with a visible error instead.
    var startWrongWalk by rememberSaveable { mutableStateOf(false) }
    // In-flight start guard: a double tap must not run two starts (and
    // push two Live Walk entries) while the first is still starting.
    // Saveable: a rotation mid-start used to reset the guard to false,
    // so a second tap could run a second start. A restored true is
    // stale — the old coroutine's finally writes to the detached
    // pre-rotation state — so the 8 s grace effect below clears it.
    var startingWalk by rememberSaveable { mutableStateOf(false) }
    // In-flight refresh guard: concurrent refresh() calls (entry effect
    // + manual Refresh + a tab's onRefresh after a send) must not run
    // overlapping sweeps. Set synchronously in refresh(), before launching,
    // so a second call in the same frame sees it. Saveable, same
    // rotation story as startingWalk.
    var refreshBusy by rememberSaveable { mutableStateOf(false) }
    // Banner nonce: banner effects are keyed on (value, nonce) so setting
    // the same error twice restarts the 8 s auto-clear timer instead of
    // leaving the first timer to clear the second banner early.
    var bannerNonce by remember { mutableStateOf(0L) }
    fun touchBanners() { bannerNonce = System.currentTimeMillis() }

    /**
     * Resolve the pending cloud-request link stored at walk start (m7).
     * - Live session still exists: the walk is still going; leave it.
     * - No live session + a finished BUDDY walk with the stored start
     *   time: the walk finished, so the request is completed here via
     *   FirestoreRepository.completeRequest (ACCEPTED -> COMPLETED,
     *   participant only); on success the link is cleared, on failure
     *   it is KEPT for the next refresh/resume retry — never faked
     *   complete. An already-COMPLETED request is detected with a
     *   direct status read and the link is cleared too (its
     *   completeRequest will return false forever, so keeping it
     *   would retry a doomed flip on every visit).
     * - No live session + no such walk: the walk was discarded, so the
     *   link is cleared — the request correctly stays ACCEPTED for a
     *   re-walk.
     * Called from refresh() and on resume: returning from Live Walk
     * resumes this screen without remounting it, so refresh() alone
     * would never run for the normal finish flow. Never throws (except
     * on cancellation): a failed reconciliation leaves the link in
     * place for the next refresh/resume and must not fail refresh().
     */
    suspend fun reconcilePendingCloudRequest() {
        val prefs = context.getSharedPreferences(BUDDY_PREFS_NAME, Context.MODE_PRIVATE)
        val requestId = prefs.getString(KEY_LIVE_CLOUD_REQUEST_ID, null) ?: return
        val startedAt = prefs.getLong(KEY_LIVE_CLOUD_REQUEST_STARTED_AT, 0L)
        if (startedAt == 0L) return
        try {
            if (repository.getLiveSession() != null) return
            // Newest-first paging (same shape as
            // Repository.findFinishedWalkForSession): stop at the first
            // walk older than the session start — no later row can match.
            var offset = 0
            var finished = false
            var olderThanStartSeen = false
            while (!finished && !olderThanStartSeen) {
                val page = repository.walksPage(200, offset)
                for (walk in page) {
                    if (walk.startedAt < startedAt) {
                        olderThanStartSeen = true
                        break
                    }
                    if (walk.startedAt == startedAt && walk.kind == WalkKind.BUDDY.name &&
                        walk.status == WalkStatus.FINISHED.name
                    ) {
                        finished = true
                        break
                    }
                }
                if (page.size < 200) break
                offset += page.size
            }
            if (!finished) {
                // No finished walk for this session: it was discarded
                // (or never started) — clear the link so it cannot
                // complete a walk that never happened.
                prefs.edit()
                    .remove(KEY_LIVE_CLOUD_REQUEST_ID)
                    .remove(KEY_LIVE_CLOUD_REQUEST_STARTED_AT)
                    .apply()
            } else {
                // Finished walk found: the request is due COMPLETED.
                // completeRequest flips ACCEPTED -> COMPLETED only for
                // a participant; on success the link is cleared, on
                // failure it is kept for the next refresh/resume retry.
                val completed = firestore.completeRequest(requestId, myUid)
                if (completed) {
                    prefs.edit()
                        .remove(KEY_LIVE_CLOUD_REQUEST_ID)
                        .remove(KEY_LIVE_CLOUD_REQUEST_STARTED_AT)
                        .apply()
                } else if (firestore.getRequestStatus(requestId) in
                    setOf(
                        RequestStatus.COMPLETED.name,
                        RequestStatus.CANCELLED.name,
                        RequestStatus.EXPIRED.name
                    )
                ) {
                    // LOW-1 (fifth fix): completeRequest returns
                    // false both on a genuine failure and when the
                    // request is already in a terminal state — e.g.
                    // LiveWalk finished it first (COMPLETED), or the
                    // user cancelled it mid-walk from Buddy
                    // (CANCELLED), or it expired (EXPIRED). A
                    // terminal request returns false on every later
                    // call, so keeping the link would run a doomed
                    // transaction + Log.w on every refresh / resume
                    // forever — clear it; the work is done (or no
                    // longer completable). The link is kept only when
                    // the status read fails (null) or the request is
                    // still ACCEPTED/OPEN, i.e. retryable.
                    prefs.edit()
                        .remove(KEY_LIVE_CLOUD_REQUEST_ID)
                        .remove(KEY_LIVE_CLOUD_REQUEST_STARTED_AT)
                        .apply()
                } else {
                    Log.w(
                        "BuddyScreen",
                        "Cloud walk finished but completeRequest($requestId) returned false — link kept for retry."
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    fun refresh() {
        if (refreshBusy) return
        refreshBusy = true
        scope.launch {
            try {
                // Safety net for H7, local rows only: any accepted LOCAL
                // request whose Buddy walk already finished becomes
                // COMPLETED here, even if the finish screen never called
                // completeBuddyRequest. The pending cloud-request link
                // stored at walk start is reconciled too (see
                // reconcilePendingCloudRequest), which completes the
                // cloud request when its walk finished.
                features.completeFinishedBuddyRequests(context)
                reconcilePendingCloudRequest()
                // One read for all blocked ids (A4-26): never one
                // isBlocked query per walker. BlockDao stores plain id
                // strings, so cloud uids block exactly like local ids.
                blockedIdList = features.allBlockedIds()
                loadError = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loadError = "failed"
                touchBanners()
            } finally {
                refreshBusy = false
                // A2-2: first blocked-read complete (see the latch
                // declaration) — success or failure.
                blockedLoaded = true
            }
        }
        // A manual Refresh also retries failed Firestore streams.
        if (cloudError) cloudRetryNonce++
    }

    // One entry trigger: refresh() once, on first composition.
    LaunchedEffect(Unit) { refresh() }

    // Blocking from a chat changes no walker row, so the list effect
    // above never re-fires — re-read just the blocked ids on every
    // resume: cheap (one allBlockedIds read), no sweeper re-run. The
    // pending cloud-request link is reconciled here too: returning
    // from Live Walk resumes this screen without remounting it, so
    // refresh() alone would never run for the normal finish flow.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        scope.launch {
            try {
                blockedIdList = features.allBlockedIds()
                // BZ: refresh the viewer cell + drain queued block
                // mirrors on every resume.
                viewerLocationNonce++
                firestore.drainBlockOutbox(myUid)
                // A2-2: this re-read is also a completed blocked-read —
                // if it lands before refresh()'s, the list is known.
                blockedLoaded = true
                reconcilePendingCloudRequest()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep the last-known blocked list; the next refresh
                // retries the read.
            }
        }
    }

    // All result/error banners auto-clear after 8 s.
    LaunchedEffect(loadError, bannerNonce) {
        if (loadError.isNotBlank()) { delay(8000); loadError = "" }
    }
    LaunchedEffect(startFailed, bannerNonce) {
        if (startFailed) { delay(8000); startFailed = false }
    }
    LaunchedEffect(startWrongWalk, bannerNonce) {
        if (startWrongWalk) { delay(8000); startWrongWalk = false }
    }

    // Same rotation story as QuickTab `sending` / ScheduledTab
    // `publishing`: the old coroutine's finally { ... = false } writes to
    // the detached pre-rotation state, so a restored true would leave
    // Start / Refresh dead forever. Clear it after a grace period. In the
    // normal path the callback clears it first and this never fires.
    LaunchedEffect(startingWalk) {
        if (startingWalk) { delay(8000); startingWalk = false }
    }
    LaunchedEffect(refreshBusy) {
        if (refreshBusy) { delay(8000); refreshBusy = false }
    }

    // Single start path shared by both tabs. startLiveWalk never
    // overwrites a live session — it returns the session that is already
    // live, unchanged — so the returned session is checked against the
    // tapped request: a different live walk blocks with a visible error
    // instead of silently opening the other walk, and the same walk
    // reopens its single Live Walk entry (launchSingleTop).
    // Cloud phase 1: requestId is null for cloud requests — the live
    // session stores only a Long request id, so a Firestore doc id
    // cannot be attached to it (adding a column needs a DB version
    // bump + migration, out of this batch). The doc id therefore
    // travels as cloudRequestId and is persisted in SharedPreferences
    // at start (see reconcilePendingCloudRequest), so the finished walk
    // can still be linked back to its request. Nothing here claims
    // the request is completed — only the link is stored.
    fun startBuddyWalk(buddyId: String, requestId: Long?, cloudRequestId: String?) {
        // Synchronous guard: the check-and-set used to happen inside the
        // coroutine, so two taps in the same frame both passed the check
        // before either set the flag. startBuddyWalk is called
        // synchronously from the tap handler, so checking and setting the
        // flag here — before launching — makes the second tap see it.
        if (startingWalk) return
        startingWalk = true
        scope.launch {
            try {
                val session = repository.startLiveWalk(WalkKind.BUDDY, buddyId, requestId)
                if (session.buddyId != buddyId || session.requestId != requestId) {
                    startWrongWalk = true
                    touchBanners()
                    return@launch
                }
                // Link this live walk to its cloud request (m7): the
                // session row cannot hold the Firestore doc id, so the
                // link lives in SharedPreferences until the walk ends.
                // Stored only for a cloud start; a null id leaves any
                // earlier link untouched for reconciliation to resolve.
                if (cloudRequestId != null) {
                    context.getSharedPreferences(BUDDY_PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putString(KEY_LIVE_CLOUD_REQUEST_ID, cloudRequestId)
                        .putLong(KEY_LIVE_CLOUD_REQUEST_STARTED_AT, session.startedAt)
                        .apply()
                }
                // B0: a Buddy walk is a live walk — the location
                // type is claimable when its prerequisites are met.
                TrackingService.start(context, liveWalk = true)
                startFailed = false
                // Clear a stale wrong-walk banner: the correct walk just
                // started, so popping back must not still show "Another
                // walk is already in progress" until the timer expires.
                startWrongWalk = false
                navController.navigate(Routes.LIVE_WALK) {
                    launchSingleTop = true
                }
            } catch (e: CancellationException) {
                // Cancellation is not a start failure: rethrow so the
                // scope's cancellation propagates instead of showing a
                // "failed to start" banner for a cancelled tap.
                throw e
            } catch (e: Exception) {
                // Never leave the tap silent: starting the walk
                // failed, so the user stays here with an error.
                startFailed = true
                touchBanners()
            } finally {
                startingWalk = false
            }
        }
    }

    // A2-2: until the first blocked-read lands AND the first profiles
    // emission lands, no walker is shown at all — an unfiltered list
    // would briefly show (and let the user tap) blocked walkers, and a
    // null profiles state is "not loaded yet", not "no walkers nearby".
    // The current user is filtered out (uid == myUid): you never see
    // yourself in discovery. Blocked uids are filtered out via BlockDao.
    // The local walkers table is NOT a source anymore — only Firestore
    // profiles, so a fresh install with no other users shows the honest
    // empty state instead of seed walkers. Order is Firestore's
    // (newest-updated first): the profile carries no distance, so no
    // distance sorting is possible in phase 1.
    val profilesLoaded = cloudProfiles != null
    // BZ decision (1-C.5): "other walkers" are same-city only — no
    // location is stored in the profile, so city text (normalised
    // through cityForDistrict) is the only honest filter.
    // Friends are not same-city only: a friend in another city
    // must still appear under My friends.
    val allWalkers = if (blockedLoaded && profilesLoaded) {
        (cloudProfiles ?: emptyList()).filter {
            it.uid != myUid && it.uid !in blockedIds
        }
    } else {
        emptyList()
    }
    val visibleWalkers = if (blockedLoaded && profilesLoaded) {
        (cloudProfiles ?: emptyList())
            .filter {
                it.uid != myUid && it.uid !in blockedIds &&
                    cityForDistrict(it.city) == cityForDistrict(myCity)
            }
    } else {
        emptyList()
    }
    // Companion trust (level + total km) for request/chat cards, from
    // the same already-streamed profiles. Gated on blockedLoaded like
    // visibleWalkers: before the block list lands, no stats are shown
    // at all rather than briefly showing a blocked walker's.
    val trustStatsByUid = if (blockedLoaded) {
        companionTrustStats(cloudProfiles ?: emptyList(), myUid, blockedIds)
    } else {
        emptyMap()
    }
    val myRequests = myCloudRequests ?: emptyList()
    // BZ incoming: other users' OPEN, unexpired requests inside the
    // creator's chosen range. The server query already bounded by
    // kind + geohash5 cells + expiresAt; here the exact rule runs:
    // centre-to-centre distance <= req.rangeKm (the creator's range,
    // not the viewer's). My own requests are excluded (they live in
    // myRequests) and so are blocked creators'. Gated on
    // blockedLoaded like visibleWalkers above. Sorted by distance,
    // then soonest expiry.
    val incomingWithDistance: List<Pair<CloudWalkRequest, Double>> =
        if (blockedLoaded) {
            BuddyViewModel.filterIncoming(
                openCloudRequests ?: emptyList(),
                myUid, blockedIds, viewerGeohash6, nowTickMs
            )
        } else {
            emptyList()
        }
    // M1/M8: production rows come from the ViewModel mapping
    // (district fallback + minutes-ago + distance in one place),
    // split by kind: Quick (الآن) shows NOW requests only,
    // Scheduled shows planned people's requests — a planned
    // request no longer appears (and cannot be accepted) in both.
    var declinedIncoming by remember(myUid) {
        mutableStateOf(
            loadDismissedIds(context, "declined_incoming_$myUid")
        )
    }
    val incomingRows = incomingWithDistance
        .filter { (req, _) -> req.id !in declinedIncoming }
        .map { (req, distanceKm) ->
            BuddyViewModel.requestRow(req, nowTickMs, distanceKm)
        }
    val incomingNowRows = incomingRows.filter {
        it.request.kind == RequestKind.NOW.name
    }
    val incomingPlannedRows = incomingRows.filter {
        it.request.kind == RequestKind.PLANNED.name
    }

    // BZ expiry sweep: any OPEN request I can see that is past its
    // expiry gets flipped to EXPIRED (rules allow any signed-in
    // user, status only). Each id is attempted once per visit;
    // failures are silent here because the lists already hide
    // expired requests — the flip is cleanup, not correctness.
    var expireAttempted by remember { mutableStateOf(setOf<String>()) }
    LaunchedEffect(myCloudRequests, openCloudRequests, nowTickMs) {
        val expired = ((myCloudRequests ?: emptyList()) + (openCloudRequests ?: emptyList()))
            .filter {
                it.status == RequestStatus.OPEN.name &&
                    it.expiresAt != null && it.expiresAt <= nowTickMs &&
                    it.id !in expireAttempted
            }
            .map { it.id }
            .distinct()
        if (expired.isNotEmpty()) {
            // Screen scope, not the effect scope: a snapshot restart
            // must not cancel in-flight flips, and an id is only
            // marked attempted once its attempt actually completes.
            expired.forEach { id ->
                scope.launch {
                    try {
                        firestore.expireRequest(id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    } finally {
                        expireAttempted = expireAttempted + id
                    }
                }
            }
        }
    }

    // BZ server-block retry: mirror locally blocked cloud uids to
    // profiles/{uid}/blocked (blocks made before the rules publish
    // or while offline). Only ids known to be cloud users — profile
    // uids and request participants — never legacy local walker ids.
    var blockSyncAttemptedFor by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(blockedIdList, cloudProfiles, myCloudRequests, openCloudRequests) {
        if (!blockedLoaded) return@LaunchedEffect
        val cloudUids = buildSet {
            (cloudProfiles ?: emptyList()).forEach { add(it.uid) }
            ((myCloudRequests ?: emptyList()) + (openCloudRequests ?: emptyList())).forEach {
                add(it.creatorUid)
                if (it.accepterUid.isNotBlank()) add(it.accepterUid)
            }
        }
        val toSync = blockedIds.intersect(cloudUids) - blockSyncAttemptedFor
        if (toSync.isNotEmpty()) {
            scope.launch {
                try {
                    firestore.syncServerBlocks(myUid, toSync)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                } finally {
                    blockSyncAttemptedFor = blockSyncAttemptedFor + toSync
                }
            }
        }
    }

    // M3/M8: ONE accept guard shared by Quick and Scheduled,
    // owned here so switching tabs mid-accept cannot re-enable
    // the button, and a lost-race/failure message survives the
    // card (and the tab) disappearing. Saveable id + alive flag
    // + grace-clear, mirroring QuickTab's send pattern: a
    // restored id with no live coroutine is reconciled honestly
    // (still OPEN = it never landed, say so), never left
    // disabling the buttons for the whole visit.
    var acceptingId by rememberSaveable { mutableStateOf<String?>(null) }
    var acceptAlive by remember { mutableStateOf(false) }
    var acceptError by rememberSaveable { mutableStateOf("") }
    // The incoming request a "booked" error belongs to, so the
    // error can be rechecked against fresh myRequests instead
    // of sitting out its 8 s timer after the blocking walk
    // ends/cancels (or was only a stale stream snapshot).
    var bookedIncoming by remember {
        mutableStateOf<CloudWalkRequest?>(null)
    }
    LaunchedEffect(acceptError, myRequests) {
        val incoming = bookedIncoming
        if (acceptError == "booked" && incoming != null &&
            AcceptGuardPolicy.decide(
                incoming, myRequests, myUid,
                System.currentTimeMillis()
            ) != AcceptGuardPolicy.Decision.ALREADY_BOOKED
        ) {
            acceptError = ""
        }
        if (acceptError != "booked") bookedIncoming = null
    }
    LaunchedEffect(acceptError, bannerNonce) {
        // BZ2.1 re-test: needs_location carries the location
        // settings action — it stays until the next accept
        // attempt clears it, never auto-cleared under the
        // user's finger (or before a screen reader reaches it).
        if (acceptError.isNotBlank() &&
            acceptError != "needs_location"
        ) {
            delay(8000); acceptError = ""
        }
    }
    LaunchedEffect(acceptingId) {
        val id = acceptingId ?: return@LaunchedEffect
        delay(8000)
        if (acceptingId != id || acceptAlive) return@LaunchedEffect
        val stillOpen = try {
            withTimeoutOrNull(5000) { firestore.getRequestStatus(id) } ==
                RequestStatus.OPEN.name
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        if (stillOpen) {
            acceptError = "failed"
            touchBanners()
        }
        acceptingId = null
    }
    // Incoming-card actions host (profile / decline / block /
    // report), shared by Quick + Scheduled.
    var incomingProfile by remember {
        mutableStateOf<CloudProfile?>(null)
    }
    var incomingBlockTarget by remember {
        mutableStateOf<CloudWalkRequest?>(null)
    }
    var incomingReportTarget by remember {
        mutableStateOf<CloudWalkRequest?>(null)
    }
    var incomingNotice by remember { mutableStateOf("") }
    var incomingBlockName by remember { mutableStateOf("") }
    val walkerFallbackName =
        stringResource(R.string.chat_walker_fallback)
    var parentFriendIds by remember {
        mutableStateOf<Set<String>>(emptySet())
    }
    LaunchedEffect(myUid) {
        firestore.observeFriendIds(myUid).collect { result ->
            result.onSuccess { parentFriendIds = it }
        }
    }
    LaunchedEffect(incomingNotice, bannerNonce) {
        if (incomingNotice.isNotBlank()) {
            delay(8000); incomingNotice = ""
        }
    }
    fun profileForIncoming(req: CloudWalkRequest): CloudProfile =
        allWalkers.firstOrNull { it.uid == req.creatorUid }
            ?: CloudProfile(
                uid = req.creatorUid,
                name = req.creatorName,
                city = req.creatorCity
            )
    suspend fun cancelSharedWalksWith(otherUid: String) {
        myRequests.filter { req ->
            req.otherUid(myUid) == otherUid &&
                BlockCancelPolicy.cancelOnBlock(req.status)
        }.forEach { req ->
            try {
                firestore.stopLiveLocation(req.id, myUid)
                firestore.cancelRequest(req.id, myUid)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Card stays reachable/cancellable if this fails.
            }
        }
    }
    var pendingAcceptConfirm by remember {
        mutableStateOf<CloudWalkRequest?>(null)
    }
    fun doAcceptIncoming(req: CloudWalkRequest) {
        if (acceptingId != null) return
        acceptingId = req.id
        acceptAlive = true
        acceptError = ""
        scope.launch {
            try {
                when (
                    buddyViewModel.accept(
                        req, myUid, myName, System.currentTimeMillis(),
                        // Blank is honest (rules allow 0..60);
                        // a default city would invent a district.
                        myDistrict = viewerDistrict.ifBlank {
                            profile?.city?.takeIf { it.isNotBlank() }
                                ?: ""
                        },
                        myGeohash6 = viewerGeohash6.orEmpty()
                    )
                ) {
                    BuddyAcceptOutcome.ACCEPTED -> {
                        PushNotifier.requestAccepted(req.id, myUid)
                        // M5 (REVIEW_589b110): accepting someone
                        // else's Walk Now cancels my own still-
                        // OPEN Walk Now request, so I cannot be
                        // booked into two walks at once.
                        AcceptGuardPolicy.ownOpenConflicts(
                            req, myRequests, myUid,
                            System.currentTimeMillis()
                        ).forEach { own ->
                            try {
                                firestore.autoCancelOwnNowRequest(
                                    own.id, myUid
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                // Best-effort; expiry is backstop.
                            }
                        }
                        refresh()
                        // Accept opens the meetup map; exact
                        // location still needs the explicit Share
                        // tap there.
                        navController.navigate(Routes.meetup(req.id)) {
                            launchSingleTop = true
                        }
                    }
                    BuddyAcceptOutcome.TAKEN -> {
                        acceptError = "taken"; touchBanners()
                    }
                    BuddyAcceptOutcome.UNAVAILABLE -> {
                        acceptError = "unavailable"; touchBanners()
                    }
                    BuddyAcceptOutcome.EXPIRED -> {
                        acceptError = "expired"; touchBanners()
                    }
                    BuddyAcceptOutcome.NEEDS_LOCATION -> {
                        acceptError = "needs_location"
                        touchBanners()
                    }
                    BuddyAcceptOutcome.FAILED -> {
                        acceptError = "failed"; touchBanners()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Accept must never crash the app: any unexpected
                // failure is the honest generic accept error.
                acceptError = "failed"; touchBanners()
            } finally {
                acceptingId = null
                acceptAlive = false
            }
        }
    }
    fun acceptIncoming(req: CloudWalkRequest) {
        if (acceptingId != null) return
        // Double-booking guard, both directions; accepting that
        // cancels my own open request needs explicit confirmation.
        when (AcceptGuardPolicy.decide(
            req, myRequests, myUid, System.currentTimeMillis()
        )) {
            AcceptGuardPolicy.Decision.ALREADY_BOOKED -> {
                acceptError = "booked"
                bookedIncoming = req
                touchBanners()
                // Recheck against fresh state: refresh()
                // reconciles a finished accepted walk to
                // COMPLETED, and the myRequests stream update
                // then clears this error via the effect above
                // if the block was stale/transient.
                refresh()
                return
            }
            AcceptGuardPolicy.Decision.CONFIRM_CANCEL_OWN -> {
                pendingAcceptConfirm = req; return
            }
            AcceptGuardPolicy.Decision.OK -> Unit
        }
        doAcceptIncoming(req)
    }
    fun retryCloud() {
        cloudRetryNonce++
        refresh()
    }

    var tab by rememberSaveable { mutableStateOf(0) } // 0 = Quick, 1 = Scheduled
    LaunchedEffect(initialTab) {
        if (initialTab == "quick") {
            tab = 0
            onInitialTabConsumed()
        }
    }

    val walkChatUnreadCount = rememberWalkChatUnreadCount(
        myUid, myRequests, blockedIds
    )
    // R3b: stateless BuddyContent shell; this wrapper owns the
    // streams, guards and banners below.
    BuddyContent(
        state = BuddyContentState(
            tab = tab,
            chatsUnreadCount = if (blockedLoaded) {
                (directChats ?: emptyList()).count {
                    it.unread && it.otherUid !in blockedIds
                } + walkChatUnreadCount
            } else 0,
            online = buddyOnline,
            // Push is live: the note is no longer gated on the
            // nearby-alerts opt-in (accept/message pushes are not
            // opt-in; the copy says nearby needs Settings). It IS
            // gated on the notification permission (Claude
            // f24a124): without it nothing can alert while the
            // app is closed, so the copy must not claim it can.
            pushNote = stringResource(
                if (Build.VERSION.SDK_INT < 33 ||
                    ContextCompat.checkSelfPermission(
                        context, Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                ) {
                    R.string.buddy_push_note
                } else {
                    R.string.buddy_push_note_no_permission
                }
            )
        ),
        onTab = { tab = it },
        onRefresh = { refresh() }
    ) {
        if (tab == 0) {
            QuickTab(
                // M-AJOR-1: the tab area takes only the height left
                // after the banners below (weight, not fillMaxSize):
                // the tab LazyColumns used to consume the whole Column,
                // pushing the error banners below the visible bounds.
                modifier = Modifier.weight(1f),
                arabic = arabic,
                myUid = myUid,
                myName = myName,
                profileNameBlank = profileNameBlank,
                myCity = myCity,
                walkers = visibleWalkers,
                allWalkers = allWalkers,
                trustStatsByUid = trustStatsByUid,
                walkersLoaded = blockedLoaded && profilesLoaded,
                walkersError = profilesError,
                myRequests = myRequests,
                myRequestsLoaded = blockedLoaded &&
                    myCloudRequests != null,
                myRequestsError = myRequestsError,
                blockedIds = blockedIds,
                incomingRows = incomingNowRows,
                incomingLoaded = blockedLoaded && incomingNow != null,
                incomingError = incomingNowError,
                acceptingId = acceptingId,
                onAcceptIncoming = { acceptIncoming(it) },
                onIncomingProfile = {
                    incomingProfile = profileForIncoming(it)
                },
                onIncomingDecline = { req ->
                    declinedIncoming = declinedIncoming + req.id
                    saveDismissedIds(
                        context, "declined_incoming_$myUid",
                        declinedIncoming
                    )
                    incomingNotice = "declined"; touchBanners()
                },
                onIncomingBlock = { incomingBlockTarget = it },
                onIncomingReport = { incomingReportTarget = it },
                onRetryCloud = { retryCloud() },
                viewerLocationUnavailable = viewerLocationUnavailable,
                viewerLocationLoading = viewerGeohash6 == null && !viewerLocationUnavailable,
                onRetryViewerLocation = { viewerLocationNonce++ },
                legacyRequests = legacyRequests,
                routes = routes,
                onRefresh = { refresh() },
                onOpenChat = { chatId, isGroup, title ->
                    navController.navigateToChat(chatId, isGroup, title)
                },
                onStartBuddyWalk = { buddyId, requestId, cloudRequestId -> startBuddyWalk(buddyId, requestId, cloudRequestId) },
                onOpenMeetup = { requestId ->
                    navController.navigate(Routes.meetup(requestId)) {
                        launchSingleTop = true
                    }
                },
                // D7: the searching screen (route registered by the
                // Navigation agent: Routes.walkNowSearch).
                onWalkNowSent = { requestId -> navController.navigate(Routes.walkNowSearch(requestId)) },
                onOpenSearch = { requestId -> navController.navigate(Routes.walkNowSearch(requestId)) }
            )
        } else if (tab == 2) {
            ChatsTab(
                modifier = Modifier.weight(1f),
                arabic = arabic,
                myUid = myUid,
                trustStatsByUid = trustStatsByUid,
                namesByUid = (cloudProfiles ?: emptyList())
                    .associate { it.uid to it.name },
                chats = if (blockedLoaded) {
                    BuddyViewModel.chatRows(
                        myRequests, myUid, blockedIds,
                        stringResource(R.string.chat_walker_fallback)
                    )
                } else {
                    emptyList()
                },
                directChats = if (blockedLoaded) {
                    (directChats ?: emptyList())
                        .filter { it.otherUid !in blockedIds }
                } else {
                    emptyList()
                },
                loaded = blockedLoaded && myCloudRequests != null &&
                    directChats != null,
                error = myRequestsError || directChatsError,
                onRetry = { retryCloud() },
                onOpenChat = { chatId, name ->
                    navController.navigateToChat(chatId, false, name)
                }
            )
        } else {
            ScheduledTab(
                // M-AJOR-1: same weight as QuickTab above — the banners
                // below must stay visible on this tab too.
                modifier = Modifier.weight(1f),
                arabic = arabic,
                myUid = myUid,
                myName = myName,
                profileNameBlank = profileNameBlank,
                area = myCity,
                requests = myRequests.filter { it.kind == RequestKind.PLANNED.name },
                myRequestsLoaded = blockedLoaded &&
                    myCloudRequests != null,
                myRequestsError = myRequestsError,
                blockedIds = blockedIds,
                incomingPlannedRows = incomingPlannedRows,
                trustStatsByUid = trustStatsByUid,
                incomingLoaded = blockedLoaded && incomingPlanned != null,
                incomingError = incomingPlannedError,
                acceptingId = acceptingId,
                onAcceptIncoming = { acceptIncoming(it) },
                onIncomingProfile = {
                    incomingProfile = profileForIncoming(it)
                },
                onIncomingDecline = { req ->
                    declinedIncoming = declinedIncoming + req.id
                    saveDismissedIds(
                        context, "declined_incoming_$myUid",
                        declinedIncoming
                    )
                    incomingNotice = "declined"; touchBanners()
                },
                onIncomingBlock = { incomingBlockTarget = it },
                onIncomingReport = { incomingReportTarget = it },
                onRetryCloud = { retryCloud() },
                viewerLocationUnavailable = viewerLocationUnavailable,
                onRetryViewerLocation = { viewerLocationNonce++ },
                legacyRequests = legacyRequests,
                routes = routes,
                onRefresh = { refresh() },
                onOpenChat = { chatId, isGroup, title ->
                    navController.navigateToChat(chatId, isGroup, title)
                },
                onStartBuddyWalk = { buddyId, requestId, cloudRequestId -> startBuddyWalk(buddyId, requestId, cloudRequestId) },
                onOpenMeetup = { requestId ->
                    navController.navigate(Routes.meetup(requestId)) {
                        launchSingleTop = true
                    }
                }
            )
        }
        // BZ2.1 re-test: the accept banner lives OUTSIDE both
        // tabs' LazyColumns, under the tab area — inside the
        // list it sat below every incoming card, off-screen
        // exactly when its settings action was needed, and a
        // taken/expired card disappearing must not take the
        // message with it. Shared by Quick + Scheduled (and
        // visible if the user switches tabs meanwhile).
        if (acceptError.isNotBlank()) {
            Column(
                modifier = Modifier.padding(
                    horizontal = MashyScreenSidePadding,
                    vertical = 4.dp
                )
            ) {
                AcceptErrorBanner(acceptError)
            }
        }
        // M-AJOR-1: the error is no longer a bare line with only the
        // header Refresh icon as a retry (indirect, undiscoverable from
        // the banner). The Retry button sits beside the banner and
        // re-subscribes the Firestore streams (LaunchedEffect is keyed
        // on cloudRetryNonce) and re-runs the local refresh; refresh()
        // also bumps the nonce when cloudError, which coalesces with
        // this bump into a single re-subscription.
        val nothingLoaded = cloudProfiles == null &&
            myCloudRequests == null && openCloudRequests == null
        if ((cloudError || loadError.isNotBlank()) && nothingLoaded) {
            // M4: total load failure is a real error state with a
            // retry that re-subscribes the streams — never a
            // false empty list behind a bottom banner.
            StateView(
                kind = StateKind.ERROR,
                title = stringResource(R.string.buddy_load_error),
                actionLabel = stringResource(R.string.retry),
                onAction = { retryCloud() },
                modifier = Modifier.padding(
                    horizontal = MashyScreenSidePadding
                )
            )
        } else if (cloudError || loadError.isNotBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    ErrorText(stringResource(R.string.buddy_load_error))
                }
                TextButton(onClick = { retryCloud() }) {
                    FitText(
                        text = stringResource(R.string.retry)
                    )
                }
            }
        }
        if (startFailed) {
            ErrorText(
                stringResource(R.string.dt2_buddy_start_error),
                modifier = Modifier.padding(horizontal = MashyScreenSidePadding)
            )
        }
        if (startWrongWalk) {
            ErrorText(
                stringResource(R.string.dt2_buddy_walk_busy),
                modifier = Modifier.padding(horizontal = MashyScreenSidePadding)
            )
        }
        // Accepting cancels my own open request: confirm first,
        // never silently.
        pendingAcceptConfirm?.let { req ->
            ConfirmSheet(
                title = stringResource(
                    R.string.buddy_accept_cancel_own_title
                ),
                message = stringResource(
                    R.string.buddy_accept_cancel_own_body
                ),
                confirmLabel = stringResource(
                    R.string.buddy_accept_cancel_own_confirm
                ),
                onConfirm = {
                    pendingAcceptConfirm = null
                    doAcceptIncoming(req)
                },
                onDismiss = { pendingAcceptConfirm = null }
            )
        }
        if (incomingNotice.isNotBlank()) {
            Column(
                modifier = Modifier.padding(
                    horizontal = MashyScreenSidePadding,
                    vertical = 4.dp
                )
            ) {
                when (incomingNotice) {
                    "declined" -> SuccessText(
                        stringResource(R.string.buddy_declined_note)
                    )
                    "reported" -> SuccessText(
                        stringResource(R.string.buddy_reported_note)
                    )
                    "report_failed" -> ErrorText(
                        stringResource(R.string.buddy_report_failed)
                    )
                    "blocked" -> SuccessText(
                        stringResource(
                            R.string.buddy_blocked,
                            incomingBlockName
                        )
                    )
                }
            }
        }
        incomingProfile?.let { walker ->
            WalkerProfileDialog(
                walker = walker,
                myUid = myUid,
                ratings = emptyList(),
                arabic = arabic,
                isFriend = walker.uid in parentFriendIds,
                onDismiss = { incomingProfile = null },
                onChat = {
                    incomingProfile = null
                    navController.navigateToChat(
                        "direct:" + walker.uid, false,
                        walker.name.ifBlank {
                            walkerFallbackName
                        }
                    )
                },
                onBlock = {
                    incomingProfile = null
                    incomingBlockTarget = myRequests.firstOrNull {
                        it.creatorUid == walker.uid
                    } ?: CloudWalkRequest(
                        creatorUid = walker.uid,
                        creatorName = walker.name,
                        creatorCity = walker.city
                    )
                },
                onToggleFriend = {
                    val nowFriend = walker.uid in parentFriendIds
                    scope.launch {
                        if (firestore.setFriend(
                                myUid, walker.uid, !nowFriend
                            )
                        ) {
                            parentFriendIds = if (nowFriend) {
                                parentFriendIds - walker.uid
                            } else {
                                parentFriendIds + walker.uid
                            }
                        }
                    }
                }
            )
        }
        incomingBlockTarget?.let { req ->
            val blockName = req.creatorName.takeIf {
                it.isNotBlank()
            } ?: walkerFallbackName
            ConfirmSheet(
                title = stringResource(
                    R.string.buddy_block_title, blockName
                ),
                message = stringResource(
                    R.string.buddy_cloud_block_message, blockName
                ),
                confirmLabel = stringResource(R.string.buddy_block),
                onConfirm = {
                    incomingBlockTarget = null
                    incomingBlockName = blockName
                    scope.launch {
                        try {
                            features.blockWalker(
                                req.creatorUid, context
                            )
                            firestore.queueServerBlock(
                                myUid, req.creatorUid, block = true
                            )
                            firestore.drainBlockOutbox(myUid)
                            // Same as blocking from chat: any
                            // accepted shared walk is cancelled.
                            cancelSharedWalksWith(req.creatorUid)
                            incomingNotice = "blocked"
                            touchBanners()
                            refresh()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            incomingNotice = "report_failed"
                            touchBanners()
                        }
                    }
                },
                onDismiss = { incomingBlockTarget = null }
            )
        }
        incomingReportTarget?.let { req ->
            AlertDialog(
                onDismissRequest = { incomingReportTarget = null },
                title = {
                    Text(
                        stringResource(
                            R.string.fx_report_reason_title
                        )
                    )
                },
                text = {
                    Column {
                        listOf(
                            "spam" to R.string.fx_report_spam,
                            "harassment" to
                                R.string.fx_report_harassment,
                            "unsafe" to R.string.fx_report_unsafe,
                            "other" to R.string.fx_report_other
                        ).forEach { (reason, labelRes) ->
                            TextButton(
                                onClick = {
                                    incomingReportTarget = null
                                    scope.launch {
                                        val ok = try {
                                            firestore.submitReport(
                                                myUid,
                                                req.creatorUid,
                                                req.id, reason
                                            )
                                        } catch (
                                            e: CancellationException
                                        ) {
                                            throw e
                                        } catch (_: Exception) {
                                            false
                                        }
                                        incomingNotice = if (ok) {
                                            "reported"
                                        } else {
                                            "report_failed"
                                        }
                                        touchBanners()
                                    }
                                }
                            ) {
                                Text(stringResource(labelRes))
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(
                        onClick = { incomingReportTarget = null }
                    ) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            )
        }
    }
}


/**
 * BZ2.1 relative time: minutes under an hour ("من ٥ دقايق"),
 * whole hours from 60 minutes ("من ساعة"، "من ساعتين"،
 * "من ٣ ساعات") — never "من ٦٠ دقيقة". The unit decision is
 * BuddyViewModel.relativeAgo (unit-tested at 59/60/119/120/
 * 180); this only picks the plurals resource.
 */
/** m11: a clock that ticks every 30 s so relative-time
 * labels ("2 minutes ago") refresh while the screen stays
 * open instead of going stale until it is reopened. */
@Composable
internal fun rememberMinuteTickMs(): Long {
    var nowMs by remember {
        mutableLongStateOf(System.currentTimeMillis())
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            nowMs = System.currentTimeMillis()
        }
    }
    return nowMs
}

@Composable
internal fun relativeAgoLabel(
    minutesAgo: Long,
    arabic: Boolean
): String {
    // English plurals map 0 to "other" ("%1$s minutes ago"),
    // which rendered the chat/request label as "0 minutes ago".
    if (minutesAgo <= 0L) return stringResource(R.string.buddy_just_now)
    val ago = BuddyViewModel.relativeAgo(minutesAgo)
    val value = ago.value.toInt().coerceAtMost(10_000)
    return pluralStringResource(
        when (ago.unit) {
            BuddyViewModel.Companion.RelativeAgoUnit.HOURS ->
                R.plurals.buddy_hours_ago
            BuddyViewModel.Companion.RelativeAgoUnit.MINUTES ->
                R.plurals.buddy_minutes_ago
        },
        value,
        formatNum(value, arabic)
    )
}

/**
 * BZ2.1 accept-error banner (shared, under the tab area so
 * it is always visible — Quick + Scheduled): each
 * outcome says its own fact — TAKEN "حد تاني سبقك",
 * UNAVAILABLE "الطلب ده مبقاش متاح", NEEDS_LOCATION
 * "محتاجين موقعك التقريبي عشان تقبل" with an
 * "افتح إعدادات الموقع" action (never a generic failure).
 * Message sentences wrap (ErrorText); the button label is
 * FitText (D12).
 */
@Composable
internal fun AcceptErrorBanner(acceptError: String) {
    if (acceptError.isBlank()) return
    val context = LocalContext.current
    Column {
        ErrorText(
            when (acceptError) {
                "taken" -> stringResource(
                    R.string.buddy_accepted_by_other
                )
                "unavailable" -> stringResource(
                    R.string.buddy_accept_unavailable
                )
                "expired" -> stringResource(
                    R.string.buddy_accept_expired
                )
                "needs_location" -> stringResource(
                    R.string.buddy_accept_needs_location
                )
                "booked" -> stringResource(
                    R.string.buddy_accept_booked
                )
                else -> stringResource(
                    R.string.buddy_accept_error
                )
            }
        )
        if (acceptError == "needs_location") {
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    context.startActivityFromUi(
                        Intent(
                            Settings.ACTION_LOCATION_SOURCE_SETTINGS
                        )
                    )
                }
            ) {
                FitText(
                    text = stringResource(
                        R.string.buddy_location_open_settings
                    )
                )
            }
        }
    }
}

/**
 * R3b.1 NOW meta: "دلوقتي · من ٥ دقايق" (+ district when
 * known) — a Walk Now request never shows a date/time.
 */
@Composable
internal fun nowMetaLine(
    createdAtMs: Long,
    district: String,
    arabic: Boolean
): String {
    val minutes = BuddyViewModel.minutesAgo(
        createdAtMs, rememberMinuteTickMs()
    )
    val parts = listOf(
        stringResource(R.string.buddy_walk_now),
        // Legacy/sample docs with no createdAt: omit minutes
        // instead of rendering millions of minutes ago.
        if (createdAtMs > 0L) {
            relativeAgoLabel(minutes, arabic)
        } else {
            ""
        },
        district.trim()
    )
    return parts.filter { it.isNotBlank() }.joinToString(" · ")
}

/**
 * One incoming-request card (Quick NOW + Scheduled planned +
 * screenshot sample — M7: the sample renders this production
 * card with sample data). District + approximate distance only,
 * never a pin; minutes-ago from the mapped row.
 */
@Composable
internal fun IncomingRequestCard(
    row: BuddyRequestRow,
    arabic: Boolean,
    accepting: Boolean,
    acceptEnabled: Boolean,
    onAccept: () -> Unit,
    /** Incoming-card actions; null hides (screenshot sample). */
    onProfile: (() -> Unit)? = null,
    onDecline: (() -> Unit)? = null,
    onBlock: (() -> Unit)? = null,
    onReport: (() -> Unit)? = null,
    // Creator's real cloud ProfileStats when already fetched; null
    // (pre-BZ profile / not in the profile stream / screenshot
    // sample) omits the trust line — never invented.
    creatorStats: ProfileStats? = null
) {
    val req = row.request
    val walkerFallback = stringResource(R.string.chat_walker_fallback)
    val creatorName = req.creatorName.takeIf { it.isNotBlank() }
        ?: walkerFallback
    MashyCard(modifier = Modifier.fillMaxWidth()) {
        FitText(
            text = creatorName,
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Bold
            )
        )
        CompanionTrustLine(stats = creatorStats, arabic = arabic)
        // R3b.1: one meta line. NOW never shows a date/time —
        // "دلوقتي · من ٥ دقايق" with district + approx
        // distance; PLANNED keeps its date line, then
        // "المعادي · ≈ ١ كم · ٤٥ دقيقة · من ٥ دقايق".
        val planned = req.kind == RequestKind.PLANNED.name
        if (planned) {
            FitText(
                text = requestDateLine(req.date, req.time, "", arabic)
            )
        }
        val placeLabel = when {
            row.district == null ->
                stringResource(R.string.buddy_district_unknown)
            req.districtSource == DistrictResolver.SOURCE_CITY ->
                stringResource(R.string.buddy_in_place, row.district)
            else -> row.district
        }
        val distanceKm = row.distanceKm
        val distanceLabel = when {
            distanceKm == null -> ""
            distanceKm < 1.0 ->
                stringResource(R.string.buddy_distance_less_than_1km)
            else -> stringResource(
                R.string.buddy_distance_approx_km,
                formatNum(kotlin.math.round(distanceKm).toInt(), arabic)
            )
        }
        // Malformed/legacy createdAt: omit the ago label
        // instead of "من ١٠٠٠٠ ساعة" (nowMetaLine's rule).
        val minutesLabel = if (req.createdAt > 0L) {
            relativeAgoLabel(row.minutesAgo, arabic)
        } else {
            ""
        }
        val metaParts = if (planned) {
            listOf(
                placeLabel,
                distanceLabel,
                pluralStringResource(
                    R.plurals.buddy_duration_min, req.durationMin,
                    formatNum(req.durationMin, arabic)
                ),
                minutesLabel
            )
        } else {
            listOf(
                stringResource(R.string.buddy_walk_now),
                minutesLabel,
                placeLabel,
                distanceLabel
            )
        }
        FitText(
            text = metaParts.filter { it.isNotBlank() }
                .joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            minScale = 0.55f
        )
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = onAccept,
            enabled = acceptEnabled,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (accepting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp
                )
                Spacer(modifier = Modifier.width(8.dp))
            }
            FitText(
                text = if (accepting) {
                    stringResource(R.string.buddy_accepting)
                } else {
                    stringResource(R.string.buddy_accept)
                }
            )
        }
        if (onProfile != null || onDecline != null ||
            onBlock != null || onReport != null
        ) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (onProfile != null) {
                    OutlinedButton(
                        onClick = onProfile,
                        modifier = Modifier.weight(1f)
                    ) {
                        FitText(
                            text = stringResource(
                                R.string.buddy_profile
                            ),
                            minScale = 0.55f
                        )
                    }
                }
                if (onDecline != null) {
                    OutlinedButton(
                        onClick = onDecline,
                        modifier = Modifier.weight(1f)
                    ) {
                        FitText(
                            text = stringResource(
                                R.string.buddy_decline
                            ),
                            minScale = 0.55f
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (onBlock != null) {
                    TextButton(
                        onClick = onBlock,
                        modifier = Modifier.weight(1f)
                    ) {
                        FitText(
                            text = stringResource(R.string.buddy_block),
                            minScale = 0.55f
                        )
                    }
                }
                if (onReport != null) {
                    TextButton(
                        onClick = onReport,
                        modifier = Modifier.weight(1f)
                    ) {
                        FitText(
                            text = stringResource(
                                R.string.buddy_report
                            ),
                            minScale = 0.55f
                        )
                    }
                }
            }
        }
    }
}

/** My own open planned request card (Scheduled + sample). */
@Composable
internal fun OpenPlannedRequestCard(
    request: CloudWalkRequest,
    arabic: Boolean,
    onCancel: () -> Unit
) {
    val tickMs = rememberMinuteTickMs()
    MashyCard(modifier = Modifier.fillMaxWidth()) {
        FitText(
            text = requestDateLine(
                request.date, request.time, request.area, arabic
            ),
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Bold
            )
        )
        // R3b.1: one meta line under the date title.
        FitText(
            text = listOf(
                request.district.takeIf { it.isNotBlank() }
                    ?: request.area.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.buddy_district_unknown),
                pluralStringResource(
                    R.plurals.buddy_duration_min, request.durationMin,
                    formatNum(request.durationMin, arabic)
                ),
                if (request.createdAt > 0L) {
                    relativeAgoLabel(
                        BuddyViewModel.minutesAgo(
                            request.createdAt,
                            tickMs
                        ),
                        arabic
                    )
                } else {
                    ""
                }
            ).filter { it.isNotBlank() }.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            minScale = 0.55f
        )
        Text(stringResource(R.string.buddy_waiting))
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(onClick = onCancel) {
            FitText(
                text = stringResource(R.string.buddy_cancel_request)
            )
        }
    }
}

/**
 * One chats-tab row (production + sample). Preview state is
 * honest (M5): loading and error never render as "no messages
 * yet", and a last-good preview kept through a stream error
 * is labelled stale with a retry; no unread dot is invented.
 */
@Composable
internal fun ChatRowCard(
    chat: BuddyChatRow,
    arabic: Boolean,
    // Other party's real cloud ProfileStats when already fetched;
    // null omits the trust line — never invented.
    otherStats: ProfileStats? = null,
    previewState: BuddyViewModel.Companion.PreviewState,
    previewText: String?,
    previewTimeMs: Long,
    onOpenChat: () -> Unit,
    onRetryPreview: () -> Unit = {},
    // Stream errored with a last-good preview on screen.
    previewStale: Boolean = false,
    kindLabel: String? = null,
    unread: Boolean = false
) {
    MashyCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FitText(
                    text = chat.otherName,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    modifier = Modifier.weight(1f)
                )
                if (previewTimeMs > 0L &&
                    previewState ==
                    BuddyViewModel.Companion.PreviewState.READY
                ) {
                    FitText(
                        text = formatDisplayTime(
                            Dates.timeOfDay(previewTimeMs), arabic
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme
                            .onSurfaceVariant
                    )
                }
            }
            CompanionTrustLine(stats = otherStats, arabic = arabic)
            if (kindLabel != null || unread) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (kindLabel != null) {
                        FitText(
                            text = kindLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (unread) {
                        Box(
                            modifier = Modifier.size(10.dp)
                                .background(
                                    MaterialTheme.colorScheme.primary,
                                    CircleShape
                                )
                        )
                        FitText(
                            text = stringResource(
                                R.string.buddy_chat_unread
                            ),
                            style = MaterialTheme.typography.labelMedium
                                .copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
            when (previewState) {
                BuddyViewModel.Companion.PreviewState.READY -> {
                    FitText(
                        text = previewText.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme
                            .onSurfaceVariant
                    )
                    if (previewStale) {
                        // Last-good preview through a stream
                        // error: say it may be out of date and
                        // offer the retry, never pass it off
                        // as current.
                        ErrorText(
                            stringResource(
                                R.string.buddy_chat_preview_stale
                            )
                        )
                        TextButton(onClick = onRetryPreview) {
                            FitText(
                                text = stringResource(R.string.retry)
                            )
                        }
                    }
                }
                BuddyViewModel.Companion.PreviewState.EMPTY ->
                    FitText(
                        text = stringResource(
                            R.string.buddy_chat_no_messages
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme
                            .onSurfaceVariant
                    )
                BuddyViewModel.Companion.PreviewState.LOADING ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement =
                            Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp)
                        )
                        FitText(
                            text = stringResource(R.string.loading),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme
                                .onSurfaceVariant
                        )
                    }
                BuddyViewModel.Companion.PreviewState.ERROR -> {
                    ErrorText(
                        stringResource(R.string.chat_load_error)
                    )
                    TextButton(onClick = onRetryPreview) {
                        FitText(
                            text = stringResource(R.string.retry)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = onOpenChat,
                modifier = Modifier.fillMaxWidth()
            ) {
                FitText(
                    text = stringResource(R.string.buddy_message)
                )
            }
        }
    }
}

/**
 * M4 honest state for a tab's my-requests section (Quick
 * accepted/open/completed, Scheduled طلباتي): while the
 * my-requests stream is still loading — or errored with no
 * last-good rows — the section says so instead of rendering
 * nothing, which read as "no requests". With last-good rows
 * the state is CONTENT and the rows plus the error banner
 * below speak for themselves; the empty text is suppressed
 * when only archive rows exist (the archive section below
 * is the honest content then).
 */
private fun LazyListScope.myRequestsStateItems(
    loaded: Boolean,
    error: Boolean,
    hasActive: Boolean,
    hasArchive: Boolean,
    onRetry: () -> Unit
) {
    when (
        BuddyViewModel.listState(
            loaded = loaded, error = error, isEmpty = !hasActive
        )
    ) {
        BuddyViewModel.Companion.ListState.LOADING -> item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp)
                )
                FitText(text = stringResource(R.string.loading))
            }
        }
        BuddyViewModel.Companion.ListState.ERROR -> item {
            StateView(
                kind = StateKind.ERROR,
                title = stringResource(R.string.buddy_load_error),
                actionLabel = stringResource(R.string.retry),
                onAction = onRetry
            )
        }
        BuddyViewModel.Companion.ListState.EMPTY -> {
            if (!hasArchive) {
                item {
                    Text(
                        text = stringResource(
                            R.string.buddy_my_requests_empty
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme
                            .onSurfaceVariant
                    )
                }
            }
        }
        BuddyViewModel.Companion.ListState.CONTENT -> Unit
    }
}

// ------------------------------------------------------------------ Quick tab

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickTab(
    // M-AJOR-1: caller passes Modifier.weight(1f) so this tab's list
    // takes only the height left after BuddySignedIn's banners.
    modifier: Modifier = Modifier,
    arabic: Boolean,
    myUid: String,
    myName: String,
    profileNameBlank: Boolean,
    myCity: String,
    walkers: List<CloudProfile>,
    /** All-city profiles for My friends (friends are not
     * limited to the same-city discovery stream). */
    allWalkers: List<CloudProfile> = walkers,
    // Companion trust stats by uid (already-fetched profiles only).
    trustStatsByUid: Map<String, ProfileStats> = emptyMap(),
    walkersLoaded: Boolean,
    walkersError: Boolean = false,
    myRequests: List<CloudWalkRequest>,
    myRequestsLoaded: Boolean = false,
    myRequestsError: Boolean = false,
    blockedIds: Set<String>,
    incomingRows: List<BuddyRequestRow>,
    incomingLoaded: Boolean,
    incomingError: Boolean,
    acceptingId: String?,
    onAcceptIncoming: (CloudWalkRequest) -> Unit,
    onIncomingProfile: (CloudWalkRequest) -> Unit = {},
    onIncomingDecline: (CloudWalkRequest) -> Unit = {},
    onIncomingBlock: (CloudWalkRequest) -> Unit = {},
    onIncomingReport: (CloudWalkRequest) -> Unit = {},
    onRetryCloud: () -> Unit,
    viewerLocationUnavailable: Boolean,
    viewerLocationLoading: Boolean,
    onRetryViewerLocation: () -> Unit,
    legacyRequests: List<WalkRequestEntity>,
    routes: List<com.mashy.walkers.data.RouteEntity>,
    onRefresh: () -> Unit,
    onOpenChat: (String, Boolean, String) -> Unit,
    onStartBuddyWalk: (String, Long?, String?) -> Unit,
    onOpenMeetup: (String) -> Unit = {},
    // D7: after a successful Walk Now send, and from a waiting
    // request's card — both open the searching screen for a request id.
    // The Navigation agent maps the id to the chat destination from
    // there; this file only navigates to the search route.
    onWalkNowSent: (String) -> Unit,
    onOpenSearch: (String) -> Unit
) {
    val features = AppContainer.features
    val firestore = AppContainer.firestoreRepository
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // Localised fallback name: a blank name must never reach
    // "Accepted by…" / "…accepted your walk!".
    val walkerFallback = stringResource(R.string.chat_walker_fallback)

    var rangeKm by rememberSaveable { mutableStateOf(Constants.DEFAULT_WALK_NOW_RANGE_KM) }
    var fallbackOn by rememberSaveable { mutableStateOf(false) } // B20 default OFF
    var fallbackDate by rememberSaveable { mutableStateOf(Dates.addDays(Dates.today(), 1)) }
    var fallbackTime by rememberSaveable { mutableStateOf("18:00") }
    var fallbackDurationMin by rememberSaveable { mutableStateOf(45) }
    var sending by rememberSaveable { mutableStateOf(false) }
    // In-flight send flag, cleared ONLY by this composition's send
    // coroutine (its finally) or — after a rotation killed that
    // coroutine — by the stale-clear below, once it has established
    // no coroutine is alive (see sendAlive). `sending` alone cannot
    // stop a re-tap from inserting a second NOW row, because the
    // stale-clear used to clear it while the coroutine was still
    // running. Saveable, so a rotation mid-send keeps the button
    // disabled until the stale-clear reconciles it — the old
    // coroutine's finally writes to the detached pre-rotation state,
    // so a restored true is cleared by that effect (and by the
    // backstop effect below it) after the grace period.
    var sendInFlight by rememberSaveable { mutableStateOf(false) }
    // M1: true while THIS composition's send coroutine is alive.
    // Plain remember, deliberately NOT saveable: a rotation kills the
    // coroutine with the composition, so the restored composition
    // must see false. That is how the stale-clear below tells a live
    // send (never touch its flags or judge it) from restored stale
    // flags (no coroutine behind them — safe to reconcile).
    var sendAlive by remember { mutableStateOf(false) }
    // Start time of the current send, for the stale-clear
    // reconciliation below: a row created at/after this time proves the
    // send landed even though its callback belonged to a dead
    // composition.
    var sendStartedAt by rememberSaveable { mutableStateOf(0L) }
    // Snapshot of the send's fallback date/time, taken at send start
    // (A2-8): the pickers stay enabled during a send, so the
    // "scheduled" banner must read the send's values, not whatever the
    // pickers say 8 s later. Saveable, so a rotation mid-send keeps the
    // snapshot with the restored `sending` flag. Defaults match the live
    // pickers, so a stale-clear that somehow runs with no snapshot
    // behaves as before.
    var sentFallbackDate by rememberSaveable { mutableStateOf(Dates.addDays(Dates.today(), 1)) }
    var sentFallbackTime by rememberSaveable { mutableStateOf("18:00") }
    var sendResult by rememberSaveable { mutableStateOf("") }
    // Saveable: an error set before a rotation must survive it — a
    // plain remember used to drop the banner on rotation.
    var sendError by rememberSaveable { mutableStateOf("") }
    // D7 location gate state: which location dialog is open (null =
    // none; "permission" | "gps_off" | "no_fix"), and whether a live
    // GPS fix is being acquired for the send (visible "Getting your
    // location…" on the Send button, and an extra in-flight guard the
    // 8 s stale-clear below does not clear).
    var locationDialog by rememberSaveable { mutableStateOf<String?>(null) }
    var acquiringLocation by rememberSaveable { mutableStateOf(false) }
    // Saveable ids (not the entities): rotation must not silently dismiss
    // an open confirm sheet. Resolved against the live lists below.
    var blockTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    var cancelTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    val blockTarget = allWalkers.firstOrNull { it.uid == blockTargetId }
    val cancelTarget = myRequests.firstOrNull { it.id == cancelTargetId }
    var friendIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var friendsLoaded by remember { mutableStateOf(false) }
    var friendBusyId by remember { mutableStateOf<String?>(null) }
    var removeFriendTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    var removeFriendError by rememberSaveable { mutableStateOf(false) }
    var profileWalker by remember { mutableStateOf<CloudProfile?>(null) }
    var ratingsByUid by remember {
        mutableStateOf<Map<String, List<com.mashy.walkers.data.FirestoreRepository.WalkerRating>>>(emptyMap())
    }
    LaunchedEffect((walkers + allWalkers).map { it.uid }.distinct()) {
        ratingsByUid = (walkers + allWalkers).distinctBy { it.uid }
            .associate { it.uid to firestore.getWalkerRatings(it.uid) }
    }
    LaunchedEffect(myUid) {
        firestore.observeFriendIds(myUid).collect { result ->
            result.onSuccess {
                friendIds = it
                friendsLoaded = true
            }
        }
    }
    var archiveExpanded by rememberSaveable { mutableStateOf(false) }
    var blockNotice by rememberSaveable { mutableStateOf("") }
    var blockError by rememberSaveable { mutableStateOf(false) }
    var blockPartial by rememberSaveable { mutableStateOf(false) }
    // Saveable, like sendError above: a cancel error set before a
    // rotation must survive it instead of vanishing with the banner.
    var cancelError by rememberSaveable { mutableStateOf(false) }
    // Accept guard/error live in BuddySignedIn (shared with
    // Scheduled — M8); this tab only renders them.
    // Banner nonce: see BuddySignedIn — same value twice must restart the
    // 8 s auto-clear timer.
    var bannerNonce by remember { mutableStateOf(0L) }
    fun touchBanners() { bannerNonce = System.currentTimeMillis() }

    // Result banners clear themselves after a while instead of sticking
    // around (and surviving rotation) forever.
    LaunchedEffect(sendResult, bannerNonce) {
        if (sendResult.isNotEmpty()) { delay(8000); sendResult = "" }
    }
    LaunchedEffect(sendError, bannerNonce) {
        if (sendError.isNotEmpty()) { delay(8000); sendError = "" }
    }
    LaunchedEffect(blockNotice, bannerNonce) {
        if (blockNotice.isNotBlank()) { delay(8000); blockNotice = "" }
    }
    LaunchedEffect(blockError, bannerNonce) {
        if (blockError) { delay(8000); blockError = false }
    }
    LaunchedEffect(blockPartial, bannerNonce) {
        if (blockPartial) { delay(8000); blockPartial = false }
    }
    LaunchedEffect(cancelError, bannerNonce) {
        if (cancelError) { delay(8000); cancelError = false }
    }
    // Rotation kills this tab's scope, so a send in flight at rotation
    // never completes its callback in this composition — but the live
    // requests Flow still shows the inserted row. The restored flags
    // are therefore only ever stale: clear them after a grace period so
    // the button does not stay disabled forever. The callback clears
    // them first in the normal path.
    // M1: this effect is ONLY the rotation backstop — it must never
    // judge or clear a send whose coroutine is still alive in THIS
    // composition. The old version fired at 8 s unconditionally: on a
    // cold GPS start it set "failed" while the gate was still
    // acquiring a fix (up to 15 s) and the button still said "Getting
    // your location…", and it cleared sendInFlight mid-write, so a
    // second tap could launch a second send (duplicate NOW row +
    // duplicate fallback PLANNED row). `sendAlive` tells the two
    // apart: true while this composition's coroutine runs, false
    // after a rotation restores the flags with no coroutine behind
    // them. The clear is NOT silent: first re-read the live
    // requests — a NOW row created since this send started proves it
    // landed, so the flags just clear and the waiting card speaks for
    // itself. No such row means the send never resolved in this
    // composition, so the error is the honest state. The re-read is
    // live (observeMyRequests().first()): the `myRequests` parameter
    // is a snapshot captured when this effect launched. A failed or
    // timed-out re-read counts as not landed.
    LaunchedEffect(sending) {
        if (sending) {
            delay(8000)
            if (!sending) return@LaunchedEffect
            // M1: the send coroutine is alive in this composition —
            // its finally owns the flags and the real outcome. Return
            // without judging or clearing anything.
            if (sendAlive) return@LaunchedEffect
            // M1: the gate may still be acquiring a fix (up to 15 s)
            // — the send has not reached the cloud yet, so a "failed"
            // verdict now would be a lie told while the button still
            // says "Getting your location…". Wait for acquisition to
            // finish before judging; bounded by the acquisition
            // timeout + the acquiringLocation backstop below (a
            // restored acquiringLocation is stale and that backstop
            // clears it, so this wait is bounded there too).
            var waitedMs = 0L
            while (acquiringLocation && waitedMs < ACQUIRE_FIX_TIMEOUT_MS + 5000L) {
                delay(500)
                waitedMs += 500
            }
            if (!sending || sendAlive) return@LaunchedEffect
            val live = try {
                withTimeoutOrNull(5000) { firestore.observeMyRequests(myUid).first().getOrNull() } ?: emptyList()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            val landed = live.any {
                it.kind == RequestKind.NOW.name && it.createdAt >= sendStartedAt &&
                    (it.status == RequestStatus.OPEN.name || it.status == RequestStatus.ACCEPTED.name)
            }
            if (!landed) {
                sendError = "failed"
                touchBanners()
            }
            sending = false
            sendInFlight = false
        }
    }
    // Backstop for a restored sendInFlight whose `sending` twin was
    // already cleared before rotation (so no effect keyed on `sending`
    // will ever fire for it): clear it after the same grace period so
    // the button does not stay disabled forever. M1: never while a
    // send coroutine is alive — a live coroutine's finally owns it.
    LaunchedEffect(sendInFlight, sending) {
        if (sendInFlight && !sending && !sendAlive) {
            delay(8000)
            if (sendInFlight && !sending && !sendAlive) sendInFlight = false
        }
    }
    // D7: a rotation mid-acquisition kills this tab's scope, so the
    // restored `acquiringLocation` is stale — clear it after the
    // acquisition timeout + grace so Send does not stay disabled.
    LaunchedEffect(acquiringLocation) {
        if (acquiringLocation) { delay(ACQUIRE_FIX_TIMEOUT_MS + 5000L); acquiringLocation = false }
    }
    // D7: location permission request for the gate dialog's "Allow
    // location" button. A grant does not auto-send — the user taps Send
    // again and the gate re-runs. B0: this Walk Now gate is
    // where location is asked — never at app launch.
    var locationAsking by remember { mutableStateOf(false) }
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { locationAsking = false }
    // R6: one-line location explainer before the system prompt
    // on the Walk Now retry path (the gate dialog already
    // explains before its own Allow).
    var locationExplainer by remember { mutableStateOf(false) }
    if (locationExplainer) {
        PermissionExplainerSheet(
            permission = MashyPermission.LOCATION,
            onAllow = {
                locationExplainer = false
                if (!locationAsking) {
                    locationAsking = true
                    try {
                        locationPermissionLauncher.launch(
                            Manifest.permission.ACCESS_FINE_LOCATION
                        )
                    } catch (_: Exception) {
                        locationAsking = false
                    }
                }
            },
            onLater = { locationExplainer = false }
        )
    }
    val myNowRequests = myRequests.filter { it.kind == RequestKind.NOW.name }
    // ALL accepted Walk Now rows, not just the first: a second ACCEPTED
    // row is reachable via race/restore, and firstOrNull would leave it
    // in no list with no Message/Start/Cancel UI. acceptedNow (the
    // first) still drives the send button and the "already accepted"
    // banner below.
    // H2: blocked partners' accepted cards disappear (Message/
    // Start/Cancel entry points included), like their chat row.
    val acceptedNowList = BuddyViewModel.visibleRequests(
        myNowRequests, myUid, blockedIds, RequestStatus.ACCEPTED
    )
    val acceptedNow = acceptedNowList.firstOrNull()
    // BZ: an OPEN request past its expiry (or pre-BZ, no expiry) is
    // not waiting anymore — it belongs to the archive below.
    val openNow = myNowRequests.filter {
        it.status == RequestStatus.OPEN.name &&
            !WalkRequestTiming.isExpired(it.expiresAt, System.currentTimeMillis())
    }
    var dismissedCompleted by remember(myUid) {
        mutableStateOf(
            loadDismissedIds(context, "dismissed_completed_$myUid")
        )
    }
    val completedNow = BuddyViewModel.visibleRequests(
        myNowRequests, myUid, blockedIds, RequestStatus.COMPLETED
    ).filter { it.id !in dismissedCompleted }
    // Past-requests archive: user cancellations plus auto-expired
    // requests — expired rows must not vanish from every list, so they
    // live here with an "Expired" label. NOW-kind rows only: the
    // Scheduled tab archives PLANNED rows. Both sources are shown: the
    // legacy local rows (the only place they remain visible) and my
    // cancelled/expired cloud rows (otherwise a cloud cancellation
    // would vanish entirely).
    // Blocked partners disappear from the archive too, not
    // just the live lists (date/area rows included).
    val legacyArchived = legacyRequests.filter {
        it.kind == RequestKind.NOW.name &&
            (it.status == RequestStatus.CANCELLED.name || it.status == RequestStatus.EXPIRED.name) &&
            it.acceptedBy?.let { id -> id in blockedIds } != true
    }
    val cloudArchived = myNowRequests.filter {
        (it.status == RequestStatus.CANCELLED.name || it.status == RequestStatus.EXPIRED.name ||
            (it.status == RequestStatus.OPEN.name &&
                WalkRequestTiming.isExpired(it.expiresAt, System.currentTimeMillis()))) &&
            it.otherUid(myUid)?.let { uid -> uid in blockedIds } != true
    }
    val archivedCount = legacyArchived.size + cloudArchived.size
    // The other party's name comes straight from the cloud row — no
    // walker lookup: a Firestore uid is not a local walker id.
    val acceptedName = acceptedNow?.otherName(myUid, walkerFallback) ?: ""

    // A-L5: the send, as a named lambda so the no-fix location dialog
    // can re-run it ("Try again") instead of opening Settings, which
    // cannot produce a fix. The Send button below and the dialog both
    // call this — one path, no duplication. All guards live here, so a
    // dialog re-run is exactly a Send tap (duplicate guards, gate,
    // fallback validation).
    val startSend: () -> Unit = startSend@ {
        // Synchronous guards, before launching: the
        // check-and-set used to happen inside the
        // coroutine, so two taps in the same frame
        // both passed before either set the flag.
        // `sending` alone is not enough: the 8 s
        // stale-clear used to clear it while this
        // coroutine was still running, so
        // sendInFlight — cleared only by the
        // coroutine's finally, or by the stale-clear
        // after a rotation (never while alive, see
        // sendAlive) — is the real in-flight guard. A live OPEN
        // NOW row (or an accepted one) is the
        // duplicate guard after a rotation, when the
        // old coroutine is dead but its row survived:
        // block with an honest error instead of
        // stacking a second "Waiting…" card.
        if (sending || sendInFlight || acquiringLocation) return@startSend
        // BP carry-over: blank profile name blocks the create with
        // a clear message, before any location work.
        if (profileNameBlank) {
            sendError = "name_first"
            touchBanners()
            return@startSend
        }
        if (acceptedNow != null || openNow.isNotEmpty()) {
            sendError = "already_open"
            touchBanners()
            return@startSend
        }
        // The fallback slot is validated up front:
        // a past slot or a slot the user already
        // holds is refused before anything is
        // created, like the old local DUPLICATE /
        // PAST_DATE errors.
        if (fallbackOn && !BuddyViewModel.isValidScheduledSlot(
                fallbackDate, fallbackTime, System.currentTimeMillis()
            )
        ) {
            sendError = "past"
            touchBanners()
            return@startSend
        }
        if (fallbackOn && myRequests.any {
                it.kind == RequestKind.PLANNED.name &&
                    (it.status == RequestStatus.ACCEPTED.name ||
                        (it.status == RequestStatus.OPEN.name &&
                            !WalkRequestTiming.isExpired(it.expiresAt, System.currentTimeMillis()))) &&
                    it.date == fallbackDate && it.time == fallbackTime
            }) {
            sendError = "duplicate"
            touchBanners()
            return@startSend
        }
        sending = true
        sendInFlight = true
        // M1: mark this composition's coroutine alive
        // BEFORE it launches, so the stale-clear
        // above can tell a live send from restored
        // stale flags. Cleared last in the finally.
        sendAlive = true
        sendStartedAt = System.currentTimeMillis()
        // A2-8: snapshot the send's picker values
        // now, before the coroutine runs. B-3 (round
        // 15): capture them into locals FIRST and
        // snapshot the same locals — the launch below
        // must send with the tapped values, not
        // whatever the live pickers say when the
        // coroutine starts (a picker change landing in
        // between would send with the new values
        // while the banners report the old snapshot).
        val sendRangeKm = rangeKm
        val sendFallbackOn = fallbackOn
        val sendFallbackDate = fallbackDate
        val sendFallbackTime = fallbackTime
        val sendFallbackDurationMin = fallbackDurationMin
        sentFallbackDate = sendFallbackDate
        sentFallbackTime = sendFallbackTime
        sendResult = ""
        sendError = ""
        scope.launch {
            try {
                val nowMs = sendStartedAt
                // D7: location gate — no Walk Now
                // request without a real position.
                // The 2026-12-05 phantom was sent
                // with location OFF and still created
                // a waiting request with no location
                // basis. The gate runs here, before
                // ANY createRequest in this send — the
                // NOW row and its fallback PLANNED row
                // are created in the same send, so
                // gating the send gates both. A failed
                // gate shows the dialog and returns
                // without creating anything.
                // BZ: the fix itself is now needed — the request
                // carries its coarse geohash cell + district. Exact
                // coordinates are never stored or shown to other walkers.
                var sendFix: Location? = null
                when (checkWalkNowLocationGate(context)) {
                    LocationGateResult.Ready -> {
                        sendFix = acquireFreshFix(context)
                        if (sendFix == null) {
                            locationDialog = "no_fix"
                            return@launch
                        }
                    }
                    LocationGateResult.NoPermission -> {
                        locationDialog = "permission"
                        return@launch
                    }
                    LocationGateResult.GpsOff -> {
                        locationDialog = "gps_off"
                        return@launch
                    }
                    LocationGateResult.NeedsFix -> {
                        // Permission + provider are
                        // fine but no fresh fix exists
                        // yet (e.g. GPS just turned
                        // on): wait briefly for a live
                        // fix instead of refusing
                        // outright. The button shows
                        // "Getting your location…"
                        // while this runs.
                        acquiringLocation = true
                        try {
                            sendFix = acquireFreshFix(context)
                            if (sendFix == null) {
                                locationDialog = "no_fix"
                                return@launch
                            }
                        } finally {
                            acquiringLocation = false
                        }
                    }
                }
                val fix = sendFix ?: run {
                    locationDialog = "no_fix"
                    return@launch
                }
                val sendGeohash6 = GeoHash.encode(fix.latitude, fix.longitude, 6)
                val sendDistrict = DistrictResolver.resolve(
                    context, fix.latitude, fix.longitude, myCity
                )
                // Cloud phase 1: one OPEN NOW request.
                // There is no simulated accepter
                // anymore — nobody accepts instantly,
                // nobody is faked in. The request
                // stays OPEN until a real user accepts
                // it (live flow), the user cancels
                // it, it expires after 30 minutes
                // (BZ), or leaving the search screen
                // auto-cancels it.
                // createRequest returns a typed result
                // (not a throw) when the write fails, so
                // it is always checked: anything but
                // Success is a failed send, never a
                // success with a waiting card that will
                // never fill.
                val nowResult = firestore.createRequest(
                    CloudWalkRequest(
                        id = "",
                        creatorUid = myUid,
                        creatorName = myName,
                        creatorCity = myCity,
                        kind = RequestKind.NOW.name,
                        status = RequestStatus.OPEN.name,
                        date = Dates.today(),
                        time = Dates.timeOfDay(nowMs),
                        area = sendDistrict.name,
                        durationMin = sendFallbackDurationMin,
                        rangeKm = sendRangeKm,
                        accepterUid = "",
                        accepterName = "",
                        createdAt = nowMs,
                        geohash6 = sendGeohash6,
                        geohash5 = sendGeohash6.take(5),
                        district = sendDistrict.name,
                        districtSource = sendDistrict.source
                    )
                )
                val nowId = when (nowResult) {
                    is CreateRequestResult.Success -> nowResult.id
                    CreateRequestResult.ClockSkew -> {
                        sendError = "clock_skew"
                        return@launch
                    }
                    CreateRequestResult.Failed -> {
                        sendError = "failed"
                        return@launch
                    }
                }
                // BP: Walk Now landed — alert nearby opted-in
                // walkers via the Worker (fire-and-forget).
                PushNotifier.requestCreated(nowId, myUid)
                PushTopics.onFreshCell(context, sendGeohash6)
                // The backup write can fail while the
                // NOW write landed: the error must
                // survive the stale-clear reset below.
                var fallbackFailed = false
                if (sendFallbackOn) {
                    // The fallback cannot wait to see whether anyone
                    // accepts: the cloud has no presence check in
                    // phase 1, and no worker exists to
                    // convert the NOW request later.
                    // So the backup PLANNED request is
                    // created up front, at the chosen
                    // slot — the user can cancel it
                    // from the Scheduled tab if the
                    // Walk Now gets accepted first.
                    // If this write fails, the NOW
                    // request above still landed (its
                    // waiting card shows below) — the
                    // error only says the backup did
                    // not save.
                    val plannedResult = firestore.createRequest(
                        CloudWalkRequest(
                            id = "",
                            creatorUid = myUid,
                            creatorName = myName,
                            creatorCity = myCity,
                            kind = RequestKind.PLANNED.name,
                            status = RequestStatus.OPEN.name,
                            date = sendFallbackDate,
                            time = sendFallbackTime,
                            area = sendDistrict.name,
                            durationMin = sendFallbackDurationMin,
                            rangeKm = sendRangeKm,
                            accepterUid = "",
                            accepterName = "",
                            createdAt = System.currentTimeMillis(),
                            geohash6 = sendGeohash6,
                            geohash5 = sendGeohash6.take(5),
                            district = sendDistrict.name,
                            districtSource = sendDistrict.source,
                            plannedAt = WalkRequestTiming.plannedAtMs(sendFallbackDate, sendFallbackTime)
                        )
                    )
                    if (plannedResult !is CreateRequestResult.Success) {
                        fallbackFailed = true
                        sendError = if (plannedResult is CreateRequestResult.ClockSkew) {
                            "clock_skew"
                        } else {
                            "failed"
                        }
                    } else {
                        sendResult = "scheduled"
                    }
                }
                // A stale-clear may have shown
                // "failed" while this send was still
                // running past 8 s: the send did land,
                // so the error must not outlive it —
                // unless the backup write really
                // failed, in which case the error stays.
                if (!fallbackFailed) sendError = ""
                onRefresh()
                // D7: the NOW request landed — open the
                // searching screen for it. The user
                // tapped Send, so navigating is their
                // choice. A failed fallback keeps the
                // user here with the error instead:
                // the backup did not save.
                if (!fallbackFailed) onWalkNowSent(nowId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                sendError = "failed"
            } finally {
                sending = false
                sendInFlight = false
                // M1: cleared LAST, after the flags:
                // any stale-clear wake-up sees
                // sending=false first and returns,
                // so it can never judge a send that
                // just landed.
                sendAlive = false
                touchBanners()
            }
        }
    }

    profileWalker?.let { walker ->
        WalkerProfileDialog(
            walker = walker,
            myUid = myUid,
            ratings = ratingsByUid[walker.uid].orEmpty(),
            arabic = arabic,
            isFriend = walker.uid in friendIds,
            onDismiss = { profileWalker = null },
            onChat = {
                profileWalker = null
                onOpenChat("direct:" + walker.uid, false,
                    walker.name.ifBlank { walkerFallback })
            },
            onBlock = {
                profileWalker = null
                blockTargetId = walker.uid
            },
            onToggleFriend = {
                if (walker.uid in friendIds) {
                    removeFriendError = false
                    removeFriendTargetId = walker.uid
                } else if (friendBusyId == null) {
                    friendBusyId = walker.uid
                    scope.launch {
                        if (firestore.setFriend(myUid, walker.uid, true)) {
                            PushNotifier.friendAdded(walker.uid, myUid)
                            friendIds = friendIds + walker.uid
                        }
                        friendBusyId = null
                    }
                }
            }
        )
    }
    removeFriendTargetId?.let { targetId ->
        val target = allWalkers.firstOrNull { it.uid == targetId }
        if (target == null || targetId !in friendIds) {
            LaunchedEffect(targetId) { removeFriendTargetId = null }
        } else {
            AlertDialog(
                onDismissRequest = { if (friendBusyId == null) removeFriendTargetId = null },
                title = {
                    FitText(
                        text = stringResource(R.string.buddy_remove_friend_title),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                    )
                },
                text = {
                    Column {
                        Text(
                            stringResource(
                                R.string.buddy_remove_friend_message,
                                target.name.ifBlank { walkerFallback }
                            )
                        )
                        if (removeFriendError) {
                            Spacer(modifier = Modifier.height(8.dp))
                            ErrorText(stringResource(R.string.buddy_rating_action_failed))
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = friendBusyId == null,
                        onClick = {
                            friendBusyId = targetId
                            scope.launch {
                                if (firestore.setFriend(myUid, targetId, false)) {
                                    friendIds = friendIds - targetId
                                    removeFriendTargetId = null
                                } else {
                                    removeFriendError = true
                                }
                                friendBusyId = null
                            }
                        }
                    ) {
                        FitText(text = stringResource(R.string.buddy_remove_friend))
                    }
                },
                dismissButton = {
                    TextButton(
                        enabled = friendBusyId == null,
                        onClick = { removeFriendTargetId = null }
                    ) {
                        FitText(text = stringResource(R.string.common_cancel))
                    }
                }
            )
        }
    }
    LazyColumn(
        // M-AJOR-1: weighted by the caller (see the modifier param),
        // never fillMaxSize on its own — the banners below the tab
        // must stay inside the visible bounds.
        // Defect 8: the shared 20dp side padding and 16dp card rhythm.
        modifier = modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = MashyScreenSidePadding, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(MashyCardGap)
    ) {
        // R3b.1: one explainer line at the top (the honest
        // push/open-app note in BuddyContent), not two.
        // Walk Now card
        item {
            // Defect 8: 24dp soft card; the Walk Now title is the
            // bold hero line (titleLarge), one line (D12).
            MashyCard(modifier = Modifier.fillMaxWidth()) {
                    FitText(
                        text = stringResource(R.string.buddy_walk_now),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    // Distances come from the profile's stored area, not
                    // live positions — labelled approximate, never
                    // presented as live GPS.
                    FitText(
                        text = stringResource(R.string.buddy_range_approx)
                    )
                    // R50: FlowRow, not Row — at an enlarged font the
                    // three chips' widths exceed the card, and a plain
                    // Row crushed the last chip into a vertical letter
                    // column ("5 / km / (app / rox.)"). A chip that does
                    // not fit now flows to the next line whole, and the
                    // label can never wrap mid-word.
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Constants.WALK_NOW_RANGES.forEach { km ->
                            FilterChip(
                                selected = rangeKm == km,
                                onClick = { rangeKm = km },
                                label = {
                                    FitText(
                                        text = stringResource(R.string.buddy_range_km_approx, formatNum(km, arabic))
                                    )
                                }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Long explanatory label: wrap instead of
                        // shrinking/truncating to one line (D12 is
                        // for short labels).
                        Text(
                            text = stringResource(R.string.buddy_fallback),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Switch(checked = fallbackOn, onCheckedChange = { fallbackOn = it })
                    }
                    if (fallbackOn) {
                        // R50: stacked full-width buttons, not a Row —
                        // the time button was crushed into a vertical
                        // letter column ("Fa / llb / ac / k ...").
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    showDatePicker(context, fallbackDate) { fallbackDate = it }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                FitText(
                                    text = "${stringResource(R.string.buddy_fallback_date)}: ${formatDisplayDate(fallbackDate, arabic)}"
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    showTimePicker(context, fallbackTime) { fallbackTime = it }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                FitText(
                                    text = "${stringResource(R.string.buddy_fallback_time)}: ${formatDisplayTime(fallbackTime, arabic)}"
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        FitText(
                            text = stringResource(R.string.buddy_schedule_duration)
                        )
                        // R50: FlowRow, not Row — same vertical-crush
                        // shape as the range chips (short labels, but a
                        // large font scale can still squeeze the last one).
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(30, 45, 60).forEach { mins ->
                                FilterChip(
                                    selected = fallbackDurationMin == mins,
                                    onClick = { fallbackDurationMin = mins },
                                    label = {
                                        FitText(
                                            text = pluralStringResource(R.plurals.buddy_duration_min, mins, formatNum(mins, arabic))
                                        )
                                    }
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = startSend,
                        // While an accepted Walk Now exists, sending another
                        // would orphan it — the button stays disabled and
                        // the accepted card below is the way forward.
                        enabled = !sending && !sendInFlight && !acquiringLocation && acceptedNow == null,
                        // Defect 8: 56dp primary action, like Home's.
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) {
                        FitText(
                            text = if (acquiringLocation) stringResource(R.string.buddy_getting_location)
                            else if (sending || sendInFlight) stringResource(R.string.buddy_sending)
                            else stringResource(R.string.buddy_request_now)
                        )
                    }
                    if (acceptedNow != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.buddy_already_accepted, acceptedName),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    when {
                        sendResult == "scheduled" -> SuccessText(
                            stringResource(
                                R.string.buddy_cloud_scheduled,
                                formatDisplayDate(sentFallbackDate, arabic),
                                formatDisplayTime(sentFallbackTime, arabic)
                            )
                        )
                        sendError == "past" -> ErrorText(stringResource(R.string.buddy_past_date))
                        sendError == "duplicate" -> ErrorText(stringResource(R.string.buddy_duplicate))
                        sendError == "already_open" -> ErrorText(stringResource(R.string.buddy_now_already_open))
                        sendError == "failed" -> ErrorText(stringResource(R.string.buddy_send_error))
                        sendError == "clock_skew" -> ErrorText(stringResource(R.string.buddy_clock_skew_error))
                        sendError == "name_first" -> ErrorText(stringResource(R.string.buddy_name_first_error))
                    }
            }
        }

        // BZ: without a fresh fix there is no honest "near you" list.
        if (viewerLocationLoading) {
            // Cell still acquiring: loading, not "no requests".
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    FitText(
                        text = stringResource(R.string.buddy_getting_location)
                    )
                }
            }
        }
        if (viewerLocationUnavailable) {
            item {
                MashyCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.buddy_incoming_location_needed),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(onClick = {
                        // Retry can never grant permission by itself:
                        // ask first when it is missing (the user taps
                        // Retry again after granting, same rule as
                        // the Walk Now gate).
                        if (ContextCompat.checkSelfPermission(
                                context, Manifest.permission.ACCESS_FINE_LOCATION
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            locationExplainer = true
                        }
                        onRetryViewerLocation()
                    }) {
                        FitText(
                            text = stringResource(R.string.retry)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    // BZ2.1 re-test: incoming rows are gated on
                    // a valid own cell, so this card — not the
                    // accept tap — is where most users meet the
                    // missing-location state; it must offer the
                    // location settings too, not Retry alone
                    // (Retry cannot turn device location on).
                    OutlinedButton(onClick = {
                        context.startActivityFromUi(
                            Intent(
                                Settings
                                    .ACTION_LOCATION_SOURCE_SETTINGS
                            )
                        )
                    }) {
                        FitText(
                            text = stringResource(
                                R.string
                                    .buddy_location_open_settings
                            )
                        )
                    }
                }
            }
        }

        // Incoming NOW requests (M8: planned live in Scheduled).
        // M4 honest states: loading (cell/blocked/stream not in
        // yet) and error never render as "no nearby requests".
        val incomingState = BuddyViewModel.listState(
            loaded = incomingLoaded &&
                !viewerLocationLoading && !viewerLocationUnavailable,
            error = incomingError,
            isEmpty = incomingRows.isEmpty()
        )
        when {
            incomingRows.isNotEmpty() -> {
                item {
                    SectionTitle(
                        text = stringResource(
                            R.string.buddy_incoming_title
                        )
                    )
                }
                items(incomingRows, key = { "incoming-now-" + it.request.id }) { row ->
                    IncomingRequestCard(
                        row = row,
                        arabic = arabic,
                        accepting = acceptingId == row.request.id,
                        acceptEnabled = acceptingId == null,
                        onAccept = { onAcceptIncoming(row.request) },
                        onProfile = {
                            onIncomingProfile(row.request)
                        },
                        onDecline = {
                            onIncomingDecline(row.request)
                        },
                        onBlock = { onIncomingBlock(row.request) },
                        onReport = {
                            onIncomingReport(row.request)
                        },
                        creatorStats =
                            trustStatsByUid[row.request.creatorUid]
                    )
                }
            }
            viewerLocationLoading || viewerLocationUnavailable -> {
                // The location card/spinner above already says why
                // there is no list yet — no false empty below it.
            }
            incomingState ==
                BuddyViewModel.Companion.ListState.LOADING -> {
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp)
                        )
                        FitText(
                            text = stringResource(R.string.loading)
                        )
                    }
                }
            }
            incomingState ==
                BuddyViewModel.Companion.ListState.ERROR -> {
                item {
                    StateView(
                        kind = StateKind.ERROR,
                        title = stringResource(
                            R.string.buddy_load_error
                        ),
                        actionLabel = stringResource(R.string.retry),
                        onAction = onRetryCloud
                    )
                }
            }
            else -> {
                item {
                    Text(
                        text = stringResource(R.string.buddy_no_nearby),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme
                            .onSurfaceVariant
                    )
                }
            }
        }
        // My Walk Now requests (accepted / waiting / done
        // below). M4: loading and error are said plainly —
        // a null or errored my-requests stream must not read
        // as "no requests".
        item {
            SectionTitle(
                text = stringResource(R.string.buddy_my_requests)
            )
        }
        myRequestsStateItems(
            loaded = myRequestsLoaded,
            error = myRequestsError,
            hasActive = acceptedNowList.isNotEmpty() ||
                openNow.isNotEmpty() || completedNow.isNotEmpty(),
            hasArchive = archivedCount > 0,
            onRetry = onRetryCloud
        )

        // Accepted panel — every ACCEPTED Walk Now row gets the same
        // Message / Start / Cancel card (see acceptedNowList above).
        items(acceptedNowList, key = { "accepted-now-" + it.id }) { req ->
            CloudAcceptedRequestCard(
                request = req,
                myUid = myUid,
                arabic = arabic,
                routes = routes,
                onMessage = { chatId, name -> onOpenChat(chatId, false, name) },
                onStartWalk = { partnerUid -> onStartBuddyWalk(partnerUid, null, req.id) },
                onMeetup = { onOpenMeetup(req.id) },
                onCancel = { cancelTargetId = req.id },
                partnerStats = req.otherUid(myUid)
                    ?.let { trustStatsByUid[it] },
                blockedPartner = req.otherUid(myUid)
                    ?.let { it in blockedIds } == true
            )
        }

        // Open (waiting) requests
        items(openNow, key = { "open-now-" + it.id }) { req ->
            val tickMs = rememberMinuteTickMs()
            // Defect 8: 24dp soft card; "Waiting" is the bold line
            // (titleMedium), one line (D12).
            MashyCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.buddy_waiting),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    // R3b.1: NOW shows no date/time.
                    FitText(
                        text = if (req.createdAt > 0L) {
                        stringResource(R.string.buddy_walk_now) +
                            " · " + relativeAgoLabel(
                                BuddyViewModel.minutesAgo(
                                    req.createdAt,
                                    tickMs
                                ),
                                arabic
                            )
                    } else {
                        stringResource(R.string.buddy_walk_now)
                    },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme
                            .onSurfaceVariant,
                        minScale = 0.55f
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    // D7: the searching screen is reachable from a
                    // waiting request too. BZ: leaving that screen
                    // while still OPEN auto-cancels the request —
                    // the search screen says so plainly.
                    OutlinedButton(onClick = { onOpenSearch(req.id) }) {
                        FitText(
                            text = stringResource(R.string.buddy_open_search)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(onClick = { cancelTargetId = req.id }) {
                        FitText(
                            text = stringResource(R.string.buddy_cancel_request)
                        )
                    }
            }
        }

        item { SectionTitle(text = stringResource(R.string.buddy_my_friends)) }
        val friendWalkers = allWalkers.filter { it.uid in friendIds }
        if (!friendsLoaded || !walkersLoaded) {
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp)
                    )
                    FitText(text = stringResource(R.string.loading))
                }
            }
        } else if (friendWalkers.isEmpty()) {
            item { Text(stringResource(R.string.buddy_no_friends)) }
        } else {
            items(friendWalkers, key = { "friend-" + it.uid }) { walker ->
                CloudWalkerCard(
                    walker = walker, arabic = arabic,
                    ratings = ratingsByUid[walker.uid].orEmpty(),
                    isFriend = true, friendBusy = friendBusyId == walker.uid,
                    onProfile = { profileWalker = walker },
                    onToggleFriend = { removeFriendError = false
                    removeFriendTargetId = walker.uid },
                    onChat = { onOpenChat("direct:" + walker.uid, false,
                        walker.name.ifBlank { walkerFallback }) },
                    onBlock = { blockTargetId = walker.uid }
                )
            }
        }
        // Completed walks sit below My friends (dismissible, so
        // they never bury friends) — never a live Start button.
        if (completedNow.isNotEmpty()) {
            item {
                SectionTitle(text = stringResource(R.string.buddy_done_list))
            }
            items(completedNow, key = { "completed-now-" + it.id }) { req ->
                CloudCompletedRequestCard(
                    request = req, myUid = myUid, myName = myName,
                    arabic = arabic,
                    onDismiss = {
                        dismissedCompleted = dismissedCompleted + req.id
                        saveDismissedIds(
                            context,
                            "dismissed_completed_$myUid",
                            dismissedCompleted
                        )
                    }
                )
            }
        }
        // Other-walker cards
        item {
            // Defect 8: the shared section header.
            SectionTitle(text = stringResource(R.string.buddy_near_you))
        }
        // A2-2: while the first blocked-read has not landed, the walker
        // list is deliberately empty (see BuddySignedIn) — that is "not
        // loaded yet", not "no walkers nearby", so the empty text stays
        // hidden until the latch is set.
        // ND-2 (round 18): a spinner + "Loading…" in the same spot, so
        // the brief blank window reads as loading, not frozen.
        // M4: a profiles error with no last-good list is an
        // error state with retry here — walkersLoaded stays
        // false on that path, so the old spinner-only branch
        // spun forever next to the banner. With last-good
        // walkers the list stays (CONTENT) and the banner
        // below carries the error.
        when (
            BuddyViewModel.listState(
                loaded = walkersLoaded,
                error = walkersError,
                isEmpty = walkers.isEmpty()
            )
        ) {
            BuddyViewModel.Companion.ListState.LOADING -> item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    FitText(
                        text = stringResource(R.string.loading)
                    )
                }
            }
            BuddyViewModel.Companion.ListState.ERROR -> item {
                StateView(
                    kind = StateKind.ERROR,
                    title = stringResource(R.string.buddy_load_error),
                    actionLabel = stringResource(R.string.retry),
                    onAction = onRetryCloud
                )
            }
            // Honest empty state: Firestore returned zero other
            // users, so there is nobody to show — never a seed
            // walker standing in for a real person.
            BuddyViewModel.Companion.ListState.EMPTY -> item {
                Text(
                    stringResource(R.string.buddy_cloud_no_walkers),
                )
            }
            BuddyViewModel.Companion.ListState.CONTENT -> Unit
        }
        val otherWalkers = walkers.filterNot { it.uid in friendIds }
        if (walkersLoaded && !walkersError && walkers.isNotEmpty() && otherWalkers.isEmpty()) {
            item { Text(stringResource(R.string.buddy_cloud_no_walkers)) }
        }
        items(otherWalkers, key = { "other-" + it.uid }) { walker ->
            CloudWalkerCard(
                walker = walker,
                arabic = arabic,
                ratings = ratingsByUid[walker.uid].orEmpty(),
                onProfile = { profileWalker = walker },
                isFriend = false,
                friendBusy = friendBusyId == walker.uid,
                onToggleFriend = {
                    if (friendBusyId == null) {
                        friendBusyId = walker.uid
                        scope.launch {
                            if (firestore.setFriend(myUid, walker.uid, true)) {
                                PushNotifier.friendAdded(walker.uid, myUid)
                                friendIds = friendIds + walker.uid
                            }
                            friendBusyId = null
                        }
                    }
                },
                onChat = {
                    onOpenChat(
                        "direct:" + walker.uid, false,
                        walker.name.takeIf { it.isNotBlank() }
                            ?: walkerFallback
                    )
                },
                onBlock = { blockTargetId = walker.uid }
            )
        }

        // Past-requests archive (cancelled + expired, collapsed). Capped
        // at the latest 50 with a note when there are more.
        if (archivedCount > 0) {
            item {
                // Defect 8: 24dp soft card; the archive title is bold
                // (titleMedium), one line (D12).
                MashyCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FitText(
                                text = stringResource(R.string.buddy_archive_title),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                            )
                            IconButton(onClick = { archiveExpanded = !archiveExpanded }) {
                                Icon(
                                    if (archiveExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                    contentDescription = null
                                )
                            }
                        }
                        if (archiveExpanded) {
                            legacyArchived.take(ARCHIVE_PAGE_SIZE).forEach { req ->
                                // Localised kind label — never the raw enum
                                // ("NOW"/"PLANNED") in the UI.
                                val kindLabel = if (req.kind == RequestKind.PLANNED.name) {
                                    stringResource(R.string.buddy_kind_planned)
                                } else {
                                    stringResource(R.string.buddy_walk_now)
                                }
                                // Expired rows are labelled so they are not
                                // confused with user-cancelled ones.
                                val statusLabel = if (req.status == RequestStatus.EXPIRED.name) {
                                    " · ${stringResource(R.string.ch_expired)}"
                                } else ""
                                FitText(
                                    text = if (req.kind == RequestKind.PLANNED.name) {
                                    "${requestDateLine(req.date, req.time, req.area, arabic)} · $kindLabel$statusLabel"
                                } else {
                                    // R3b.1: NOW archive rows keep
                                    // the day, never a time.
                                    "${formatDisplayDate(req.date, arabic)}" +
                                        if (req.area.isBlank()) {
                                            " · $kindLabel$statusLabel"
                                        } else {
                                            " · ${req.area.trim()} · $kindLabel$statusLabel"
                                        }
                                }
                                )
                            }
                            cloudArchived.take(ARCHIVE_PAGE_SIZE).forEach { req ->
                                val kindLabel = if (req.kind == RequestKind.PLANNED.name) {
                                    stringResource(R.string.buddy_kind_planned)
                                } else {
                                    stringResource(R.string.buddy_walk_now)
                                }
                                val statusLabel = if (req.status == RequestStatus.EXPIRED.name ||
                                    (req.status == RequestStatus.OPEN.name &&
                                        WalkRequestTiming.isExpired(req.expiresAt, System.currentTimeMillis()))
                                ) {
                                    " · ${stringResource(R.string.ch_expired)}"
                                } else ""
                                FitText(
                                    text = if (req.kind == RequestKind.PLANNED.name) {
                                    "${requestDateLine(req.date, req.time, req.area, arabic)} · $kindLabel$statusLabel"
                                } else {
                                    // R3b.1: NOW archive rows keep
                                    // the day, never a time.
                                    "${formatDisplayDate(req.date, arabic)}" +
                                        if (req.area.isBlank()) {
                                            " · $kindLabel$statusLabel"
                                        } else {
                                            " · ${req.area.trim()} · $kindLabel$statusLabel"
                                        }
                                }
                                )
                            }
                            if (archivedCount > ARCHIVE_PAGE_SIZE) {
                                Text(
                                    pluralStringResource(R.plurals.buddy_archive_more, ARCHIVE_PAGE_SIZE, formatNum(ARCHIVE_PAGE_SIZE, arabic)),
                                )
                            }
                        }
                }
            }
        }

        if (blockNotice.isNotBlank()) {
            item { SuccessText(stringResource(R.string.buddy_blocked, blockNotice)) }
        }
        if (blockPartial) {
            item { ErrorText(stringResource(R.string.buddy_block_partial)) }
        }
        if (blockError) {
            item { ErrorText(stringResource(R.string.dt2_buddy_block_error)) }
        }
        if (cancelError) {
            item { ErrorText(stringResource(R.string.dt2_buddy_cancel_error)) }
        }
    }

    // D7: location gate dialog — no request is created while this is
    // open. The primary action depends on the reason: a missing
    // permission is fixed by granting it (in-app request), a switched-
    // off GPS by the system location settings, and a missing fix by
    // trying again — Settings cannot produce a fix (A-L5), so the
    // no-fix action re-runs the gate (the send) instead.
    locationDialog?.let { reason ->
        AlertDialog(
            onDismissRequest = { locationDialog = null },
            title = {
                // Defect 8: the dialog title is bold, one line (D12).
                FitText(
                    text = stringResource(R.string.buddy_location_title),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                )
            },
            text = {
                Text(
                    text = stringResource(
                        when (reason) {
                            "permission" -> R.string.buddy_location_permission_message
                            "gps_off" -> R.string.buddy_location_off_message
                            else -> R.string.buddy_location_no_fix_message
                        }
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    locationDialog = null
                    when (reason) {
                        "permission" -> {
                            try {
                                locationPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                            } catch (_: Exception) {
                                // A failed launch leaves the dialog closed
                                // and nothing sent — the user taps Send again.
                            }
                        }
                        "gps_off" -> context.startActivityFromUi(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                        // A-L5: no fix yet, but permission + provider are
                        // fine — Settings cannot produce a fix, so
                        // re-run the gate (startSend) instead. If the
                        // fix still does not come, the dialog reopens.
                        else -> startSend()
                    }
                }) {
                    FitText(
                        text = stringResource(
                            when (reason) {
                                "permission" -> R.string.buddy_location_allow
                                "gps_off" -> R.string.buddy_location_open_settings
                                else -> R.string.buddy_location_try_again
                            }
                        )
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { locationDialog = null }) {
                    FitText(
                        text = stringResource(R.string.common_cancel)
                    )
                }
            }
        )
    }

    // Block confirm sheet
    blockTarget?.let { walker ->
        // R51/D6: a blank walker name must never reach "Block ?" /
        // "…blocked." — the generic "Walking buddy" label, same
        // fallback as the walker cards (walkerFallback).
        val blockName = walker.name.takeIf { it.isNotBlank() } ?: walkerFallback
        ConfirmSheet(
            title = stringResource(R.string.buddy_block_title, blockName),
            message = stringResource(R.string.buddy_cloud_block_message, blockName),
            confirmLabel = stringResource(R.string.buddy_block),
            onConfirm = {
                // Close synchronously, before the coroutine runs: the
                // sheet otherwise stays open with a permanently disabled
                // Confirm if the coroutine hangs or is cancelled.
                // `walker` is captured, so the work below still runs.
                blockTargetId = null
                scope.launch {
                    try {
                        // Same behaviour as blocking from chat or
                        // an incoming card (copy matches): local
                        // block + server mirror + any accepted
                        // shared cloud walk is cancelled and live
                        // sharing stopped. If a cancel fails, the
                        // accepted card stays reachable/cancellable.
                        features.blockWalker(walker.uid, context)
                        myRequests.filter { req ->
                            req.otherUid(myUid) == walker.uid &&
                                BlockCancelPolicy.cancelOnBlock(
                                    req.status
                                )
                        }.forEach { req ->
                            try {
                                firestore.stopLiveLocation(
                                    req.id, myUid
                                )
                                firestore.cancelRequest(req.id, myUid)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                            }
                        }
                        // BZ: mirror to the server so the rules refuse
                        // this user's accepts of my requests. A failed
                        // mirror (rules not yet published / offline)
                        // is said plainly and retried on the next
                        // Buddy visit — never claimed as done.
                        firestore.queueServerBlock(myUid, walker.uid, block = true)
                        firestore.drainBlockOutbox(myUid)
                        blockNotice = blockName
                        blockPartial = firestore.hasQueuedServerBlock(myUid, walker.uid)
                        blockError = false
                        touchBanners()
                        onRefresh()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        blockError = true
                        touchBanners()
                    }
                }
            },
            onDismiss = { blockTargetId = null }
        )
    }
    // Cancel confirm sheet — names the other walker, date and time.
    cancelTarget?.let { req ->
        CloudCancelConfirmSheet(
            request = req,
            myUid = myUid,
            arabic = arabic,
            scope = scope,
            onDismiss = { cancelTargetId = null },
            onDone = { cancelTargetId = null; cancelError = false; onRefresh() },
            onError = { cancelTargetId = null; cancelError = true; touchBanners() }
        )
    }
}

/** Cancel sheet for a cloud request: names the other walker, date and
 * time. [scope] is the calling tab's scope, NOT this sheet's own: the
 * sheet closes synchronously in onConfirm (which removes this
 * composable and would cancel its own rememberCoroutineScope), so the
 * cancel work must run in a scope that survives the sheet. */
@Composable
private fun CloudCancelConfirmSheet(
    request: CloudWalkRequest,
    myUid: String,
    arabic: Boolean,
    scope: CoroutineScope,
    onDismiss: () -> Unit,
    onDone: () -> Unit,
    onError: (String) -> Unit
) {
    val firestore = AppContainer.firestoreRepository
    val fallbackName = stringResource(R.string.chat_walker_fallback)
    // An OPEN request nobody accepted yet has no other party to name —
    // the generic message is used instead of "Cancel the walk with
    // Walking buddy…".
    val message = if (request.status == RequestStatus.ACCEPTED.name &&
        request.kind == RequestKind.PLANNED.name
    ) {
        stringResource(
            R.string.buddy_cancel_message_named,
            request.otherName(myUid, fallbackName),
            formatDisplayDate(request.date, arabic),
            formatDisplayTime(request.time, arabic)
        )
    } else if (request.status == RequestStatus.ACCEPTED.name) {
        // R3b.1: NOW cancel names the walker, never a date/time.
        stringResource(
            R.string.buddy_cancel_message_named_now,
            request.otherName(myUid, fallbackName)
        )
    } else {
        stringResource(R.string.buddy_cancel_message)
    }
    ConfirmSheet(
        title = stringResource(R.string.buddy_cancel_title),
        message = message,
        confirmLabel = stringResource(R.string.buddy_cancel_request),
        onConfirm = {
            // Close synchronously, before the coroutine runs: onDismiss
            // clears the parent's cancelTarget, so the sheet is gone
            // even if the coroutine hangs or is cancelled — it must not
            // stay open with a permanently disabled Confirm. onDone /
            // onError still run afterwards to report the outcome.
            onDismiss()
            scope.launch {
                try {
                    // cancelRequest returns false when the request is
                    // already gone or already terminal — reported as a
                    // plain failure, never a fake success.
                    if (firestore.cancelRequest(request.id, myUid)) onDone() else onError("failed")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    onError("failed")
                }
            }
        },
        onDismiss = onDismiss
    )
}

@Composable
internal fun CloudAcceptedRequestCard(
    request: CloudWalkRequest,
    myUid: String,
    arabic: Boolean,
    routes: List<com.mashy.walkers.data.RouteEntity>,
    onMessage: (String, String) -> Unit,
    onStartWalk: (String) -> Unit,
    onMeetup: () -> Unit = {},
    onCancel: () -> Unit,
    // Partner's real cloud ProfileStats when already fetched; null
    // omits the trust line — never invented.
    partnerStats: ProfileStats? = null,
    /** Partner blocked: card stays reachable/cancellable, but
     * message/meetup/start are off. */
    blockedPartner: Boolean = false,
    // Screenshot sample only (labelled مثال/Example): shows
    // the match line without a Firestore read.
    matchLineOverride:
        BuddyViewModel.Companion.AcceptedMatchLine? = null
) {
    // Localised fallback: a blank name must never reach "Accepted by…" /
    // "Start the walk with…". The name comes straight from the cloud
    // row — a Firestore uid is not a local walker id, so no lookup.
    val fallbackName = stringResource(R.string.chat_walker_fallback)
    var actionError by remember { mutableStateOf(false) }
    var bannerNonce by remember { mutableStateOf(0L) }
    fun touchBanners() { bannerNonce = System.currentTimeMillis() }
    LaunchedEffect(actionError, bannerNonce) {
        if (actionError) { delay(8000); actionError = false }
    }
    val name = request.otherName(myUid, fallbackName)
    val partnerUid = request.otherUid(myUid)
    // BZ2: private match doc (other party's district + rounded
    // distance). Missing doc = no line, name only.
    val matchInfo = rememberMatchInfo(
        request.id,
        enabled = matchLineOverride == null
    )
    val matchLine = matchLineOverride
        ?: BuddyViewModel.acceptedMatchLine(
            request, myUid, matchInfo
        )
    // FINAL-3 (FIX-M51 #3): no suggested-meeting-places block.
    // It listed Seed.ROUTES — invented names/distances presented
    // as real meeting points. There is no in-app save-a-route
    // feature, so no user-saved routes exist to show instead;
    // the block is removed outright. [routes] stays a parameter
    // only because existing callers pass it.
    // Defect 8: the accepted card keeps its primaryContainer tint
    // (it is a highlighted state, not a plain card) but takes the
    // shared 24dp shape, 2dp elevation and 20dp padding; its title
    // is the bold hero line (titleLarge), one line (D12).
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MashyCardShape,
        elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        )
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            // BZ2.1: "اتقبل طلبك" + the name line under it —
            // no gendered verb ("قبل الطلب سارة" assumed the
            // accepter's gender). When the viewer is the one
            // who accepted, the title says so instead.
            FitText(
                text = stringResource(
                    if (request.creatorUid == myUid) {
                        R.string.buddy_accepted_title
                    } else {
                        R.string.buddy_accepted_title_by_me
                    }
                ),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
            )
            // BZ2.1 accepter line: "سارة · المعادي · حوالي
            // ١٫٥ كم منك" from private/match; missing doc =
            // the name only, never invented district/distance.
            if (matchLine != null) {
                AcceptedMatchLineText(
                    line = matchLine.copy(
                        name = matchLine.name ?: name
                    ),
                    arabic = arabic
                )
            } else {
                FitText(
                    text = name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme
                        .onSurfaceVariant,
                    minScale = 0.55f
                )
            }
            CompanionTrustLine(stats = partnerStats, arabic = arabic)
            // BZ2.1: the requester's district is not repeated
            // in the meta line when the viewer is the
            // requester (acceptedMetaDistrict).
            val metaDistrict = BuddyViewModel.acceptedMetaDistrict(
                request, myUid, matchLine
            )
            FitText(
                text = if (request.kind == RequestKind.PLANNED.name) {
                    requestDateLine(
                        request.date, request.time,
                        metaDistrict, arabic
                    )
                } else {
                    nowMetaLine(
                        request.createdAt,
                        metaDistrict,
                        arabic
                    )
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                minScale = 0.55f
            )
            if (request.kind == RequestKind.PLANNED.name) {
                // The 45-minute default (and any chosen duration) is a real
                // commitment — shown on the card, never hidden.
                FitText(
                    text = "${stringResource(R.string.buddy_schedule_duration)}: ${
                        pluralStringResource(R.plurals.buddy_duration_min, request.durationMin, formatNum(request.durationMin, arabic))
                    }",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (blockedPartner) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(
                        R.string.buddy_blocked_walk_note
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            // Planned walks cannot start before their window.
            val startGate = StartTogetherPolicy.gate(
                kind = request.kind,
                plannedAtMs = request.plannedAt,
                durationMin = request.durationMin,
                nowMs = System.currentTimeMillis()
            )
            if (startGate != StartTogetherPolicy.Gate.OK &&
                !blockedPartner
            ) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = if (startGate ==
                        StartTogetherPolicy.Gate.TOO_LATE
                    ) {
                        stringResource(R.string.start_together_too_late)
                    } else {
                        stringResource(
                            R.string.start_together_too_early_fmt,
                            formatDisplayDate(request.date, arabic) +
                                " " + formatDisplayTime(
                                    request.time, arabic
                                )
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            // D50-A2-1: this Row must stay single-line at 2x font scale.
            // Width math (M3 ButtonDefaults.ContentPadding = 24dp/side,
            // labelLarge 14sp, mean advance ≈0.5em Latin / ≈0.55em Arabic,
            // available = 411dp M51 − 2×16 screen padding − 2×16 card
            // padding = 347dp; gap 8dp):
            //   EN 2x: Message 7×14+48 = 146; Cancel request 14×14+48 = 244;
            //     total 146+8+244 = 398dp > 347 — Cancel wrapped to two
            //     lines. (Round 50's "fits at 2x" used M2's 16dp padding.)
            //   AR 2x: مراسلة 6×15.4+48 ≈ 140; إلغاء الطلب 11×15.4+48 ≈ 217;
            //     total ≈ 365dp > 347 — also over.
            //   EN 1.3x (the real Settings maximum): 112+8+175 = 295dp —
            //     fits, so the fix must NOT break 1.3x. An equal weight(1f)
            //     split would give Cancel only (347−8)/2 = 169.5dp and
            //     truncate it at 1.3x (needs 175dp). Instead only Cancel
            //     flexes (weight 1f, fill=false): at 1x/1.3x it keeps its
            //     natural width (150/175dp ≤ 227dp share), at 2x it is
            //     capped at 347−8−146 = 193dp and the text ellipsises to
            //     one line. Both labels are maxLines=1 + Ellipsis so a
            //     wrap can never recur at any scale.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    enabled = !blockedPartner,
                    onClick = {
                    // The chat id is the Firestore request doc id — the
                    // chat opens on that request's real messages, never
                    // on a walker id.
                    onMessage(request.id, name)
                }) {
                    FitText(
                        text = stringResource(R.string.buddy_message)
                    )
                }
                OutlinedButton(
                    onClick = onCancel,
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    FitText(
                        text = stringResource(R.string.buddy_cancel_request)
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = onMeetup,
                enabled = !blockedPartner,
                modifier = Modifier.fillMaxWidth()
            ) {
                FitText(
                    text = stringResource(R.string.buddy_meet_on_map)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                enabled = !blockedPartner &&
                    startGate == StartTogetherPolicy.Gate.OK,
                onClick = {
                    val id = partnerUid
                    if (id != null) onStartWalk(id) else {
                        actionError = true
                        touchBanners()
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                FitText(
                    text = stringResource(R.string.buddy_start_with, name)
                )
            }
            if (actionError) {
                Spacer(modifier = Modifier.height(8.dp))
                ErrorText(stringResource(R.string.dt2_buddy_action_error))
            }
        }
    }
}

/** Done state for a finished cloud Buddy walk: no Start button.
 * No rating UI in phase 1: rating a cloud walker needs a server-side
 * ratings path, and the local rateWalker needs a local WalkerEntity +
 * WalkEntity that a cloud walk does not have. Showing stars that cannot
 * be saved would be a fake affordance, so the card just states the
 * finished walk honestly. Deferred, not dropped — see the report. */
@Composable
private fun CloudCompletedRequestCard(
    request: CloudWalkRequest,
    myUid: String,
    myName: String = "",
    arabic: Boolean,
    onDismiss: () -> Unit = {}
) {
    val firestore = AppContainer.firestoreRepository
    val scope = rememberCoroutineScope()
    var stars by remember(request.id) { mutableStateOf(0) }
    var comment by remember(request.id) { mutableStateOf("") }
    var busy by remember(request.id) { mutableStateOf(false) }
    var saved by remember(request.id) { mutableStateOf(false) }
    var error by remember(request.id) { mutableStateOf(false) }
    val otherUid = when (myUid) { request.creatorUid -> request.accepterUid.takeIf { it.isNotBlank() }; request.accepterUid -> request.creatorUid.takeIf { it.isNotBlank() }; else -> null }
    val fallbackName = stringResource(R.string.chat_walker_fallback)
    val name = request.otherName(myUid, fallbackName)
    // Already rated this walk? Show the rated state on entry
    // instead of the form again (re-submit used to error).
    LaunchedEffect(request.id, otherUid) {
        val other = otherUid ?: return@LaunchedEffect
        if (!saved) {
            val existing = firestore
                .existingWalkerRatingStars(myUid, other, request.id)
            if (existing != null) {
                stars = existing; saved = true; error = false
            }
        }
    }
    // Defect 8: 24dp soft card; the "walk done" title is the bold
    // hero line (titleLarge), one line (D12).
    MashyCard(modifier = Modifier.fillMaxWidth()) {
            FitText(
                text = stringResource(R.string.buddy_walk_done),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
            )
            Text(
                stringResource(R.string.buddy_walk_done_with, name),
            )
            if (otherUid != null && !saved) {
                Spacer(Modifier.height(8.dp))
                Row {
                    for (star in 1..5) {
                        TextButton(onClick = { stars = star }, enabled = !busy) {
                            Text(if (star <= stars) "★" else "☆")
                        }
                    }
                }
                OutlinedTextField(
                    value = comment,
                    onValueChange = { comment = it.take(300) },
                    label = { Text(stringResource(R.string.buddy_rate_comment_hint)) },
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        busy = true; error = false
                        scope.launch {
                            saved = firestore.submitWalkerRating(
                                myUid, otherUid, request.id, myName, stars, comment
                            )
                            error = !saved; busy = false
                        }
                    },
                    enabled = stars in 1..5 && !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { FitText(stringResource(R.string.fx_share_rate_confirm)) }
                if (error) ErrorText(stringResource(R.string.live_summary_rate_error))
            }
            if (saved) SuccessText(stringResource(R.string.live_summary_rated))
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            ) {
                FitText(
                    text = stringResource(
                        R.string.buddy_completed_dismiss
                    )
                )
            }
            FitText(
                text = if (request.kind == RequestKind.PLANNED.name) {
                    requestDateLine(
                        request.date, request.time, request.area, arabic
                    )
                } else {
                    nowMetaLine(
                        request.createdAt,
                        request.district.ifBlank { request.area },
                        arabic
                    )
                },
                style = MaterialTheme.typography.bodySmall,
                minScale = 0.55f
            )
    }
}

@Composable
private fun WalkerProfileDialog(
    walker: CloudProfile,
    myUid: String,
    ratings: List<com.mashy.walkers.data.FirestoreRepository.WalkerRating>,
    arabic: Boolean,
    isFriend: Boolean,
    onDismiss: () -> Unit,
    onChat: () -> Unit,
    onToggleFriend: () -> Unit,
    onBlock: () -> Unit = {}
) {
    val firestore = AppContainer.firestoreRepository
    val scope = rememberCoroutineScope()
    var shownRatings by remember(walker.uid, ratings) { mutableStateOf(ratings) }
    var reportTarget by remember {
        mutableStateOf<com.mashy.walkers.data.FirestoreRepository.WalkerRating?>(null)
    }
    var ratingBusy by remember { mutableStateOf(false) }
    var ratingNotice by remember { mutableStateOf("") }
    var ratingError by remember { mutableStateOf(false) }
    LaunchedEffect(walker.uid) {
        if (shownRatings.isEmpty()) {
            val loaded = try {
                firestore.getWalkerRatings(walker.uid)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            if (loaded.isNotEmpty()) shownRatings = loaded
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(walker.name.ifBlank { stringResource(R.string.chat_walker_fallback) }) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(
                    rememberScrollState()
                )
            ) {
                if (walker.city.isNotBlank()) Text(walker.city)
                Text(
                    if (shownRatings.isEmpty()) stringResource(R.string.buddy_no_rating)
                    else stringResource(R.string.buddy_rating_fmt,
                        formatKm(shownRatings.map { it.stars }.average(), arabic),
                        formatNum(shownRatings.size, arabic))
                )
                walker.stats?.let { stats ->
                    Text(stringResource(R.string.buddy_trust_fmt,
                        formatNum(stats.level, arabic), formatNum(stats.totalKm, arabic),
                        formatNum(stats.badges, arabic), formatNum(stats.bestStreak, arabic)))
                }
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.buddy_comments), fontWeight = FontWeight.Bold)
                if (shownRatings.isEmpty()) Text(stringResource(R.string.buddy_no_rating))
                shownRatings.take(20).forEach { rating ->
                    Text("★ ${formatNum(rating.stars, arabic)} · ${rating.raterName}")
                    if (rating.comment.isNotBlank()) Text(rating.comment)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (rating.raterUid != myUid && rating.id.isNotBlank()) {
                            TextButton(
                                enabled = !ratingBusy,
                                onClick = { reportTarget = rating }
                            ) { Text(stringResource(R.string.buddy_report_comment)) }
                        }
                        if ((rating.raterUid == myUid || walker.uid == myUid) &&
                            rating.id.isNotBlank()
                        ) {
                            TextButton(
                                enabled = !ratingBusy,
                                onClick = {
                                    ratingBusy = true; ratingError = false
                                    scope.launch {
                                        val ok = firestore.deleteWalkerRating(
                                            walker.uid, rating.id
                                        )
                                        if (ok) {
                                            shownRatings = shownRatings
                                                .filterNot { it.id == rating.id }
                                        } else ratingError = true
                                        ratingBusy = false
                                    }
                                }
                            ) { Text(stringResource(R.string.buddy_delete_rating)) }
                        }
                    }
                }
                if (ratingNotice.isNotBlank()) SuccessText(stringResource(R.string.buddy_rating_reported))
                if (ratingError) {
                    ErrorText(stringResource(R.string.buddy_rating_action_failed))
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onToggleFriend, modifier = Modifier.weight(1f)) {
                        FitText(stringResource(if (isFriend) R.string.buddy_remove_friend else R.string.buddy_add_friend))
                    }
                    Button(onClick = onChat, modifier = Modifier.weight(1f)) {
                        FitText(stringResource(R.string.buddy_chat))
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onBlock,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    FitText(stringResource(R.string.buddy_block))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.buddy_close)) }
        }
    )
    reportTarget?.let { rating ->
        AlertDialog(
            onDismissRequest = { if (!ratingBusy) reportTarget = null },
            title = { Text(stringResource(R.string.fx_report_reason_title)) },
            text = {
                Column {
                    listOf(
                        "spam" to R.string.fx_report_spam,
                        "harassment" to R.string.fx_report_harassment,
                        "unsafe" to R.string.fx_report_unsafe,
                        "other" to R.string.fx_report_other
                    ).forEach { (reason, labelRes) ->
                        TextButton(
                            enabled = !ratingBusy,
                            onClick = {
                                ratingBusy = true; ratingError = false
                                scope.launch {
                                    val ok = firestore.submitRatingReport(
                                        myUid, walker.uid, rating.id,
                                        rating.raterUid, reason
                                    )
                                    if (ok) {
                                        ratingNotice = "reported"
                                        reportTarget = null
                                    } else ratingError = true
                                    ratingBusy = false
                                }
                            }
                        ) { Text(stringResource(labelRes)) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(
                    enabled = !ratingBusy,
                    onClick = { reportTarget = null }
                ) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }
}

@Composable
private fun CloudWalkerCard(
    walker: CloudProfile,
    arabic: Boolean,
    ratings: List<com.mashy.walkers.data.FirestoreRepository.WalkerRating> = emptyList(),
    onProfile: () -> Unit = {},
    isFriend: Boolean = false,
    friendBusy: Boolean = false,
    onToggleFriend: () -> Unit = {},
    onChat: () -> Unit = {},
    onBlock: () -> Unit
) {
    // R51/D6: a blank walker name must never render a blank title —
    // generic "Walking buddy" title, same fallback as the other cards.
    val displayName = walker.name.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.chat_walker_fallback)
    // Defect 8: 24dp soft card; the walker's name is the bold hero
    // line (titleLarge), one line (D12).
    MashyCard(modifier = Modifier.fillMaxWidth()) {
            FitText(
                text = displayName,
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                modifier = Modifier.clickable { onProfile() }
            )
            FitText(
                text = if (ratings.isEmpty()) stringResource(R.string.buddy_no_rating)
                else stringResource(
                    R.string.buddy_rating_fmt,
                    formatKm(ratings.map { it.stars }.average(), arabic),
                    formatNum(ratings.size, arabic)
                ),
                style = MaterialTheme.typography.bodyMedium
            )
            // The cloud profile carries a city, not a district, and no
            // distance: the city is shown bare, never with an invented
            // "km away". A blank city omits the line entirely rather
            // than rendering a blank line.
            if (walker.city.isNotBlank()) {
                FitText(
                    text = walker.city
                )
            }
            // The daily step goal, shown when set (> 0).
            if (walker.goal > 0) {
                FitText(
                    text = pluralStringResource(
                        R.plurals.buddy_cloud_goal,
                        walker.goal,
                        formatNum(walker.goal, arabic)
                    ),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            // BZ: real rounded stats when the walker runs a BZ build;
            // absent (never zero-filled) on pre-BZ profiles.
            walker.stats?.let { stats ->
                FitText(
                    text = stringResource(
                        R.string.buddy_walker_stats,
                        formatNum(stats.totalKm, arabic),
                        formatNum(stats.level, arabic),
                        formatNum(stats.bestStreak, arabic),
                        formatNum(stats.badges, arabic)
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            // Mahmoud: Add friend + Chat + Block all visible — Block
            // alone read as "block the person you walk with".
            // D12: labels shrink to one line via FitText.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onToggleFriend,
                    enabled = !friendBusy,
                    modifier = Modifier.weight(1.2f)
                ) {
                    FitText(
                        text = stringResource(
                            if (isFriend) R.string.buddy_remove_friend
                            else R.string.buddy_add_friend
                        ),
                        minScale = 0.55f
                    )
                }
                OutlinedButton(
                    onClick = onChat,
                    modifier = Modifier.weight(1f)
                ) {
                    FitText(
                        text = stringResource(R.string.buddy_chat),
                        minScale = 0.55f
                    )
                }
                OutlinedButton(
                    onClick = onBlock,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        Icons.Filled.Block,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    FitText(
                        text = stringResource(R.string.buddy_block),
                        minScale = 0.55f
                    )
                }
            }
    }
}

// ------------------------------------------------------------------ Scheduled tab

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduledTab(
    // M-AJOR-1: caller passes Modifier.weight(1f) so this tab's list
    // takes only the height left after BuddySignedIn's banners.
    modifier: Modifier = Modifier,
    arabic: Boolean,
    myUid: String,
    myName: String,
    profileNameBlank: Boolean,
    area: String,
    requests: List<CloudWalkRequest>,
    myRequestsLoaded: Boolean = false,
    myRequestsError: Boolean = false,
    blockedIds: Set<String>,
    incomingPlannedRows: List<BuddyRequestRow> = emptyList(),
    // Companion trust stats by uid (already-fetched profiles only).
    trustStatsByUid: Map<String, ProfileStats> = emptyMap(),
    incomingLoaded: Boolean = false,
    incomingError: Boolean = false,
    acceptingId: String? = null,
    onAcceptIncoming: (CloudWalkRequest) -> Unit = {},
    onIncomingProfile: (CloudWalkRequest) -> Unit = {},
    onIncomingDecline: (CloudWalkRequest) -> Unit = {},
    onIncomingBlock: (CloudWalkRequest) -> Unit = {},
    onIncomingReport: (CloudWalkRequest) -> Unit = {},
    onRetryCloud: () -> Unit = {},
    viewerLocationUnavailable: Boolean = false,
    onRetryViewerLocation: () -> Unit = {},
    legacyRequests: List<WalkRequestEntity>,
    routes: List<com.mashy.walkers.data.RouteEntity>,
    onRefresh: () -> Unit,
    onOpenChat: (String, Boolean, String) -> Unit,
    onStartBuddyWalk: (String, Long?, String?) -> Unit,
    onOpenMeetup: (String) -> Unit = {}
) {
    val firestore = AppContainer.firestoreRepository
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // Location permission for the people's-requests retry
    // below — same rule as Quick: retry cannot grant
    // permission by itself, so ask first when it is missing.
    var locationAsking by remember { mutableStateOf(false) }
    val locationPermissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { locationAsking = false }
    // R6: one-line location explainer before the system prompt
    // on this retry path.
    var locationExplainer by remember { mutableStateOf(false) }
    if (locationExplainer) {
        PermissionExplainerSheet(
            permission = MashyPermission.LOCATION,
            onAllow = {
                locationExplainer = false
                if (!locationAsking) {
                    locationAsking = true
                    try {
                        locationPermissionLauncher.launch(
                            Manifest.permission.ACCESS_FINE_LOCATION
                        )
                    } catch (_: Exception) {
                        locationAsking = false
                    }
                }
            },
            onLater = { locationExplainer = false }
        )
    }
    // Accept guard/error live in BuddySignedIn, shared with
    // Quick (M3/M8) — rotation/tab-switch safe there.

    var date by rememberSaveable { mutableStateOf(Dates.addDays(Dates.today(), 1)) }
    var time by rememberSaveable { mutableStateOf("18:00") }
    var durationMin by rememberSaveable { mutableStateOf(45) }
    var rangeKm by rememberSaveable { mutableStateOf(Constants.DEFAULT_WALK_NOW_RANGE_KM) }
    var publishing by rememberSaveable { mutableStateOf(false) }
    // In-flight publish flag, same treatment as QuickTab's
    // sendInFlight: cleared ONLY by this composition's publish coroutine
    // (its finally), so a re-tap while the stale-clear below has already
    // cleared `publishing` cannot launch a second publish while the
    // first is still running. Saveable, so a rotation mid-publish keeps
    // the button disabled until the stale-clear reconciles it.
    var publishInFlight by rememberSaveable { mutableStateOf(false) }
    // M1: true while THIS composition's publish coroutine is alive.
    // Plain remember, deliberately NOT saveable: a rotation kills the
    // coroutine with the composition, so the restored composition
    // must see false. That is how the stale-clear below tells a live
    // publish (never touch its flags or judge it) from restored stale
    // flags (no coroutine behind them — safe to reconcile).
    var publishAlive by remember { mutableStateOf(false) }
    // Start time of the current publish, for the stale-clear
    // reconciliation below — same story as QuickTab's sendStartedAt.
    var publishStartedAt by rememberSaveable { mutableStateOf(0L) }
    // Snapshot of the publish's date/time, taken at publish start
    // (A2-8): the pickers stay enabled during a publish, so the
    // stale-clear duplicate check below must read the publish's
    // values, not whatever the pickers say 8 s later. Saveable, so
    // a rotation mid-publish keeps the snapshot with the restored
    // `publishing` flag. Defaults match the live pickers.
    var publishedDate by rememberSaveable { mutableStateOf(Dates.addDays(Dates.today(), 1)) }
    var publishedTime by rememberSaveable { mutableStateOf("18:00") }
    var publishResult by rememberSaveable { mutableStateOf("") }
    // Saveable id (not the entity): rotation must not silently dismiss an
    // open confirm sheet. Resolved against the live list below.
    var cancelTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    val cancelTarget = requests.firstOrNull { it.id == cancelTargetId }
    // Saveable: a cancel error set before a rotation must survive it —
    // a plain remember used to drop the banner on rotation.
    var cancelError by rememberSaveable { mutableStateOf(false) }
    // Banner nonce: see BuddySignedIn — same value twice must restart the
    // 8 s auto-clear timer.
    var bannerNonce by remember { mutableStateOf(0L) }
    fun touchBanners() { bannerNonce = System.currentTimeMillis() }

    LaunchedEffect(publishResult, bannerNonce) {
        if (publishResult.isNotEmpty()) { delay(8000); publishResult = "" }
    }
    LaunchedEffect(cancelError, bannerNonce) {
        if (cancelError) { delay(8000); cancelError = false }
    }
    // Same rotation story as the Quick tab's `sending`: this tab's scope
    // dies on rotation, so a publish in flight never completes its
    // callback here — the live requests Flow still shows the inserted
    // row. The restored flags are only ever stale: clear them after a
    // grace period so the button does not stay disabled forever. The
    // callback clears them first in the normal path.
    // The clear is NOT silent: first re-read the live requests — a
    // PLANNED row created since this publish started proves it landed,
    // so the flags just clear and the row speaks for itself. No such
    // row means the publish never resolved in this composition, so say
    // what the re-read proves instead of a generic failure: an
    // OPEN/ACCEPTED PLANNED row already held at this date/time means
    // the publish was refused as DUPLICATE. The duplicate mapping is
    // guarded by the slot validator: a past slot could never
    // have been a
    // duplicate refusal — an OPEN row at a past slot is a stale
    // leftover, not proof of a duplicate refusal. The re-read must be
    // live (observeMyRequests().first()): the `requests` parameter
    // is a snapshot captured when this effect launched. A failed or
    // timed-out re-read counts as not landed.
    LaunchedEffect(publishing) {
        if (publishing) {
            delay(8000)
            if (!publishing) return@LaunchedEffect
            // M1: the publish coroutine is alive in this composition —
            // its finally owns the flags and the real outcome. Return
            // without judging or clearing anything.
            if (publishAlive) return@LaunchedEffect
            val live = try {
                withTimeoutOrNull(5000) { firestore.observeMyRequests(myUid).first().getOrNull() } ?: emptyList()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            val isOpenOrAccepted: (CloudWalkRequest) -> Boolean = {
                it.status == RequestStatus.ACCEPTED.name ||
                    (it.status == RequestStatus.OPEN.name &&
                        !WalkRequestTiming.isExpired(it.expiresAt, System.currentTimeMillis()))
            }
            val landed = live.any {
                it.kind == RequestKind.PLANNED.name &&
                    it.createdAt >= publishStartedAt && isOpenOrAccepted(it)
            }
            if (!landed) {
                // A2-8: the duplicate check reads the PUBLISH's
                // snapshot, not the live pickers.
                val duplicate = BuddyViewModel.isValidScheduledSlot(
                    publishedDate, publishedTime,
                    System.currentTimeMillis()
                ) && live.any {
                    it.kind == RequestKind.PLANNED.name && isOpenOrAccepted(it) &&
                        it.date == publishedDate && it.time == publishedTime
                }
                publishResult = if (duplicate) "duplicate" else "failed"
                touchBanners()
            }
            publishing = false
            publishInFlight = false
        }
    }
    // Backstop for a restored publishInFlight whose `publishing` twin
    // was already cleared before rotation (so no effect keyed on
    // `publishing` will ever fire for it): same story as QuickTab's
    // sendInFlight backstop — clear it after the grace period. M1:
    // never while a publish coroutine is alive — a live coroutine's
    // finally owns it.
    LaunchedEffect(publishInFlight, publishing) {
        if (publishInFlight && !publishing && !publishAlive) {
            delay(8000)
            if (publishInFlight && !publishing && !publishAlive) publishInFlight = false
        }
    }

    val openPlanned = requests.filter {
        it.status == RequestStatus.OPEN.name &&
            !WalkRequestTiming.isExpired(it.expiresAt, System.currentTimeMillis())
    }
    // H2: blocked partners' cards disappear, entry points too.
    val acceptedPlanned = BuddyViewModel.visibleRequests(
        requests, myUid, blockedIds, RequestStatus.ACCEPTED
    )
    var dismissedCompleted by remember(myUid) {
        mutableStateOf(
            loadDismissedIds(context, "dismissed_completed_$myUid")
        )
    }
    val completedPlannedAll = BuddyViewModel.visibleRequests(
        requests, myUid, blockedIds, RequestStatus.COMPLETED
    )
    val completedPlanned = completedPlannedAll.filter {
        it.id !in dismissedCompleted
    }
    // Past-requests archive, same as the Quick tab: user cancellations
    // plus auto-expired requests, with an "Expired" label on expired ones.
    // Both sources: the legacy local rows (the only place they remain
    // visible) and my cancelled/expired cloud rows.
    // Blocked partners disappear from the archive too.
    val legacyArchived = legacyRequests.filter {
        it.kind == RequestKind.PLANNED.name &&
            (it.status == RequestStatus.CANCELLED.name || it.status == RequestStatus.EXPIRED.name) &&
            it.acceptedBy?.let { id -> id in blockedIds } != true
    }
    val cloudArchived = requests.filter {
        (it.status == RequestStatus.CANCELLED.name || it.status == RequestStatus.EXPIRED.name ||
            (it.status == RequestStatus.OPEN.name &&
                WalkRequestTiming.isExpired(it.expiresAt, System.currentTimeMillis()))) &&
            it.otherUid(myUid)?.let { uid -> uid in blockedIds } != true
    }
    val archivedCount = legacyArchived.size + cloudArchived.size
    var archiveExpanded by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        // M-AJOR-1: weighted by the caller (see the modifier param),
        // never fillMaxSize on its own — the banners below the tab
        // must stay inside the visible bounds.
        // Defect 8: the shared 20dp side padding and 16dp card rhythm.
        modifier = modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = MashyScreenSidePadding, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(MashyCardGap)
    ) {
        // R3b.1: one explainer line at the top (the honest
        // push/open-app note in BuddyContent), not two.
        item {
            // Defect 8: 24dp soft card; the schedule title is the bold
            // hero line (titleLarge), one line (D12).
            MashyCard(modifier = Modifier.fillMaxWidth()) {
                    FitText(
                        text = stringResource(R.string.buddy_schedule_title),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    // R51/D6: blank area (empty profile city) — omit the
                    // "Area: " line entirely rather than "Area: " with
                    // nothing after it.
                    if (area.isNotBlank()) {
                        FitText(
                            text = "${stringResource(R.string.buddy_schedule_area)}: $area"
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    // R50: stacked full-width buttons, not a Row —
                    // same vertical-crush fix as the Quick tab fallback
                    // pair.
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                showDatePicker(context, date) { date = it }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            FitText(
                                text = "${stringResource(R.string.buddy_schedule_date)}: ${formatDisplayDate(date, arabic)}"
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                showTimePicker(context, time) { time = it }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            FitText(
                                text = "${stringResource(R.string.buddy_schedule_time)}: ${formatDisplayTime(time, arabic)}"
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    FitText(
                        text = stringResource(R.string.buddy_schedule_duration)
                    )
                    // R50: FlowRow, not Row — same vertical-crush fix
                    // as the Quick tab duration chips.
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(30, 45, 60).forEach { mins ->
                            FilterChip(
                                selected = durationMin == mins,
                                onClick = { durationMin = mins },
                                label = {
                                    FitText(
                                        text = pluralStringResource(R.plurals.buddy_duration_min, mins, formatNum(mins, arabic))
                                    )
                                }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    FitText(
                        text = stringResource(R.string.buddy_range_approx)
                    )
                    // R50: FlowRow, not Row — same vertical-crush fix
                    // as the Quick tab range chips.
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Constants.WALK_NOW_RANGES.forEach { km ->
                            FilterChip(
                                selected = rangeKm == km,
                                onClick = { rangeKm = km },
                                label = {
                                    FitText(
                                        text = stringResource(R.string.buddy_range_km_approx, formatNum(km, arabic))
                                    )
                                }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = {
                            // Synchronous check-and-set, before launching:
                            // setting the flag inside the coroutine let
                            // two taps in the same frame both launch.
                            // `publishing` alone is not enough: the 8 s
                            // stale-clear above clears it while this
                            // coroutine may still be running, so
                            // publishInFlight — cleared only by the
                            // coroutine's finally (or the stale-clear)
                            // — is the real in-flight guard, same as
                            // QuickTab's sendInFlight.
                            if (publishing || publishInFlight) return@Button
                            // BP carry-over: blank profile name
                            // blocks the create, said plainly.
                            if (profileNameBlank) {
                                publishResult = "name_first"
                                touchBanners()
                                return@Button
                            }
                            // Past slot / duplicate slot are refused
                            // before anything is created, like the old
                            // local PAST_DATE / DUPLICATE errors.
                            if (!BuddyViewModel.isValidScheduledSlot(
                                    date, time,
                                    System.currentTimeMillis()
                                )
                            ) {
                                publishResult = "past"
                                touchBanners()
                                return@Button
                            }
                            if (requests.any {
                                    (it.status == RequestStatus.ACCEPTED.name ||
                                        (it.status == RequestStatus.OPEN.name &&
                                            !WalkRequestTiming.isExpired(it.expiresAt, System.currentTimeMillis()))) &&
                                        it.date == date && it.time == time
                                }) {
                                publishResult = "duplicate"
                                touchBanners()
                                return@Button
                            }
                            publishing = true
                            publishInFlight = true
                            // M1: mark this composition's coroutine alive
                            // BEFORE it launches, so the stale-clear
                            // above can tell a live publish from restored
                            // stale flags. Cleared last in the finally.
                            publishAlive = true
                            publishStartedAt = System.currentTimeMillis()
                            // A2-8: snapshot the publish's date/time now.
                            // B-3 (round 15): capture all four picker
                            // values into locals FIRST and snapshot the
                            // same locals — the launch below must publish
                            // with the tapped values, not whatever the
                            // live pickers say when the coroutine starts.
                            val publishDate = date
                            val publishTime = time
                            val publishDurationMin = durationMin
                            val publishRangeKm = rangeKm
                            publishedDate = publishDate
                            publishedTime = publishTime
                            publishResult = ""
                            scope.launch {
                                try {
                                    // BZ: a planned request carries the
                                    // same coarse cell + district as
                                    // Walk Now, so publishing needs the
                                    // same fresh-fix gate. No fix = no
                                    // request, said plainly below.
                                    val publishFix = when (checkWalkNowLocationGate(context)) {
                                        LocationGateResult.Ready -> acquireFreshFix(context)
                                        LocationGateResult.NeedsFix -> acquireFreshFix(context)
                                        LocationGateResult.NoPermission -> {
                                            publishResult = "location_permission"
                                            null
                                        }
                                        LocationGateResult.GpsOff -> {
                                            publishResult = "location_off"
                                            null
                                        }
                                    }
                                    if (publishFix == null) {
                                        if (publishResult.isBlank()) publishResult = "location_no_fix"
                                        return@launch
                                    }
                                    val publishGeohash6 = GeoHash.encode(
                                        publishFix.latitude, publishFix.longitude, 6
                                    )
                                    val publishDistrict = DistrictResolver.resolve(
                                        context, publishFix.latitude, publishFix.longitude, area
                                    )
                                    // createRequest returns a typed
                                    // result (not a throw) when the
                                    // write fails, so it is always
                                    // checked: anything but Success
                                    // is a failed publish.
                                    val createResult = firestore.createRequest(
                                        CloudWalkRequest(
                                            id = "",
                                            creatorUid = myUid,
                                            creatorName = myName,
                                            creatorCity = area,
                                            kind = RequestKind.PLANNED.name,
                                            status = RequestStatus.OPEN.name,
                                            date = publishDate,
                                            time = publishTime,
                                            area = publishDistrict.name,
                                            durationMin = publishDurationMin,
                                            rangeKm = publishRangeKm,
                                            accepterUid = "",
                                            accepterName = "",
                                            createdAt = publishStartedAt,
                                            geohash6 = publishGeohash6,
                                            geohash5 = publishGeohash6.take(5),
                                            district = publishDistrict.name,
                                            districtSource = publishDistrict.source,
                                            plannedAt = WalkRequestTiming.plannedAtMs(publishDate, publishTime)
                                        )
                                    )
                                    publishResult = when (createResult) {
                                        is CreateRequestResult.Success -> "ok"
                                        CreateRequestResult.ClockSkew -> "clock_skew"
                                        CreateRequestResult.Failed -> "failed"
                                    }
                                    onRefresh()
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    publishResult = "failed"
                                } finally {
                                    publishing = false
                                    publishInFlight = false
                                    // M1: cleared LAST, after the flags:
                                    // any stale-clear wake-up sees
                                    // publishing=false first and returns,
                                    // so it can never judge a publish that
                                    // just landed.
                                    publishAlive = false
                                    touchBanners()
                                }
                            }
                        },
                        enabled = !publishing && !publishInFlight,
                        // Defect 8: 56dp primary action, like Home's.
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) {
                        FitText(
                            text = if (publishing || publishInFlight) stringResource(R.string.buddy_publishing)
                            else stringResource(R.string.buddy_publish)
                        )
                    }
                    if (publishResult == "ok") SuccessText(stringResource(R.string.buddy_cloud_published))
                    if (publishResult == "past") ErrorText(stringResource(R.string.buddy_past_date))
                    if (publishResult == "duplicate") ErrorText(stringResource(R.string.buddy_duplicate))
                    if (publishResult == "failed") ErrorText(stringResource(R.string.buddy_publish_error))
                    if (publishResult == "clock_skew") ErrorText(stringResource(R.string.buddy_clock_skew_error))
                    if (publishResult == "name_first") ErrorText(stringResource(R.string.buddy_name_first_error))
                    if (publishResult == "location_permission") ErrorText(stringResource(R.string.buddy_location_permission_message))
                    if (publishResult == "location_off") ErrorText(stringResource(R.string.buddy_location_off_message))
                    if (publishResult == "location_no_fix") ErrorText(stringResource(R.string.buddy_location_no_fix_message))
            }
        }

        // M3 section order: my requests under طلباتي first,
        // people's requests under طلبات الناس after.
        // M4: loading/error/empty are said plainly — a null
        // or errored my-requests stream must not leave
        // طلباتي blank, which read as "no requests".
        item {
            SectionTitle(text = stringResource(R.string.buddy_my_requests))
        }
        myRequestsStateItems(
            loaded = myRequestsLoaded,
            error = myRequestsError,
            hasActive = acceptedPlanned.isNotEmpty() ||
                openPlanned.isNotEmpty() ||
                completedPlanned.isNotEmpty(),
            hasArchive = archivedCount > 0,
            onRetry = onRetryCloud
        )
        if (cancelError) {
            item { ErrorText(stringResource(R.string.dt2_buddy_cancel_error)) }
        }
        // Accepted scheduled walks get the same Message / Start /
        // Cancel panel as accepted Walk Now requests.
        items(acceptedPlanned, key = { "accepted-planned-" + it.id }) { req ->
            CloudAcceptedRequestCard(
                request = req,
                myUid = myUid,
                arabic = arabic,
                routes = routes,
                onMessage = { chatId, name -> onOpenChat(chatId, false, name) },
                onStartWalk = { partnerUid -> onStartBuddyWalk(partnerUid, null, req.id) },
                onMeetup = { onOpenMeetup(req.id) },
                onCancel = { cancelTargetId = req.id },
                partnerStats = req.otherUid(myUid)
                    ?.let { trustStatsByUid[it] },
                blockedPartner = req.otherUid(myUid)
                    ?.let { it in blockedIds } == true
            )
        }
        if (completedPlanned.isNotEmpty()) {
            item {
                SectionTitle(text = stringResource(R.string.buddy_done_list))
            }
            items(completedPlanned, key = { "completed-planned-" + it.id }) { req ->
                CloudCompletedRequestCard(
                    request = req, myUid = myUid, myName = myName,
                    arabic = arabic,
                    onDismiss = {
                        dismissedCompleted = dismissedCompleted + req.id
                        saveDismissedIds(
                            context,
                            "dismissed_completed_$myUid",
                            dismissedCompleted
                        )
                    }
                )
            }
        }
        items(openPlanned, key = { "open-planned-" + it.id }) { req ->
            OpenPlannedRequestCard(
                request = req,
                arabic = arabic,
                onCancel = { cancelTargetId = req.id }
            )
        }

        item {
            SectionTitle(
                text = stringResource(R.string.buddy_people_requests)
            )
        }
        // M4 honest states for people's requests.
        val peopleState = BuddyViewModel.listState(
            loaded = incomingLoaded,
            error = incomingError,
            isEmpty = incomingPlannedRows.isEmpty()
        )
        when {
            incomingPlannedRows.isNotEmpty() -> {
                items(
                    incomingPlannedRows,
                    key = { "in-" + it.request.id }
                ) { row ->
                    IncomingRequestCard(
                        row = row,
                        arabic = arabic,
                        accepting = acceptingId == row.request.id,
                        acceptEnabled = acceptingId == null,
                        onAccept = { onAcceptIncoming(row.request) },
                        onProfile = {
                            onIncomingProfile(row.request)
                        },
                        onDecline = {
                            onIncomingDecline(row.request)
                        },
                        onBlock = { onIncomingBlock(row.request) },
                        onReport = {
                            onIncomingReport(row.request)
                        },
                        creatorStats =
                            trustStatsByUid[row.request.creatorUid]
                    )
                }
            }
            viewerLocationUnavailable -> {
                item {
                    // Same retry affordance as Quick: the
                    // location-unavailable text alone left
                    // no way to re-acquire a fix from here.
                    MashyCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = stringResource(
                                R.string.buddy_incoming_location_needed
                            ),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(onClick = {
                            if (ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission
                                        .ACCESS_FINE_LOCATION
                                ) != PackageManager.PERMISSION_GRANTED
                            ) {
                                locationExplainer = true
                            }
                            onRetryViewerLocation()
                        }) {
                            FitText(
                                text = stringResource(R.string.retry)
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        // BZ2.1 re-test: same settings action
                        // as Quick (see there) — Retry alone
                        // cannot turn device location on.
                        OutlinedButton(onClick = {
                            context.startActivityFromUi(
                                Intent(
                                    Settings
                                        .ACTION_LOCATION_SOURCE_SETTINGS
                                )
                            )
                        }) {
                            FitText(
                                text = stringResource(
                                    R.string
                                        .buddy_location_open_settings
                                )
                            )
                        }
                    }
                }
            }
            peopleState ==
                BuddyViewModel.Companion.ListState.LOADING -> {
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp)
                        )
                        FitText(
                            text = stringResource(R.string.loading)
                        )
                    }
                }
            }
            peopleState ==
                BuddyViewModel.Companion.ListState.ERROR -> {
                item {
                    StateView(
                        kind = StateKind.ERROR,
                        title = stringResource(
                            R.string.buddy_load_error
                        ),
                        actionLabel = stringResource(R.string.retry),
                        onAction = onRetryCloud
                    )
                }
            }
            else -> {
                item {
                    Text(
                        text = stringResource(R.string.buddy_no_nearby),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme
                            .onSurfaceVariant
                    )
                }
            }
        }
        // Past-requests archive (cancelled + expired, collapsed) — same
        // section as the Quick tab. Capped at the latest 50 with a note
        // when there are more.
        if (archivedCount > 0) {
            item {
                // Defect 8: 24dp soft card; the archive title is bold
                // (titleMedium), one line (D12).
                MashyCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FitText(
                                text = stringResource(R.string.buddy_archive_title),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                            )
                            IconButton(onClick = { archiveExpanded = !archiveExpanded }) {
                                Icon(
                                    if (archiveExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                    contentDescription = null
                                )
                            }
                        }
                        if (archiveExpanded) {
                            legacyArchived.take(ARCHIVE_PAGE_SIZE).forEach { req ->
                                // Expired rows are labelled so they are not
                                // confused with user-cancelled ones.
                                val statusLabel = if (req.status == RequestStatus.EXPIRED.name) {
                                    " · ${stringResource(R.string.ch_expired)}"
                                } else ""
                                FitText(
                                    text = if (req.kind == RequestKind.PLANNED.name) {
                                        "${requestDateLine(req.date, req.time, req.area, arabic)}$statusLabel"
                                    } else {
                                        "${formatDisplayDate(req.date, arabic)}" +
                                            if (req.area.isBlank()) {
                                                " · ${stringResource(R.string.buddy_walk_now)}$statusLabel"
                                            } else {
                                                " · ${req.area.trim()} · ${stringResource(R.string.buddy_walk_now)}$statusLabel"
                                            }
                                    }
                                )
                            }
                            cloudArchived.take(ARCHIVE_PAGE_SIZE).forEach { req ->
                                val statusLabel = if (req.status == RequestStatus.EXPIRED.name ||
                                    (req.status == RequestStatus.OPEN.name &&
                                        WalkRequestTiming.isExpired(req.expiresAt, System.currentTimeMillis()))
                                ) {
                                    " · ${stringResource(R.string.ch_expired)}"
                                } else ""
                                FitText(
                                    text = if (req.kind == RequestKind.PLANNED.name) {
                                        "${requestDateLine(req.date, req.time, req.area, arabic)}$statusLabel"
                                    } else {
                                        "${formatDisplayDate(req.date, arabic)}" +
                                            if (req.area.isBlank()) {
                                                " · ${stringResource(R.string.buddy_walk_now)}$statusLabel"
                                            } else {
                                                " · ${req.area.trim()} · ${stringResource(R.string.buddy_walk_now)}$statusLabel"
                                            }
                                    }
                                )
                            }
                            if (archivedCount > ARCHIVE_PAGE_SIZE) {
                                Text(
                                    pluralStringResource(R.plurals.buddy_archive_more, ARCHIVE_PAGE_SIZE, formatNum(ARCHIVE_PAGE_SIZE, arabic)),
                                )
                            }
                        }
                }
            }
        }
    }

    cancelTarget?.let { req ->
        CloudCancelConfirmSheet(
            request = req,
            myUid = myUid,
            arabic = arabic,
            scope = scope,
            onDismiss = { cancelTargetId = null },
            onDone = { cancelTargetId = null; cancelError = false; onRefresh() },
            onError = { cancelTargetId = null; cancelError = true; touchBanners() }
        )
    }
}

// ------------------------------------------------------------------ D7 location gate
// Walk Now must REQUIRE a real position: the 2026-12-05 phantom was
// sent with location OFF and still created a waiting request with no
// location basis. The gate runs inside QuickTab's send coroutine,
// before ANY createRequest in that send — the NOW row and its fallback
// PLANNED row are created in the same send, so gating the send gates
// both. BZ: the fix's coarse geohash cell + on-device district are
// stored on the request; exact coordinates are never stored or shown to other walkers.
// The Scheduled tab publish runs the same gate for the same reason.

/** Outcome of the synchronous Walk Now location check. */
internal enum class LocationGateResult {
    /** A fresh fix exists (GPS or network) — the send may proceed. */
    Ready,
    /** ACCESS_FINE_LOCATION is not granted. */
    NoPermission,
    /** The GPS provider is turned off. */
    GpsOff,
    /** Permission + provider are fine, but no fresh fix exists yet —
     * the caller should try a live acquisition before giving up. */
    NeedsFix
}

/**
 * Synchronous Walk Now location gate: permission, then GPS provider,
 * then a fresh (< 5 min, same rule as SOS) last-known fix — GPS first,
 * network (Wi-Fi / cell) as the indoor fallback. A fix older than
 * that — or none at all — is not a position: it proves nothing about
 * where the user is now, so it must not green-light a request. A
 * network fix is a real position, not an invented one: it only counts
 * when fresh, and the request itself carries only the coarse cell.
 */
internal fun checkWalkNowLocationGate(context: Context): LocationGateResult {
    if (ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) != PackageManager.PERMISSION_GRANTED
    ) return LocationGateResult.NoPermission
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    // A fresh network fix is a real position even with the GPS
    // provider toggled off (indoors) — Ready wins over GpsOff.
    if (GpsTracker(context).lastKnownFix() != null || lastKnownNetworkFix(context) != null) {
        return LocationGateResult.Ready
    }
    val anyProviderOn = manager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
        manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
    return if (!anyProviderOn) LocationGateResult.GpsOff else LocationGateResult.NeedsFix
}

/** True when [fix] was recorded in the last [GpsTracker.MAX_FIX_AGE_MS]. */
private fun isFreshFix(fix: Location): Boolean {
    if (fix.time <= 0L) return false
    val ageMs = System.currentTimeMillis() - fix.time
    return ageMs in 0..GpsTracker.MAX_FIX_AGE_MS
}

/**
 * Last known NETWORK_PROVIDER (Wi-Fi / cell) fix without starting
 * tracking — the indoor fallback for the Walk Now gate. Returns null
 * when permission is missing, the provider has no fix, or the fix is
 * stale (older than [GpsTracker.MAX_FIX_AGE_MS], same rule as SOS).
 * GPS-only [GpsTracker.lastKnownFix] stays untouched: SOS still sends
 * a GPS position only. A network fix is a real position, not an
 * invented one — it only counts when fresh.
 */
internal fun lastKnownNetworkFix(context: Context): Location? {
    if (ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) != PackageManager.PERMISSION_GRANTED
    ) return null
    return try {
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val fix = manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        if (fix != null && isFreshFix(fix)) fix else null
    } catch (_: Exception) {
        null
    }
}

/** How long [acquireFreshFix] waits for a live fix (GPS or network). */
internal const val ACQUIRE_FIX_TIMEOUT_MS = 15_000L

/**
 * Acquire a fresh fix: the last-known fix first (GPS, then network —
 * the fast path), else a live wait of up to [ACQUIRE_FIX_TIMEOUT_MS]
 * listening on BOTH the GPS and the network provider; the first fresh
 * fix from either wins. Returns null when no fix arrives in time —
 * the caller shows the location dialog, never a request. Both
 * listeners are always stopped before returning. The network leg is
 * what makes this work indoors: a GPS satellite fix often never
 * arrives inside a building even with location on, while the network
 * provider (Wi-Fi / cell) usually has a fresh fix. Shared with
 * WalkNowSearchScreen (same package), which centres its map on the
 * same fix.
 */
internal suspend fun acquireFreshFix(context: Context): Location? {
    // B2 (QA #19): explicit permission check — requestLocationUpdates
    // below must never run without the location permission (lint
    // MissingPermission). No permission = no fix; the caller shows
    // the location dialog, never a request.
    if (ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) != PackageManager.PERMISSION_GRANTED &&
        ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_COARSE_LOCATION
        ) != PackageManager.PERMISSION_GRANTED
    ) return null
    val tracker = GpsTracker(context)
    tracker.lastKnownFix()?.let { return it }
    lastKnownNetworkFix(context)?.let { return it }
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    var networkListener: LocationListener? = null
    fun removeNetworkListener() {
        networkListener?.let {
            try {
                manager.removeUpdates(it)
            } catch (_: Exception) {
            }
        }
        networkListener = null
    }
    return try {
        withTimeoutOrNull(ACQUIRE_FIX_TIMEOUT_MS) {
            suspendCancellableCoroutine<Location?> { cont ->
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        // Only a fresh fix counts — a listener can be
                        // handed a stale cached fix on some devices;
                        // that proves nothing about where the user is
                        // now, so keep waiting for a fresh one.
                        if (isFreshFix(location) && cont.isActive) cont.resume(location)
                    }

                    override fun onProviderDisabled(provider: String) = Unit
                    override fun onProviderEnabled(provider: String) = Unit
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                }
                networkListener = listener
                var networkRegistered = false
                try {
                    if (manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                        manager.requestLocationUpdates(
                            LocationManager.NETWORK_PROVIDER, 0L, 0f, listener, Looper.getMainLooper()
                        )
                        networkRegistered = true
                    }
                } catch (_: Exception) {
                    // Network provider unavailable — the GPS leg below
                    // still runs; the timeout bounds the wait.
                }
                val started = tracker.start { _, _, _ ->
                    val fix = tracker.lastLocation
                    // Same freshness rule as the network leg above:
                    // Android can hand a stale cached fix on first
                    // delivery after registration, and a stale fix
                    // proves nothing about where the user is now.
                    if (fix != null && isFreshFix(fix) && cont.isActive) cont.resume(fix)
                }
                if (!started && !networkRegistered && cont.isActive) cont.resume(null)
                cont.invokeOnCancellation {
                    tracker.stop()
                    removeNetworkListener()
                }
            }
        }?.also {
            tracker.stop()
            removeNetworkListener()
        } ?: run {
            tracker.stop()
            removeNetworkListener()
            null
        }
    } catch (e: CancellationException) {
        tracker.stop()
        removeNetworkListener()
        throw e
    } catch (_: Exception) {
        tracker.stop()
        removeNetworkListener()
        null
    }
}

// ------------------------------------------------------------------ pickers

/** Date · time line for a walk request. R51/D6: a blank area (empty
 * profile city) is omitted, never rendered as a trailing " · ". */
private fun requestDateLine(date: String, time: String, area: String, arabic: Boolean): String {
    val base = "${formatDisplayDate(date, arabic)} · ${formatDisplayTime(time, arabic)}"
    return if (area.isBlank()) base else "$base · ${area.trim()}"
}

/** Districts belong to a city; request.area is the profile city, while
 * routes and walkers are stored by district. Dokki, Haram,
 * Mohandessin, Agouza and Imbaba are in Giza, Zamalek, Shubra and
 * Mokattam are in Cairo; Fifth Settlement / Tagamoa, Rehab and Madinaty
 * are New Cairo (mapped to Cairo, like "new cairo" itself), as are the
 * new cities Obour and Shorouk. An unknown area maps to itself, so it
 * only ever matches itself — never a wrong city. Matching is
 * case-insensitive and accepts the Arabic names the onboarding hint
 * suggests (e.g. "الجيزة"), plus common unmapped districts (Faisal →
 * Giza, Maadi → Cairo). This only normalises for comparison — the
 * stored profile city is never rewritten. */
private fun cityForDistrict(area: String): String = when (area.trim().lowercase(Locale.ROOT)) {
    "dokki", "haram", "giza", "faisal", "mohandessin", "mohandeseen", "el mohandessin",
    "mohandessin district", "agouza", "imbaba", "6th october", "6th of october", "6 october",
    "october", "6th october city", "6th of october city", "6 october city", "october city",
    "zayed", "sheikh zayed", "sheikh zayed city", "zayed city", "الدقي", "الهرم", "الجيزة", "فيصل", "مهندسين",
    "المهندسين", "العجوزة", "إمبابة", "امبابة",
    "٦ أكتوبر", "6 أكتوبر", "مدينة 6 أكتوبر", "مدينة ٦ أكتوبر", "أكتوبر", "الشيخ زايد", "مدينة الشيخ زايد" -> "Giza"
    "zamalek", "cairo", "maadi", "nasr city", "heliopolis", "new cairo", "new cairo city",
    "shubra", "el shubra", "mokattam", "muqattam", "el mokattam",
    "fifth settlement", "tagamoa", "el tagamoa", "al tagamoa",
    "obour", "el obour", "shorouk", "el shorouk", "madinaty", "rehab", "el rehab",
    "الزمالك", "القاهرة", "المعادي", "مدينة نصر", "مصر الجديدة",
    "القاهرة الجديدة", "شبرا", "المقطم", "التجمع", "التجمع الخامس",
    "العبور", "مدينة العبور", "الشروق", "مدينة الشروق", "مدينتي", "الرحاب" -> "Cairo"
    else -> area.trim().lowercase(Locale.ROOT)
}

// ND-1 (round 18): both pickers emit machine-readable ISO values
// (yyyy-MM-dd / HH:mm) that Dates.parse / Dates.minutesOf read as
// ASCII-only, so the digits must be locale-independent: Locale.US in
// both .format calls, like formatNum/formatKm already do. Without it
// an Arabic-default-locale device emits Arabic-Indic digits
// ("٢٠٢٦-١٢-٠١" / "١٨:٠٠"), misread as past / immediately expired.
private fun showDatePicker(context: Context, current: String, onPicked: (String) -> Unit) {
    val parts = current.split("-")
    val y = parts.getOrNull(0)?.toIntOrNull() ?: Calendar.getInstance().get(Calendar.YEAR)
    val m = (parts.getOrNull(1)?.toIntOrNull() ?: 1) - 1
    val d = parts.getOrNull(2)?.toIntOrNull() ?: 1
    val dialog = DatePickerDialog(context, { _, year, month, day ->
        onPicked("%04d-%02d-%02d".format(Locale.US, year, month + 1, day))
    }, y, m, d)
    // BZ: rules refuse planned requests expiring >15 days out, so
    // the picker stops at +14 days instead of offering a slot that
    // can only fail generically at publish.
    dialog.datePicker.maxDate = System.currentTimeMillis() + 14L * 24 * 60 * 60 * 1000
    dialog.show()
}

private fun showTimePicker(context: Context, current: String, onPicked: (String) -> Unit) {
    val parts = current.split(":")
    val h = parts.getOrNull(0)?.toIntOrNull() ?: 18
    val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
    TimePickerDialog(context, { _, hour, minute ->
        onPicked("%02d:%02d".format(Locale.US, hour, minute))
    }, h, m, true).show()
}

/** R3b connectivity for the offline banner (no VALIDATED claim). */
private fun isBuddyOnline(context: Context): Boolean = try {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
        as? ConnectivityManager
    val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
    caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
} catch (_: Exception) {
    true
}

/**
 * Chats inbox: direct 1:1 conversations (with real last-message
 * preview, time and unread state from the parent metadata) plus
 * one row per active walk match. Legacy direct chats without
 * inbox metadata fall back to observing their messages for the
 * preview; nothing is invented. Loading/error never render as
 * "no chats".
 */
@Composable
private fun ChatsTab(
    modifier: Modifier = Modifier,
    arabic: Boolean,
    myUid: String = "",
    trustStatsByUid: Map<String, ProfileStats> = emptyMap(),
    namesByUid: Map<String, String> = emptyMap(),
    chats: List<BuddyChatRow>,
    directChats: List<com.mashy.walkers.data.FirestoreRepository.DirectChatSummary> = emptyList(),
    loaded: Boolean,
    error: Boolean,
    onRetry: () -> Unit,
    onOpenChat: (String, String) -> Unit
) {
    val firestore = AppContainer.firestoreRepository
    val fallbackName = stringResource(R.string.chat_walker_fallback)
    val isEmpty = chats.isEmpty() && directChats.isEmpty()
    val state = BuddyViewModel.listState(
        loaded = loaded, error = error, isEmpty = isEmpty
    )
    if (isEmpty) {
        Box(
            modifier = modifier.fillMaxSize()
                .padding(horizontal = MashyScreenSidePadding),
            contentAlignment = Alignment.Center
        ) {
            when (state) {
                BuddyViewModel.Companion.ListState.ERROR -> StateView(
                    kind = StateKind.ERROR,
                    title = stringResource(R.string.buddy_load_error),
                    actionLabel = stringResource(R.string.retry),
                    onAction = onRetry
                )
                BuddyViewModel.Companion.ListState.LOADING -> StateView(
                    kind = StateKind.LOADING,
                    title = stringResource(R.string.loading)
                )
                else -> StateView(
                    kind = StateKind.EMPTY,
                    title = stringResource(R.string.buddy_chats_empty)
                )
            }
        }
        return
    }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout
            .PaddingValues(
                horizontal = MashyScreenSidePadding, vertical = 16.dp
            ),
        verticalArrangement = Arrangement.spacedBy(MashyCardGap)
    ) {
        items(directChats, key = { "direct-" + it.chatId }) { direct ->
            val otherName = namesByUid[direct.otherUid]
                ?.takeIf { it.isNotBlank() } ?: fallbackName
            var legacyPreview by remember(direct.chatId) {
                mutableStateOf<String?>(null)
            }
            var legacyTime by remember(direct.chatId) {
                mutableStateOf(0L)
            }
            var legacyLoaded by remember(direct.chatId) {
                mutableStateOf(false)
            }
            var legacyError by remember(direct.chatId) {
                mutableStateOf(false)
            }
            LaunchedEffect(direct.chatId, myUid, direct.lastMessageText) {
                if (direct.lastMessageText == null) {
                    try {
                        firestore.observeDirectMessages(
                            myUid, direct.otherUid
                        ).collect { result ->
                            result.onSuccess { messages ->
                                val last = messages.lastOrNull()
                                legacyPreview = last?.text
                                legacyTime = last?.time ?: 0L
                                legacyLoaded = true
                                legacyError = false
                            }.onFailure {
                                legacyError = true
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        legacyError = true
                    }
                }
            }
            val preview = direct.lastMessageText ?: legacyPreview
            val previewTime = direct.lastMessageAtMs
                ?: legacyTime.takeIf { it > 0L }
                ?: direct.updatedAtMs ?: 0L
            ChatRowCard(
                chat = BuddyChatRow(
                    request = CloudWalkRequest(id = direct.chatId),
                    otherUid = direct.otherUid,
                    otherName = otherName
                ),
                arabic = arabic,
                otherStats = trustStatsByUid[direct.otherUid],
                previewState = when {
                    preview != null ->
                        BuddyViewModel.Companion.PreviewState.READY
                    direct.lastMessageText == null && !legacyLoaded &&
                        !legacyError ->
                        BuddyViewModel.Companion.PreviewState.LOADING
                    legacyError ->
                        BuddyViewModel.Companion.PreviewState.ERROR
                    else ->
                        BuddyViewModel.Companion.PreviewState.EMPTY
                },
                previewText = preview
                    ?: stringResource(
                        R.string.buddy_direct_chat_no_preview
                    ),
                previewTimeMs = previewTime,
                onOpenChat = {
                    onOpenChat("direct:${direct.otherUid}", otherName)
                },
                kindLabel = stringResource(
                    R.string.buddy_direct_chat_label
                ),
                unread = direct.unread
            )
        }
        items(chats, key = { it.request.id }) { chat ->
            var preview by remember(chat.request.id) {
                mutableStateOf<String?>(null)
            }
            var lastSenderUid by remember(chat.request.id) {
                mutableStateOf<String?>(null)
            }
            val chatContext = LocalContext.current
            val lastReadMap by WalkChatReadStore.lastRead
                .collectAsState()
            var previewTime by remember(chat.request.id) {
                mutableStateOf(0L)
            }
            var previewLoaded by remember(chat.request.id) {
                mutableStateOf(false)
            }
            var previewError by remember(chat.request.id) {
                mutableStateOf(false)
            }
            var previewRetryNonce by remember(chat.request.id) {
                mutableStateOf(0)
            }
            LaunchedEffect(chat.request.id, previewRetryNonce) {
                try {
                    firestore.observeMessages(chat.request.id)
                        .collect { result ->
                            result.onSuccess { messages ->
                                val last = messages.lastOrNull()
                                preview = last?.text
                                previewTime = last?.time ?: 0L
                                lastSenderUid = last?.senderUid
                                previewLoaded = true
                                previewError = false
                            }.onFailure {
                                previewError = true
                            }
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    previewError = true
                }
            }
            ChatRowCard(
                chat = chat,
                arabic = arabic,
                otherStats = trustStatsByUid[chat.otherUid],
                previewState = BuddyViewModel.previewState(
                    loaded = previewLoaded,
                    error = previewError,
                    hasMessage = preview != null
                ),
                previewText = preview,
                previewTimeMs = previewTime,
                onOpenChat = {
                    onOpenChat(chat.request.id, chat.otherName)
                },
                onRetryPreview = { previewRetryNonce++ },
                previewStale = previewError && preview != null,
                kindLabel = stringResource(
                    R.string.buddy_walk_chat_label
                ),
                unread = WalkChatReadStore.isUnread(
                    myUid = myUid,
                    lastSenderUid = lastSenderUid,
                    lastMessageAtMs = previewTime
                        .takeIf { it > 0L },
                    lastReadMs = lastReadMap[
                        "walk_chat_read_${myUid}_${chat.request.id}"
                    ] ?: WalkChatReadStore.lastReadMs(
                        chatContext, myUid, chat.request.id
                    )
                )
            )
        }
    }
}
