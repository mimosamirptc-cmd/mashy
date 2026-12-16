package com.mashy.walkers.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.FirestoreRepository
import com.mashy.walkers.data.LiveLocationPolicy
import com.mashy.walkers.data.LiveSharingStopBus
import com.mashy.walkers.data.RequestKind
import com.mashy.walkers.data.RequestStatus
import com.mashy.walkers.service.LiveSharingNotifier
import com.mashy.walkers.service.Notifications
import com.mashy.walkers.ui.BuddyLiveMap
import com.mashy.walkers.ui.ErrorText
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.PrimaryButton
import com.mashy.walkers.ui.design.SecondaryButton
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * One consented live-location session for one accepted Buddy
 * request. Exact coordinates exist in exactly one overwritten
 * Firestore document per participant and only while [sharing] is
 * on. Partner coordinates are not even observed until this user
 * shares too (reciprocity), and are cleared the moment sharing
 * stops, the request ends, the window closes, or a block appears.
 */
internal class LiveLocationSessionState(
    val requestId: String,
    val myUid: String,
    partnerUidHint: String?,
    partnerNameHint: String?,
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val firestore = AppContainer.firestoreRepository
    private val prefs = context.getSharedPreferences(
        BUDDY_PREFS_NAME, Context.MODE_PRIVATE
    )

    var request by mutableStateOf<FirestoreRepository.CloudWalkRequest?>(null)
    var requestLoaded by mutableStateOf(false)
    var requestError by mutableStateOf(false)
    var ownFix by mutableStateOf<Location?>(null)
    var partnerLocation by mutableStateOf<FirestoreRepository.LiveLocation?>(null)
    var sharing by mutableStateOf(false)
    var permissionGranted by mutableStateOf(hasLocationPermission(context))
    var permissionDenied by mutableStateOf(false)
    var publishError by mutableStateOf(false)
    /** Why publishing is failing, so the panel names the real
     * reason instead of a generic connection error. */
    var publishErrorKind by mutableStateOf<PublishErrorKind?>(null)
    /** True only after a fix actually reached Firestore: the
     * panel must not claim "sharing" before that. */
    var publishedOnce by mutableStateOf(false)
    var blocked by mutableStateOf(false)
    var follow by mutableStateOf(true)
    var recenterNonce by mutableIntStateOf(0)
    var promptVisible by mutableStateOf(false)
    var nowMs by mutableLongStateOf(System.currentTimeMillis())

    var proximityState by mutableStateOf(loadProximityState())
        private set

    private var partnerUidHintState by mutableStateOf(partnerUidHint)
    private var partnerNameHintState by mutableStateOf(partnerNameHint)
    private var keepSharingOnDispose = false
    private var lastPublishAtMs = 0L
    private var lastPublishedPoint: Pair<Double, Double>? = null
    private var publishInFlight = false

    enum class PublishErrorKind { NO_FIX, GPS_WEAK, NETWORK }

    val partnerUid: String?
        get() = request?.let { req ->
            when (myUid) {
                req.creatorUid -> req.accepterUid.takeIf { it.isNotBlank() }
                req.accepterUid -> req.creatorUid.takeIf { it.isNotBlank() }
                else -> null
            }
        } ?: partnerUidHintState?.takeIf { it.isNotBlank() }

    val partnerName: String
        get() {
            val fromRequest = request?.let { req ->
                if (req.creatorUid == myUid) req.accepterName
                else req.creatorName
            }?.takeIf { it.isNotBlank() }
            return fromRequest
                ?: partnerNameHintState?.takeIf { it.isNotBlank() }
                ?: ""
        }

    val terminal: Boolean
        get() = request?.status in setOf(
            RequestStatus.COMPLETED.name,
            RequestStatus.CANCELLED.name,
            RequestStatus.EXPIRED.name
        )

    val windowOpen: Boolean
        get() = request?.let { req ->
            LiveLocationPolicy.isSharingWindowOpen(
                status = req.status,
                kind = req.kind,
                plannedAtMs = req.plannedAt,
                durationMin = req.durationMin,
                nowMs = nowMs
            )
        } ?: false

    val plannedWaiting: Boolean
        get() {
            val req = request ?: return false
            return req.status == RequestStatus.ACCEPTED.name &&
                req.kind == RequestKind.PLANNED.name &&
                req.plannedAt != null &&
                nowMs < req.plannedAt - 30L * 60L * 1000L
        }

    val partnerFresh: Boolean
        get() = partnerLocation?.let {
            LiveLocationPolicy.isFresh(it.updatedAtMs, it.expiresAtMs, nowMs)
        } ?: false

    val ownFresh: Boolean
        get() = ownFix?.let { nowMs - it.time in 0..LiveLocationPolicy.FRESH_MS }
            ?: false

    val distanceM: Double?
        get() {
            val own = ownFix ?: return null
            val partner = partnerLocation ?: return null
            if (!sharing || !publishedOnce || !ownFresh ||
                !partnerFresh) return null
            return LiveLocationPolicy.distanceMeters(
                own.latitude, own.longitude,
                partner.latitude, partner.longitude
            )
        }

    /**
     * Returning to the foreground after the process was frozen:
     * [nowMs] may be minutes old, so an expired partner document
     * would briefly pass the freshness check and the partner
     * marker would reappear. Refresh the clock first and drop an
     * expired partner location outright.
     */
    fun onResume() {
        nowMs = System.currentTimeMillis()
        val partner = partnerLocation
        if (partner != null && partner.expiresAtMs <= nowMs) {
            partnerLocation = null
            promptVisible = false
        }
    }

    fun updateHints(partnerUid: String?, partnerName: String?) {
        if (!partnerUid.isNullOrBlank()) partnerUidHintState = partnerUid
        if (!partnerName.isNullOrBlank()) partnerNameHintState = partnerName
    }

    /**
     * Consent lives in memory only (companion set), never in
     * prefs: rotation and the meetup -> live-walk handoff keep it
     * within this process, but after process death sharing never
     * auto-resumes — a fresh Share tap is required.
     */
    fun hasConsent(): Boolean = consentKey() in processConsents

    fun startSharing() {
        permissionGranted = hasLocationPermission(context)
        if (!permissionGranted) {
            permissionDenied = true
            return
        }
        if (!windowOpen || blocked || terminal) return
        permissionDenied = false
        processConsents += consentKey()
        // Drop any legacy persisted consent from older builds.
        prefs.edit().remove(consentKey()).apply()
        LiveSharingStopBus.consume(requestId, myUid)
        sharing = true
        publishLatest(force = true)
    }

    fun onPermissionResult(granted: Boolean) {
        permissionGranted = granted || hasLocationPermission(context)
        if (permissionGranted) {
            permissionDenied = false
            startSharing()
        } else {
            permissionDenied = true
        }
    }

    fun stopSharing(clearConsent: Boolean = true) {
        val wasSharing = sharing
        sharing = false
        publishedOnce = false
        publishError = false
        publishErrorKind = null
        partnerLocation = null
        promptVisible = false
        LiveSharingNotifier.cancel(context)
        if (clearConsent) {
            processConsents -= consentKey()
            prefs.edit().remove(consentKey()).apply()
        }
        if (wasSharing || hasConsent()) {
            // Survive leaving the screen (finish/discard/back).
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    firestore.stopLiveLocation(requestId, myUid)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Expiry (<=35 min) is the backstop; the UI has
                    // already stopped claiming to share.
                }
            }
        }
    }

    /** Meetup -> Live Walk handoff: consent carries into the walk. */
    fun prepareHandoffToWalk() {
        keepSharingOnDispose = true
    }

    fun cancelHandoffToWalk() {
        keepSharingOnDispose = false
    }

    fun clearSessionPrefs() {
        processConsents -= consentKey()
        LiveSharingNotifier.cancel(context)
        prefs.edit()
            .remove(consentKey())
            .remove(proximitySuppressedKey())
            .remove(proximityRearmKey())
            .remove(proximityAnsweredKey())
            .apply()
        proximityState = LiveLocationPolicy.ProximityState()
    }

    fun onDispose() {
        val activity = generateSequence(context) {
            (it as? ContextWrapper)?.baseContext
        }.filterIsInstance<Activity>().firstOrNull()
        if (activity?.isChangingConfigurations == true) return
        if (keepSharingOnDispose) return
        val wasSharing = sharing
        sharing = false
        partnerLocation = null
        // Leaving the meetup/walk surface ends this sharing session.
        // Consent is cleared too, so reopening later asks again
        // instead of silently resuming exact-location sharing.
        processConsents -= consentKey()
        prefs.edit().remove(consentKey()).apply()
        LiveSharingNotifier.cancel(context)
        if (wasSharing) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    firestore.stopLiveLocation(requestId, myUid)
                } catch (_: Exception) {
                    // Short expiry is the backstop.
                }
            }
        }
    }

    fun acceptFix(fix: Location) {
        val now = System.currentTimeMillis()
        if (now - fix.time !in 0..LiveLocationPolicy.FRESH_MS) return
        val current = ownFix
        val accept = current == null ||
            fix.accuracy <= current.accuracy + 35f ||
            fix.time - current.time > 6_000L
        if (accept) {
            // Smooth GPS jitter instead of teleporting the marker:
            // blend a close fix toward the previous point. A real
            // move (>60m) is accepted as-is so walking is not lagged.
            ownFix = if (current != null &&
                LiveLocationPolicy.distanceMeters(
                    current.latitude, current.longitude,
                    fix.latitude, fix.longitude
                ) in 3.0..60.0
            ) {
                Location(fix).apply {
                    latitude = current.latitude * 0.45 + fix.latitude * 0.55
                    longitude = current.longitude * 0.45 + fix.longitude * 0.55
                }
            } else fix
            nowMs = now
            if (sharing) publishLatest(force = false)
        }
    }

    fun publishLatest(force: Boolean) {
        if (!sharing || publishInFlight) return
        val fix = ownFix ?: run {
            publishError = true
            publishErrorKind = PublishErrorKind.NO_FIX
            return
        }
        val now = System.currentTimeMillis()
        val accuracy = if (fix.hasAccuracy()) {
            fix.accuracy.toDouble()
        } else {
            Double.MAX_VALUE
        }
        if (!LiveLocationPolicy.canPublish(accuracy, now - fix.time)) {
            publishError = true
            publishErrorKind = PublishErrorKind.GPS_WEAK
            return
        }
        val point = fix.latitude to fix.longitude
        val movedM = lastPublishedPoint?.let {
            LiveLocationPolicy.distanceMeters(
                it.first, it.second, point.first, point.second
            )
        } ?: Double.MAX_VALUE
        if (!force && now - lastPublishAtMs < 3_000L && movedM < 5.0) {
            return
        }
        publishInFlight = true
        scope.launch {
            try {
                val ok = firestore.publishLiveLocation(
                    requestId = requestId,
                    uid = myUid,
                    latitude = fix.latitude,
                    longitude = fix.longitude,
                    accuracyM = accuracy
                )
                publishError = !ok
                publishErrorKind = if (ok) null
                else PublishErrorKind.NETWORK
                if (ok) {
                    lastPublishAtMs = System.currentTimeMillis()
                    lastPublishedPoint = point
                    if (!publishedOnce) {
                        publishedOnce = true
                        // Background indicator + Stop, only once
                        // sharing is actually live.
                        LiveSharingNotifier.show(
                            context, requestId, myUid, partnerName
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                publishError = true
                publishErrorKind = PublishErrorKind.NETWORK
            } finally {
                publishInFlight = false
            }
        }
    }

    fun evaluateProximity() {
        val own = ownFix
        val partner = partnerLocation
        val result = LiveLocationPolicy.evaluateProximity(
            state = proximityState,
            distanceM = distanceM,
            ownAccuracyM = own?.takeIf { it.hasAccuracy() }
                ?.accuracy?.toDouble(),
            partnerAccuracyM = partner?.accuracyM,
            ownAgeMs = own?.let { nowMs - it.time },
            partnerAgeMs = partner?.let { nowMs - it.updatedAtMs },
            nowMs = nowMs
        )
        proximityState = result.state
        saveProximityState()
        if (result.showPrompt) {
            promptVisible = true
            // The in-app prompt is already on screen when the app is
            // foreground; a system notification then is a duplicate
            // alert for the same event. Notify only when backgrounded
            // (meetup screen composed but activity paused).
            if (!Notifications.isAppForeground(context)) {
                val name = partnerName.ifBlank {
                    context.getString(R.string.notif_proximity_partner_fallback)
                }
                scope.launch { Notifications.showAndStore(context,
                    Notifications.requestNotifId(requestId.hashCode().toLong()), "proximity",
                    context.getString(R.string.notif_proximity_title),
                    context.getString(R.string.notif_proximity_body, name), Notifications.DEST_BUDDY) }
            }
        }
    }

    fun showManualFoundPrompt() {
        if (sharing && !proximityState.answered) promptVisible = true
    }

    fun onPromptYes() {
        proximityState = LiveLocationPolicy.onPromptYes(proximityState)
        saveProximityState()
        promptVisible = false
    }

    fun onPromptStartFailed() {
        // A failed start must not permanently answer the prompt.
        proximityState = proximityState.copy(
            answered = false,
            suppressedUntilMs = System.currentTimeMillis() +
                LiveLocationPolicy.PROMPT_SNOOZE_MS
        )
        saveProximityState()
    }

    fun onPromptNo() {
        proximityState = LiveLocationPolicy.onPromptNo(
            proximityState, System.currentTimeMillis()
        )
        saveProximityState()
        promptVisible = false
    }

    fun onPromptDismissed() {
        proximityState = LiveLocationPolicy.onPromptDismissed(
            proximityState, System.currentTimeMillis()
        )
        saveProximityState()
        promptVisible = false
    }

    private fun consentKey() = "live_loc_consent_${requestId}_$myUid"
    private fun proximitySuppressedKey() =
        "live_proximity_suppressed_${requestId}_$myUid"
    private fun proximityRearmKey() =
        "live_proximity_rearm_${requestId}_$myUid"
    private fun proximityAnsweredKey() =
        "live_proximity_answered_${requestId}_$myUid"

    private fun loadProximityState(): LiveLocationPolicy.ProximityState =
        LiveLocationPolicy.ProximityState(
            suppressedUntilMs = prefs.getLong(proximitySuppressedKey(), 0L),
            needsRearm = prefs.getBoolean(proximityRearmKey(), false),
            answered = prefs.getBoolean(proximityAnsweredKey(), false)
        )

    private fun saveProximityState() {
        prefs.edit()
            .putLong(
                proximitySuppressedKey(),
                proximityState.suppressedUntilMs
            )
            .putBoolean(proximityRearmKey(), proximityState.needsRearm)
            .putBoolean(
                proximityAnsweredKey(), proximityState.answered
            )
            .apply()
    }

    companion object {
        /** Consents given in THIS process (see hasConsent). */
        private val processConsents = mutableSetOf<String>()

        fun hasLocationPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    context, Manifest.permission.ACCESS_COARSE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
    }
}

@Composable
internal fun rememberLiveLocationSession(
    requestId: String,
    myUid: String,
    partnerUidHint: String? = null,
    partnerNameHint: String? = null,
    proximityEnabled: Boolean = false,
    autoResumeConsent: Boolean = true,
    enabled: Boolean = true
): LiveLocationSessionState {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = remember(requestId, myUid) {
        LiveLocationSessionState(
            requestId = requestId,
            myUid = myUid,
            partnerUidHint = partnerUidHint,
            partnerNameHint = partnerNameHint,
            // Activity context (composition lifetime only) so
            // onDispose can detect rotation via
            // isChangingConfigurations.
            context = context,
            scope = scope
        )
    }
    LaunchedEffect(partnerUidHint, partnerNameHint) {
        session.updateHints(partnerUidHint, partnerNameHint)
    }

    LaunchedEffect(session) {
        while (true) {
            delay(5_000L)
            session.nowMs = System.currentTimeMillis()
        }
    }

    LaunchedEffect(session, enabled) {
        if (!enabled || requestId.isBlank() || myUid.isBlank()) {
            session.requestLoaded = true
            return@LaunchedEffect
        }
        try {
            AppContainer.firestoreRepository.observeRequest(requestId)
                .collect { result ->
                    result.onSuccess {
                        session.request = it
                        session.requestLoaded = true
                        session.requestError = false
                    }.onFailure {
                        session.requestLoaded = true
                        session.requestError = true
                    }
                }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            session.requestLoaded = true
            session.requestError = true
        }
    }

    val partnerUid = session.partnerUid
    LaunchedEffect(partnerUid) {
        val target = partnerUid
        session.blocked = if (target.isNullOrBlank()) {
            false
        } else {
            try {
                AppContainer.features.isBlocked(target)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                true
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        session.onResume()
        session.permissionGranted =
            LiveLocationSessionState.hasLocationPermission(context)
        val target = session.partnerUid
        if (!target.isNullOrBlank()) {
            scope.launch {
                try {
                    session.blocked =
                        AppContainer.features.isBlocked(target)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    session.blocked = true
                }
            }
        }
    }

    // Location updates run only while this surface is composed.
    // They feed the on-device marker even before consent; nothing
    // is uploaded until sharing is explicitly started.
    DisposableEffect(session, session.permissionGranted, enabled) {
        // Explicit check (not only session state) so lint and the
        // runtime both see the permission gate before any
        // LocationManager call.
        val permissionNow = ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        if (!enabled || !session.permissionGranted || !permissionNow) {
            onDispose { }
        } else {
            val manager = context.getSystemService(
                Context.LOCATION_SERVICE
            ) as? LocationManager
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    session.acceptFix(location)
                }
                override fun onProviderDisabled(provider: String) = Unit
                override fun onProviderEnabled(provider: String) = Unit
                override fun onStatusChanged(
                    provider: String?, status: Int, extras: Bundle?
                ) = Unit
            }
            if (manager != null) {
                listOf(
                    LocationManager.GPS_PROVIDER,
                    LocationManager.NETWORK_PROVIDER
                ).forEach { provider ->
                    try {
                        manager.getLastKnownLocation(provider)
                            ?.let { session.acceptFix(it) }
                        if (manager.isProviderEnabled(provider)) {
                            manager.requestLocationUpdates(
                                provider, 2_000L, 0f,
                                listener, Looper.getMainLooper()
                            )
                        }
                    } catch (_: Exception) {
                        // Other provider / honest no-fix state remains.
                    }
                }
            }
            onDispose {
                try {
                    manager?.removeUpdates(listener)
                } catch (_: Exception) {
                }
            }
        }
    }

    // Auto-resume only a consent already given for this request
    // (rotation, or meetup -> live walk handoff).
    LaunchedEffect(
        session.request?.status,
        session.windowOpen,
        session.blocked,
        session.permissionGranted
    ) {
        if (enabled && autoResumeConsent && session.hasConsent() &&
            session.windowOpen && !session.blocked &&
            !session.terminal && session.permissionGranted &&
            !session.sharing
        ) {
            session.startSharing()
        }
    }

    // Terminal / blocked / window-closed always stops sharing and
    // deletes the exact-location document.
    LaunchedEffect(
        session.requestLoaded,
        session.terminal,
        session.blocked,
        session.windowOpen,
        session.plannedWaiting
    ) {
        if (session.requestLoaded && session.sharing &&
            (session.terminal || session.blocked || !session.windowOpen)
        ) {
            session.stopSharing(clearConsent = true)
            if (session.terminal) session.clearSessionPrefs()
        }
    }

    // Reciprocity: partner location is observed only while sharing,
    // via the single-doc listener on liveLocations/{partnerUid}.
    LaunchedEffect(
        session.sharing, session.publishedOnce, session.partnerUid
    ) {
        val partnerUid = session.partnerUid
        // Reciprocity honestly: observe the partner only once our
        // own fix has actually published, not merely been tapped.
        if (!session.sharing || !session.publishedOnce ||
            partnerUid.isNullOrBlank()) {
            session.partnerLocation = null
            return@LaunchedEffect
        }
        // Restart the partner listener after an error: a
        // snapshot-listener error kills that registration, so
        // without a retry one transient denial (e.g. rules
        // re-evaluating mid-window) would freeze the partner
        // marker for the rest of the meetup. Bounded backoff;
        // stops for good on terminal/blocked/window-closed.
        var retryDelayMs = 2_000L
        while (session.sharing && session.windowOpen &&
            !session.blocked && !session.terminal
        ) {
          try {
            AppContainer.firestoreRepository
                .observePartnerLiveLocation(requestId, partnerUid)
                .collect { result ->
                    result.onSuccess { location ->
                        // A cached snapshot redelivered on resume can
                        // carry a document that expired while the app
                        // was backgrounded; never resurrect it.
                        val now = System.currentTimeMillis()
                        session.nowMs = now
                        session.partnerLocation = location?.takeIf {
                            it.expiresAtMs > now
                        }
                        retryDelayMs = 2_000L
                    }.onFailure {
                        // End/block/expiry denies the read by design;
                        // that is not a publish failure.
                        session.partnerLocation = null
                        if (session.sharing && session.windowOpen &&
                            !session.blocked && !session.terminal
                        ) {
                            session.publishError = true
                            session.publishErrorKind =
                                LiveLocationSessionState
                                    .PublishErrorKind.NETWORK
                        }
                    }
                }
          } catch (e: CancellationException) {
            throw e
          } catch (_: Exception) {
            if (session.sharing && session.windowOpen &&
                !session.blocked && !session.terminal
            ) {
                session.publishError = true
                session.publishErrorKind =
                    LiveLocationSessionState.PublishErrorKind.NETWORK
            }
          }
          if (!session.sharing || !session.windowOpen ||
              session.blocked || session.terminal
          ) break
          delay(retryDelayMs)
          retryDelayMs = (retryDelayMs * 2).coerceAtMost(30_000L)
        }
    }

    // Stop tapped on the background sharing notification: stop
    // this session too, so the panel never keeps claiming to
    // share after the user stopped it from outside the app.
    LaunchedEffect(session) {
        LiveSharingStopBus.stops.collect { stops ->
            if (LiveSharingStopBus.key(requestId, myUid) in stops &&
                session.sharing
            ) {
                session.stopSharing(clearConsent = true)
                LiveSharingStopBus.consume(requestId, myUid)
            }
        }
    }

    // Heartbeat renews the short expiry while sharing, even when
    // standing still and the location listener stays quiet.
    LaunchedEffect(session.sharing) {
        if (!session.sharing) return@LaunchedEffect
        while (true) {
            delay(15_000L)
            session.nowMs = System.currentTimeMillis()
            session.publishLatest(force = true)
        }
    }

    if (proximityEnabled) {
        LaunchedEffect(
            session.sharing,
            session.distanceM?.roundToInt(),
            session.ownFix?.time,
            session.partnerLocation?.updatedAtMs,
            session.nowMs
        ) {
            if (session.sharing && !session.promptVisible) {
                session.evaluateProximity()
            }
        }
    }

    DisposableEffect(session) {
        onDispose { session.onDispose() }
    }
    return session
}

@Composable
internal fun LiveLocationMap(
    session: LiveLocationSessionState,
    routePoints: List<Pair<Double, Double>> = emptyList(),
    fallbackCenter: Pair<Double, Double>? = null,
    modifier: Modifier = Modifier
) {
    val own = session.ownFix?.takeIf { session.ownFresh }
        ?.let { it.latitude to it.longitude }
    val partner = if (session.sharing && session.partnerFresh) {
        session.partnerLocation?.let { it.latitude to it.longitude }
    } else {
        null
    }
    BuddyLiveMap(
        own = own,
        partner = partner,
        routePoints = routePoints,
        fallbackCenter = fallbackCenter,
        follow = session.follow,
        recenterNonce = session.recenterNonce,
        modifier = modifier
    )
}

@Composable
internal fun LiveLocationControls(
    session: LiveLocationSessionState,
    arabic: Boolean,
    modifier: Modifier = Modifier,
    /** True during the walk itself: "I found [name]" and the
     * found prompt are meetup-only and must not appear mid-walk. */
    walking: Boolean = false,
    onPromptYes: () -> Unit = {},
    onPromptNo: () -> Unit = {}
) {
    val partnerName = session.partnerName.ifBlank {
        stringResource(R.string.chat_walker_fallback)
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> session.onPermissionResult(granted) }

    DesignCard(modifier = modifier) {
        FitText(
            text = stringResource(R.string.live_loc_title),
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Bold
            )
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.live_loc_body, partnerName),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(12.dp).clip(CircleShape)
                        .background(Color(0xFF00B478))
                )
                Spacer(Modifier.size(6.dp))
                FitText(text = stringResource(R.string.live_loc_you))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(12.dp).clip(CircleShape)
                        .background(Color(0xFFFF7A00))
                )
                Spacer(Modifier.size(6.dp))
                FitText(
                    text = stringResource(
                        R.string.live_loc_partner_fmt, partnerName
                    )
                )
            }
        }
        Spacer(Modifier.height(8.dp))

        when {
            session.terminal -> Text(
                stringResource(R.string.meetup_ended),
                style = MaterialTheme.typography.bodyMedium
            )
            session.blocked -> Text(
                stringResource(R.string.live_loc_blocked),
                style = MaterialTheme.typography.bodyMedium
            )
            session.plannedWaiting -> Text(
                stringResource(R.string.meetup_planned_wait),
                style = MaterialTheme.typography.bodyMedium
            )
            session.requestLoaded && session.request != null &&
                !session.windowOpen -> Text(
                stringResource(R.string.meetup_planned_closed),
                style = MaterialTheme.typography.bodyMedium
            )
            session.sharing -> {
                FitText(
                    text = stringResource(
                        if (session.publishedOnce) {
                            R.string.live_loc_on
                        } else {
                            R.string.live_loc_trying
                        }
                    ),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.Bold
                    )
                )
                val distance = session.distanceM
                when {
                    distance != null -> {
                        FitText(
                            text = if (distance < 1000.0) {
                                stringResource(
                                    R.string.live_loc_distance_fmt,
                                    formatNum(distance.roundToInt(), arabic)
                                )
                            } else {
                                stringResource(
                                    R.string.live_loc_distance_km_fmt,
                                    formatKm(distance / 1000.0, arabic)
                                )
                            },
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold
                            )
                        )
                        val combinedAccuracy = listOfNotNull(
                            session.ownFix?.takeIf { it.hasAccuracy() }
                                ?.accuracy?.toDouble(),
                            session.partnerLocation?.accuracyM
                        ).sum()
                        if (combinedAccuracy > 0.0) {
                            Text(
                                text = stringResource(
                                    R.string.live_loc_accuracy_fmt,
                                    formatNum(
                                        combinedAccuracy.roundToInt(), arabic
                                    )
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme
                                    .onSurfaceVariant
                            )
                        }
                        if (distance <= 150.0 &&
                            combinedAccuracy >
                            LiveLocationPolicy
                                .MAX_PROMPT_COMBINED_ACCURACY_M
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.live_loc_accuracy_poor
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme
                                    .onSurfaceVariant
                            )
                        }
                        if (!walking && distance <= 200.0) {
                            Spacer(Modifier.height(8.dp))
                            PrimaryButton(
                                text = stringResource(
                                    R.string.meetup_found_manual,
                                    partnerName
                                ),
                                onClick = { session.showManualFoundPrompt() }
                            )
                        }
                    }
                    session.partnerLocation == null -> Text(
                        stringResource(
                            R.string.live_loc_waiting_partner,
                            partnerName
                        ),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    else -> Text(
                        stringResource(
                            R.string.live_loc_partner_stale,
                            partnerName
                        ),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            else -> FitText(
                text = stringResource(R.string.live_loc_off),
                style = MaterialTheme.typography.bodyMedium
            )
        }

        if (session.permissionDenied) {
            Spacer(Modifier.height(4.dp))
            ErrorText(
                stringResource(
                    R.string.live_loc_permission_denied
                )
            )
        }
        if (session.publishError && session.sharing) {
            Spacer(Modifier.height(4.dp))
            ErrorText(
                stringResource(
                    when (session.publishErrorKind) {
                        LiveLocationSessionState.PublishErrorKind
                            .NO_FIX -> R.string.live_loc_waiting_gps
                        LiveLocationSessionState.PublishErrorKind
                            .GPS_WEAK -> R.string.live_loc_gps_weak
                        else -> R.string.live_loc_error
                    }
                )
            )
        }

        Spacer(Modifier.height(10.dp))
        if (session.sharing) {
            SecondaryButton(
                text = stringResource(R.string.live_loc_stop),
                onClick = { session.stopSharing() }
            )
            Spacer(Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FitText(
                    text = stringResource(R.string.live_loc_follow),
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = session.follow,
                    onCheckedChange = { session.follow = it }
                )
                TextButton(
                    onClick = { session.recenterNonce++ }
                ) {
                    Text(stringResource(R.string.live_loc_recenter))
                }
            }
        } else {
            PrimaryButton(
                text = stringResource(R.string.live_loc_start),
                enabled = session.windowOpen && !session.blocked &&
                    !session.terminal,
                onClick = {
                    if (session.permissionGranted) {
                        session.startSharing()
                    } else {
                        try {
                            permissionLauncher.launch(
                                Manifest.permission.ACCESS_FINE_LOCATION
                            )
                        } catch (_: Exception) {
                            session.permissionDenied = true
                        }
                    }
                }
            )
            if (!session.permissionGranted) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(
                        R.string.live_loc_permission_needed,
                        partnerName
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    if (!walking && session.promptVisible) {
        val distance = session.distanceM?.roundToInt() ?: 0
        AlertDialog(
            onDismissRequest = { session.onPromptDismissed() },
            title = {
                Text(
                    stringResource(
                        R.string.meetup_found_title, partnerName
                    )
                )
            },
            text = {
                Text(
                    stringResource(
                        R.string.meetup_found_body,
                        formatNum(distance, arabic)
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        session.onPromptYes()
                        onPromptYes()
                    }
                ) {
                    Text(stringResource(R.string.meetup_found_yes))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        session.onPromptNo()
                        onPromptNo()
                    }
                ) {
                    Text(stringResource(R.string.meetup_found_no))
                }
            }
        )
    }
}
