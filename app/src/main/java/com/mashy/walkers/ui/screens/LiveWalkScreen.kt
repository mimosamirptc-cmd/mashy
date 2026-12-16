package com.mashy.walkers.ui.screens

import com.mashy.walkers.startActivityFromUi

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.AccountSwitchPolicy
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.LiveWalkSessionEntity
import com.mashy.walkers.data.RequestStatus
import com.mashy.walkers.data.WalkEntity
import com.mashy.walkers.data.WalkKind
import com.mashy.walkers.service.ContextualPromptPrefs
import com.mashy.walkers.service.ForegroundServicePolicy
import com.mashy.walkers.service.GpsTracker
import com.mashy.walkers.service.SosChannel
import com.mashy.walkers.service.SmsSos
import com.mashy.walkers.service.SosHelper
import com.mashy.walkers.service.SosQueuePolicy
import com.mashy.walkers.service.TrackingService
import com.mashy.walkers.ui.ConfirmSheet
import com.mashy.walkers.ui.ErrorText
import com.mashy.walkers.ui.MashyCard
import com.mashy.walkers.ui.MashyCardGap
import com.mashy.walkers.ui.MashyScreenSidePadding
import com.mashy.walkers.ui.SectionTitle
import com.mashy.walkers.ui.SuccessText
import com.mashy.walkers.ui.formatDuration
import com.mashy.walkers.ui.formatKcal
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.MetricTile
import com.mashy.walkers.ui.joinNames
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashySpacing
import com.mashy.walkers.ui.theme.displayNumberStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Send a control action to the tracking service. B0: routed through
 * TrackingService.sendAction, which guards every entry point — the
 * old bare context.startService could throw from the background and
 * could create an unpromoted service with no claimable
 * foreground-service type on Android 14+.
 */
private fun sendServiceAction(context: Context, action: String) {
    TrackingService.sendAction(context, action)
}

/**
 * Map-centre only (never a route point / SOS position): the newest
 * last-known fix from ANY provider, however old, else the centre
 * saved from a previous walk. Indoors the second phone often has no
 * fresh GPS fix, and the map used to open on the whole country.
 */
internal fun lastKnownMapCenter(context: Context): Pair<Double, Double>? {
    val prefs = context.getSharedPreferences(
        "mashy_map_center", Context.MODE_PRIVATE
    )
    if (ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    ) {
        try {
            val manager = context.getSystemService(
                Context.LOCATION_SERVICE
            ) as android.location.LocationManager
            val fix = manager.allProviders.mapNotNull { provider ->
                try {
                    manager.getLastKnownLocation(provider)
                } catch (_: Exception) {
                    null
                }
            }.maxByOrNull { it.time }
            if (fix != null) return fix.latitude to fix.longitude
        } catch (_: Exception) {
        }
    }
    val lat = prefs.getFloat("lat", Float.NaN)
    val lng = prefs.getFloat("lng", Float.NaN)
    return if (lat.isNaN() || lng.isNaN()) null
        else lat.toDouble() to lng.toDouble()
}

internal fun saveMapCenter(context: Context, lat: Double, lng: Double) {
    context.getSharedPreferences("mashy_map_center", Context.MODE_PRIVATE)
        .edit()
        .putFloat("lat", lat.toFloat())
        .putFloat("lng", lng.toFloat())
        .apply()
}

private fun fineLocationGranted(context: Context): Boolean =
    ContextCompat.checkSelfPermission(
        context, Manifest.permission.ACCESS_FINE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED

private fun locationServicesEnabled(context: Context): Boolean = try {
    val manager = context.getSystemService(
        Context.LOCATION_SERVICE
    ) as android.location.LocationManager
    manager.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER) ||
        manager.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER)
} catch (_: Exception) {
    false
}

/**
 * B17: the "Still walking?" prompt must never stack over the
 * location explainer, an in-flight location permission prompt,
 * the open SOS card, or the discard confirm. It reappears once
 * the overlay above it closes (its auto-pause stamp is kept).
 * FINAL-3 (FIX-M51 #4): it renders as a non-modal banner under
 * the map (LiveWalkContent), never a dialog — the SOS button on
 * the map stays visible and usable while it shows.
 */
internal fun shouldShowStillWalking(
    base: Boolean,
    locationExplainer: Boolean,
    locationPermissionBusy: Boolean,
    sosOpen: Boolean,
    showDiscardConfirm: Boolean,
    finishConfirmOpen: Boolean = false
): Boolean = base && !locationExplainer && !locationPermissionBusy &&
    !sosOpen && !showDiscardConfirm && !finishConfirmOpen

/**
 * B18: a finished walk under both thresholds gets the
 * short-walk encouragement note in the summary.
 */
internal fun isShortWalk(steps: Int, km: Double): Boolean =
    steps < 100 && km < 0.1

// M-AJOR-2: the pending cloud-request link BuddyScreen stores at walk
// start (same SharedPreferences file + keys it writes in
// startBuddyWalk, and the finish reconciliation reads). This screen
// only READS it — the writer stays BuddyScreen. The link is trusted
// only when its stored start time matches this session's startedAt.
private const val LIVE_CLOUD_REQUEST_PREFS = "mashy_prefs"
// KEY_LIVE_CLOUD_REQUEST_ID / KEY_LIVE_CLOUD_REQUEST_STARTED_AT are the
// shared internal constants declared in BuddyScreen.kt (same package,
// same values) — redeclaring them here is a conflicting declaration.

@Composable
fun LiveWalkScreen(
    onWalkFinished: () -> Unit,
    // Threaded from Nav: opens the chat for this walk. Null until Nav
    // threads it — when null the chat button is hidden entirely (never
    // a dead button that just pops the screen). First arg is the chat
    // id: the Firestore request doc id for a cloud walk, the stored
    // walker id for a local walk. Second arg is the title (the
    // partner's display name, resolved in this screen). A uid is
    // never passed as a chat id — see M-AJOR-2 at the Message button.
    onOpenChat: ((String, String) -> Unit)? = null
) {
    val repository = AppContainer.repository
    val features = AppContainer.features
    val firestore = AppContainer.firestoreRepository
    // M-AJOR-2: my uid, for resolving the cloud request's other party
    // (observeMyRequests merges requests I created or accepted).
    val authUser by AppContainer.authRepository.currentUser.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val profile by repository.profileFlow().collectAsState(initial = null)
    // B1.1 / B1-1: cloud identity only when the local profile is
    // linked to the signed-in account. While an account switch
    // awaits the user's choice, the walk stays fully local: no
    // observeMyRequests and no completeRequest under the new UID.
    val myUid = authUser?.uid?.takeIf { uid ->
        profile?.let { AccountSwitchPolicy.canUseCloud(it.firebaseUid, uid) } == true
    }
    val contacts by features.contactsFlow().collectAsState(initial = emptyList())
    val arabic = profile?.language == "ar"

    var session by remember { mutableStateOf<LiveWalkSessionEntity?>(null) }
    // False until the first getLiveSession() has run: auto-start
    // (B14) must never fire before the session is known.
    var sessionLoaded by remember { mutableStateOf(false) }
    // True when the initial load threw: the screen shows a visible error
    // + retry instead of an infinite spinner (see loadInitial).
    var loadError by remember { mutableStateOf(false) }
    // D5: synchronous guard for the load Retry button (see below) —
    // a double-tap used to launch two concurrent loadInitial() calls.
    // Plain remember: a retry dies with the process, so a stuck-true
    // restore after process death must be impossible (see D2).
    var loadBusy by remember { mutableStateOf(false) }
    // A1-N2: stall-guard key (Home's D4 pattern) — bumped synchronously
    // on every load attempt, so each attempt gets a fresh 10 s window
    // instead of the original one-shot LaunchedEffect(Unit).
    var loadAttempt by remember { mutableStateOf(0) }
    // D-NEW-1: handle of the in-flight load Job (mirror of Home A1-3) —
    // the second-stage stall guard cancels a hung load through it (see
    // the LaunchedEffect(loadAttempt) below). The handle doubles as the
    // generation token: invokeOnCompletion releases loadBusy only while
    // it still points at that Job, so a stale completion can never
    // clear a newer attempt's guard.
    var loadJob by remember { mutableStateOf<Job?>(null) }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    // D2: busy flags are plain remember, NOT rememberSaveable. The
    // operation dies with the process, so a flag restored true after
    // process death would stick forever with no in-flight coroutine
    // to clear it (Finish/SOS/rating/drill stay disabled until the
    // app is swiped away). Rotation needs no saveable flag either:
    // MainActivity declares configChanges="orientation|screenSize|
    // locale|layoutDirection", so rotation does not recreate the
    // composition. The synchronous in-handler guards below remain
    // the double-tap protection.
    var finishing by remember { mutableStateOf(false) }
    var finishError by remember { mutableStateOf("") }
    var shareError by remember { mutableStateOf(false) }
    // L-7: synchronous guard for shareWalk (see below) — a double-tap
    // used to open two share choosers. Reset when the screen resumes
    // (returning from the chooser) or when the share fails.
    var shareBusy by remember { mutableStateOf(false) }
    var finishDone by remember { mutableStateOf(false) }
    var finishedWalk by remember { mutableStateOf<WalkEntity?>(null) }
    var finishedSegments by remember {
        mutableStateOf<List<List<Pair<Double, Double>>>>(emptyList())
    }
    var finishedDurationSec by remember { mutableStateOf(0L) }
    // Buddy name captured at finish time: the session (and its buddyId)
    // is gone by the time the summary renders, and the rating title must
    // show the name, never a raw walker id.
    var finishedBuddyName by remember { mutableStateOf<String?>(null) }
    var partnerEndedWalk by remember { mutableStateOf(false) }
    // D-NEW-A: finished-distance snapshot — captured in finishWalk()
    // alongside finishedWalk/finishedDurationSec, BEFORE session = null.
    // The startedAt effect resets gpsReliable when the session nulls
    // on finish, so the summary must never recompute its distance from
    // gpsReliable (it used to flip GPS -> step estimate after finishing).
    // The summary reads only this snapshot; it cannot flip afterwards.
    var finishedKm by remember { mutableStateOf(0.0) }
    var finishedIsGps by remember { mutableStateOf(false) }
    var ratingStars by remember { mutableStateOf(0) }
    var ratingSaved by remember { mutableStateOf(false) }
    var ratingError by remember { mutableStateOf(false) }
    // D2: see finishing — plain remember, not rememberSaveable.
    var ratingBusy by remember { mutableStateOf(false) }
    var ratingComment by remember { mutableStateOf("") }
    var finishedCloudRequestId by remember { mutableStateOf<String?>(null) }
    var finishedMyUid by remember { mutableStateOf<String?>(null) }
    var starting by remember { mutableStateOf(false) }
    var startError by remember { mutableStateOf("") }
    // Centre Walk opens this pre-start screen. Nothing starts
    // until the user taps Start walk. sawSession distinguishes
    // "no walk yet on entry" from a walk that ended externally
    // while this screen was open.
    var sawSession by remember { mutableStateOf(false) }
    var sosOpen by remember { mutableStateOf(false) }
    // R6: one-line location explainer before the system prompt
    // at the first live walk.
    var locationExplainer by remember { mutableStateOf(false) }
    var notificationExplainer by remember { mutableStateOf(false) }
    var notificationPermissionBusy by remember { mutableStateOf(false) }
    var notificationStartTick by remember { mutableStateOf(0) }
    // SOS queues (SMS + WhatsApp hand-offs) live in SosCard and
    // persist in this prefs file; the location explainer flag below
    // shares it.
    val sosPrefs = remember {
        context.getSharedPreferences("mashy_home", Context.MODE_PRIVATE)
    }
    var sosLocationStatus by remember { mutableStateOf("") }
    var drillResult by remember { mutableStateOf("") }
    var drillNames by remember { mutableStateOf<List<String>>(emptyList()) }
    // S1: drill also reports the channel + exact message preview.
    var drillChannel by remember { mutableStateOf<SosChannel?>(null) }
    var drillPreview by remember { mutableStateOf("") }
    // R10-8: drill busy guard (see onDrill below) — a rapid double-tap
    // used to launch two concurrent drill() coroutines.
    // D2: see finishing — plain remember, not rememberSaveable.
    var drillBusy by remember { mutableStateOf(false) }
    var stillWalkingDismissedFor by remember { mutableStateOf<Long?>(null) }
    var showDiscardConfirm by remember { mutableStateOf(false) }
    // B17: End-sheet visibility, reported by LiveWalkContent.
    var finishConfirmOpen by remember { mutableStateOf(false) }
    var discarding by remember { mutableStateOf(false) }
    var discardError by remember { mutableStateOf("") }
    var pauseBusy by remember { mutableStateOf(false) }
    var pauseError by remember { mutableStateOf("") }
    var stopSent by remember { mutableStateOf(false) }
    // H11: paused time is tracked in-screen AND seeded from the session's
    // persisted totalPausedMs (the entity field the Repository half owns):
    // the in-screen value survives a pause/resume, the persisted value
    // survives rotation / re-entry. NOTE: there is no repository
    // session-update path this screen may call to WRITE totalPausedMs
    // (setLivePaused only flips the paused flag), so this screen cannot
    // persist it itself — the Repository half updates it on pause/resume.
    var totalPausedMs by remember { mutableStateOf(0L) }
    var pausedSinceMs by remember { mutableStateOf<Long?>(null) }
    // M3: once GPS is reliable (2+ points) the display latches to GPS and
    // never silently swaps back to the estimate mid-walk.
    var gpsReliable by remember { mutableStateOf(false) }
    // A1-N3: synchronous guard for the GPS Retry button (see below) —
    // TrackingService.start() fires an intent with no callback, so the
    // guard self-clears after 2 s instead of waiting on a gpsState
    // change that may never come (GPS still off stays GPS_ERROR).
    // D2: see finishing — plain remember, not rememberSaveable.
    var gpsRetryBusy by remember { mutableStateOf(false) }
    // MAJOR-1 (fourth fix): keyed on the session identity
    // (buddyId + startedAt) — when a new session appears, the value
    // resets to null synchronously DURING composition, so the first
    // frame after a direct session swap can never render the
    // previous walk's name against the new session's buddy id.
    // The keys are the identity only: the tick loop reloads the
    // session object every second, so keying on the session itself
    // would reset the name on every tick.
    var buddyName by remember(session?.buddyId, session?.startedAt) { mutableStateOf<String?>(null) }
    // M-AJOR-2: the Firestore request doc id of the live cloud walk
    // (null for local/solo walks). The Message button opens the chat
    // on THIS id, never on the partner's Firebase uid — a uid would
    // open walkRequests/{uid}/messages, a bogus doc whose messages
    // never reach the partner. Set by the M16 effect below from the
    // SharedPreferences link BuddyScreen stored at walk start.
    // Keyed on the session identity (MAJOR-1, fourth fix) — same
    // first-frame reasoning as buddyName above.
    var cloudRequestId by remember(session?.buddyId, session?.startedAt) { mutableStateOf<String?>(null) }
    // M-AJOR-2 (third fix): true only when this session's
    // SharedPreferences link matched a cloud request (stored id +
    // startedAt). The Message button uses it to decide whether the
    // partner's Firebase uid is a legal chat target at all — for a
    // cloud walk it never is; only the resolved doc id opens a real
    // chat. False for local/solo walks and until the M16 effect has
    // run for a new session. Keyed on the session identity (MAJOR-1,
    // fourth fix) — same first-frame reasoning as buddyName above.
    var isCloudWalk by remember(session?.buddyId, session?.startedAt) { mutableStateOf(false) }
    // Consented live-location session for cloud Buddy walks. Always
    // composed (stable hooks); enabled only once the cloud request
    // link + signed-in uid are known. Consent carried from meetup
    // auto-resumes; otherwise the Share tap is required. Proximity
    // prompt is meetup-only (walk already started here).
    val liveLocationSession = rememberLiveLocationSession(
        requestId = cloudRequestId ?: "",
        myUid = myUid ?: "",
        proximityEnabled = false,
        autoResumeConsent = true,
        enabled = isCloudWalk && cloudRequestId != null && myUid != null
    )
    // M17: null until the check below has run, so no warning flashes first.
    var stepSensorAvailable by remember { mutableStateOf<Boolean?>(null) }
    var activityGranted by remember { mutableStateOf(false) }
    var locationPermissionGranted by remember {
        mutableStateOf(fineLocationGranted(context))
    }
    var locationServicesOn by remember {
        mutableStateOf(locationServicesEnabled(context))
    }
    // M-4: synchronous guards for the permission launchers (see the
    // buttons below) — a double-tap used to launch the same
    // ActivityResultLauncher twice. Each flag is set synchronously in
    // onClick before launch() and cleared in the launcher callback (or
    // if launch() itself throws).
    var activityPermissionBusy by remember { mutableStateOf(false) }
    var locationPermissionBusy by remember { mutableStateOf(false) }

    val activityPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        activityPermissionBusy = false
        activityGranted = granted
        // M2: record the result in the shared B0 prompt record —
        // a denial here resolves the MainActivity explanation
        // prompt (and marks activity denied, so the Home banner
        // offers Settings after a permanent denial) instead of
        // Home re-asking in the same session.
        ContextualPromptPrefs.recordActivityResult(context, granted)
        // B0: a grant during a live walk may claim health+location;
        // with no session yet it is a background counting start.
        if (granted) TrackingService.start(context, liveWalk = session != null)
    }
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        locationPermissionBusy = false
        locationPermissionGranted = granted
        locationServicesOn = locationServicesEnabled(context)
        // Pre-start: granting permission only reveals the map;
        // it must not start the walk or its tracking service.
        if (granted && session != null) {
            TrackingService.start(context, liveWalk = true)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationPermissionBusy = false
        ContextualPromptPrefs.recordNotificationsResult(context, granted)
        // The walk the user already asked to start proceeds either way.
        notificationStartTick++
    }

    // B14: opening this screen with no session auto-starts a solo
    // walk (centre Walk goes straight into the walk, no confirm
    // tap — see the auto-start effect below). Buddy walks arrive
    // with a session already made and are adopted as-is. A load
    // failure never auto-starts: error + retry + Back instead.
    // Guarded: a DB throw must never kill this effect before
    // sessionLoaded = true (which would leave the screen stuck on the
    // loading branch forever) — on failure sessionLoaded is still set
    // and loadError shows a visible error + retry instead.
    suspend fun loadInitial() {
        try {
            val sensorManager =
                context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
            stepSensorAvailable =
                sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null
            // L1: below API 29 the permission does not exist and
            // counts as granted (shared policy helper).
            activityGranted = ForegroundServicePolicy.isActivityRecognitionGranted(
                Build.VERSION.SDK_INT,
                ContextCompat.checkSelfPermission(
                    context, Manifest.permission.ACTIVITY_RECOGNITION
                ) == PackageManager.PERMISSION_GRANTED
            )
            locationPermissionGranted = fineLocationGranted(context)
            locationServicesOn = locationServicesEnabled(context)
            val existing = repository.getLiveSession()
            if (existing != null) sawSession = true
            session = existing
            loadError = false
        } catch (e: CancellationException) {
            // R6-5: never swallow cancellation — if the screen is popped
            // mid-load this must propagate, not misreport loadError=true.
            throw e
        } catch (_: Exception) {
            loadError = true
        } finally {
            sessionLoaded = true
        }
    }

    // D-NEW-1: single entry point for every load attempt (initial load
    // and Retry) — mirrors Home refresh()/A1-3. Returns false when a
    // load is already in flight, so a Retry tapped while the previous
    // attempt is still hung cannot start a second concurrent
    // loadInitial() (last writer used to win on session/loadError, and
    // a hung load could overwrite a newer successful load's
    // loadError = false with a late failure). The Job handle +
    // generation-checked invokeOnCompletion releases loadBusy only for
    // the current attempt. Cancellation propagates as
    // CancellationException out of loadInitial(), so its finally still
    // runs and a Retry afterwards works.
    fun startLoad(): Boolean {
        if (loadBusy) return false
        loadBusy = true
        loadError = false
        sessionLoaded = false
        loadAttempt++
        val job = scope.launch {
            loadInitial()
        }
        loadJob = job
        job.invokeOnCompletion {
            if (loadJob == job) loadBusy = false
        }
        return true
    }

    LaunchedEffect(Unit) {
        startLoad()
    }

    // A1-N2: first-load stall guard (Home's D4 pattern) — if the
    // initial load hangs, the spinner below gives way to the error +
    // Retry after 10 s instead of spinning forever. Keyed on
    // loadAttempt, bumped synchronously by every load attempt, so a
    // Retry gets a fresh 10 s window instead of stranding the user on
    // a spinner with no timeout. A load that eventually settles clears
    // loadError itself (see loadInitial); while loaded the flag is
    // ignored. D-NEW-1: the 10 s window no longer re-enables Retry —
    // a hung load must never leave it disabled forever, but that is
    // now the 30 s second stage below (cancel → invokeOnCompletion
    // releases loadBusy), not a blind flag clear that would let a
    // Retry overlap the still-hung load.
    LaunchedEffect(loadAttempt) {
        delay(10_000L)
        if (!sessionLoaded) loadError = true
        // D-NEW-1: deliberately do NOT clear loadBusy here — a
        // slow-but-healthy load still in flight after 10 s must not
        // overlap with a Retry (Home L-2/R16, same reasoning: the
        // last writer would win on session/loadError). The Retry
        // button stays disabled while the load is in flight (its
        // `enabled = !loadBusy`), so the tap cannot happen at all
        // instead of being silently dropped. loadBusy is released
        // only by invokeOnCompletion when the load settles.
        // Second stage (Home A1-3): 20 s later (30 s after the
        // attempt started) a load still in flight is hung, not slow:
        // a healthy load is a few DB reads and settles in well under
        // a second. Cancel the hung Job — cancellation propagates as
        // CancellationException, so loadInitial's finally still runs
        // and its invokeOnCompletion still releases loadBusy, and a
        // Retry then works. Never merely clear loadBusy here: a hung
        // load left running could still write session/loadError after
        // a newer attempt (last writer wins). A new attempt bumps
        // loadAttempt and restarts this effect, so the 30 s window
        // always belongs to the current attempt.
        delay(20_000L)
        val job = loadJob
        if (loadBusy && job?.isActive == true) job.cancel()
    }

    // R8-5: re-check the step permission / sensor every time the screen
    // resumes — the user may have granted Activity Recognition in
    // Settings (via "Open Settings") and returned. Without this the "no
    // step permission" card stayed until an app restart or another in-app
    // Allow tap, even though the permission was already granted.
    fun refreshStepAvailability() {
        try {
            val sensorManager =
                context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
            stepSensorAvailable =
                sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null
            val granted = ForegroundServicePolicy.isActivityRecognitionGranted(
                Build.VERSION.SDK_INT,
                ContextCompat.checkSelfPermission(
                    context, Manifest.permission.ACTIVITY_RECOGNITION
                ) == PackageManager.PERMISSION_GRANTED
            )
            val wasGranted = activityGranted
            activityGranted = granted
            locationPermissionGranted = fineLocationGranted(context)
            locationServicesOn = locationServicesEnabled(context)
            // Newly granted while a walk is live: restart the service so
            // the step listener registers now, instead of on next launch.
            if (granted && !wasGranted && session != null) {
                TrackingService.start(context, liveWalk = true)
            }
        } catch (_: Exception) {
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        refreshStepAvailability()
        // L-7: the share chooser is an external activity — returning
        // from it resumes this screen, which releases the share guard.
        shareBusy = false
    }

    // Tick: refresh the session and the timer — ONLY while a live walk is
    // actually running. The old loop polled forever: on the finished
    // summary and on the loading / no-session screens too. Stopping here also
    // keeps a finished walk's summary (and its finishedWalk state) from
    // being disturbed by further reloads.
    val isLiveWalk = session != null && !finishDone && finishedWalk == null
    LaunchedEffect(isLiveWalk) {
        while (isLiveWalk) {
            delay(if (session?.paused == true) 5_000L else 1_000L)
            nowMs = System.currentTimeMillis()
            // A failed reload keeps the last known state and must never
            // kill the tick loop (same guard as the Home tick) — one DB
            // throw used to freeze the timer.
            try {
                session = repository.getLiveSession()
                // Re-entry / rotation recovery: never let the in-screen paused
                // total fall behind the persisted one.
                totalPausedMs = maxOf(totalPausedMs, session?.totalPausedMs ?: 0L)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    // While the pre-start screen is showing, poll for a session
    // created elsewhere (a Buddy walk accepted on another
    // screen, or the notification action) and adopt it. It
    // never creates a session itself.
    // A failed poll keeps the last known state and never kills the loop.
    // (Uses session directly — the `s` alias is declared further below.)
    val awaitingSession = sessionLoaded && session == null && !finishDone &&
        finishedWalk == null && !loadError && !starting
    LaunchedEffect(awaitingSession) {
        while (awaitingSession) {
            delay(1_000L)
            try {
                val found = repository.getLiveSession()
                if (found != null) {
                    session = found
                    sawSession = true
                    startError = ""
                    // L-1: the adopted walk supersedes a stale finish
                    // error — "No walk is running" is false once one is.
                    finishError = ""
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    // H11 / N2 / R3-12: the open paused interval is seeded from the
    // session's persisted pausedSinceMs (the Repository half owns it),
    // never from "now" on re-entry — otherwise a pause that started
    // before this screen opened is under-counted and the timer over-counts
    // walking time. On resume the interval is NOT added here: the
    // Repository banks it atomically with the paused-flag flip in
    // setLivePaused, so by the time this effect sees paused=false the
    // persisted totalPausedMs already includes it — adding it again
    // (as the old code did, racing the tick's maxOf sync) double-counted
    // the just-ended interval. Sync to the banked value instead.
    LaunchedEffect(session?.paused) {
        val sess = session
        if (sess?.paused == true) {
            if (pausedSinceMs == null) {
                pausedSinceMs = sess.pausedSinceMs.takeIf { it > 0L }
                    ?: System.currentTimeMillis()
            }
        } else if (pausedSinceMs != null) {
            totalPausedMs = maxOf(totalPausedMs, sess?.totalPausedMs ?: 0L)
            pausedSinceMs = null
        }
    }

    // A new walk resets the paused-time and GPS-latch state. The paused
    // total is seeded from the session's persisted totalPausedMs (0 for a
    // genuinely new walk, the restored value after rotation / re-entry).
    LaunchedEffect(session?.startedAt) {
        val sess = session
        // B14: any live session seen this entry means a later
        // null is an ended walk, not a fresh entry to auto-start.
        if (sess != null) sawSession = true
        totalPausedMs = sess?.totalPausedMs ?: 0L
        // R3-12: a paused walk re-entered mid-pause re-seeds its open
        // interval from the persisted pause start — it is not "now".
        pausedSinceMs = if (sess?.paused == true) {
            sess.pausedSinceMs.takeIf { it > 0L }
        } else null
        gpsReliable = false
    }

    // M16: resolve the buddy's display name for a Buddy walk, and
    // (M-AJOR-2) the cloud request doc id for a cloud walk. The
    // three states (buddyName / cloudRequestId / isCloudWalk) are
    // keyed on the session identity above (MAJOR-1, fourth fix):
    // when a new session appears they reset to null/false
    // synchronously DURING composition, so the first frame after a
    // direct session swap can never render the previous walk's name
    // or cloud link against the new session's buddy id. Clearing
    // them at the top of this effect runs AFTER composition and is
    // one frame too late on its own — it stays only as a redundant
    // safeguard (it also covers the myUid-change re-run, where the
    // keys do not change). The summary / rating do NOT need the name
    // after the session is gone — finishWalk() snapshots it into
    // finishedBuddyName before the session nulls.
    // A cloud walk's buddyId is the partner's Firebase uid — it has no
    // local walker row, so getWalker() returns null and the name must
    // come from the request doc instead (the other party's
    // creator/accepter name). The doc id travels via the
    // SharedPreferences link BuddyScreen stored at walk start; it is
    // only trusted when its stored start time matches this session's
    // startedAt, so a stale link from an earlier walk can never open
    // the wrong chat. The request is found in observeMyRequests (it
    // merges requests I created or accepted, so the live walk's
    // request is always there); the first() predicate waits for an
    // emission that actually contains it, because the first emission
    // can be a partial merge from one side only. If the request
    // cannot be read within 10 s (offline, missing composite index,
    // timeout) the name stays unresolved and the Message button stays
    // hidden — never a fabricated name, never a dead button — and the
    // same chat is still reachable from Buddy's accepted card.
    LaunchedEffect(session?.buddyId, session?.startedAt, myUid) {
        // MAJOR-1: clear the previous walk's name and cloud link
        // FIRST, before resolving this session's. This is only a
        // redundant safeguard now — the keyed remember above already
        // reset them synchronously at composition when the session
        // identity changed, which is what actually closes the
        // first-frame window (an effect runs after composition, so
        // clearing here alone is one frame too late). It still
        // matters for re-runs where the keys do not change (myUid
        // change). finishedBuddyName already holds the finished
        // walk's name for the summary/rating, so clearing here
        // cannot lose it.
        buddyName = null
        isCloudWalk = false
        cloudRequestId = null
        val id = session?.buddyId
        val startedAt = session?.startedAt
        if (id == null || startedAt == null) {
            return@LaunchedEffect
        }
        val prefs = context.getSharedPreferences(
            LIVE_CLOUD_REQUEST_PREFS, Context.MODE_PRIVATE
        )
        val storedId = prefs.getString(KEY_LIVE_CLOUD_REQUEST_ID, null)
        val storedStartedAt = prefs.getLong(KEY_LIVE_CLOUD_REQUEST_STARTED_AT, 0L)
        if (storedId != null && storedStartedAt == startedAt) {
            // LOW-3: identity guard at write time — this effect run
            // belongs to the session (id, startedAt) it captured
            // above. These two writes run before the first
            // suspension, so the guard is trivially true here; it
            // states the invariant at the write site (it is
            // load-bearing at the partner-name write below, where a
            // Firestore emission can resume this effect after the
            // session changed but before cancellation lands).
            if (session?.buddyId == id && session?.startedAt == startedAt) {
                cloudRequestId = storedId
                // MAJOR-1: this session is a cloud walk — from here on
                // the partner's uid is never a chat target (see the
                // Message button below); only cloudRequestId opens the
                // real chat.
                isCloudWalk = true
            }
            val uid = myUid
            if (uid != null) {
                try {
                    val request = withTimeoutOrNull(10_000L) {
                        firestore.observeMyRequests(uid).first { result ->
                            result.getOrNull()?.any { it.id == storedId } == true
                        }.getOrNull()?.firstOrNull { it.id == storedId }
                    }
                    val partnerName = request
                        ?.let { if (it.creatorUid == uid) it.accepterName else it.creatorName }
                        ?.takeIf { it.isNotBlank() }
                    // LOW-3: identity guard at write time — the
                    // await above suspends, so a Firestore emission
                    // for the OLD request can resume this effect
                    // after the session changed but before
                    // cancellation lands. Without the guard the old
                    // partner's name would be written into the new
                    // session's (keyed) state after the new effect's
                    // top-clear, surviving into the first frame.
                    if (partnerName != null &&
                        session?.buddyId == id &&
                        session?.startedAt == startedAt
                    ) {
                        buddyName = partnerName
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Name unresolved: the Message button stays hidden
                    // (see above); the walk itself keeps working.
                }
            }
            return@LaunchedEffect
        }
        // Local walk: no cloud link belongs to this session.
        // isCloudWalk was already cleared at the top of this effect;
        // set it explicitly so the branch reads true on its own.
        cloudRequestId = null
        isCloudWalk = false
        try {
            // R51/D6: a blank walker name is null here, so every
            // downstream use (finish name, rate title, "Walking with …"
            // card) takes its null branch — generic title / hidden line —
            // instead of rendering a blank hole.
            // LOW-3: same identity guard as the cloud name write
            // above — getWalker() suspends, so this write can also
            // land after a session change; without it the old
            // walker's name would be written into the new session's
            // (keyed) state after the new effect's top-clear.
            val walkerName = features.getWalker(id)?.name?.takeIf { it.isNotBlank() }
            if (session?.buddyId == id && session?.startedAt == startedAt) {
                buddyName = walkerName
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    // SOS location line, refreshed each time the SOS card opens (M5).
    LaunchedEffect(sosOpen) {
        if (sosOpen) sosLocationStatus = SosHelper.locationStatus(context)
    }

    fun startSoloWalk() {
        if (starting) return
        starting = true
        startError = ""
        // L-1: starting a new walk supersedes a stale finish error from
        // the previous walk — it must not linger into the new walk.
        finishError = ""
        scope.launch {
            try {
                // Never upsert over an existing session: if a Buddy walk
                // was just created, adopt it instead of overwriting it
                // with a solo walk.
                val existing = repository.getLiveSession()
                if (existing != null) {
                    session = existing
                    sawSession = true
                } else {
                    repository.startLiveWalk(WalkKind.SOLO, null, null)
                    // B0: live-walk start — location type claimable
                    // when granted + on; without it the walk still
                    // counts steps and the GPS card explains why
                    // there is no route (or, with neither permission,
                    // the start is refused and both cards show).
                    TrackingService.start(context, liveWalk = true)
                    session = repository.getLiveSession()
                    if (session != null) sawSession = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // H9: never show a raw exception — a localised, actionable error.
                startError = "failed"
            } finally {
                starting = false
            }
        }
    }

    // M4/walk-start: ask for notifications in context at the first
    // walk start if the Home card has not resolved it yet (the
    // same-session onboarding gap), then start regardless of answer.
    fun requestStartSoloWalk() {
        if (starting || notificationPermissionBusy) return
        val needsNotificationPrompt =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context, Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED &&
                !ContextualPromptPrefs.read(context)
                    .notificationsPromptResolved
        if (needsNotificationPrompt) {
            notificationExplainer = true
        } else {
            startSoloWalk()
        }
    }
    LaunchedEffect(notificationStartTick) {
        if (notificationStartTick > 0) startSoloWalk()
    }

    // B15: first-walk location explainer, once ever, after the
    // walk has started and only when the fine-location
    // permission GPS needs is missing. The shown flag is
    // persisted before the sheet opens, so Allow / Later /
    // process death all count as shown; later walks never
    // re-prompt from here (the GPS banner's Allow button still
    // opens the explainer on demand). Keyed on the session
    // identity: revoking the permission mid-walk does not
    // re-trigger it for the same walk.
    LaunchedEffect(session?.startedAt) {
        if (session == null || finishDone || finishedWalk != null) {
            return@LaunchedEffect
        }
        if (sosPrefs.getBoolean("live_location_explainer_shown", false)) {
            return@LaunchedEffect
        }
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted && !locationExplainer && !locationPermissionBusy) {
            sosPrefs.edit()
                .putBoolean("live_location_explainer_shown", true)
                .apply()
            locationExplainer = true
        }
    }

    fun shareWalk(steps: Int, km: Double, durationSec: Long, kcal: Double, estimated: Boolean = false) {
        // L-7: synchronous guard — set before startActivity, so a
        // same-frame double-tap cannot open two share choosers. Released
        // on resume (returning from the chooser) or on failure below.
        if (shareBusy) return
        shareBusy = true
        shareError = false
        try {
            // R15 H-7: plurals — shareWalk is a plain function (no
            // Composable receiver), so getQuantityString on the
            // context's resources; the raw step count is the quantity
            // and the formatted numbers stay the display args.
            val text = context.resources.getQuantityString(
                R.plurals.live_share_text_fmt,
                steps,
                formatNum(steps, arabic),
                formatKm(km, arabic),
                formatDuration(durationSec, arabic),
                formatKcal(kcal, arabic)
            ) + if (estimated) " " + context.getString(R.string.live_share_estimated) else ""
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            context.startActivityFromUi(
                Intent.createChooser(intent, context.getString(R.string.live_summary_share))
            )
        } catch (_: Exception) {
            // R8-13: no share target installed throws
            // ActivityNotFoundException — show the error instead of
            // crashing. L-7: release the guard so a retry is possible.
            shareError = true
            shareBusy = false
        }
    }

    fun finishWalk() {
        if (finishing || finishDone) return
        // Set the busy flag SYNCHRONOUSLY, before launching: the Finish
        // button reads it to disable itself, so a second tap in the same
        // frame can no longer start a second finish.
        finishing = true
        finishError = ""
        scope.launch {
            try {
                // Capture everything the summary needs BEFORE finishing:
                // finishLiveWalk clears the session row.
                val cur = session
                // Buddy completion: capture the request id BEFORE
                // finishLiveWalk() clears the session.
                val requestId = cur?.requestId
                val buddyIdAtFinish = cur?.buddyId
                val isBuddyAtFinish = cur?.kind == WalkKind.BUDDY.name
                // MINOR-2: capture the cloud link the same way — the
                // cloud request is completed from here too
                // (best-effort; BuddyScreen.reconcilePendingCloudRequest
                // stays the backstop for finishes that never resume
                // Buddy). cloudRequestId is this screen's own state;
                // myUid is the signed-in uid (null when signed out,
                // in which case there is no cloud walk to complete).
                val cloudIdAtFinish = cloudRequestId
                val uidAtFinish = myUid
                finishedCloudRequestId = cloudIdAtFinish
                finishedMyUid = uidAtFinish
                if (isBuddyAtFinish) {
                    // NEW-1: the buddy name is display-only — a Room
                    // throw from getWalker must not abort the finish
                    // (same guard as the M16 effect above and the buddy
                    // completion below). On a throw the name falls back
                    // to the already-known buddyName and the finish
                    // proceeds; CancellationException still rethrows,
                    // matching both sibling guards.
                    finishedBuddyName = try {
                        buddyName
                            ?: buddyIdAtFinish?.let { features.getWalker(it)?.name?.takeIf { n -> n.isNotBlank() } }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        buddyName
                    }
                }
                // End walk stops exact-location sharing + deletes
                // the live document before completing the request.
                liveLocationSession.stopSharing(clearConsent = true)
                liveLocationSession.clearSessionPrefs()
                val saved = repository.finishLiveWalk()
                // A1-N4 / D3: the walk is finished either way — drop any
                // stale auto-resume failure here, before the saved check,
                // so a "no-session" finish failure does not leave the flag
                // for the next walk's first pause (symmetry with
                // discardWalk, which clears on its own end path). The
                // service also clears it in endLiveWalk; this covers a
                // STOP intent that never arrives. A throw above keeps the
                // flag, correctly — the walk is still running then.
                TrackingService.clearAutoResumeFailed()
                if (saved != null) {
                    // R8-16: set the summary FIRST — the buddy completion
                    // below is best-effort, and if it throws
                    // CancellationException AFTER the finish succeeded,
                    // the CE rethrows before the summary was ever set, so
                    // the user never saw it and a second Finish tap yields
                    // "no-session". With the summary set first, the CE
                    // still propagates but the summary stays visible.
                    // N2: the summary shows the Repository-computed
                    // duration (saved.durationSec, paused-adjusted in
                    // finishLiveWalk) directly — never recompute it from
                    // the UI's paused total, which double-counts the
                    // just-ended open interval.
                    finishedDurationSec = saved.durationSec.toLong()
                    finishedWalk = saved
                    // D-NEW-A: snapshot the finished distance + the
                    // GPS-vs-estimated flag NOW, while gpsReliable and
                    // the saved walk still hold this walk's values.
                    // session = null below re-runs the startedAt effect,
                    // which resets gpsReliable — the summary reads only
                    // this snapshot afterwards, so it can never flip.
                    finishedIsGps = gpsReliable && (saved.gpsKm ?: 0.0) > 0.0
                    finishedKm = if (finishedIsGps) saved.gpsKm!!
                    else Constants.kmForSteps(saved.steps)
                    // Mini-map from the SAVED walk's route, not the
                    // in-memory session state (which is already cleared).
                    finishedSegments = repository.decodeSegments(saved.routeJson)
                    finishDone = true
                    // H13: exactly one STOP, and the service finishes
                    // nothing when no session exists — so the walk can
                    // never be saved twice.
                    if (!stopSent) {
                        stopSent = true
                        sendServiceAction(context, "STOP")
                    }
                    session = null
                    // Buddy completion trigger: the accepted request is
                    // done once its walk is finished. Fall back to the
                    // accepted request for the same buddy when the
                    // session carried no request id.
                    if (isBuddyAtFinish) {
                        try {
                            if (requestId != null) {
                                features.completeBuddyRequest(requestId)
                            } else if (buddyIdAtFinish != null) {
                                val accepted = features.requestsPage(500, 0)
                                    .firstOrNull {
                                        it.status == RequestStatus.ACCEPTED.name &&
                                            it.acceptedBy == buddyIdAtFinish
                                    }
                                if (accepted != null) {
                                    features.completeBuddyRequest(accepted.id)
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                        }
                    }
                    // MINOR-2: mark the cloud request COMPLETED here as
                    // well — waiting for Buddy to resume would leave it
                    // ACCEPTED forever when the user finishes and leaves
                    // by any path that doesn't resume Buddy. Best-effort:
                    // completeRequest returns false (offline, already
                    // completed, not a participant) and reconcile retries
                    // on the next Buddy visit; the walk itself is already
                    // saved, so a failure here never fails the finish.
                    // On success the prefs link is cleared here too
                    // (and on any terminal status, LOW-1 below):
                    // once the request is COMPLETED it returns false
                    // forever — leaving the link would run a doomed
                    // transaction + Log.w on every Buddy refresh/resume.
                    if (cloudIdAtFinish != null && uidAtFinish != null) {
                        try {
                            val completed =
                                firestore.completeRequest(cloudIdAtFinish, uidAtFinish)
                            // LOW-1 (fifth fix): clear the link not
                            // only on success but when the request is
                            // already in a terminal state (COMPLETED
                            // by a reconcile, or CANCELLED/EXPIRED
                            // while the walk was live) — completeRequest
                            // returns false for all of them, and
                            // keeping the link would make reconcile run
                            // a doomed transaction + Log.w on every
                            // Buddy refresh/resume forever. Keep the
                            // link only when the status read fails
                            // (null) or the request is still
                            // ACCEPTED/OPEN, i.e. retryable.
                            val terminal = !completed && firestore.getRequestStatus(
                                cloudIdAtFinish
                            ) in setOf(
                                RequestStatus.COMPLETED.name,
                                RequestStatus.CANCELLED.name,
                                RequestStatus.EXPIRED.name
                            )
                            if (completed || terminal) {
                                context.getSharedPreferences(
                                    LIVE_CLOUD_REQUEST_PREFS, Context.MODE_PRIVATE
                                ).edit()
                                    .remove(KEY_LIVE_CLOUD_REQUEST_ID)
                                    .remove(KEY_LIVE_CLOUD_REQUEST_STARTED_AT)
                                    .apply()
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                        }
                    }
                } else {
                    finishError = "no-session"
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The walk stays running and the steps stay safe: the user taps again.
                finishError = "failed"
            } finally {
                finishing = false
            }
        }
    }

    // Partner sync: if the other walker finishes/cancels the cloud
    // walk, finish this phone immediately too and show the summary.
    LaunchedEffect(cloudRequestId, myUid, session?.startedAt) {
        val requestId = cloudRequestId ?: return@LaunchedEffect
        val uid = myUid ?: return@LaunchedEffect
        if (session == null) return@LaunchedEffect
        try {
            firestore.observeMyRequests(uid).collect { result ->
                val request = result.getOrNull()
                    ?.firstOrNull { it.id == requestId }
                    ?: return@collect
                if (request.status in setOf(
                        RequestStatus.COMPLETED.name,
                        RequestStatus.CANCELLED.name
                    ) && session != null && !finishing && !finishDone &&
                    finishedWalk == null
                ) {
                    partnerEndedWalk = true
                    finishWalk()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Offline: local walk continues; Buddy reconcile is backstop.
        }
    }

    fun togglePause(onDone: ((Boolean) -> Unit)? = null) {
        val cur = session ?: return
        if (pauseBusy) return
        // Busy synchronously so the button disables on the first tap.
        pauseBusy = true
        pauseError = ""
        scope.launch {
            val wantPaused = !cur.paused
            try {
                if (wantPaused) {
                    repository.setLivePaused(true)
                    sendServiceAction(context, "PAUSE")
                } else {
                    repository.setLivePaused(false)
                    sendServiceAction(context, "RESUME")
                }
                // R3-1: keep polling until the reloaded paused flag
                // matches the requested state (bounded ~1 s) — a single
                // 300 ms retry left a stale label with no error when
                // the write landed late. On a lasting mismatch the
                // error below stays visible instead of silently
                // clearing busy and showing the old state.
                var reloaded = repository.getLiveSession()
                var attempts = 0
                while (reloaded?.paused != wantPaused && attempts < 4) {
                    delay(250L)
                    attempts++
                    reloaded = repository.getLiveSession()
                }
                // Never assign a null reload over the live session.
                if (reloaded != null) session = reloaded
                if (reloaded?.paused == wantPaused) {
                    pauseError = ""
                    // L-4: a successful manual resume clears the
                    // auto-resume failure flag (the service only clears
                    // it on a sensor auto-resume success, which never
                    // comes once the user resumed by hand).
                    if (!wantPaused) TrackingService.clearAutoResumeFailed()
                    onDone?.invoke(true)
                } else {
                    pauseError = if (wantPaused) "pause" else "resume"
                    onDone?.invoke(false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // M9: pause/resume now has the same visible busy + error
                // state as Finish, instead of failing silently.
                pauseError = if (wantPaused) "pause" else "resume"
                onDone?.invoke(false)
            } finally {
                pauseBusy = false
            }
        }
    }

    fun discardWalk() {
        if (discarding) return
        // Busy synchronously so a second tap cannot discard twice.
        discarding = true
        discardError = ""
        scope.launch {
            try {
                // Sync partner: cancelling/discarding ends cloud walk.
                val cloudId = cloudRequestId
                val uid = myUid
                liveLocationSession.stopSharing(clearConsent = true)
                liveLocationSession.clearSessionPrefs()
                if (cloudId != null && uid != null) {
                    try { firestore.cancelRequest(cloudId, uid) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { }
                }
                repository.discardLiveWalk()
                // Discard must also stop GPS and clear any pending
                // Still-Walking prompt: STOP ends the live walk in the
                // service (GPS off, prompt stamp cleared) while the
                // service itself keeps counting background steps.
                sendServiceAction(context, "STOP")
                TrackingService.clearAutoPause()
                // D3: discard ends the walk too — clear the stale
                // auto-resume failure flag with it (the STOP above
                // also clears it service-side when it arrives).
                TrackingService.clearAutoResumeFailed()
                showDiscardConfirm = false
                onWalkFinished()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Close the sheet AND show the error — never leave the
                // error hidden behind the open sheet.
                showDiscardConfirm = false
                discardError = "failed"
            } finally {
                discarding = false
            }
        }
    }

    val s = session
    val routeSegments = remember(s?.routeJson) {
        repository.decodeSegments(s?.routeJson)
    }
    // Flattened for counts/last-point logic; the maps draw segments.
    val routePoints = remember(routeSegments) { routeSegments.flatten() }
    var mapFallbackCenter by remember {
        mutableStateOf(lastKnownMapCenter(context))
    }
    // Keep acquiring a real fix while the route is still empty, so
    // the map centres at street zoom as soon as any provider answers
    // instead of sitting on the country view with "Waiting for GPS".
    LaunchedEffect(
        s?.startedAt, routePoints.isEmpty(),
        locationPermissionGranted, locationServicesOn
    ) {
        if (routePoints.isNotEmpty() ||
            !locationPermissionGranted || !locationServicesOn
        ) return@LaunchedEffect
        lastKnownMapCenter(context)?.let { mapFallbackCenter = it }
        while (routePoints.isEmpty()) {
            val fix = try {
                acquireFreshFix(context)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (fix != null) {
                mapFallbackCenter = fix.latitude to fix.longitude
                saveMapCenter(context, fix.latitude, fix.longitude)
                break
            }
            delay(5_000L)
        }
    }
    LaunchedEffect(routePoints.lastOrNull()) {
        routePoints.lastOrNull()?.let { (lat, lng) ->
            saveMapCenter(context, lat, lng)
        }
    }
    LaunchedEffect(routePoints.size, s?.gpsKm) {
        if (routePoints.size >= 2 && (s?.gpsKm ?: 0.0) > 0.0) gpsReliable = true
    }
    // R4-4: the open paused interval is clamped like Home's (coerceIn
    // 0..walk-so-far) — nowMs ticks only every 5 s while paused, so an
    // unclamped interval could go ~5 s negative and briefly over-count
    // walking time.
    val pausedMsNow = totalPausedMs +
        if (s?.paused == true && pausedSinceMs != null) {
            (nowMs - pausedSinceMs!!).coerceIn(
                0L, (nowMs - s.startedAt).coerceAtLeast(0L)
            )
        } else 0L
    val elapsedSec = if (s != null) {
        ((nowMs - s.startedAt - pausedMsNow) / 1000).coerceAtLeast(0)
    } else 0L
    val steps = s?.steps ?: 0
    // CRITICAL: fully null-safe — after finishWalk() sets session=null
    // this line runs on every composition and must never force-unwrap
    // the session. D-NEW-A: gpsReliable does NOT survive the finish —
    // the startedAt effect resets it when session nulls — but this
    // live-only line is unaffected: the finished summary reads the
    // finishedKm / finishedIsGps snapshot taken in finishWalk().
    val distanceKm = if (gpsReliable) s?.gpsKm ?: Constants.kmForSteps(steps)
    else Constants.kmForSteps(steps)
    // Live kcal uses the same walk formula as the summary:
    // step kcal plus GPS-excess kcal, so a GPS-only walk does
    // not show 0 live and a positive number at finish.
    val kcal = Constants.kcalForWalk(
        steps,
        if (gpsReliable) s?.gpsKm else null,
        profile?.weightKg ?: Constants.DEFAULT_WEIGHT_KG
    )
    // R8-8: gpsState / lastAutoPauseAt are StateFlows in the service —
    // collected as state, so the GPS card and the "Still walking?"
    // dialog appear the moment they change instead of on the next tick.
    val gpsState by TrackingService.gpsState.collectAsState()
    // A1-N3: self-clear for the GPS Retry guard — start() fires an
    // intent with no callback, so a 2 s window is the "starting"
    // feedback and the button can never stick disabled.
    LaunchedEffect(gpsRetryBusy) {
        if (gpsRetryBusy) {
            delay(2_000L)
            gpsRetryBusy = false
        }
    }
    // L-4: auto-resume DB failure — surfaced below as a warning instead
    // of a paused walk that silently gains steps.
    val autoResumeFailed by TrackingService.autoResumeFailed.collectAsState()
    val isBuddyWalk = s?.kind == WalkKind.BUDDY.name

    // H5: "Still walking?" only for an AUTO-pause stamp, never a manual
    // pause, and a new stamp re-prompts on a later auto-pause. The dialog
    // is NOT dismissed when "No, finish" is tapped — it stays until the
    // finish actually succeeds (finishDone hides it).
    val autoPauseAt by TrackingService.lastAutoPauseAt.collectAsState()
    // B17: never stack this dialog over the location explainer,
    // an in-flight location permission prompt, the SOS card, or
    // the discard confirm — it waits underneath and appears
    // once that overlay closes (the stamp is not consumed).
    val showStillWalking = shouldShowStillWalking(
        base = s != null && s.paused && !finishDone &&
            finishedWalk == null && autoPauseAt > 0L &&
            stillWalkingDismissedFor != autoPauseAt,
        locationExplainer = locationExplainer,
        locationPermissionBusy = locationPermissionBusy,
        sosOpen = sosOpen,
        showDiscardConfirm = showDiscardConfirm,
        finishConfirmOpen = finishConfirmOpen
    )

    // M1: shared load retry — the loading branch and the no-session
    // branch both offer it. D5: synchronous guard — `enabled` only
    // takes effect after recomposition, so a same-frame double-tap
    // used to reach the handler twice and launch two loadInitial()
    // calls. D-NEW-1: the guard is now startLoad() itself (it returns
    // false while a load is in flight, and the button is disabled
    // while loadBusy), so a Retry can never launch a second concurrent
    // load — including a Retry tapped while the previous attempt is
    // still hung, which used to overlap it. A1-N2: re-arms the stall
    // guard for this attempt.
    val retryLoad: () -> Unit = {
        startLoad()
    }

    // R3a: the live walk renders the stateless design
    // content (map 45% + panel); finished / loading /
    // no-session states keep the column below. All service,
    // session and SOS logic stays in this wrapper.
    val liveSession = s
    if (finishedWalk == null && liveSession != null &&
        sessionLoaded && !starting
    ) {
        val shownBuddyName = if (isBuddyWalk) buddyName else null
        val chatTarget = if (isCloudWalk) cloudRequestId else liveSession.buddyId
        val chatOpener = onOpenChat
        LiveWalkContent(
            state = LiveWalkState(
                arabic = arabic,
                elapsedSec = elapsedSec,
                distanceKm = distanceKm,
                distanceIsGps = gpsReliable,
                steps = steps,
                kcal = kcal,
                paused = liveSession.paused,
                autoPaused = liveSession.paused && autoPauseAt > 0L,
                autoResumeFailed = autoResumeFailed,
                gpsState = when (gpsState) {
                    TrackingService.GPS_OFF -> LiveGpsState.OFF
                    TrackingService.GPS_NO_PERMISSION ->
                        LiveGpsState.NO_PERMISSION
                    TrackingService.GPS_ERROR -> LiveGpsState.ERROR
                    TrackingService.GPS_PAUSED_BACKGROUND ->
                        LiveGpsState.PAUSED_BACKGROUND
                    else -> LiveGpsState.OK
                },
                stepSensorAvailable = stepSensorAvailable,
                activityGranted = activityGranted,
                buddyName = shownBuddyName,
                canOpenChat = chatOpener != null &&
                    shownBuddyName != null && chatTarget != null,
                pauseBusy = pauseBusy,
                pauseError = pauseError,
                finishing = finishing,
                finishError = finishError,
                discardError = discardError,
                shareBusy = shareBusy,
                shareError = shareError,
                gpsRetryBusy = gpsRetryBusy,
                activityPermissionBusy = activityPermissionBusy,
                locationPermissionBusy = locationPermissionBusy,
                contactsCount = contacts.size,
                sosOpen = sosOpen,
                stillWalkingPrompt = showStillWalking
            ),
            callbacks = LiveWalkCallbacks(
                onTogglePause = { togglePause() },
                onFinish = { finishWalk() },
                onDiscardRequest = { showDiscardConfirm = true },
                onShare = {
                    shareWalk(
                        steps, distanceKm, elapsedSec, kcal,
                        estimated = !gpsReliable
                    )
                },
                onOpenChat = {
                    if (chatOpener != null && shownBuddyName != null &&
                        chatTarget != null
                    ) {
                        chatOpener(chatTarget, shownBuddyName)
                    }
                },
                onAllowSteps = {
                    if (!activityPermissionBusy) {
                        activityPermissionBusy = true
                        try {
                            activityPermissionLauncher.launch(
                                Manifest.permission.ACTIVITY_RECOGNITION
                            )
                        } catch (_: Exception) {
                            activityPermissionBusy = false
                        }
                    }
                },
                onOpenAppSettings = {
                    context.startActivityFromUi(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts(
                                "package", context.packageName, null
                            )
                        )
                    )
                },
                onGpsRetry = {
                    if (!gpsRetryBusy) {
                        gpsRetryBusy = true
                        TrackingService.start(context, liveWalk = true)
                    }
                },
                onAllowLocation = {
                    if (!locationPermissionBusy) {
                        // B15: an on-demand explainer counts as
                        // the once-ever showing too.
                        sosPrefs.edit()
                            .putBoolean(
                                "live_location_explainer_shown", true
                            )
                            .apply()
                        locationExplainer = true
                    }
                },
                onOpenLocationSettings = {
                    context.startActivityFromUi(
                        Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                    )
                },
                onSosTrigger = {
                    sosOpen = true
                    drillResult = ""
                    drillNames = emptyList()
                    drillChannel = null
                    drillPreview = ""
                },
                onFinishConfirmChange = { finishConfirmOpen = it },
                // FINAL-3 (FIX-M51 #4) banner actions: Yes marks
                // the prompt dismissed only after the resume
                // actually succeeds (a failed resume re-prompts);
                // No finishes and the banner stays until the
                // finish succeeds (finishDone hides it).
                onStillWalkingYes = {
                    togglePause(onDone = { ok ->
                        if (ok) stillWalkingDismissedFor = autoPauseAt
                    })
                },
                onStillWalkingNo = { finishWalk() }
            ),
            mapContent = {
                if (isCloudWalk && cloudRequestId != null &&
                    myUid != null
                ) {
                    LiveLocationMap(
                        session = liveLocationSession,
                        routeSegments = routeSegments,
                        fallbackCenter = mapFallbackCenter,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    com.mashy.walkers.ui.LiveRouteMap(
                        segments = routeSegments,
                        fallbackCenter = mapFallbackCenter,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            },
            liveLocationContent = {
                if (isCloudWalk && cloudRequestId != null &&
                    myUid != null
                ) {
                    LiveLocationControls(
                        session = liveLocationSession,
                        arabic = arabic,
                        walking = true,
                        onPromptYes = {},
                        onPromptNo = {}
                    )
                }
            },
            sosContent = {
                if (sosOpen) {
        SosCard(
            contacts = contacts,
            arabic = arabic,
            sosLocationStatus = sosLocationStatus,
            drillResult = drillResult,
            drillNames = drillNames,
            drillChannel = drillChannel,
            drillPreview = drillPreview,
            drillBusy = drillBusy,
            onDrill = {
                if (drillBusy) return@SosCard
                // R10-8: set the busy flag SYNCHRONOUSLY, before
                // launching — same pattern as finishWalk.
                drillBusy = true
                // M6: a real drill — lists who would be alerted.
                scope.launch {
                    try {
                        val drill = SosHelper.drill(context)
                        // Display exactly what drill() returned,
                        // not the contacts Flow (which may have changed
                        // since the drill ran).
                        drillNames = drill.names
                        drillChannel = drill.channel
                        drillPreview = drill.messagePreview
                        drillResult = if (drill.names.isEmpty()) "none" else "done"
                    } catch (e: CancellationException) {
                        // R8-11: never swallow cancellation.
                        throw e
                    } catch (_: Exception) {
                        // R8-11: a DB error is NOT "no contacts" —
                        // report it as a distinct failure so the UI
                        // does not misreport it.
                        drillNames = emptyList()
                        drillChannel = null
                        drillPreview = ""
                        drillResult = "failed"
                    } finally {
                        drillBusy = false
                    }
                }
            },
            onDrillResultChange = { drillResult = it },
            onAddContact = { name, phone ->
                features.addContact(name, phone)
            },
            onClose = { sosOpen = false }
        )
                }
            }
        )
        if (locationExplainer) {
            PermissionExplainerSheet(
                permission = MashyPermission.LOCATION,
                onAllow = {
                    locationExplainer = false
                    if (!locationPermissionBusy) {
                        locationPermissionBusy = true
                        try {
                            locationPermissionLauncher.launch(
                                Manifest.permission.ACCESS_FINE_LOCATION
                            )
                        } catch (_: Exception) {
                            locationPermissionBusy = false
                        }
                    }
                },
                onLater = { locationExplainer = false }
            )
        }
    } else {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MashyScreenSidePadding, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Defect 8: the shared headlineMedium screen title, one line (D12).
        Text(
            // F10: the finish summary is not a live walk — its
            // headline is the summary title, not «مشي مباشر».
            text = stringResource(
                if (finishedWalk != null) R.string.live_summary_title
                else R.string.live_title
            ),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )

        if (finishedWalk != null) {
            // H1: in-screen finish summary (no new Nav destination).
            // Visible immediately — this is also the "Walk saved." the
            // user never saw before (M8). Only Done pops the screen.
            val fw = finishedWalk!!
            val fwSteps = fw.steps
            // D-NEW-A: the finished distance comes from the snapshot
            // taken in finishWalk() — never recomputed from gpsReliable,
            // which the startedAt effect resets when session nulls.
            // F5: effective km / walk kcal. The GPS figure only
            // counts when the finish snapshot marked it reliable
            // (finishedIsGps) — an unreliable gpsKm must not inflate
            // the summary, share text or kcal.
            val fwGpsKm = if (finishedIsGps) fw.gpsKm else null
            val fwKm = Constants.effectiveWalkKm(fwSteps, fwGpsKm)
            val fwKcal = Constants.kcalForWalk(
                fwSteps, fwGpsKm,
                profile?.weightKg ?: Constants.DEFAULT_WEIGHT_KG
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.live_finish_done),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            if (partnerEndedWalk) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.live_partner_ended),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(MashyCardGap))
            // B18: redesigned summary — steps as the hero
            // number, then distance / time / kcal tiles.
            // Labels reuse existing strings (Egyptian Arabic
            // where they already are: live_steps, live_time,
            // his_stat_calories); only the short-walk note
            // below is new.
            val summaryColors = LocalMashyColors.current
            MashyCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector =
                            Icons.AutoMirrored.Filled.DirectionsWalk,
                        contentDescription = null,
                        tint = summaryColors.metricSteps,
                        modifier = Modifier.size(32.dp)
                    )
                    Spacer(modifier = Modifier.height(MashySpacing.xs))
                    FitText(
                        text = formatNum(fwSteps, arabic),
                        style = displayNumberStyle(arabic),
                        color = summaryColors.onSurface,
                        minScale = 0.6f
                    )
                    FitText(
                        text = stringResource(R.string.live_steps),
                        style = MaterialTheme.typography.bodyMedium,
                        color = summaryColors.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.height(MashySpacing.s))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(
                    MashySpacing.s
                )
            ) {
                Box(Modifier.weight(1f)) {
                    MetricTile(
                        icon = Icons.Outlined.Place,
                        value = formatKm(fwKm, arabic) + " " +
                            stringResource(R.string.common_km),
                        label = stringResource(
                            if (finishedIsGps) {
                                R.string.live_gps_distance
                            } else {
                                R.string.live_estimated_distance
                            }
                        ),
                        color = summaryColors.metricDistance,
                        compact = true
                    )
                }
                Box(Modifier.weight(1f)) {
                    MetricTile(
                        icon = Icons.Outlined.Timer,
                        value = formatDuration(
                            finishedDurationSec, arabic
                        ),
                        label = stringResource(R.string.live_time),
                        color = summaryColors.metricActive,
                        compact = true
                    )
                }
                Box(Modifier.weight(1f)) {
                    MetricTile(
                        icon = Icons.Outlined.LocalFireDepartment,
                        value = formatKcal(fwKcal, arabic) + " " +
                            stringResource(R.string.common_kcal),
                        label = stringResource(
                            R.string.his_stat_calories
                        ),
                        color = summaryColors.metricCalories,
                        compact = true
                    )
                }
            }
            if (isShortWalk(fwSteps, fwKm)) {
                Spacer(modifier = Modifier.height(MashySpacing.s))
                Text(
                    text = stringResource(
                        R.string.live_summary_short_walk
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (finishedSegments.sumOf { it.size } >= 2) {
                Spacer(modifier = Modifier.height(MashyCardGap))
                SectionTitle(
                    text = stringResource(R.string.live_map_title),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(4.dp))
                // A finished route has no "current position" any more.
                // Defect 8: the map sits in a 16dp-rounded frame.
                Box(
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                ) {
                    com.mashy.walkers.ui.RouteMap(
                        segments = finishedSegments,
                        modifier = Modifier.fillMaxWidth().height(220.dp)
                    )
                }
            }
            // H3: star rating after a Buddy walk (rateWalker only accepts
            // a finished Buddy walk with this walker — enforced in Features).
            // The name comes from the captured finishedBuddyName, never a
            // raw walker id; with no name at all, a generic title is used.
            if (fw.kind == WalkKind.BUDDY.name && fw.buddyId != null) {
                Spacer(modifier = Modifier.height(16.dp))
                val rateName = finishedBuddyName ?: buddyName
                // Detect an already-saved cloud rating on entry:
                // show the rated state, never the form + an error
                // from re-submitting the deterministic doc.
                LaunchedEffect(finishedCloudRequestId, finishedMyUid) {
                    val cloudReq = finishedCloudRequestId
                    val uid = finishedMyUid
                    if (cloudReq != null && uid != null && !ratingSaved) {
                        val existing = firestore
                            .existingWalkerRatingStars(uid, fw.buddyId!!, cloudReq)
                        if (existing != null) {
                            ratingStars = existing
                            ratingSaved = true
                            ratingError = false
                        }
                    }
                }
                if (!ratingSaved) {
                Text(
                    text = if (rateName != null) {
                        stringResource(R.string.live_summary_rate_title, rateName)
                    } else {
                        stringResource(R.string.live_summary_rate_title_generic)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    for (star in 1..5) {
                        val selected = star <= ratingStars
                        // Every star stays a tappable button, selected or
                        // not: a failed tap used to trap the chosen star
                        // as a non-clickable display, so retry was
                        // impossible. After a saved rating all stars
                        // disable together into one consistent saved state.
                        OutlinedButton(
                            onClick = {
                                // fx_share: a rating is one-per-walk and
                                // cannot be changed, so a star tap only
                                // selects — saving needs the explicit
                                // Confirm rating button below.
                                if (ratingBusy || ratingSaved) return@OutlinedButton
                                ratingStars = star
                                ratingError = false
                            },
                            enabled = !ratingSaved && !ratingBusy,
                            modifier = Modifier.weight(1f).padding(horizontal = 2.dp)
                        ) {
                            Icon(
                                Icons.Filled.Star,
                                contentDescription = formatNum(star, arabic),
                                modifier = Modifier.size(if (selected) 28.dp else 20.dp),
                                tint = if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
                }
                if (!ratingSaved) {
                    Spacer(modifier = Modifier.height(8.dp))
                    androidx.compose.material3.OutlinedTextField(
                        value = ratingComment,
                        onValueChange = { ratingComment = it.take(300) },
                        label = { Text(stringResource(R.string.buddy_rate_comment_hint)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.fx_share_rate_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            // M-3: synchronous guard — `enabled` only
                            // takes effect after recomposition, so a
                            // same-frame double-tap must not launch
                            // two rateWalker calls.
                            if (ratingBusy || ratingSaved ||
                                ratingStars !in 1..5
                            ) return@OutlinedButton
                            val star = ratingStars
                            ratingError = false
                            ratingBusy = true
                            scope.launch {
                                try {
                                    val ok = try {
                                        val cloudReq = finishedCloudRequestId
                                        val uid = finishedMyUid
                                        if (cloudReq != null && uid != null) {
                                            firestore.submitWalkerRating(
                                                uid, fw.buddyId, cloudReq,
                                                profile?.name.orEmpty(), star,
                                                ratingComment
                                            )
                                        } else {
                                            features.rateWalker(
                                                fw.buddyId, fw.id, star
                                            )
                                        }
                                    } catch (e: CancellationException) {
                                        // R8-11: never swallow cancellation.
                                        throw e
                                    } catch (e: Exception) {
                                        false
                                    }
                                    if (ok) {
                                        ratingSaved = true
                                    } else {
                                        // N13: a failed rating must not
                                        // read as "rated" — clear the
                                        // selection, error is the retry cue.
                                        ratingStars = 0
                                        ratingError = true
                                    }
                                } catch (e: CancellationException) {
                                    ratingStars = 0
                                    ratingError = true
                                    throw e
                                } finally {
                                    // R9-4: reset on every path.
                                    ratingBusy = false
                                }
                            }
                        },
                        enabled = ratingStars in 1..5 && !ratingBusy,
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) {
                        Text(stringResource(R.string.fx_share_rate_confirm))
                    }
                }
                if (ratingSaved) {
                    SuccessText(stringResource(R.string.live_summary_rated))
                }
                if (ratingError) {
                    ErrorText(stringResource(R.string.live_summary_rate_error))
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            // F10: one primary action in the summary — Done below.
            // Share is secondary (outlined).
            OutlinedButton(
                onClick = { shareWalk(fwSteps, fwKm, finishedDurationSec, fwKcal, estimated = !finishedIsGps) },
                // L-7: disabled while a share is in flight (guarded in
                // shareWalk too — the enabled flag alone is not enough
                // for a same-frame double-tap).
                enabled = !shareBusy,
                // Defect 8: 56dp primary actions, like Home's.
                modifier = Modifier.fillMaxWidth().height(56.dp)
            ) {
                Icon(Icons.Filled.Share, contentDescription = null)
                Text(stringResource(R.string.live_summary_share))
            }
            if (shareError) {
                ErrorText(stringResource(R.string.live_share_error))
            }
            // D6: no finishError rendering here — this branch only
            // renders when finishedWalk != null, which finishWalk sets
            // only on success, while finishError is only set on
            // failure (and cleared at the start of every finish
            // attempt), so the two could never co-exist. The live
            // finishError renderings in the other branches stay.
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = onWalkFinished,
                modifier = Modifier.fillMaxWidth().height(56.dp)
            ) { Text(stringResource(R.string.common_done)) }
        } else if (loadError && s == null) {
            // B14: a failed load never auto-starts and never
            // spins forever — visible error + retry + Back.
            // Retrying the load re-arms the one auto-start
            // attempt (none was made under the load error).
            Spacer(modifier = Modifier.height(24.dp))
            ErrorText(stringResource(R.string.common_error))
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                // M1: shared retry (see retryLoad above).
                onClick = retryLoad,
                enabled = !loadBusy,
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.retry)) }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = onWalkFinished,
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.common_back)) }
        } else if (s == null && sessionLoaded && !starting) {
            // Pre-start: centre Walk lands here and creates no
            // session. The map shows only when permission is
            // granted AND location services are on; otherwise a
            // clear GPS-off / permission state replaces it.
            // Start remains available either way (steps-only
            // when GPS is unavailable).
            Spacer(modifier = Modifier.height(16.dp))
            if (locationPermissionGranted && locationServicesOn) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                        .clip(RoundedCornerShape(20.dp))
                ) {
                    com.mashy.walkers.ui.LiveRouteMap(
                        segments = emptyList(),
                        fallbackCenter = mapFallbackCenter,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                SuccessText(
                    stringResource(R.string.live_prestart_gps_ready)
                )
            } else {
                MashyCard {
                    Icon(
                        Icons.Outlined.Place,
                        contentDescription = null,
                        modifier = Modifier.size(40.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(
                            if (!locationServicesOn) {
                                R.string.live_gps_off
                            } else {
                                R.string.live_gps_no_permission
                            }
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(
                            // Distance is only estimated from
                            // steps when steps can actually be
                            // counted (sensor + activity
                            // permission); otherwise say plainly
                            // that distance will not be recorded
                            // (Claude d89ea53).
                            if (activityGranted &&
                                stepSensorAvailable == true
                            ) {
                                if (!locationServicesOn) {
                                    R.string.live_gps_off_body
                                } else {
                                    R.string
                                        .live_gps_no_permission_body
                                }
                            } else if (!locationServicesOn) {
                                R.string.live_gps_off_body_no_steps
                            } else {
                                R.string
                                    .live_gps_no_permission_body_no_steps
                            }
                        ),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = {
                            if (!locationServicesOn) {
                                context.startActivityFromUi(
                                    Intent(
                                        Settings.ACTION_LOCATION_SOURCE_SETTINGS
                                    )
                                )
                            } else if (!locationPermissionBusy) {
                                sosPrefs.edit()
                                    .putBoolean(
                                        "live_location_explainer_shown",
                                        true
                                    )
                                    .apply()
                                locationExplainer = true
                            }
                        },
                        enabled = locationServicesOn ||
                            !locationPermissionBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            stringResource(
                                if (!locationServicesOn) {
                                    R.string.live_gps_enable
                                } else {
                                    R.string.live_gps_allow
                                }
                            )
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(20.dp))
            Text(
                text = stringResource(R.string.live_start_confirm),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.fillMaxWidth(),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.live_start_confirm_body),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.fillMaxWidth()
            )
            if (!(activityGranted && stepSensorAvailable == true) &&
                !(locationPermissionGranted && locationServicesOn)
            ) {
                Spacer(modifier = Modifier.height(12.dp))
                ErrorText(
                    stringResource(
                        // No sensor: allowing activity cannot
                        // help, so the remedy is location only.
                        if (stepSensorAvailable == false) {
                            R.string
                                .live_prestart_timer_only_no_sensor
                        } else {
                            R.string.live_prestart_timer_only
                        }
                    )
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = { requestStartSoloWalk() },
                enabled = !starting && !notificationPermissionBusy,
                modifier = Modifier.fillMaxWidth().height(56.dp)
            ) { Text(stringResource(R.string.home_start_walk)) }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = onWalkFinished,
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.common_back)) }
            if (startError == "failed") {
                ErrorText(stringResource(R.string.live_start_error))
            }
            if (finishError == "failed") {
                ErrorText(stringResource(R.string.live_finish_error))
            } else if (finishError == "no-session") {
                ErrorText(stringResource(R.string.live_no_session))
            }
        } else if (!sessionLoaded || starting || s == null) {
            // Loading: initial load, or the brief auto-start
            // (B14) before the live walk renders. Back stays
            // available so a hung load/start is never a trap.
            Spacer(modifier = Modifier.height(24.dp))
            CircularProgressIndicator()
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                stringResource(R.string.loading),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(16.dp))
            OutlinedButton(
                onClick = onWalkFinished,
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.common_back)) }
        }
    }
    }

    if (s == null && locationExplainer) {
        PermissionExplainerSheet(
            permission = MashyPermission.LOCATION,
            onAllow = {
                locationExplainer = false
                if (!locationPermissionBusy) {
                    locationPermissionBusy = true
                    try {
                        locationPermissionLauncher.launch(
                            Manifest.permission.ACCESS_FINE_LOCATION
                        )
                    } catch (_: Exception) {
                        locationPermissionBusy = false
                    }
                }
            },
            onLater = { locationExplainer = false }
        )
    }

    if (s == null && notificationExplainer) {
        PermissionExplainerSheet(
            permission = MashyPermission.NOTIFICATIONS,
            onAllow = {
                notificationExplainer = false
                if (!notificationPermissionBusy) {
                    notificationPermissionBusy = true
                    try {
                        notificationPermissionLauncher.launch(
                            Manifest.permission.POST_NOTIFICATIONS
                        )
                    } catch (_: Exception) {
                        notificationPermissionBusy = false
                        notificationStartTick++
                    }
                }
            },
            onLater = {
                notificationExplainer = false
                ContextualPromptPrefs.recordNotificationsLater(context)
                notificationStartTick++
            }
        )
    }

    // H7: discard confirmation — nothing is discarded without a tap here.
    if (showDiscardConfirm) {
        ConfirmSheet(
            title = stringResource(R.string.live_discard_title),
            message = stringResource(R.string.live_discard_message),
            confirmLabel = stringResource(R.string.live_discard),
            // R6-8: close the sheet SYNCHRONOUSLY, before the discard
            // work runs — closing only inside discardWalk's coroutine
            // left a hung/cancelled coroutine's sheet open with a
            // permanently disabled Confirm. The one-shot guard resets
            // when the sheet leaves composition.
            onConfirm = {
                showDiscardConfirm = false
                discardWalk()
            },
            onDismiss = { showDiscardConfirm = false }
        )
    }

    // FINAL-3 (FIX-M51 #4): the "Still walking?" prompt is the
    // non-modal banner in LiveWalkContent (state.stillWalkingPrompt
    // above) — no AlertDialog here any more, so it can never cover
    // the SOS button when steps stop. Back / tap-outside cannot
    // consume it either: only Yes (resume succeeds) or No (finish
    // succeeds) clears it, exactly as the dialog behaved. A finish
    // failure stays visible in the pinned bar under the panel
    // (state.finishError) and in the no-session branch (L-1).
}

/**
 * One channel's SOS hand-off queue: targets opened one by one, in
 * saved-contact order. An opened target is never a sent claim — the
 * user taps Send in the Messages / WhatsApp app themselves. Queue
 * state persists in prefs (per channel: "sos_sms" / "sos_wa") so
 * closing the card / process death after returning from the other
 * app does not lose progress; [SosQueuePolicy] decides expiry and
 * which controls show. The WhatsApp keys keep their original names
 * so an in-flight WhatsApp queue survives this change.
 */
private class SosQueueUiState(
    private val prefs: SharedPreferences,
    private val prefix: String,
    private val channel: SosChannel
) {
    private fun storedList(key: String): List<String> =
        prefs.getString("${prefix}_$key", "")
            ?.split("\u001F")?.filter { it.isNotEmpty() } ?: emptyList()

    var targets by mutableStateOf(
        storedList("names").zip(storedList("urls"))
            .map { SosHelper.SosTarget(it.first, it.second) }
    )
    var index by mutableStateOf(prefs.getInt("${prefix}_index", -1))
    var openedNames by mutableStateOf(storedList("opened"))
    var skippedNames by mutableStateOf(storedList("skipped"))
    var stopped by mutableStateOf(prefs.getBoolean("${prefix}_stopped", false))
    /** The one SOS message for this queue. WhatsApp carries it in
     * each target URI; SMS puts it in the sms_body extra per open. */
    var message by mutableStateOf(prefs.getString("${prefix}_message", "") ?: "")
    var busy by mutableStateOf(false)
    var opening by mutableStateOf(false)
    var error by mutableStateOf("")
    var awaitingReturn by mutableStateOf(false)
    var returned by mutableStateOf(index >= 0)

    init {
        // A half-written / inconsistent persisted queue is dropped
        // whole, never half-restored into a wrong hand-off.
        val names = storedList("names")
        val urls = storedList("urls")
        if (!SosQueuePolicy.restoredValid(
                nameCount = names.size,
                uriCount = urls.size,
                index = index,
                openedCount = openedNames.size,
                messageRequired = channel == SosChannel.SMS,
                messageBlank = message.isBlank()
            )
        ) {
            targets = emptyList()
            index = -1
            openedNames = emptyList()
            skippedNames = emptyList()
            stopped = false
            message = ""
            returned = false
        }
    }

    fun persist() {
        prefs.edit()
            .putString("${prefix}_names", targets.joinToString("\u001F") { it.name })
            .putString("${prefix}_urls", targets.joinToString("\u001F") { it.uri })
            .putInt("${prefix}_index", index)
            .putString("${prefix}_opened", openedNames.joinToString("\u001F"))
            .putBoolean("${prefix}_stopped", stopped)
            .putString("${prefix}_skipped", skippedNames.joinToString("\u001F"))
            .putString("${prefix}_message", message)
            .putLong("${prefix}_saved_at", System.currentTimeMillis())
            .apply()
    }

    fun clearQueue() {
        targets = emptyList()
        index = -1
        openedNames = emptyList()
        skippedNames = emptyList()
        stopped = false
        message = ""
        awaitingReturn = false
        returned = false
        persist()
    }

    /**
     * A persisted queue older than 30 min carries a stale
     * time/location snapshot — never offer it as a current SOS.
     * Expiring a mid-flow queue says so; expiring a done/stopped one
     * is silent housekeeping. Returns true when a queue was dropped.
     */
    fun expireIfStale(nowMs: Long): Boolean {
        if (!SosQueuePolicy.isExpired(
                hasTargets = targets.isNotEmpty(),
                savedAtMs = prefs.getLong("${prefix}_saved_at", 0L),
                nowMs = nowMs
            )
        ) return false
        val wasActive = SosQueuePolicy.isActive(
            targetCount = targets.size,
            index = index,
            stopped = stopped,
            returned = returned
        ) || awaitingReturn
        clearQueue()
        if (wasActive) error = "expired"
        return true
    }

    fun onResume() {
        expireIfStale(System.currentTimeMillis())
        if (awaitingReturn) {
            awaitingReturn = false
            returned = true
        }
    }

    fun stop() {
        stopped = true
        persist()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SosCard(
    contacts: List<com.mashy.walkers.data.TrustedContactEntity>,
    arabic: Boolean,
    sosLocationStatus: String,
    drillResult: String,
    // Names drill() itself returned (may differ from the contacts Flow).
    drillNames: List<String>,
    // Drill channel + exact message preview (nothing sent/opened).
    drillChannel: SosChannel?,
    drillPreview: String,
    // R10-8: disables the drill button while a drill is in flight.
    drillBusy: Boolean,
    onDrill: () -> Unit,
    onDrillResultChange: (String) -> Unit,
    onAddContact: suspend (String, String) -> Result<Long>,
    onClose: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    // FINAL-3 (FIX-M51 #6): drill status/error renders low in
    // the card, below the fold at M51 size — scroll it into
    // view whenever it is set.
    val drillBringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(drillResult) {
        if (drillResult.isNotBlank()) {
            delay(50L)
            drillBringIntoView.bringIntoView()
        }
    }
    // R9-8: busy guard for the add-contact button (see below).
    var addBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    // Two-channel SOS state. Channel unset = first setup asks.
    // Neither channel needs an SMS permission: SMS opens the
    // Messages app pre-filled and WhatsApp opens a pre-filled chat;
    // the user taps Send there themselves either way.
    var sosChannel by remember { mutableStateOf(SosHelper.channel(context)) }
    fun pickChannel(channel: SosChannel) {
        SosHelper.setChannel(context, channel)
        sosChannel = channel
    }
    val queuePrefs = remember {
        context.getSharedPreferences("mashy_home", Context.MODE_PRIVATE)
    }
    val smsQueue = remember {
        SosQueueUiState(queuePrefs, "sos_sms", SosChannel.SMS)
    }
    val waQueue = remember {
        SosQueueUiState(queuePrefs, "sos_wa", SosChannel.WHATSAPP)
    }
    LaunchedEffect(Unit) {
        val now = System.currentTimeMillis()
        smsQueue.expireIfStale(now)
        waQueue.expireIfStale(now)
        // Drop the obsolete auto-send latch keys from older versions
        // so they can never block an SOS hand-off.
        queuePrefs.edit()
            .remove("live_sos_started_at")
            .remove("live_sos_sent")
            .remove("live_sos_confirmed_names")
            .apply()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        sosChannel = SosHelper.channel(context)
        smsQueue.onResume()
        waQueue.onResume()
    }
    fun openSosTarget(channel: SosChannel, queue: SosQueueUiState, targetIndex: Int) {
        // A queue that sat past the 30-min snapshot limit must not
        // open its next contact with a stale time/location.
        if (queue.expireIfStale(System.currentTimeMillis())) return
        // Synchronous guard + only the next unopened target may open:
        // a double-tap must not fire two intents or re-open a chat.
        if (!SosQueuePolicy.canOpen(
                requestedIndex = targetIndex,
                currentIndex = queue.index,
                targetCount = queue.targets.size,
                busy = queue.busy,
                opening = queue.opening
            )
        ) return
        val target = queue.targets.getOrNull(targetIndex) ?: return
        if (channel == SosChannel.SMS && queue.message.isBlank()) {
            queue.error = "failed"
            return
        }
        queue.opening = true
        try {
            val intent = when (channel) {
                SosChannel.SMS -> Intent(Intent.ACTION_SENDTO, Uri.parse(target.uri))
                    .putExtra(SmsSos.BODY_EXTRA, SmsSos.body(queue.message))
                SosChannel.WHATSAPP -> Intent(Intent.ACTION_VIEW, Uri.parse(target.uri))
                    .also { view ->
                        // Pin to WhatsApp so the link cannot land in a
                        // browser while the UI says "WhatsApp opened".
                        SosHelper.whatsAppPackage(context)?.let { view.setPackage(it) }
                    }
            }
            context.startActivityFromUi(intent)
            queue.index = targetIndex
            queue.openedNames = queue.openedNames + target.name
            queue.awaitingReturn = true
            queue.returned = false
            queue.stopped = false
            queue.error = ""
            queue.persist()
        } catch (e: android.content.ActivityNotFoundException) {
            queue.error = if (channel == SosChannel.SMS) "no_app" else "not_installed"
        } catch (_: Exception) {
            queue.error = "failed"
        } finally {
            queue.opening = false
        }
    }
    fun startSos(channel: SosChannel, queue: SosQueueUiState) {
        if (queue.busy || queue.opening) return
        if (channel == SosChannel.WHATSAPP &&
            !SosHelper.isWhatsAppInstalled(context)
        ) {
            queue.error = "not_installed"
            return
        }
        queue.busy = true
        queue.error = ""
        // Clear any previous queue up front so stale Next/Stop/done
        // controls cannot act on an old message during preparation.
        queue.clearQueue()
        scope.launch {
            try {
                val plan = SosHelper.prepareSos(context, channel)
                when {
                    plan == null -> queue.error = "none"
                    plan.targets.isEmpty() -> {
                        queue.skippedNames = plan.skipped
                        queue.persist()
                        queue.error = "no_targets"
                    }
                    else -> {
                        queue.targets = plan.targets
                        queue.skippedNames = plan.skipped
                        queue.message = plan.message
                        queue.persist()
                        // Clear busy BEFORE opening: openSosTarget
                        // refuses while busy (its double-tap guard).
                        queue.busy = false
                        openSosTarget(channel, queue, 0)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                queue.error = "failed"
            } finally {
                queue.busy = false
            }
        }
    }

    // Defect 8: the SOS card is a 24dp soft card, its title bold and
    // one line (D12). All SOS logic, queues and guards are untouched
    // by the styling.
    MashyCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.live_sos_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(8.dp))

            if (contacts.isEmpty()) {
                // No trusted contacts: inline add-contact form inside the SOS card.
                Text(
                    stringResource(R.string.live_sos_no_contact),
                )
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
                    // R9-8: busy guard — disabled while an add is in
                    // flight, with a synchronous guard in onClick so a
                    // double-tap can never launch two concurrent adds
                    // (duplicate contacts).
                    enabled = !addBusy,
                    onClick = {
                        if (addBusy) return@Button
                        addBusy = true
                        scope.launch {
                            try {
                                // M7: addContact already rejects a blank or
                                // unparseable phone (7–15 dialable digits) —
                                // the failure surfaces here, never as a silent skip.
                                // R7-6: contactDao.insert can still throw on a
                                // DB error — without this catch the coroutine
                                // died silently with no error shown.
                                val result = try {
                                    onAddContact(name, phone)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    onDrillResultChange("contact-error")
                                    return@launch
                                }
                                if (result.isSuccess) {
                                    name = ""
                                    phone = ""
                                    // R8-12: a successful add clears a stale
                                    // contact-error — it must not linger until
                                    // the contacts Flow happens to emit.
                                    onDrillResultChange("")
                                } else {
                                    onDrillResultChange("contact-error")
                                }
                            } finally {
                                addBusy = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(R.string.setup_add_contact)) }
            } else {
                // Contacts exist: show exactly who would be alerted.
                Text(
                    stringResource(R.string.live_sos_would_alert),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                contacts.forEach { contact ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .background(
                                    MaterialTheme.colorScheme.onSurface,
                                    CircleShape
                                )
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            "${contact.name} (${contact.phone})",
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                // M5: whether a position will be included in the SOS.
                if (sosLocationStatus.isNotBlank()) {
                    Text(
                        text = stringResource(
                            R.string.live_sos_location_fmt,
                            sosLocationStatus
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                // Channel choice. Unset = first setup asks; both
                // channels open a ready message the user sends.
                if (sosChannel == null) {
                    Text(stringResource(R.string.sos_channel_ask))
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { pickChannel(SosChannel.SMS) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.sos_channel_sms), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { pickChannel(SosChannel.WHATSAPP) },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.sos_channel_whatsapp), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                } else {
                    Text(
                        stringResource(
                            R.string.sos_channel_current_fmt,
                            stringResource(
                                if (sosChannel == SosChannel.SMS) R.string.sos_channel_sms
                                else R.string.sos_channel_whatsapp
                            )
                        )
                    )
                    OutlinedButton(
                        onClick = { pickChannel(SosChannel.SMS) },
                        enabled = sosChannel != SosChannel.SMS,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.sos_channel_sms), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { pickChannel(SosChannel.WHATSAPP) },
                        enabled = sosChannel != SosChannel.WHATSAPP,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.sos_channel_whatsapp), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                }
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onDrill,
                    enabled = !drillBusy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.live_sos_drill))
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .bringIntoViewRequester(drillBringIntoView)
                ) {
                if (drillResult == "done") {
                    SuccessText(
                        stringResource(
                            R.string.live_sos_drill_result,
                            joinNames(drillNames, arabic)
                        )
                    )
                    Text(
                        stringResource(
                            R.string.sos_drill_channel_fmt,
                            when (drillChannel) {
                                SosChannel.SMS -> stringResource(R.string.sos_channel_sms)
                                SosChannel.WHATSAPP -> stringResource(R.string.sos_channel_whatsapp)
                                null -> stringResource(R.string.sos_channel_unset)
                            }
                        )
                    )
                    if (drillPreview.isNotBlank()) {
                        Text(
                            stringResource(R.string.sos_drill_preview_title),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        // Exact message preview; wraps, never truncated.
                        Text(drillPreview)
                    }
                } else if (drillResult == "none") {
                    ErrorText(stringResource(R.string.live_sos_no_contact))
                } else if (drillResult == "failed") {
                    ErrorText(stringResource(R.string.live_sos_drill_failed))
                }
                }
                Spacer(modifier = Modifier.height(8.dp))
                // The chosen channel's queue: open each contact's
                // pre-filled message in order. Never a sent claim —
                // the user taps Send in Messages / WhatsApp.
                when (sosChannel) {
                    SosChannel.SMS -> SosQueueSection(
                        channel = SosChannel.SMS,
                        queue = smsQueue,
                        arabic = arabic,
                        onStart = { startSos(SosChannel.SMS, smsQueue) },
                        onOpenNext = {
                            openSosTarget(SosChannel.SMS, smsQueue, smsQueue.index + 1)
                        },
                        onStop = { smsQueue.stop() },
                        onUseOtherChannel = { pickChannel(SosChannel.WHATSAPP) }
                    )
                    SosChannel.WHATSAPP -> SosQueueSection(
                        channel = SosChannel.WHATSAPP,
                        queue = waQueue,
                        arabic = arabic,
                        onStart = { startSos(SosChannel.WHATSAPP, waQueue) },
                        onOpenNext = {
                            openSosTarget(SosChannel.WHATSAPP, waQueue, waQueue.index + 1)
                        },
                        onStop = { waQueue.stop() },
                        onUseOtherChannel = { pickChannel(SosChannel.SMS) }
                    )
                    null -> Unit
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            TextButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.close))
            }
    }
}

/**
 * One channel's queue controls and honest states: start, opened
 * (tap Send yourself), next, stop, done (opened, never "sent"),
 * skipped names, and errors. Shared by SMS and WhatsApp so both
 * channels behave exactly alike.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SosQueueSection(
    channel: SosChannel,
    queue: SosQueueUiState,
    arabic: Boolean,
    onStart: () -> Unit,
    onOpenNext: () -> Unit,
    onStop: () -> Unit,
    onUseOtherChannel: () -> Unit
) {
    val sms = channel == SosChannel.SMS
    if (sms) {
        Text(
            text = stringResource(R.string.sos_sms_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))
    }
    val queueActive = SosQueuePolicy.isActive(
        targetCount = queue.targets.size,
        index = queue.index,
        stopped = queue.stopped,
        returned = queue.returned
    )
    val queueDone = SosQueuePolicy.isDone(
        targetCount = queue.targets.size,
        index = queue.index,
        openedCount = queue.openedNames.size,
        stopped = queue.stopped,
        returned = queue.returned
    )
    // FINAL-3 (FIX-M51 #6): the queue status/error (opened,
    // done, skipped, "no Messages app" + the other-channel
    // alternative) renders at the bottom of the SOS card,
    // below the fold at M51 size. Scroll it into view whenever
    // a status or error is set — including one restored when
    // the card opens (expired queue, return from Messages).
    val statusBringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(
        queue.error, queue.returned, queue.openedNames,
        queue.skippedNames, queueDone
    ) {
        if (queue.error.isNotBlank() || queue.returned ||
            queueDone || queue.skippedNames.isNotEmpty()
        ) {
            delay(50L)
            statusBringIntoView.bringIntoView()
        }
    }
    if (!queueActive) {
        Button(
            onClick = onStart,
            enabled = !queue.busy && !queue.opening,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                if (queue.busy) stringResource(R.string.sos_preparing)
                else stringResource(
                    if (sms) R.string.sos_send_sms else R.string.sos_send_whatsapp
                )
            )
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .bringIntoViewRequester(statusBringIntoView)
    ) {
    if (SosQueuePolicy.showOpened(
            targetCount = queue.targets.size,
            index = queue.index,
            openedCount = queue.openedNames.size,
            stopped = queue.stopped,
            returned = queue.returned
        )
    ) {
        Text(
            stringResource(
                if (sms) R.string.sos_sms_opened_fmt
                else R.string.sos_whatsapp_opened_fmt,
                queue.openedNames.last()
            )
        )
    }
    if (SosQueuePolicy.hasNext(
            targetCount = queue.targets.size,
            index = queue.index,
            stopped = queue.stopped,
            returned = queue.returned
        )
    ) {
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = onOpenNext,
            enabled = !queue.busy && !queue.opening,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                stringResource(
                    if (sms) R.string.sos_sms_next_fmt
                    else R.string.sos_whatsapp_next_fmt,
                    queue.targets[queue.index + 1].name
                )
            )
        }
    }
    if (SosQueuePolicy.showStop(
            targetCount = queue.targets.size,
            index = queue.index,
            stopped = queue.stopped,
            returned = queue.returned
        )
    ) {
        TextButton(
            onClick = onStop,
            enabled = !queue.busy && !queue.opening,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                stringResource(
                    if (sms) R.string.sos_sms_stop else R.string.sos_whatsapp_stop
                )
            )
        }
    }
    if (queueDone) {
        Text(
            stringResource(
                if (sms) R.string.sos_sms_done_fmt
                else R.string.sos_whatsapp_done_fmt,
                joinNames(queue.openedNames, arabic)
            )
        )
    }
    if (queue.skippedNames.isNotEmpty()) {
        ErrorText(
            stringResource(
                R.string.live_sos_skipped_fmt,
                joinNames(queue.skippedNames, arabic)
            )
        )
    }
    when (queue.error) {
        "not_installed", "no_app" -> {
            ErrorText(
                stringResource(
                    if (sms) R.string.sos_sms_not_available
                    else R.string.sos_whatsapp_not_installed
                )
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = onUseOtherChannel,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    stringResource(
                        if (sms) R.string.sos_use_whatsapp_instead
                        else R.string.sos_use_sms_instead
                    )
                )
            }
        }
        "none" -> ErrorText(stringResource(R.string.live_sos_no_contact))
        "no_targets" -> ErrorText(stringResource(R.string.dt2_live_sos_failed))
        "failed" -> ErrorText(stringResource(R.string.dt2_live_sos_failed))
        "expired" -> ErrorText(stringResource(R.string.sos_queue_expired))
    }
    }
}
