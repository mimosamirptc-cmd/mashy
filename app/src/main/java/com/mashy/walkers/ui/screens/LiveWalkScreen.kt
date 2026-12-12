package com.mashy.walkers.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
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
import com.mashy.walkers.service.SosChannel
import com.mashy.walkers.service.SosHelper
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
import com.mashy.walkers.ui.joinNames
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.cos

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

// M-AJOR-2: the pending cloud-request link BuddyScreen stores at walk
// start (same SharedPreferences file + keys it writes in
// startBuddyWalk, and the finish reconciliation reads). This screen
// only READS it — the writer stays BuddyScreen. The link is trusted
// only when its stored start time matches this session's startedAt.
private const val LIVE_CLOUD_REQUEST_PREFS = "mashy_prefs"
private const val KEY_LIVE_CLOUD_REQUEST_ID = "live_cloud_request_id"
private const val KEY_LIVE_CLOUD_REQUEST_STARTED_AT = "live_cloud_request_started_at"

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
    // False until the first getLiveSession() has run: the start-confirm UI
    // must never flash before the session is known to exist or not.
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
    var finishedPoints by remember { mutableStateOf<List<Pair<Double, Double>>>(emptyList()) }
    var finishedDurationSec by remember { mutableStateOf(0L) }
    // Buddy name captured at finish time: the session (and its buddyId)
    // is gone by the time the summary renders, and the rating title must
    // show the name, never a raw walker id.
    var finishedBuddyName by remember { mutableStateOf<String?>(null) }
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
    var starting by remember { mutableStateOf(false) }
    var startError by remember { mutableStateOf("") }
    var needsStartConfirm by remember { mutableStateOf(false) }
    var sosOpen by remember { mutableStateOf(false) }
    // R4-7: hoisted out of SosCard (rememberSaveable at screen level) —
    // it used to live inside SosCard, so closing/reopening the card
    // cleared the flag and the denied-permission error vanished until
    // the user retried. Survives card close/reopen and rotation.
    var smsPermissionAttempted by rememberSaveable { mutableStateOf(false) }
    var sosSentNames by remember { mutableStateOf("") }
    var sosSkippedNames by remember { mutableStateOf("") }
    var sosUnknownNames by remember { mutableStateOf("") }
    // A1-N1: contacts whose SMS definitively failed this SOS — shown
    // as a named error line (never silently dropped from every branch).
    var sosFailedNames by remember { mutableStateOf("") }
    // D1: names SosHelper already confirmed for this walk's SOS — passed
    // back into sendSos on retry so confirmed contacts are not texted
    // again. Cleared only by the startedAt effect (new walk), never by
    // closing/reopening the SOS card: the SOS button onClick below wipes
    // the display strings but must keep this latch.
    var sosConfirmedNames by remember { mutableStateOf(setOf<String>()) }
    // D2: see finishing — plain remember, not rememberSaveable.
    var sosSending by remember { mutableStateOf(false) }
    // M-1: post-send latch — set on a confirmed SOS send (see onSendSos)
    // and cleared only when a new walk starts (see the startedAt effect).
    // RememberSaveable so a recreation cannot re-enable Send after the
    // SMS already went out. While latched the Send button is disabled
    // and the sent confirmation below it is the visible sent state.
    var sosSent by rememberSaveable { mutableStateOf(false) }
    var sosError by remember { mutableStateOf("") }
    // D-NEW-B: SOS latch persistence (SharedPreferences, Home's
    // setupDismissed pattern — same "mashy_home" file, same
    // getSharedPreferences / edit().put...().apply() style). The latch
    // lives only in composition state otherwise, so Back + Resume on
    // Home (fresh composition, no saveState) and process-death restore
    // (the startedAt effect used to clear the rememberSaveable latch)
    // both re-enabled Send for the same walk and re-texted contacts
    // already confirmed. Keyed by the walk's startedAt: only one live
    // walk exists at a time, so one stored startedAt is enough.
    // Keys: live_sos_started_at (Long), live_sos_sent (Boolean),
    // live_sos_confirmed_names (StringSet).
    val sosPrefs = remember {
        context.getSharedPreferences("mashy_home", Context.MODE_PRIVATE)
    }
    // D-NEW-B: startedAt of the walk the in-memory SOS latch currently
    // belongs to (plain remember — deliberately NOT saveable: after
    // process death the persisted startedAt decides, not this).
    var lastSosWalkStartedAt by remember { mutableStateOf<Long?>(null) }
    // D-NEW-B: persist the SOS latch for the current walk. Called after
    // every onSendSos branch that changes sosSent / sosConfirmedNames
    // (Sent, Failed, Unknown) — a partial send's confirmed contacts
    // matter as much as a full send's, so a retry skips them too.
    // No-ops when no walk is live (no startedAt to key on).
    fun persistSosLatch() {
        val walkStartedAt = session?.startedAt ?: return
        sosPrefs.edit()
            .putLong("live_sos_started_at", walkStartedAt)
            .putBoolean("live_sos_sent", sosSent)
            .putStringSet("live_sos_confirmed_names", sosConfirmedNames)
            .apply()
    }
    // D-NEW-B: drop the persisted latch (genuinely new walk — see the
    // startedAt effect). The in-memory latch is cleared alongside it.
    fun clearSosLatchPrefs() {
        sosPrefs.edit()
            .remove("live_sos_started_at")
            .remove("live_sos_sent")
            .remove("live_sos_confirmed_names")
            .apply()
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
    // M17: null until the check below has run, so no warning flashes first.
    var stepSensorAvailable by remember { mutableStateOf<Boolean?>(null) }
    var activityGranted by remember { mutableStateOf(false) }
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
        // B0: location is asked here, at the live walk — never at
        // app launch — and the start may claim the location type.
        if (granted) TrackingService.start(context, liveWalk = true)
    }

    // H7: opening this screen does NOT auto-create a walk any more. When
    // no session exists (Home navigates here without starting one) the
    // user confirms first; Buddy walks arrive with a session already made.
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
            val existing = repository.getLiveSession()
            if (existing == null) needsStartConfirm = true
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
    // summary and on the start-confirm screen too. Stopping here also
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

    // L-6: while the start-confirm screen is showing, poll for a session
    // created elsewhere (a Buddy walk accepted on another screen, or the
    // notification action) — without this the screen sat on "Start a solo
    // walk now?" until the user tapped Start, even though a walk was
    // already running. Gated to the confirm UI only: it never runs while
    // a walk is live, while starting, or while the initial load failed.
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
                    needsStartConfirm = false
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
        totalPausedMs = sess?.totalPausedMs ?: 0L
        // R3-12: a paused walk re-entered mid-pause re-seeds its open
        // interval from the persisted pause start — it is not "now".
        pausedSinceMs = if (sess?.paused == true) {
            sess.pausedSinceMs.takeIf { it > 0L }
        } else null
        gpsReliable = false
        // M-1 / D1 / D-NEW-B: the SOS latches clear ONLY for a genuinely
        // new walk — a different non-null startedAt with no persisted
        // latch for it. They are NEVER cleared on null (finish, discard,
        // or the first composition before the session loads): the old
        // unconditional clear here ran on T -> null at finish AND on
        // the null-then-T reload after process death, defeating the
        // rememberSaveable latch it was meant to preserve. Instead:
        // - stored startedAt == this walk -> same walk re-entered
        //   (Back + Resume, or process-death restore): restore the
        //   persisted latch (sosSent + confirmed names, plus the sent
        //   display line rebuilt from them) instead of clearing it.
        // - otherwise (different/absent stored startedAt, and a
        //   different startedAt than the latch in memory belongs to)
        //   -> genuinely new walk: clear in-memory AND persisted.
        // - same walk, same composition, no persisted latch yet ->
        //   nothing to do; the in-memory latch stands as-is.
        // Closing/reopening the SOS card still never clears the latch
        // (that path does not touch this effect at all).
        val started = sess?.startedAt
        if (started != null) {
            val storedStartedAt = sosPrefs.getLong("live_sos_started_at", -1L)
            if (storedStartedAt == started) {
                val storedNames =
                    sosPrefs.getStringSet("live_sos_confirmed_names", emptySet())
                        ?: emptySet()
                sosConfirmedNames = storedNames
                sosSent = sosPrefs.getBoolean("live_sos_sent", false)
                // LOW-1 (round 29): rebuild the sent line from the
                // persisted confirmed names even for a Failed/Unknown
                // partial latch (sosSent == false). Only the confirmed
                // names were persisted, so show exactly those — no
                // skipped/failed/unknown breakdown is invented (those
                // lines are transient display state). Previously the
                // line was rebuilt only when sosSent was true, so a
                // partial latch restored functionally (retry skips the
                // confirmed contacts) but invisibly.
                if (storedNames.isNotEmpty()) sosSentNames = joinNames(storedNames.toList(), arabic)
                lastSosWalkStartedAt = started
            } else if (started != lastSosWalkStartedAt) {
                sosSent = false
                sosSentNames = ""
                sosSkippedNames = ""
                sosUnknownNames = ""
                sosFailedNames = ""
                // D1: the per-contact SOS latch resets with the walk, so the
                // next walk's SOS texts everyone again.
                sosConfirmedNames = emptySet()
                sosError = ""
                clearSosLatchPrefs()
                lastSosWalkStartedAt = started
            }
        }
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
                    needsStartConfirm = false
                } else {
                    repository.startLiveWalk(WalkKind.SOLO, null, null)
                    // B0: live-walk start — location type claimable
                    // when granted + on; without it the walk still
                    // counts steps and the GPS card explains why
                    // there is no route (or, with neither permission,
                    // the start is refused and both cards show).
                    TrackingService.start(context, liveWalk = true)
                    session = repository.getLiveSession()
                    needsStartConfirm = false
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
            context.startActivity(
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
                    finishedPoints = repository.decodePoints(saved.routeJson)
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
    val routePoints = remember(s?.routeJson) { repository.decodePoints(s?.routeJson) }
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
    val kcal = Constants.kcalForSteps(steps, profile?.weightKg ?: Constants.DEFAULT_WEIGHT_KG)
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
    val showStillWalking = s != null && s.paused && !finishDone && finishedWalk == null &&
        autoPauseAt > 0L && stillWalkingDismissedFor != autoPauseAt

    // R10-3: a walk ended externally (notification Stop) while this
    // screen is open leaves sessionLoaded=true, s=null,
    // needsStartConfirm=false, finishDone=false — the old loading
    // condition matched that state forever (the tick loop has already
    // exited), with no retry and no in-UI back button. Treat it as
    // "no session": the screen falls through to the start-confirm UI
    // below, which has Start + Back.
    // M1: loadError is excluded — a failed load is not an externally
    // ended walk. Without this the load-error state fell through to
    // the start-confirm branch, which never rendered loadError, so
    // the user saw "Start a solo walk now?" as if nothing had failed.
    val walkEndedExternally = sessionLoaded && s == null && !needsStartConfirm &&
        !finishDone && finishedWalk == null && !loadError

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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MashyScreenSidePadding, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Defect 8: the shared headlineMedium screen title, one line (D12).
        Text(
            text = stringResource(R.string.live_title),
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
            val fwKm = finishedKm
            val fwKcal = Constants.kcalForSteps(fwSteps, profile?.weightKg ?: Constants.DEFAULT_WEIGHT_KG)
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.live_finish_done),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.live_summary_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.fillMaxWidth(),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(MashyCardGap))
            // Defect 8: the finish summary is a proper card with the
            // step total as its hero number (Google Fit's big-value
            // style), not bare text.
            MashyCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(
                            R.string.live_steps
                        ) + ": " + formatNum(fwSteps, arabic),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = (if (finishedIsGps) {
                            stringResource(R.string.live_gps_distance)
                        } else {
                            stringResource(R.string.live_estimated_distance)
                        }) + ": " + formatKm(fwKm, arabic) + " " +
                            stringResource(R.string.common_km),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.live_time) + ": " +
                            formatDuration(finishedDurationSec, arabic),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.live_calories) + ": " +
                            formatKcal(fwKcal, arabic) + " " +
                            stringResource(R.string.common_kcal),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
            }
            if (finishedPoints.size >= 2) {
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
                    LiveMap(points = finishedPoints, showCurrentPosition = false)
                }
            }
            // H3: star rating after a Buddy walk (rateWalker only accepts
            // a finished Buddy walk with this walker — enforced in Features).
            // The name comes from the captured finishedBuddyName, never a
            // raw walker id; with no name at all, a generic title is used.
            if (fw.kind == WalkKind.BUDDY.name && fw.buddyId != null) {
                Spacer(modifier = Modifier.height(16.dp))
                val rateName = finishedBuddyName ?: buddyName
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
                        val selected = ratingStars == star
                        // Every star stays a tappable button, selected or
                        // not: a failed tap used to trap the chosen star
                        // as a non-clickable display, so retry was
                        // impossible. After a saved rating all stars
                        // disable together into one consistent saved state.
                        OutlinedButton(
                            onClick = {
                                // M-3: synchronous guard — `enabled` only
                                // takes effect after recomposition, so a
                                // same-frame double-tap used to reach this
                                // onClick twice and launch two rateWalker
                                // calls. Check first, then set the guard
                                // synchronously before launching.
                                if (ratingBusy || ratingSaved) return@OutlinedButton
                                ratingStars = star
                                ratingError = false
                                ratingBusy = true
                                scope.launch {
                                    try {
                                        val ok = try {
                                            features.rateWalker(fw.buddyId, fw.id, star)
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
                                            // leave the tapped star enlarged —
                                            // clear the selection so the state
                                            // does not read as "rated".
                                            ratingStars = 0
                                            ratingError = true
                                        }
                                    } catch (e: CancellationException) {
                                        // R10-5: a cancelled rating used to
                                        // leave the tapped star enlarged with
                                        // no error — same reset as the
                                        // ok == false path above.
                                        ratingStars = 0
                                        ratingError = true
                                        throw e
                                    } finally {
                                        // R9-4: reset on every path — a
                                        // CancellationException used to leave
                                        // ratingBusy true with all stars
                                        // disabled and no retry.
                                        ratingBusy = false
                                    }
                                }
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
                if (ratingSaved) {
                    SuccessText(stringResource(R.string.live_summary_rated))
                }
                if (ratingError) {
                    ErrorText(stringResource(R.string.live_summary_rate_error))
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            Button(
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
        } else if (!sessionLoaded || starting || (s == null && !needsStartConfirm && !walkEndedExternally)) {
            // Loading state first: the confirm UI must never render
            // before the session is known, and it is gated on
            // needsStartConfirm (a loaded null session with no confirm
            // pending is a transient state, not a prompt). A failed
            // initial load shows a visible error + retry, never an
            // infinite spinner.
            Spacer(modifier = Modifier.height(24.dp))
            if (loadError) {
                ErrorText(stringResource(R.string.common_error))
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    // M1: shared retry (see retryLoad above).
                    onClick = retryLoad,
                    enabled = !loadBusy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(R.string.retry)) }
            } else {
                CircularProgressIndicator()
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    stringResource(R.string.loading),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        } else if (s == null) {
            // H7: no session — ask before creating anything.
            Spacer(modifier = Modifier.height(24.dp))
            // M1: backstop — a failed load must never render as a plain
            // start-confirm with no error. The loading branch is the
            // primary render (walkEndedExternally now excludes
            // loadError); this covers the state if it ever reaches
            // this branch, including a Retry that then throws again.
            if (loadError) {
                ErrorText(stringResource(R.string.common_error))
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = retryLoad,
                    enabled = !loadBusy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(R.string.retry)) }
                Spacer(modifier = Modifier.height(16.dp))
            }
            // R15 H-6: the start-confirm text and Start button only
            // render when the load did NOT fail — under a load error
            // they invited a walk whose precondition (a readable DB)
            // had just failed. Retry (above) and Back (below) stay
            // visible so the user can recover or leave.
            if (!loadError) {
                Text(
                    text = stringResource(R.string.live_start_confirm),
                    style = MaterialTheme.typography.titleMedium,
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
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = { startSoloWalk() },
                    enabled = !starting,
                    modifier = Modifier.fillMaxWidth().height(56.dp)
                ) { Text(stringResource(R.string.live_start)) }
                Spacer(modifier = Modifier.height(8.dp))
            }
            OutlinedButton(
                onClick = onWalkFinished,
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.common_back)) }
            if (startError == "failed") {
                ErrorText(stringResource(R.string.live_start_error))
            }
            // L-1: a finish failure (e.g. "no-session" from the
            // Still-walking dialog) must stay visible here after the
            // dialog closes and the screen falls back to this branch —
            // it used to vanish with no explanation. It clears when the
            // user starts a new walk or retries Finish (see finishWalk).
            if (finishError == "failed") {
                ErrorText(stringResource(R.string.live_finish_error))
            } else if (finishError == "no-session") {
                ErrorText(stringResource(R.string.live_no_session))
            }
        } else {
            Spacer(modifier = Modifier.height(16.dp))

            // M16: Buddy walks show who this walk is with. The Message
            // button only exists when Nav threaded onOpenChat — when null
            // there is no chat to open and no dead button is shown. The
            // walker id is never displayed raw: without a resolved name
            // the name line and the button are hidden. For a cloud walk
            // the name comes from the request doc (see the M16 effect);
            // until it resolves, the button stays hidden.
            if (isBuddyWalk) {
                // Defect 8: 24dp soft card; the buddy line is the
                // bold hero line (titleLarge), one line (D12).
                MashyCard(modifier = Modifier.fillMaxWidth()) {
                        val shownBuddyName = buddyName
                        if (shownBuddyName != null) {
                            Text(
                                text = stringResource(
                                    R.string.live_buddy_with_fmt,
                                    shownBuddyName
                                ),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = stringResource(R.string.live_buddy_chat_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        // M-AJOR-2: the chat id is the Firestore request
                        // doc id for a cloud walk — ChatScreen reads
                        // walkRequests/{chatId}/messages, so passing the
                        // partner's Firebase uid here would open a bogus
                        // doc no message ever reaches (and the partner's
                        // replies would never appear). Local walks keep
                        // the walker id (a stored walker id is a local
                        // chat). Until the cloud link resolves, the
                        // button stays hidden rather than misrouting.
                        // MAJOR-1: never fall back to the uid for a
                        // cloud walk — isCloudWalk is true from the
                        // moment the prefs link matches, so during the
                        // up-to-10 s name resolution (and forever if
                        // it fails) chatTarget is null and the button
                        // stays hidden instead of opening
                        // walkRequests/{uid}/messages. The stale-name
                        // window is closed at the source too:
                        // buddyName / cloudRequestId / isCloudWalk are
                        // keyed on the session identity, so they reset
                        // synchronously at composition when the session
                        // changes — shownBuddyName above is null until
                        // this walk's own name resolves.
                        val chatTarget = if (isCloudWalk) cloudRequestId else s.buddyId
                        val chatOpener = onOpenChat
                        if (chatOpener != null && shownBuddyName != null && chatTarget != null) {
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { chatOpener(chatTarget, shownBuddyName) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    stringResource(
                                        R.string.live_buddy_message_fmt,
                                        shownBuddyName
                                    )
                                )
                            }
                        }
                }
                Spacer(modifier = Modifier.height(MashyCardGap))
            }

            // M17: no sensor, or step permission denied — explain instead
            // of silently showing "0 steps".
            if (stepSensorAvailable != null &&
                (stepSensorAvailable == false || !activityGranted)
            ) {
                // Defect 8: 24dp soft card; the warning title is bold
                // and one line (D12).
                MashyCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = stringResource(
                                if (stepSensorAvailable == false) {
                                    R.string.live_no_sensor_title
                                } else {
                                    R.string.live_no_step_permission_title
                                }
                            ),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stringResource(
                                if (stepSensorAvailable == false) {
                                    R.string.live_no_sensor_body
                                } else {
                                    R.string.live_no_step_permission_body
                                }
                            ),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (stepSensorAvailable == true && !activityGranted) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Button(
                                onClick = {
                                    // M-4: synchronous guard — set before
                                    // launch(), cleared in the launcher
                                    // callback (or if launch() throws).
                                    if (activityPermissionBusy) return@Button
                                    activityPermissionBusy = true
                                    try {
                                        activityPermissionLauncher.launch(
                                            Manifest.permission.ACTIVITY_RECOGNITION
                                        )
                                    } catch (_: Exception) {
                                        activityPermissionBusy = false
                                    }
                                },
                                enabled = !activityPermissionBusy,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(stringResource(R.string.live_allow_steps)) }
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = {
                                    val intent = Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", context.packageName, null)
                                    )
                                    context.startActivity(intent)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(stringResource(R.string.live_open_settings)) }
                        }
                }
                Spacer(modifier = Modifier.height(MashyCardGap))
            }

            // H6: GPS failed — say why, offer retry / enable-location.
            // Distance stays labelled "estimated" until GPS is reliable (M3).
            // GPS_ERROR is its own state: it must never read "Location is
            // off" (the GPS is on — it errored), and "Turn on location"
            // is the wrong action for it, so only Retry is offered.
            // B0.1: GPS_PAUSED_BACKGROUND is its own state too — the
            // service restarted in the background and Android refused
            // the location type; counting continued, GPS resumes now
            // that the app is open (Retry re-claims at once).
            if (gpsState == TrackingService.GPS_NO_PERMISSION ||
                gpsState == TrackingService.GPS_OFF ||
                gpsState == TrackingService.GPS_ERROR ||
                gpsState == TrackingService.GPS_PAUSED_BACKGROUND
            ) {
                // Defect 8: 24dp soft card; the GPS title is bold and
                // one line (D12).
                MashyCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = stringResource(
                                when (gpsState) {
                                    TrackingService.GPS_NO_PERMISSION -> R.string.live_gps_no_permission
                                    TrackingService.GPS_ERROR -> R.string.live_gps_error
                                    TrackingService.GPS_PAUSED_BACKGROUND -> R.string.live_gps_paused_background
                                    else -> R.string.live_gps_off
                                }
                            ),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(
                                when (gpsState) {
                                    TrackingService.GPS_NO_PERMISSION -> R.string.live_gps_no_permission_body
                                    TrackingService.GPS_ERROR -> R.string.live_gps_error_body
                                    TrackingService.GPS_PAUSED_BACKGROUND -> R.string.live_gps_paused_background_body
                                    else -> R.string.live_gps_off_body
                                }
                            ),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        // A1-2: no Retry in GPS_NO_PERMISSION — start()
                        // deterministically fails again without the
                        // permission, so the button would be a silent
                        // no-op. "Allow location" below is the action
                        // for this state; Retry stays for GPS_OFF and
                        // GPS_ERROR.
                        if (gpsState != TrackingService.GPS_NO_PERMISSION) {
                            Button(
                                onClick = {
                                    // A1-N3: synchronous guard — start() fires
                                    // an intent with no callback, so a second
                                    // tap in the same frame used to re-enter
                                    // startTracking() (a fresh polling
                                    // coroutine each call). The guard clears
                                    // itself after 2 s (see the effect above).
                                    if (gpsRetryBusy) return@Button
                                    gpsRetryBusy = true
                                    TrackingService.start(context, liveWalk = true)
                                },
                                enabled = !gpsRetryBusy,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(stringResource(R.string.live_gps_retry)) }
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                        if (gpsState == TrackingService.GPS_NO_PERMISSION) {
                            OutlinedButton(
                                onClick = {
                                    // M-4: synchronous guard — set before
                                    // launch(), cleared in the launcher
                                    // callback (or if launch() throws).
                                    if (locationPermissionBusy) return@OutlinedButton
                                    locationPermissionBusy = true
                                    try {
                                        locationPermissionLauncher.launch(
                                            Manifest.permission.ACCESS_FINE_LOCATION
                                        )
                                    } catch (_: Exception) {
                                        locationPermissionBusy = false
                                    }
                                },
                                enabled = !locationPermissionBusy,
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(stringResource(R.string.live_gps_allow)) }
                        } else if (gpsState == TrackingService.GPS_OFF) {
                            OutlinedButton(
                                onClick = {
                                    context.startActivity(
                                        Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                                    )
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(stringResource(R.string.live_gps_enable)) }
                        }
                }
                Spacer(modifier = Modifier.height(MashyCardGap))
            }

            if (s.paused) {
                Text(
                    text = stringResource(R.string.live_paused),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.tertiary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // L-4: the sensor auto-resume's DB write failed — the walk
            // stayed paused in the DB while steps arrived. Say so and
            // point at Resume instead of showing a paused walk that
            // silently gains steps.
            if (s.paused && autoResumeFailed) {
                ErrorText(stringResource(R.string.live_autoresume_failed))
            }

            // Live steps + timer (timer excludes paused time — H11).
            Text(
                text = formatNum(steps, arabic),
                style = MaterialTheme.typography.displayMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(R.string.live_steps),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = formatDuration(elapsedSec, arabic),
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(R.string.live_time),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(MashyCardGap))

            // Distance: GPS km only once GPS is reliable, otherwise the
            // step estimate — one consistent display, labelled honestly.
            // Defect 8: 24dp soft card, value titleLarge bold, label
            // one line (D12).
            MashyCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = if (gpsReliable) stringResource(R.string.live_gps_distance)
                        else stringResource(R.string.live_estimated_distance),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = formatKm(distanceKm, arabic) + " " +
                            stringResource(R.string.common_km),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
            }

            Spacer(modifier = Modifier.height(MashyCardGap))

            // Calories burned so far, at the flat 0.044 kcal/step.
            // Defect 8: 24dp soft card, same shape as the distance card.
            MashyCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.live_calories),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = formatKcal(kcal, arabic) + " " +
                            stringResource(R.string.common_kcal),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
            }

            Spacer(modifier = Modifier.height(MashyCardGap))

            // H2: live route map (same Canvas polyline approach as the
            // History mini-map, with the current position marked).
            SectionTitle(
                text = stringResource(R.string.live_map_title),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(4.dp))
            if (routePoints.size >= 2) {
                // Defect 8: the map sits in a 16dp-rounded frame.
                Box(
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                ) {
                    LiveMap(points = routePoints)
                }
            } else {
                Text(
                    text = stringResource(R.string.live_gps_waiting),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Pause / Resume, with a busy state and a visible error (M9).
            Row(modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { togglePause() },
                    enabled = !pauseBusy,
                    // Defect 8: 56dp action buttons, like Home's.
                    modifier = Modifier.weight(1f).height(56.dp)
                ) {
                    Icon(
                        if (s.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                        contentDescription = null
                    )
                    Text(
                        if (pauseBusy) {
                            stringResource(
                                if (s.paused) R.string.live_resuming
                                else R.string.live_pausing
                            )
                        } else if (s.paused) {
                            stringResource(R.string.live_resume)
                        } else {
                            stringResource(R.string.live_pause)
                        }
                    )
                }
            }
            if (pauseError == "pause") {
                ErrorText(stringResource(R.string.live_pause_error))
            } else if (pauseError == "resume") {
                ErrorText(stringResource(R.string.live_resume_error))
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Finish, with a visible pending state and a clear error if it fails.
            Button(
                onClick = { finishWalk() },
                enabled = !finishing,
                modifier = Modifier.fillMaxWidth().height(56.dp)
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

            Spacer(modifier = Modifier.height(8.dp))

            // H7: discard the walk without saving it (asks first).
            OutlinedButton(
                onClick = { showDiscardConfirm = true },
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.live_discard)) }
            if (discardError == "failed") {
                ErrorText(stringResource(R.string.live_discard_error))
            }

            Spacer(modifier = Modifier.height(16.dp))

            // SOS
            OutlinedButton(
                onClick = {
                    sosOpen = true
                    // M-1: a latched SOS send keeps its confirmation —
                    // reopening the card must not wipe the sent names
                    // (which would leave a disabled button with no
                    // explanation) or re-enable a re-send.
                    // LOW-1 (round 29): a Failed/Unknown partial latch
                    // (sosSent == false, confirmed names persisted) is
                    // also a record worth keeping — wiping here would
                    // erase the line the startedAt effect just rebuilt
                    // from the persisted names before the card ever
                    // showed it. Wipe only when nothing was confirmed.
                    if (!sosSent && sosConfirmedNames.isEmpty()) {
                        sosSentNames = ""
                        sosSkippedNames = ""
                        sosUnknownNames = ""
                        sosFailedNames = ""
                        sosError = ""
                    }
                    drillResult = ""
                    drillNames = emptyList()
                    drillChannel = null
                    drillPreview = ""
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Filled.Warning, contentDescription = null)
                Text(stringResource(R.string.live_sos))
            }

            if (sosOpen) {
                Spacer(modifier = Modifier.height(12.dp))
                SosCard(
                    contacts = contacts,
                    arabic = arabic,
                    sosSentNames = sosSentNames,
                    sosSkippedNames = sosSkippedNames,
                    sosUnknownNames = sosUnknownNames,
                    sosFailedNames = sosFailedNames,
                    sosSending = sosSending,
                    // M-1: latched after a confirmed send this walk.
                    sosSent = sosSent,
                    sosError = sosError,
                    sosLocationStatus = sosLocationStatus,
                    smsPermissionAttempted = smsPermissionAttempted,
                    onSmsPermissionAttemptedChange = { smsPermissionAttempted = it },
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
                    onSendSos = {
                        // M-1: latched after a confirmed send — a second
                        // tap must not send a second full SOS SMS.
                        if (sosSending || sosSent) return@SosCard
                        // R10-1: set the busy flag SYNCHRONOUSLY, before
                        // launching (finishWalk pattern) — sosSending was
                        // set inside the launch, so a second tap in the
                        // same frame launched a second sendSos(): every
                        // trusted contact got the SOS SMS twice, and the
                        // second call's clearOutcomes() wiped the first
                        // call's in-flight sent-confirmations.
                        sosSending = true
                        scope.launch {
                            sosError = ""
                            // R7-1: try/finally — sendSos can throw
                            // (unwrapped DB / notify calls), and without
                            // it the button stuck on "Sending…" forever
                            // with no success and no error.
                            try {
                                // D1: pass the contacts already confirmed
                                // for this walk's SOS — a retry texts only
                                // the still-unreached contacts.
                                when (val result = SosHelper.sendSos(context, sosConfirmedNames)) {
                                is SosHelper.Result.Sent -> {
                                    sosSentNames = joinNames(result.names, arabic)
                                    sosSkippedNames = joinNames(result.skipped, arabic)
                                    sosUnknownNames = ""
                                    sosFailedNames = ""
                                    sosConfirmedNames = result.names.toSet()
                                    // M-1: confirmed send — latch the SOS
                                    // button for the rest of this walk
                                    // (cleared by the startedAt effect when
                                    // a new walk starts). The disabled
                                    // button + the sent line below it are
                                    // the visible sent state.
                                    sosSent = true
                                    // D-NEW-B: persist the latch (keyed by
                                    // this walk's startedAt) so Back +
                                    // Resume / process death cannot
                                    // re-enable Send for the same walk.
                                    persistSosLatch()
                                    // A successful send clears the stale
                                    // permission-attempt flag, so a later
                                    // revocation starts from a clean state.
                                    smsPermissionAttempted = false
                                }
                                SosHelper.Result.NoContacts -> {
                                    sosError = "no_contact"
                                }
                                SosHelper.Result.PermissionMissing -> {
                                    sosError = "no_permission"
                                }
                                is SosHelper.Result.Failed -> {
                                    sosSentNames = joinNames(result.sent, arabic)
                                    sosSkippedNames = joinNames(result.skipped, arabic)
                                    sosUnknownNames = ""
                                    // A1-N1: name who definitively failed
                                    // — the pure-failure case previously
                                    // never named the failed contact.
                                    sosFailedNames = joinNames(result.failed, arabic)
                                    // D1: latch the contacts this SOS
                                    // already reached, so a retry skips them.
                                    sosConfirmedNames = result.sent.toSet()
                                    // D-NEW-B: persist the partial latch —
                                    // a retry after re-entry must skip
                                    // these contacts too.
                                    persistSosLatch()
                                    sosError = when {
                                        result.sent.isNotEmpty() -> {
                                            "partial:${joinNames(result.sent, arabic)}"
                                        }
                                        result.skipped.isNotEmpty() -> "skipped"
                                        else -> "failed"
                                    }
                                }
                                is SosHelper.Result.Unknown -> {
                                    sosSentNames = joinNames(result.confirmed, arabic)
                                    sosUnknownNames = joinNames(result.unknown, arabic)
                                    sosSkippedNames = joinNames(result.skipped, arabic)
                                    // A1-N1: a mixed call can also carry
                                    // definitive failures — name them here
                                    // instead of leaving sosError = "" as
                                    // the only signal (i.e. none at all).
                                    sosFailedNames = joinNames(result.failed, arabic)
                                    // D1: latch the confirmed contacts, so
                                    // a retry skips them.
                                    sosConfirmedNames = result.confirmed.toSet()
                                    // D-NEW-B: persist the partial latch —
                                    // a retry after re-entry must skip
                                    // these contacts too.
                                    persistSosLatch()
                                    // A1-1: the pure-Unknown case used to
                                    // leave sosError = "", so only the
                                    // tertiary status line rendered and
                                    // nothing told the user to retry.
                                    // "unknown" renders the explicit retry
                                    // cue below, same pattern as Failed.
                                    sosError = "unknown"
                                }
                                SosHelper.Result.RegistrationFailed -> {
                                    sosError = "registration_failed"
                                }
                            }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                sosError = "failed"
                            } finally {
                                sosSending = false
                            }
                        }
                    },
                    onAddContact = { name, phone ->
                        features.addContact(name, phone)
                    },
                    onClose = { sosOpen = false }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // M1: live share now really shares the live walk stats.
            // Defect 8: 24dp soft card; the share title is titleMedium
            // bold, one line (D12).
            MashyCard(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Share, contentDescription = null)
                        Text(
                            text = stringResource(R.string.live_share_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.live_share_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { shareWalk(steps, distanceKm, elapsedSec, kcal, estimated = !gpsReliable) },
                        // L-7: see the summary share button above.
                        enabled = !shareBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.Share, contentDescription = null)
                        Text(stringResource(R.string.live_summary_share))
                    }
                    if (shareError) {
                        ErrorText(stringResource(R.string.live_share_error))
                    }
            }
        }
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

    // H5: "Still walking?" dialog on AUTO-pause only. Back / tap-outside
    // must NOT consume the prompt for that auto-pause (onDismissRequest
    // does nothing), and "Yes" only marks it dismissed AFTER the resume
    // actually succeeds — a failed resume re-prompts instead of losing it.
    // "No, finish" does NOT dismiss it — the dialog stays until the
    // finish actually succeeds (finishDone hides it).
    if (showStillWalking && s != null) {
        AlertDialog(
            onDismissRequest = { },
            // Defect 8: the dialog title is bold, one line (D12).
            title = {
                Text(
                    text = stringResource(R.string.live_still_walking_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            },
            text = {
                Column {
                    Text(stringResource(R.string.live_still_walking_body))
                    // R10-6: a finish failure only set finishError, which
                    // rendered in the column BEHIND this modal dialog — the
                    // dialog stayed open with no feedback and no visible
                    // retry cue. Surface it inside the dialog.
                    if (finishError == "failed") {
                        Spacer(modifier = Modifier.height(8.dp))
                        ErrorText(stringResource(R.string.live_finish_error))
                    } else if (finishError == "no-session") {
                        Spacer(modifier = Modifier.height(8.dp))
                        ErrorText(stringResource(R.string.live_no_session))
                    }
                }
            },
            confirmButton = {
                // N6: disabled while a pause/resume is in flight — a
                // tap then cannot silently do nothing (togglePause
                // early-returns while pauseBusy without invoking onDone).
                TextButton(
                    enabled = !pauseBusy,
                    onClick = {
                        togglePause(onDone = { ok ->
                            if (ok) stillWalkingDismissedFor = autoPauseAt
                        })
                    }
                ) { Text(stringResource(R.string.live_still_walking_yes)) }
            },
            dismissButton = {
                TextButton(
                    enabled = !finishing,
                    onClick = { finishWalk() }
                ) {
                    Text(stringResource(R.string.live_still_walking_no))
                }
            }
        )
    }
}

/**
 * H2: live route polyline, same Canvas approach as HistoryScreen's
 * RouteMiniMap (points normalised to the canvas, green start / red end),
 * plus a blue dot for the current position. The scale is uniform on both
 * axes so the route is not stretched. Under 2 points LiveMap itself
 * renders nothing (defensive guard below), and the callers differ in
 * what they show instead: the live branch shows "waiting for GPS"
 * ([live_gps_waiting]), while the finished-summary call site renders
 * nothing at all — correct for a finished walk, where there is no GPS
 * still to wait for. The current-position dot is drawn offset
 * from (and smaller than) the red end dot so it never hides it, and a
 * finished route ([showCurrentPosition] = false) shows no current
 * position at all — there is no "current" position on a completed route.
 */
@Composable
private fun LiveMap(points: List<Pair<Double, Double>>, showCurrentPosition: Boolean = true) {
    // R20: defensive guard — mapped.first()/last() below crash on
    // < 2 points. Both call sites already guard (size >= 2), but the
    // composable must not crash if a future caller forgets.
    if (points.size < 2) return
    val lineColor = MaterialTheme.colorScheme.primary
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(140.dp)
    ) {
        val lats = points.map { it.first }
        val lngs = points.map { it.second }
        val minLat = lats.minOrNull() ?: return@Canvas
        val maxLat = lats.maxOrNull() ?: return@Canvas
        val minLng = lngs.minOrNull() ?: return@Canvas
        val maxLng = lngs.maxOrNull() ?: return@Canvas
        val latRange = (maxLat - minLat).takeIf { it > 0 } ?: 1.0
        val lngRange = (maxLng - minLng).takeIf { it > 0 } ?: 1.0
        // R8-14: a degree of longitude is shorter than a degree of
        // latitude away from the equator (~0.87x at Cairo) — scale
        // longitude by cos(latitude) so the route is not stretched ~15%.
        val cosLat = cos(Math.toRadians((minLat + maxLat) / 2.0))
            .coerceAtLeast(0.1)
        val lngRangeScaled = lngRange * cosLat
        val pad = 28f
        val scale = minOf(
            (size.width - pad * 2) / lngRangeScaled.toFloat(),
            (size.height - pad * 2) / latRange.toFloat()
        )
        val drawW = (lngRangeScaled * scale).toFloat()
        val drawH = (latRange * scale).toFloat()
        val offsetX = (size.width - drawW) / 2f
        val offsetY = (size.height - drawH) / 2f
        fun toOffset(point: Pair<Double, Double>): Offset {
            val x = offsetX + ((point.second - minLng) / lngRange).toFloat() * drawW
            // Latitude grows upwards; canvas y grows downwards.
            val y = offsetY + (1f - ((point.first - minLat) / latRange).toFloat()) * drawH
            return Offset(x, y)
        }
        val mapped = points.map(::toOffset)
        for (i in 0 until mapped.size - 1) {
            drawLine(
                color = lineColor,
                start = mapped[i],
                end = mapped[i + 1],
                strokeWidth = 4f
            )
        }
        drawCircle(color = Color.Green, radius = 8f, center = mapped.first())
        drawCircle(color = Color.Red, radius = 8f, center = mapped.last())
        if (showCurrentPosition) {
            // Current position: smaller blue dot with a white ring, offset
            // up-right from the end so the red end dot stays fully visible.
            // N9: the dot is clamped inside the canvas (its 9f white ring
            // plus the 14f offset used to clip at the top/right edge) —
            // padding alone cannot save a route point already at the edge.
            val raw = mapped.last() + Offset(14f, -14f)
            val current = Offset(
                raw.x.coerceIn(9f, (size.width - 9f).coerceAtLeast(9f)),
                raw.y.coerceIn(9f, (size.height - 9f).coerceAtLeast(9f))
            )
            drawCircle(color = Color.White, radius = 9f, center = current)
            drawCircle(color = Color.Blue, radius = 6f, center = current)
        }
    }
}

@Composable
private fun SosCard(
    contacts: List<com.mashy.walkers.data.TrustedContactEntity>,
    arabic: Boolean,
    sosSentNames: String,
    sosSkippedNames: String,
    sosUnknownNames: String,
    // A1-N1: contacts whose SMS definitively failed — rendered as a
    // named error line, never silently dropped.
    sosFailedNames: String,
    sosSending: Boolean,
    // M-1: true after a confirmed SOS send this walk — Send stays
    // disabled until a new walk starts.
    sosSent: Boolean,
    sosError: String,
    sosLocationStatus: String,
    // R4-7: hoisted from SosCard's own remember — owned by the screen so
    // the denied-permission error survives closing/reopening the card.
    smsPermissionAttempted: Boolean,
    onSmsPermissionAttemptedChange: (Boolean) -> Unit,
    drillResult: String,
    // Names drill() itself returned (may differ from the contacts Flow).
    drillNames: List<String>,
    // S1: drill channel + exact message preview (nothing sent/opened).
    drillChannel: SosChannel?,
    drillPreview: String,
    // R10-8: disables the drill button while a drill is in flight.
    drillBusy: Boolean,
    onDrill: () -> Unit,
    onDrillResultChange: (String) -> Unit,
    onSendSos: () -> Unit,
    onAddContact: suspend (String, String) -> Result<Long>,
    onClose: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    // R9-8: busy guard for the add-contact button (see below).
    var addBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    // H12: SOS can request the SMS permission in-app now; when it is
    // permanently denied the user is sent to app Settings instead.
    var smsGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    // M-4: synchronous guard for the SMS permission launcher (see the
    // buttons below) — set before launch(), cleared in the launcher
    // callback (or if launch() throws).
    var smsPermissionBusy by remember { mutableStateOf(false) }
    // True once the user has actually tried to send: the red
    // "no permission" error must not appear before that, and the flag
    // must be re-checked whenever the card resumes (e.g. back from
    // Settings where the permission was just granted) — not only once.
    // (The flag itself is hoisted to the screen level — see R4-7.)
    fun refreshSmsGranted() {
        smsGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.SEND_SMS
        ) == PackageManager.PERMISSION_GRANTED
        // The "attempted" flag is stale once the permission is granted —
        // reset it, so a later revocation starts from a clean state
        // instead of showing a stale denied error.
        if (smsGranted) onSmsPermissionAttemptedChange(false)
    }
    LaunchedEffect(Unit) { refreshSmsGranted() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refreshSmsGranted() }
    // S1: picking the SMS channel requests SEND_SMS but must NOT then
    // auto-send an SOS — only a request that came from the Send /
    // Request-SMS buttons continues into onSendSos on grant.
    var smsPermissionForSend by remember { mutableStateOf(false) }
    val smsPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        // M-4: release the SMS permission guard (see the buttons below).
        smsPermissionBusy = false
        smsGranted = granted
        val forSend = smsPermissionForSend
        smsPermissionForSend = false
        if (granted) {
            onSmsPermissionAttemptedChange(false)
            if (forSend) onSendSos()
        }
    }
    fun requestSmsPermission(forSend: Boolean) {
        if (smsPermissionBusy) return
        // The red no-permission error is only for a send attempt, not
        // for merely picking the SMS channel at setup.
        if (forSend) onSmsPermissionAttemptedChange(true)
        smsPermissionForSend = forSend
        smsPermissionBusy = true
        try {
            smsPermissionLauncher.launch(Manifest.permission.SEND_SMS)
        } catch (_: Exception) {
            smsPermissionBusy = false
            smsPermissionForSend = false
        }
    }

    // S1 two-channel SOS state. Channel unset = first setup asks.
    var sosChannel by remember { mutableStateOf(SosHelper.channel(context)) }
    fun pickChannel(channel: SosChannel) {
        SosHelper.setChannel(context, channel)
        sosChannel = channel
        // SEND_SMS is requested ONLY when the user picks SMS.
        if (channel == SosChannel.SMS && !smsGranted) requestSmsPermission(forSend = false)
    }
    // WhatsApp queue: targets opened one by one, in saved order. An
    // opened chat is never a sent claim — the user taps Send there.
    // Queue state persists in prefs so closing the card / process
    // death after returning from WhatsApp does not lose progress.
    val waPrefs = remember {
        context.getSharedPreferences("mashy_home", Context.MODE_PRIVATE)
    }
    var waTargets by remember {
        val names = waPrefs.getString("sos_wa_names", "")?.split("\u001F")?.filter { it.isNotEmpty() } ?: emptyList()
        val urls = waPrefs.getString("sos_wa_urls", "")?.split("\u001F")?.filter { it.isNotEmpty() } ?: emptyList()
        mutableStateOf(names.zip(urls).map { SosHelper.WhatsAppTarget(it.first, it.second) })
    }
    var waIndex by remember { mutableStateOf(waPrefs.getInt("sos_wa_index", -1)) }
    var waOpenedNames by remember {
        mutableStateOf(
            waPrefs.getString("sos_wa_opened", "")?.split("\u001F")?.filter { it.isNotEmpty() } ?: emptyList()
        )
    }
    var waSkippedNames by remember {
        mutableStateOf(
            waPrefs.getString("sos_wa_skipped", "")?.split("\u001F")
                ?.filter { it.isNotEmpty() } ?: emptyList()
        )
    }
    var waBusy by remember { mutableStateOf(false) }
    var waOpening by remember { mutableStateOf(false) }
    var waError by remember { mutableStateOf("") }
    var waAwaitingReturn by remember { mutableStateOf(false) }
    var waReturned by remember { mutableStateOf(waIndex >= 0) }
    var waStopped by remember { mutableStateOf(waPrefs.getBoolean("sos_wa_stopped", false)) }
    fun persistWaQueue() {
        waPrefs.edit()
            .putString("sos_wa_names", waTargets.joinToString("\u001F") { it.name })
            .putString("sos_wa_urls", waTargets.joinToString("\u001F") { it.url })
            .putInt("sos_wa_index", waIndex)
            .putString("sos_wa_opened", waOpenedNames.joinToString("\u001F"))
            .putBoolean("sos_wa_stopped", waStopped)
            .putString("sos_wa_skipped", waSkippedNames.joinToString("\u001F"))
            .putLong("sos_wa_saved_at", System.currentTimeMillis())
            .apply()
    }
    // A persisted queue older than 30 min carries a stale time/location
    // snapshot — never offer it as a current SOS.
    LaunchedEffect(Unit) {
        val savedAt = waPrefs.getLong("sos_wa_saved_at", 0L)
        if (waTargets.isNotEmpty() &&
            System.currentTimeMillis() - savedAt > 30 * 60 * 1000L
        ) {
            waTargets = emptyList()
            waIndex = -1
            waOpenedNames = emptyList()
            waSkippedNames = emptyList()
            waStopped = false
            persistWaQueue()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        sosChannel = SosHelper.channel(context)
        if (waAwaitingReturn) {
            waAwaitingReturn = false
            waReturned = true
        }
    }
    fun openWhatsAppTarget(index: Int) {
        // Synchronous guard: a double-tap must not fire two intents.
        if (waOpening || waBusy) return
        // Only the next unopened target may open — a rapid second tap
        // on Next must not re-fire the same chat.
        if (index != waIndex + 1) return
        val target = waTargets.getOrNull(index) ?: return
        waOpening = true
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target.url))
            // Pin to WhatsApp so the link cannot land in a browser
            // while the UI says "WhatsApp opened".
            SosHelper.whatsAppPackage(context)?.let { intent.setPackage(it) }
            context.startActivity(intent)
            waIndex = index
            waOpenedNames = waOpenedNames + target.name
            waAwaitingReturn = true
            waReturned = false
            waStopped = false
            waError = ""
            persistWaQueue()
        } catch (e: android.content.ActivityNotFoundException) {
            waError = "not_installed"
        } catch (_: Exception) {
            waError = "failed"
        } finally {
            waOpening = false
        }
    }
    fun startWhatsAppSos() {
        if (waBusy) return
        if (!SosHelper.isWhatsAppInstalled(context)) {
            waError = "not_installed"
            return
        }
        waBusy = true
        waError = ""
        // Clear any previous queue up front so stale Next/Stop/done
        // controls cannot act on an old message during preparation.
        waTargets = emptyList()
        waIndex = -1
        waOpenedNames = emptyList()
        waSkippedNames = emptyList()
        waStopped = false
        waReturned = false
        persistWaQueue()
        scope.launch {
            try {
                val plan = SosHelper.prepareWhatsApp(context)
                when {
                    plan == null -> waError = "none"
                    plan.targets.isEmpty() -> {
                        waSkippedNames = plan.skipped
                        persistWaQueue()
                        waError = "no_targets"
                    }
                    else -> {
                        waTargets = plan.targets
                        waSkippedNames = plan.skipped
                        persistWaQueue()
                        // Clear busy BEFORE opening: openWhatsAppTarget
                        // refuses while waBusy (its double-tap guard).
                        waBusy = false
                        openWhatsAppTarget(0)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                waError = "failed"
            } finally {
                waBusy = false
            }
        }
    }
    fun openAppSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        )
        context.startActivity(intent)
    }

    // Defect 8: the SOS card is a 24dp soft card, its title bold and
    // one line (D12). All SOS logic, latches and guards are untouched.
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
                // M5: whether a position will be included in the SMS.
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
                // S1: channel choice. Unset = first setup asks; picking
                // SMS is the only path that requests SEND_SMS.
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
                Spacer(modifier = Modifier.height(8.dp))
                if (sosChannel == SosChannel.SMS && !smsGranted) {
                    // Red error only after the user has tried to send —
                    // never on first opening the card. The request /
                    // Settings actions stay available before that.
                    if (smsPermissionAttempted) {
                        ErrorText(stringResource(R.string.dt2_live_sos_no_permission))
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                    OutlinedButton(
                        onClick = { requestSmsPermission(forSend = false) },
                        enabled = !smsPermissionBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.live_sos_request_sms)) }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { openAppSettings() },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(stringResource(R.string.live_open_settings)) }
                    Spacer(modifier = Modifier.height(8.dp))
                }
                if (sosChannel == SosChannel.SMS) {
                    Button(
                        onClick = {
                            // R10-1: synchronous guard — enabled = !sosSending
                            // alone only takes effect after recomposition, so a
                            // second tap in the same frame could still reach
                            // onSendSos (which now guards too).
                            // M-1: a latched SOS send never re-sends.
                            if (sosSending || sosSent) return@Button
                            if (!smsGranted) {
                                requestSmsPermission(forSend = true)
                            } else {
                                onSendSos()
                            }
                        },
                        enabled = !sosSending && !sosSent && !smsPermissionBusy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (sosSending) stringResource(R.string.dt2_live_sos_sending)
                            else stringResource(R.string.live_sos_send)
                        )
                    }
                } else if (sosChannel == SosChannel.WHATSAPP) {
                    // S1 WhatsApp: open each contact's pre-filled chat in
                    // order. Never a sent claim — the user taps Send in
                    // WhatsApp. No SEND_SMS permission on this path.
                    val waQueueActive = waTargets.isNotEmpty() && waIndex >= 0 &&
                        !waStopped && !(waReturned && waIndex >= waTargets.lastIndex)
                    if (sosSent) {
                        // SMS SOS already confirmed this walk — a second
                        // full alert on the other channel is not offered.
                        SuccessText(stringResource(R.string.dt2_live_sos_already_sent))
                    } else if (!waQueueActive) {
                        Button(
                            onClick = { startWhatsAppSos() },
                            enabled = !waBusy && !waOpening,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                if (waBusy) stringResource(R.string.sos_preparing)
                                else stringResource(R.string.sos_send_whatsapp)
                            )
                        }
                    }
                    if (!sosSent && waOpenedNames.isNotEmpty() && !waStopped &&
                        !(waReturned && waIndex >= waTargets.lastIndex)
                    ) {
                        Text(
                            stringResource(
                                R.string.sos_whatsapp_opened_fmt,
                                waOpenedNames.last()
                            )
                        )
                    }
                    if (!sosSent && waReturned && !waStopped && waIndex in 0 until waTargets.lastIndex) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(
                            onClick = { openWhatsAppTarget(waIndex + 1) },
                            enabled = !waBusy && !waOpening,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                stringResource(
                                    R.string.sos_whatsapp_next_fmt,
                                    waTargets[waIndex + 1].name
                                )
                            )
                        }
                    }
                    if (!sosSent && waTargets.isNotEmpty() && waIndex >= 0 && !waStopped &&
                        !(waReturned && waIndex >= waTargets.lastIndex)
                    ) {
                        TextButton(
                            onClick = {
                                waStopped = true
                                persistWaQueue()
                            },
                            enabled = !waBusy && !waOpening,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(stringResource(R.string.sos_whatsapp_stop)) }
                    }
                    if (!sosSent && (waStopped || (waReturned && waTargets.isNotEmpty() &&
                            waIndex >= waTargets.lastIndex)) && waOpenedNames.isNotEmpty()
                    ) {
                        Text(
                            stringResource(
                                R.string.sos_whatsapp_done_fmt,
                                joinNames(waOpenedNames, arabic)
                            )
                        )
                    }
                    if (waSkippedNames.isNotEmpty()) {
                        ErrorText(
                            stringResource(
                                R.string.live_sos_skipped_fmt,
                                joinNames(waSkippedNames, arabic)
                            )
                        )
                    }
                    when (waError) {
                        "not_installed" -> {
                            ErrorText(stringResource(R.string.sos_whatsapp_not_installed))
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { pickChannel(SosChannel.SMS) },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(stringResource(R.string.sos_use_sms_instead)) }
                        }
                        "none" -> ErrorText(stringResource(R.string.live_sos_no_contact))
                        "no_targets" -> ErrorText(stringResource(R.string.dt2_live_sos_failed))
                        "failed" -> ErrorText(stringResource(R.string.dt2_live_sos_failed))
                    }
                }
                if (sosSentNames.isNotBlank()) {
                    SuccessText(
                        stringResource(R.string.dt2_live_sos_sent_fmt, sosSentNames)
                    )
                } else if (sosSent) {
                    // LOW-2 (round 29): the Send button is disabled
                    // whenever sosSent is true, so a latched send with
                    // an empty names list (contacts deleted after the
                    // send, or an empty stored set) must still show an
                    // explanation — never a disabled button with no line.
                    SuccessText(
                        stringResource(R.string.dt2_live_sos_already_sent)
                    )
                }
                if (sosUnknownNames.isNotBlank()) {
                    // M4: sent but never confirmed — say so, do not claim "sent".
                    Text(
                        text = stringResource(
                            R.string.live_sos_unknown_fmt,
                            sosUnknownNames
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
                if (sosFailedNames.isNotBlank()) {
                    // A1-N1: definitively failed — name who, so a
                    // "sent to A, unknown: B" line never hides C's
                    // failed SMS, and a pure failure names the contact.
                    ErrorText(
                        stringResource(
                            R.string.live_sos_failed_fmt,
                            sosFailedNames
                        )
                    )
                }
                if (sosSkippedNames.isNotBlank()) {
                    ErrorText(
                        stringResource(R.string.live_sos_skipped_fmt, sosSkippedNames)
                    )
                }
                if (sosError.isNotBlank()) {
                    ErrorText(
                        when {
                            sosError == "no_contact" -> stringResource(R.string.live_sos_no_contact)
                            sosError == "no_permission" -> stringResource(R.string.dt2_live_sos_no_permission)
                            sosError == "registration_failed" -> stringResource(R.string.live_sos_registration_failed)
                            sosError == "failed" -> stringResource(R.string.dt2_live_sos_failed)
                            sosError == "unknown" -> stringResource(R.string.live_sos_unknown_retry)
                            // Defect 1: no "skipped" arm here — the standalone
                            // sosSkippedNames line above already renders
                            // "Skipped: <names>" whenever skipped names exist,
                            // so a second arm here would duplicate it.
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
