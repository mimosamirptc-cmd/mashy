package com.mashy.walkers.service

import android.Manifest
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import com.mashy.walkers.AppContainer
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.WorkoutDetector
import com.mashy.walkers.ui.widget.MashyWidgetProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Foreground service that owns the hardware step sensor and GPS while the
 * user walks — the heart of the native app.
 *
 * - Steps come from TYPE_STEP_COUNTER (cumulative since boot). The last
 *   sensor value is stored in SharedPreferences so a service restart
 *   never recounts old steps, and a sensor reboot (value drops) is
 *   detected and handled.
 * - Steps are added to the live walk session while one is running, and to
 *   the day total as background steps otherwise — so the count keeps going
 *   all day and stops when the user stops walking.
 * - Auto-pause: no steps for [Constants.AUTO_PAUSE_NO_STEP_MS] (~60 s)
 *   pauses the live session and posts a "Still walking?" alert. New steps
 *   auto-resume it, because steps prove the user is walking again.
 * - GPS points are recorded only while a live walk is running and not
 *   paused, so standing still never grows the route.
 * - When no step-counter sensor exists on the device the service still
 *   runs for GPS; it never invents steps.
 * - The service is NEVER stopped by a walk finishing: ACTION_STOP only
 *   ends the live walk, the sensor stays registered and background
 *   counting keeps going. (Previously STOP called stopSelf(), so every
 *   finished walk killed background counting until the next app launch.)
 * - The sensor listener is registered only when ACTIVITY_RECOGNITION is
 *   granted. Without that permission (Android 10+) TYPE_STEP_COUNTER
 *   delivers nothing and registerListener fails silently — so a failed
 *   registration is retried every 30 s until it succeeds, instead of
 *   running forever with a dead listener while the notification claims
 *   steps are being counted.
 */
class TrackingService : Service(), SensorEventListener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var sensorManager: SensorManager? = null
    private var stepSensor: Sensor? = null
    private var gpsTracker: GpsTracker? = null
    private var autoPauseJob: Job? = null
    private var sensorRetryJob: Job? = null

    /** True once the step listener is actually registered and delivering. */
    @Volatile private var listenerRegistered: Boolean = false

    @Volatile private var paused: Boolean = false
    @Volatile private var walking: Boolean = false
    @Volatile private var lastStepAt: Long = 0L
    @Volatile private var lastNotifyAt: Long = 0L
    /** Guards the notification throttle check-and-stamp in
     * [refreshNotification] (R7-5): two concurrent refreshes could both
     * pass the < 500 ms check before either stamped, posting a duplicate. */
    private val notifyLock = Any()
    /** startedAt of the walk startTracking last treated as new. A plain
     * re-start (GPS Retry, permission callback, service restart) for the
     * SAME walk must not reset lastStepAt or clear a pending Still-Walking
     * prompt — only a genuinely new walk (different startedAt) does. */
    @Volatile private var lastSeenSessionStartedAt: Long = 0L
    @Volatile private var lastSensorValue: Long = 0L

    /**
     * Phase 2, automatic workout detection: the stateful bout tracker.
     * Fed every banked step delta (live-walk AND background) in
     * [onSensorChanged], and ticked for idleness by the auto-pause
     * checker. Guarded by [detectorMutex]: the sensor coroutine and
     * the checker coroutine touch it from different threads, and a
     * bout must never be reset mid-feed. It never touches step
     * counting, GPS, auto-pause or the notification itself.
     */
    private val workoutDetector = WorkoutDetector()
    private val detectorMutex = Mutex()

    /** True while an endLiveWalk save is in flight (H13 idempotency guard). */
    @Volatile private var finishingLiveWalk: Boolean = false

    /**
     * Serialises every setLivePaused write (manual pause/resume, the
     * sensor auto-resume, the auto-pause checker) so they apply in call
     * order: unordered coroutines let a Resume write land before a
     * Pause write, leaving the DB paused while the in-memory flag says
     * resumed.
     */
    private val pauseMutex = Mutex()

    /**
     * Serialises step-sensor event processing (R8-6): sensor events are
     * handled one at a time, in arrival order, so lastSensorValue is only
     * advanced after a successful DB write and a failed write leaves it
     * untouched for the next event to recompute (instead of two queued
     * events both computing a delta from the same stale value).
     * Lock order is always sensorMutex -> pauseMutex, never the reverse,
     * so this cannot deadlock against the pause writers.
     */
    private val sensorMutex = Mutex()

    /**
     * Serialises GPS tracker start/stop (R8-2): the check-then-assign in
     * startGps and the stop-and-drop in onGpsProviderDisabled must be
     * atomic, or two concurrent starts can both register a tracker.
     */
    private val gpsLock = Any()

    private val prefs by lazy {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    override fun onCreate() {
        super.onCreate()
        AppContainer.init(this)
        Notifications.createChannels(this)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        stepSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        lastSensorValue = prefs.getLong(KEY_LAST_VALUE, 0L)
        lastStepAt = System.currentTimeMillis()
        restoreWorkoutDetectorState()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Foreground first — Android kills a service that does not promote
        // itself within a few seconds of starting. Initialise the
        // notification from the cached state (last known steps/km/flags),
        // never 0.0 km / idle flags: the cached values are refreshed on
        // every notification update in refreshNotification().
        startForeground(
            Notifications.NOTIF_WALK_ID,
            Notifications.walkNotification(
                this, currentStepsHint(), cachedKmHint(), cachedPausedHint(), cachedWalkingHint()
            )
        )
        when (intent?.action) {
            ACTION_STOP -> {
                // End the live walk only — the service itself keeps running
                // so background step counting never stops (see endLiveWalk).
                endLiveWalk()
            }
            ACTION_PAUSE -> pauseSession()
            ACTION_RESUME -> resumeSession()
            // Step-counting notification toggle flipped in Profile:
            // onStartCommand above already re-posted the foreground
            // notification via startForeground() (with the channel the
            // toggle just recreated), and this forced refresh re-posts
            // it again with fresh DB values, bypassing the 500 ms
            // throttle — so the change applies immediately, not on the
            // next step event. The sensor listener, GPS and foreground
            // status are untouched: counting keeps running in both
            // toggle states.
            ACTION_REFRESH_NOTIFICATION -> {
                // Also (re)start tracking: if the service was not running
                // when the Profile toggle fired refreshNotification(),
                // the service starts here with no step listener registered
                // and counting would never run until the next ACTION_START.
                // startTracking() is idempotent (registerStepListener()
                // returns early when listenerRegistered), so this is a
                // safe no-op when tracking is already running.
                startTracking()
                scope.launch { refreshNotification(force = true) }
            }
            else -> startTracking()
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        autoPauseJob?.cancel()
        sensorRetryJob?.cancel()
        try {
            sensorManager?.unregisterListener(this)
        } catch (_: Exception) {
        }
        listenerRegistered = false
        stopGpsTracker()
        SosHelper.clearOutcomes()
        scope.cancel()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ tracking

    private fun startTracking() {
        finishingLiveWalk = false
        registerStepListener()
        scope.launch {
            val session = try {
                AppContainer.repository.getLiveSession()
            } catch (e: CancellationException) {
                // R8-4: never swallow cancellation — a cancelled start
                // must propagate, not fake "no session" (which would
                // skip GPS and arm the checker for a walk that exists).
                throw e
            } catch (_: Exception) {
                null
            }
            walking = session != null
            paused = session?.paused == true
            // H4, narrowed: only a GENUINELY NEW walk (a startedAt this
            // service has not seen) restarts the idle clock and clears a
            // pending Still-Walking prompt. A plain re-start for the same
            // walk (GPS Retry, permission callback, restart) leaves
            // lastStepAt / lastAutoPauseAt untouched, so the prompt the
            // user has not answered yet survives the retry.
            if (session != null) {
                if (session.startedAt != lastSeenSessionStartedAt) {
                    lastSeenSessionStartedAt = session.startedAt
                    // R9-5: after a service restart this branch fires
                    // for the SAME walk (lastSeen... is 0 after the
                    // restart) — restore the persisted last-step time
                    // instead of now, so an already-idle walk is not
                    // handed a fresh ~60 s before auto-pause. Only a
                    // session with no steps yet (lastStepAtMs == 0,
                    // e.g. a genuinely new walk) falls back to now.
                    // Relies on the cross-agent contract:
                    // LiveWalkSessionEntity.lastStepAtMs, set by
                    // Repository.addLiveSteps whenever steps are added.
                    lastStepAt = session.lastStepAtMs.takeIf { it > 0L }
                        ?: System.currentTimeMillis()
                    if (session.paused != true) _lastAutoPauseAt.value = 0L
                    // D3: a new walk starts with no auto-resume failure
                    // — clear the service-lifetime flag here, or a stale
                    // true shows the "Automatic resume failed…" banner
                    // at this walk's first pause. A resume that is still
                    // genuinely broken re-sets it on the next step event.
                    _autoResumeFailed.value = false
                }
                // R8-10: after a service restart the in-memory stamp is
                // 0 even though the session is still auto-paused — the
                // user would never be re-prompted. Restore it from the
                // persisted pause start and post the alert once. A
                // MANUAL pause (pausedByAuto false) is never restored:
                // the user paused on purpose and needs no prompt.
                if (session.paused && session.pausedByAuto &&
                    _lastAutoPauseAt.value == 0L
                ) {
                    _lastAutoPauseAt.value =
                        session.pausedSinceMs.takeIf { it > 0L }
                            ?: System.currentTimeMillis()
                    postStillWalkingAlert()
                }
            } else {
                lastSeenSessionStartedAt = 0L
            }
            if (walking) startGps()
            refreshNotification()
            startAutoPauseChecker()
        }
    }

    /**
     * Register the hardware step listener. Returns silently (and arms the
     * retry loop) when the permission is missing or registration fails:
     * on Android 10+ TYPE_STEP_COUNTER delivers nothing without
     * ACTIVITY_RECOGNITION, and the old code ignored registerListener's
     * return value, so the service could run forever with a dead listener.
     */
    private fun registerStepListener() {
        val sensor = stepSensor ?: return
        if (listenerRegistered) return
        if (ContextCompat.checkSelfPermission(
                this, Manifest.permission.ACTIVITY_RECOGNITION
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            startSensorRetry()
            return
        }
        listenerRegistered = try {
            sensorManager?.registerListener(
                this, sensor, SensorManager.SENSOR_DELAY_NORMAL
            ) == true
        } catch (_: Exception) {
            false
        }
        if (!listenerRegistered) startSensorRetry()
    }

    /**
     * Retry the sensor registration every 30 s until it succeeds. This
     * covers the permission being granted after the service started (e.g.
     * from the system dialog or from Settings while the app is closed):
     * without it the listener would stay dead until the next manual walk.
     * The loop does nothing while the permission is missing and stops
     * itself the moment registration succeeds.
     */
    private fun startSensorRetry() {
        if (sensorRetryJob?.isActive == true) return
        sensorRetryJob = scope.launch {
            while (isActive && !listenerRegistered) {
                delay(30_000L)
                registerStepListener()
            }
        }
    }

    /**
     * Ends the live walk (saves it, stops GPS, resets the flags) but keeps
     * the service — and the step listener — alive, so background counting
     * continues. The notification drops back to the idle "counting your
     * steps" state. This is what ACTION_STOP means now; it must never
     * stopSelf() or unregister the sensor.
     *
     * Idempotent (H13): the UI already saved the walk before sending STOP,
     * so a second finish must be a no-op. When no session exists there is
     * nothing to save — just stop GPS and refresh. The in-flight guard
     * covers two STOPs racing each other.
     */
    private fun endLiveWalk() {
        stopGpsTracker()
        walking = false
        paused = false
        _lastAutoPauseAt.value = 0L
        // D3: the auto-resume failure flag is service-lifetime — clear
        // it when the walk ends (finish and discard both come through
        // here via ACTION_STOP), before the finishingLiveWalk
        // early-return below, or the next walk's first pause shows the
        // stale "Automatic resume failed…" banner.
        _autoResumeFailed.value = false
        lastSeenSessionStartedAt = 0L
        if (finishingLiveWalk) {
            scope.launch { refreshNotification() }
            return
        }
        finishingLiveWalk = true
        scope.launch {
            try {
                // Backup Buddy-completion path: capture the request id
                // BEFORE finishLiveWalk() clears the session. The
                // repository already completes the request when requestId
                // is set; this covers the requestId-missing case via the
                // accepted request for the same buddy. completeBuddyRequest
                // is a no-op when the request is already completed.
                val session = AppContainer.repository.getLiveSession()
                val requestId = session?.requestId
                val buddyId = session?.buddyId
                val isBuddy = session?.kind == com.mashy.walkers.data.WalkKind.BUDDY.name
                if (session != null) {
                    AppContainer.repository.finishLiveWalk()
                }
                if (isBuddy) {
                    try {
                        if (requestId != null) {
                            AppContainer.features.completeBuddyRequest(requestId)
                        } else if (buddyId != null) {
                            val accepted = AppContainer.features.requestsPage(500, 0)
                                .firstOrNull {
                                    it.status == com.mashy.walkers.data.RequestStatus.ACCEPTED.name &&
                                        it.acceptedBy == buddyId
                                }
                            if (accepted != null) {
                                AppContainer.features.completeBuddyRequest(accepted.id)
                            }
                        }
                    } catch (e: CancellationException) {
                        // R8-4: never swallow cancellation — the buddy
                        // completion must not mask a cancelled finish.
                        throw e
                    } catch (_: Exception) {
                    }
                }
            } catch (e: CancellationException) {
                // R8-4: a cancelled finish must propagate, not fall
                // through to refreshNotification() as if it succeeded.
                throw e
            } catch (_: Exception) {
            } finally {
                finishingLiveWalk = false
            }
            refreshNotification()
        }
    }

    // R4-2: never drop a pause/resume just because the walking flag is
    // not set yet — startTracking() sets it inside its coroutine, so a
    // PAUSE/RESUME intent arriving before that coroutine runs used to
    // return early and leave the service-side paused flag diverged from
    // the DB. setLivePaused is a no-op when no session exists, and
    // refreshNotification() re-syncs walking/paused from the DB, so the
    // flags self-correct either way.
    private fun pauseSession() {
        paused = true
        scope.launch {
            try {
                pauseMutex.withLock {
                    try {
                        AppContainer.repository.setLivePaused(true)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
                refreshNotification()
            } catch (e: CancellationException) {
                // R8-4: never swallow cancellation — a cancelled pause
                // must propagate, not refresh the notification as if
                // the pause had applied.
                throw e
            }
        }
    }

    private fun resumeSession() {
        paused = false
        // L-12: the tracker kept updating lastLocation during the
        // pause, so the first fix after resume would have to clear
        // MIN_DISTANCE_M from a mid-pause fix or be dropped. Forget
        // it, so the first post-resume fix is always kept.
        synchronized(gpsLock) { gpsTracker?.resetLastLocation() }
        lastStepAt = System.currentTimeMillis()
        _lastAutoPauseAt.value = 0L
        scope.launch {
            try {
                pauseMutex.withLock {
                    try {
                        AppContainer.repository.setLivePaused(false)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                    }
                }
                refreshNotification()
            } catch (e: CancellationException) {
                throw e
            }
        }
    }

    // ------------------------------------------------------------------ sensor

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_STEP_COUNTER) return
        if (event.values.isEmpty()) return
        val value = event.values[0].toLong()
        // Arrival time of this step event, captured once: the detector
        // is fed this timestamp (not a later coroutine time), so a
        // slow DB write cannot stretch a bout's gap past 60 s.
        val eventAtMs = System.currentTimeMillis()
        // The idle clock is "steps were seen", not "steps were written":
        // a slow DB write must not let the auto-pause checker fire while
        // the user is walking. (A peek only — the counting delta is
        // computed inside the serialised coroutine below.)
        if (value > lastSensorValue) lastStepAt = eventAtMs
        scope.launch {
            try {
                // R8-6: one event at a time, in arrival order, so the
                // delta is always computed from the last SUCCESSFULLY
                // written value and a failed write leaves
                // lastSensorValue untouched for the next event to
                // recompute (including the failed delta).
                sensorMutex.withLock {
                    // No persisted last value yet: this is the counter's
                    // origin, not steps. (The last value is persisted on
                    // the very first reading, so its absence is exactly
                    // the old first-reading case.)
                    if (!prefs.contains(KEY_LAST_VALUE)) {
                        // First reading ever: this is the counter's origin, not steps.
                        lastSensorValue = value
                        prefs.edit().putLong(KEY_LAST_VALUE, value).apply()
                        return@withLock
                    }
                    if (value < lastSensorValue) {
                        // Sensor rebooted (counter reset) — re-sync, count nothing.
                        lastSensorValue = value
                        prefs.edit().putLong(KEY_LAST_VALUE, value).apply()
                        return@withLock
                    }
                    val delta = (value - lastSensorValue).toInt()
                    if (delta <= 0) return@withLock
                    // R7-4: do NOT snapshot the in-memory `paused` flag
                    // here. The auto-pause checker can pause between
                    // this event and the DB read below, and a decision
                    // based on that stale snapshot dropped the delta. The
                    // coroutine reads session.paused from the DB once and
                    // bases the accept/drop decision — and the
                    // auto-resume — on that single read.
                    val session = AppContainer.repository.getLiveSession()
                    // R8-1: steps auto-resume ONLY an AUTO pause. A
                    // MANUAL pause stays paused no matter how many steps
                    // arrive — the persisted pausedByAuto flag (not any
                    // in-memory stamp, which is 0 after a restart) tells
                    // them apart. The resume write still runs in this
                    // same coroutine, before refreshNotification below,
                    // so the refresh can never read the DB before the
                    // write lands and re-sync paused=true + the
                    // notification back to paused (R6-1).
                    val resumed = session != null && session.paused && session.pausedByAuto
                    // L-4: the auto-resume write can fail (DB down). The
                    // old empty catch swallowed it, so steps landed in
                    // the walk below while the DB still said paused.
                    // Only clear the in-memory paused state after the
                    // write succeeds; on failure log it, surface the
                    // failure state, restore the paused state, and bank
                    // the arriving steps to the background bucket (like
                    // a manual pause) instead of into the paused walk.
                    val prevAutoPauseAt = _lastAutoPauseAt.value
                    var autoResumeFailed = false
                    if (resumed) {
                        pauseMutex.withLock {
                            try {
                                AppContainer.repository.setLivePaused(false)
                                _autoResumeFailed.value = false
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.w("TrackingService", "Auto-resume failed: walk stays paused in DB", e)
                                _autoResumeFailed.value = true
                                autoResumeFailed = true
                            }
                        }
                        if (autoResumeFailed) {
                            paused = true
                            _lastAutoPauseAt.value = prevAutoPauseAt
                        } else {
                            paused = false
                            _lastAutoPauseAt.value = 0L
                            // L-12: same gap as resumeSession — the
                            // tracker kept updating lastLocation during
                            // the auto-pause.
                            synchronized(gpsLock) { gpsTracker?.resetLastLocation() }
                        }
                    }
                    // Phase 2, workout detection: whether this delta
                    // was banked to the BACKGROUND bucket. Only
                    // background deltas ever feed the detector (set in
                    // the branches below); a live walk's own deltas
                    // never do — the walk itself is the record, and
                    // feeding it would emit a suggestion for the live
                    // walk's first 10 minutes whose Save would insert
                    // a second overlapping walk.
                    var bankedToBackground = false
                    if (session != null && session.paused && (!session.pausedByAuto || autoResumeFailed)) {
                        // R10-2: a MANUAL pause banks arriving steps to
                        // the background bucket — the old code added them
                        // to the paused walk while the timer was frozen and
                        // GPS points were suppressed, so steps/distance
                        // grew with no route and the saved walk's pace was
                        // inflated. An AUTO pause still auto-resumes above
                        // (resumed == true), so its steps belong to the walk —
                        // unless that resume write failed (autoResumeFailed),
                        // in which case the steps bank here too (L-4).
                        // Steps banked here during a MANUAL pause still
                        // feed the detector: they are not in the paused
                        // walk, so they are background walking.
                        walking = false
                        AppContainer.repository.recordBackgroundSteps(delta)
                        bankedToBackground = true
                    } else if (session != null) {
                        walking = true
                        AppContainer.repository.addLiveSteps(delta)
                        // R8-6: the session may have been finished or
                        // discarded between the read above and the write
                        // (addLiveSteps no-ops on a missing session). If
                        // it is gone now, check whether the delta made it
                        // into the saved walk; if not, it belongs to the
                        // background bucket — never dropped silently. A
                        // failed re-read assumes the session is still
                        // there (the write already landed, so the advance
                        // below must still happen).
                        val sessionGone = try {
                            AppContainer.repository.getLiveSession() == null
                        } catch (_: Exception) {
                            false
                        }
                        // R9-1: if the fallback routing failed (DB still
                        // down) do NOT advance lastSensorValue — return
                        // now so the next event recomputes this delta
                        // instead of losing it from both buckets. When
                        // the fallback banked the delta to the
                        // background bucket, it feeds the detector
                        // (background walking); when it landed in the
                        // finished walk, it does not.
                        if (sessionGone) {
                            when (routeDeltaIfLost(session, delta)) {
                                LostDeltaRoute.FAILED -> return@withLock
                                LostDeltaRoute.BACKGROUND -> bankedToBackground = true
                                LostDeltaRoute.SAVED_WALK -> { /* in the finished walk */ }
                            }
                        }
                    } else {
                        walking = false
                        AppContainer.repository.recordBackgroundSteps(delta)
                        bankedToBackground = true
                    }
                    // R8-6: advance ONLY after the write succeeded. On
                    // any throw above, lastSensorValue is untouched, so
                    // the next event recomputes the delta including this
                    // one — the failed delta is never lost.
                    lastSensorValue = value
                    prefs.edit().putLong(KEY_LAST_VALUE, value).apply()
                    // Phase 2, workout detection: feed ONLY a delta
                    // banked to the background bucket. Every delta that
                    // reaches here was committed to exactly one bucket
                    // (live walk or background), and a delta whose
                    // write failed above never reaches here:
                    // lastSensorValue is untouched, the next event
                    // recomputes it, and it is fed once, then. A live
                    // walk's deltas are never fed — detection is for
                    // walking done WITHOUT starting a live walk.
                    if (bankedToBackground) feedWorkoutDetector(delta, eventAtMs)
                    // Home-screen widget (Phase 1): refresh after a
                    // successful step commit. Throttled to once per 60 s
                    // inside the provider, so step events cannot storm it.
                    MashyWidgetProvider.requestUpdate(this@TrackingService)
                    // R8-7: a transient DB failure at service start left
                    // GPS dead for the whole walk (startTracking skipped
                    // startGps when getLiveSession threw). A live session
                    // with no tracker retries GPS here, best-effort.
                    if (gpsTracker == null) {
                        try {
                            startGps()
                        } catch (_: Exception) {
                        }
                    }
                }
                refreshNotification()
            } catch (e: CancellationException) {
                // R8-4: never swallow cancellation.
                throw e
            } catch (_: Exception) {
                // DB failure: the delta is NOT lost — lastSensorValue was
                // not advanced, so the next sensor event recomputes it.
            }
        }
    }

    /**
     * Where a delta went when its live session vanished mid-write.
     * SAVED_WALK: finishLiveWalk banked it into the walk row.
     * BACKGROUND: the fallback banked it to the background bucket.
     * FAILED: the fallback write itself failed. The caller needs
     * all three apart: only a BACKGROUND delta feeds the workout
     * detector — a delta already inside a finished live walk must
     * never feed it, or detection would suggest a walk for walking
     * that already has one.
     */
    private enum class LostDeltaRoute { SAVED_WALK, BACKGROUND, FAILED }

    /**
     * R8-6: after addLiveSteps, the session is gone (finished/discarded
     * mid-write). The delta is saved only if finishLiveWalk banked it
     * into the walk row; otherwise route it to the background bucket.
     * [before] is the session as read before the write, [delta] the
     * steps just added. Returns where the delta landed; FAILED when
     * the fallback write itself failed — the caller must then NOT
     * advance lastSensorValue, so the next event recomputes the
     * delta (R9-1).
     */
    private suspend fun routeDeltaIfLost(
        before: com.mashy.walkers.data.LiveWalkSessionEntity,
        delta: Int
    ): LostDeltaRoute {
        try {
            // R10-7: match by startedAt, not "most recent row" — a newer
            // walk started and finished between addLiveSteps landing and
            // this check used to fail the match and double-count the delta
            // (once in the saved walk, once in the background bucket).
            // No DAO lookup by startedAt exists and Daos.kt is out of
            // scope, so scan a page for the matching row instead.
            val saved = AppContainer.repository.walksPage(10, 0)
                .firstOrNull { it.startedAt == before.startedAt }
            if (saved != null &&
                saved.steps >= before.steps + delta
            ) {
                return LostDeltaRoute.SAVED_WALK // The delta landed in the saved walk.
            }
        } catch (_: Exception) {
            // Lookup failed: fall through and keep the steps in the
            // background bucket rather than risk losing them.
        }
        return try {
            AppContainer.repository.recordBackgroundSteps(delta)
            LostDeltaRoute.BACKGROUND
        } catch (_: Exception) {
            // R9-1: report the failure instead of swallowing it — the
            // caller leaves lastSensorValue untouched so this delta is
            // recomputed by the next sensor event, not lost.
            LostDeltaRoute.FAILED
        }
    }

    // ------------------------------------------------------------------ workout detection

    /**
     * Phase 2, automatic workout detection (build 36). Feeds one
     * banked step delta to [workoutDetector] and persists the bout
     * state, so a service restart does not lose an in-progress bout.
     * When the detector emits a bout (10 continuous minutes), the
     * suggestion is written once via
     * [com.mashy.walkers.data.Repository.createDetectedWorkout] —
     * the detector's emitted-once flag is the first guard against a
     * duplicate, the repository's dedupe on startedAtMs the second.
     * The write is best-effort like the other fire-and-forget posts
     * in this service: a failed write is logged, never retried, and
     * never blocks step counting. Detection never auto-logs a walk —
     * the suggestion only ever becomes a walk when the user taps
     * Save on the History screen.
     */
    private suspend fun feedWorkoutDetector(delta: Int, eventAtMs: Long) {
        val bout = detectorMutex.withLock {
            val emitted = workoutDetector.onSteps(eventAtMs, delta)
            persistWorkoutDetectorStateLocked()
            emitted
        }
        if (bout != null) {
            scope.launch {
                try {
                    AppContainer.repository.createDetectedWorkout(
                        bout.startedAtMs, bout.endedAtMs, bout.steps, bout.kind
                    )
                } catch (e: CancellationException) {
                    // R8-4: never swallow cancellation.
                    throw e
                } catch (e: Exception) {
                    Log.w("TrackingService", "Detected workout not saved", e)
                }
            }
        }
    }

    /**
     * Phase 2: end a bout that has been step-free for longer than the
     * gap (the detector's rule 6). Called by the auto-pause checker
     * every 10 s, even with no live walk — detection runs on
     * background steps too, and the checker is the only ticker that
     * runs without step events. Never emits a suggestion; only ends
     * a stale bout. The persisted state is rewritten only when a
     * bout was actually ended.
     */
    private suspend fun checkWorkoutDetectorIdle(nowMs: Long) {
        detectorMutex.withLock {
            if (workoutDetector.onIdle(nowMs)) {
                persistWorkoutDetectorStateLocked()
            }
        }
    }

    /**
     * Phase 2: restore an in-progress bout persisted in
     * "mashy_tracking" (bout start ms, steps, last-step ms,
     * suggested flag). Runs in onCreate, before any coroutine can
     * touch the detector, so no lock is needed here. A bout that has
     * been idle since before the restart is already over — end it
     * now instead of leaving a stale bout persisted. Corrupt or
     * absent state restores to no bout (the detector's rule 7):
     * a fresh start, never an invented one.
     */
    private fun restoreWorkoutDetectorState() {
        try {
            workoutDetector.restore(
                WorkoutDetector.BoutState(
                    startedAtMs = prefs.getLong(KEY_WDT_BOUT_START, 0L),
                    steps = prefs.getInt(KEY_WDT_BOUT_STEPS, 0),
                    lastStepMs = prefs.getLong(KEY_WDT_BOUT_LAST_STEP, 0L),
                    suggested = prefs.getBoolean(KEY_WDT_SUGGESTED, false)
                )
            )
            if (workoutDetector.onIdle(System.currentTimeMillis())) {
                persistWorkoutDetectorStateLocked()
            }
        } catch (_: Exception) {
            workoutDetector.restore(null)
        }
    }

    /**
     * Phase 2: write the detector's current bout to "mashy_tracking"
     * (or clear the keys when no bout is open). Caller must hold
     * [detectorMutex], except for [restoreWorkoutDetectorState],
     * which runs in onCreate before any other thread can reach the
     * detector. A prefs failure is swallowed: detection is inert
     * without persisted state — the in-memory bout still works until
     * a restart, and counting is never affected.
     */
    private fun persistWorkoutDetectorStateLocked() {
        try {
            val state = workoutDetector.snapshot()
            val edit = prefs.edit()
            if (state == null) {
                edit.remove(KEY_WDT_BOUT_START)
                    .remove(KEY_WDT_BOUT_STEPS)
                    .remove(KEY_WDT_BOUT_LAST_STEP)
                    .remove(KEY_WDT_SUGGESTED)
            } else {
                edit.putLong(KEY_WDT_BOUT_START, state.startedAtMs)
                    .putInt(KEY_WDT_BOUT_STEPS, state.steps)
                    .putLong(KEY_WDT_BOUT_LAST_STEP, state.lastStepMs)
                    .putBoolean(KEY_WDT_SUGGESTED, state.suggested)
            }
            edit.apply()
        } catch (_: Exception) {
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    // ------------------------------------------------------------------ GPS

    /**
     * R8-2: the check-then-assign is atomic under [gpsLock], and the
     * field is assigned BEFORE the tracker starts — so a provider-disabled
     * event firing mid-start stops the assigned tracker (instead of the
     * still-null field) and can never leave a dead tracker assigned that
     * Retry then early-returns on forever. Two concurrent starts
     * (double-tap Retry, permission callback + Retry, MainActivity start
     * + LiveWalk start) can no longer both pass the null check and both
     * stay registered, duplicating route points and gpsKm.
     */
    private fun startGps() {
        synchronized(gpsLock) {
            if (gpsTracker != null) return
            val tracker = GpsTracker(this, onProviderDisabled = { onGpsProviderDisabled() })
            gpsTracker = tracker
            val ok = try {
                tracker.start { lat, lng, alt ->
                    scope.launch {
                        try {
                            val session = AppContainer.repository.getLiveSession()
                            // R9-7: base the decision on the fresh DB
                            // session.paused alone. The in-memory `paused`
                            // flag can diverge from the DB when a
                            // pause/resume write failed, so trusting it
                            // here could record a point during a pause
                            // or drop one during a walk.
                            if (session != null && !session.paused) {
                                AppContainer.repository.addGpsPoint(lat, lng, alt)
                            }
                        } catch (e: CancellationException) {
                            // R8-4: never swallow cancellation.
                            throw e
                        } catch (e: Exception) {
                            // L-13: log the dropped point so a swallowed
                            // getLiveSession()/addGpsPoint failure leaves
                            // a trace instead of vanishing silently. The
                            // swallow itself stays: one bad point must
                            // never kill the GPS stream.
                            Log.w("TrackingService", "GPS point dropped", e)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (ok) {
                _gpsState.value = GPS_OK
            } else {
                // Only drop the field if this tracker is still the
                // assigned one — a provider-disabled event during start
                // may already have stopped and cleared it.
                if (gpsTracker === tracker) gpsTracker = null
                // H6: surface WHY GPS failed instead of swallowing it — the
                // live screen reads gpsState and shows retry / enable-location.
                _gpsState.value = when (tracker.startFailure) {
                    GpsTracker.FAILURE_NO_PERMISSION -> GPS_NO_PERMISSION
                    GpsTracker.FAILURE_GPS_OFF -> GPS_OFF
                    else -> GPS_ERROR
                }
            }
            // When GPS is off or permission is missing the walk still counts
            // steps; the live screen shows the retry / enable-location state.
        }
    }

    /** Stop the assigned tracker (if any) and drop the field, atomically
     * under [gpsLock] so a concurrent startGps cannot resurrect it. */
    private fun stopGpsTracker() {
        synchronized(gpsLock) {
            gpsTracker?.stop()
            gpsTracker = null
        }
    }

    /**
     * GPS was turned off mid-walk (R7-2). The old code only cleared the
     * tracker's hasFix — which nobody read — so gpsState stayed GPS_OK,
     * the live screen never showed the GPS card, and the route silently
     * stopped growing. Worse, Retry could not recover: the dead tracker
     * was still registered, so startGps() early-returned on it. Now the
     * state is surfaced (GPS_OFF, so the card appears) and the tracker is
     * stopped and dropped, so a retry starts a fresh one — which reports
     * GPS_OFF again if location is still off, or GPS_OK once it is back on.
     */
    private fun onGpsProviderDisabled() {
        synchronized(gpsLock) {
            _gpsState.value = GPS_OFF
            gpsTracker?.stop()
            gpsTracker = null
        }
    }

    // ------------------------------------------------------------------ auto-pause

    private fun startAutoPauseChecker() {
        autoPauseJob?.cancel()
        autoPauseJob = scope.launch {
            while (isActive) {
                delay(10_000L)
                try {
                    // Phase 2, workout detection: end a bout that has
                    // been step-free for > 60 s, even with no live walk
                    // running — detection runs on background steps too,
                    // and this checker is the only ticker that runs
                    // without step events. Never emits; only ends a
                    // stale bout.
                    checkWorkoutDetectorIdle(System.currentTimeMillis())
                    val session = AppContainer.repository.getLiveSession()
                    if (session == null) {
                        walking = false
                        continue
                    }
                    walking = true
                    // R8-7: the checker also finds a live session — if a
                    // transient DB failure at service start left GPS dead,
                    // retry starting it here (best-effort, guarded).
                    if (gpsTracker == null) {
                        try {
                            startGps()
                        } catch (_: Exception) {
                        }
                    }
                    // R8-10: restore a lost Still-Walking prompt — an
                    // auto-paused session with no stamp (service restart)
                    // is re-stamped from the persisted pause start and
                    // the alert posted once. Manual pauses never restore.
                    if (session.paused && session.pausedByAuto &&
                        _lastAutoPauseAt.value == 0L
                    ) {
                        _lastAutoPauseAt.value =
                            session.pausedSinceMs.takeIf { it > 0L }
                                ?: System.currentTimeMillis()
                        postStillWalkingAlert()
                    }
                    val idleFor = System.currentTimeMillis() - lastStepAt
                    if (!paused && !session.paused &&
                        idleFor > Constants.AUTO_PAUSE_NO_STEP_MS
                    ) {
                        paused = true
                        // R6-2: the DB write is guarded like the other
                        // three writers, and the auto-pause stamp is
                        // only set AFTER it succeeds. On a failed write
                        // the in-memory flag is reverted (so the checker
                        // retries on the next tick instead of being stuck
                        // paused with no stamp) and no alert is posted.
                        val applied = try {
                            pauseMutex.withLock {
                                // R8-1: an AUTO pause — the persisted
                                // pausedByAuto flag is what keeps a later
                                // step from auto-resuming a MANUAL pause.
                                AppContainer.repository.setLivePaused(true, auto = true)
                            }
                            true
                        } catch (e: CancellationException) {
                            // R8-4: never swallow cancellation.
                            throw e
                        } catch (_: Exception) {
                            false
                        }
                        if (!applied) {
                            paused = false
                            continue
                        }
                        // H5: stamp this auto-pause so the UI can tell it
                        // apart from a manual pause and re-prompt on the
                        // NEXT auto-pause (a new stamp each time).
                        _lastAutoPauseAt.value = System.currentTimeMillis()
                        refreshNotification()
                        postStillWalkingAlert()
                    }
                } catch (e: CancellationException) {
                    // R8-4: never swallow cancellation — a cancelled
                    // checker must stop, not loop forever.
                    throw e
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun postStillWalkingAlert() {
        scope.launch {
            try {
                // Stored via showStillWalkingAlert (DB row + system
                // notification), not a bare system post — the alert must
                // be visible in the app too, and its tap must open the
                // live walk.
                Notifications.showStillWalkingAlert(this@TrackingService)
            } catch (e: CancellationException) {
                // R8-4: never swallow cancellation — a cancelled alert
                // must not be reported as posted.
                throw e
            } catch (_: Exception) {
            }
        }
    }

    // ------------------------------------------------------------------ notification

    /** Steps shown in the foreground notification before the first DB read.
     * L4: the last known count from SharedPreferences, not 0 — the old 0
     * made the notification claim "0 steps" mid-walk on every restart. */
    private fun currentStepsHint(): Int = try {
        prefs.getInt(KEY_CACHED_STEPS, 0)
    } catch (_: Exception) {
        0
    }

    /** Last known GPS km from SharedPreferences — the start notification
     * must not transiently show 0.0 km mid-walk on a service restart. */
    private fun cachedKmHint(): Double = try {
        prefs.getFloat(KEY_CACHED_KM, 0f).toDouble()
    } catch (_: Exception) {
        0.0
    }

    /** Last known paused / walking flags — same transient-state fix. */
    private fun cachedPausedHint(): Boolean = try {
        prefs.getBoolean(KEY_CACHED_PAUSED, false)
    } catch (_: Exception) {
        false
    }

    private fun cachedWalkingHint(): Boolean = try {
        prefs.getBoolean(KEY_CACHED_WALKING, false)
    } catch (_: Exception) {
        false
    }

    /**
     * Re-post the foreground notification from the current DB state.
     * [force] bypasses the 500 ms throttle: it is used only by
     * ACTION_REFRESH_NOTIFICATION (Profile toggle flip), where the
     * re-post must happen immediately, not on the next step event.
     * Forced or not, this only posts a notification — it never touches
     * the sensor listener, GPS, or foreground status, so step counting
     * keeps running while the notification is hidden or shown.
     */
    private suspend fun refreshNotification(force: Boolean = false) {
        try {
            val session = AppContainer.repository.getLiveSession()
            val steps: Int
            val km: Double
            val isWalking: Boolean
            val isPaused: Boolean
            if (session != null) {
                steps = session.steps; km = session.gpsKm
                isWalking = true; isPaused = session.paused
            } else {
                val today = AppContainer.repository.today()
                steps = today.steps; km = 0.0
                isWalking = false; isPaused = false
            }
            // The flag / cached-prefs re-sync ALWAYS runs, even inside
            // the throttle window: a notification Pause/Resume arriving
            // <500 ms after the last sensor-driven refresh used to return
            // early here, so walking/paused never re-synced and the
            // notification was never rebuilt. Only the actual notify()
            // post below is throttled.
            walking = isWalking
            paused = isPaused
            try {
                prefs.edit().putInt(KEY_CACHED_STEPS, steps)
                    .putFloat(KEY_CACHED_KM, km.toFloat())
                    .putBoolean(KEY_CACHED_PAUSED, isPaused)
                    .putBoolean(KEY_CACHED_WALKING, isWalking)
                    .apply()
            } catch (_: Exception) {
            }
            // Throttle: the sensor can fire every step; the notification
            // does not need to refresh more than twice a second.
            // R7-5: the check-and-stamp is atomic under notifyLock — two
            // concurrent refreshes used to both pass the < 500 ms check
            // before either stamped, posting a duplicate notification.
            // The stamp still happens only AFTER the post succeeds (R6-6):
            // a throwing notify() leaves lastNotifyAt unstamped, so the
            // next refresh retries instead of throttling the update away.
            // R8-9: the timestamp is captured INSIDE the lock — a thread
            // delayed between capturing it and acquiring the lock could
            // otherwise post a duplicate within < 500 ms of the actual
            // previous post.
            val notification = Notifications.walkNotification(this, steps, km, isPaused, isWalking)
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            val throttled = synchronized(notifyLock) {
                val now = System.currentTimeMillis()
                if (!force && now - lastNotifyAt < 500L) {
                    true
                } else {
                    manager.notify(Notifications.NOTIF_WALK_ID, notification)
                    lastNotifyAt = now
                    false
                }
            }
            if (throttled) return
        } catch (e: CancellationException) {
            // R8-4: never swallow cancellation.
            throw e
        } catch (_: Exception) {
        }
    }

    companion object {
        const val ACTION_START = "START"
        const val ACTION_STOP = "STOP"
        const val ACTION_PAUSE = "PAUSE"
        const val ACTION_RESUME = "RESUME"

        /**
         * Re-post the foreground notification immediately (Profile
         * step-notification toggle flip). The service re-posts with the
         * channel the toggle just recreated, so the notification hides
         * or reappears at once. If the service is not running this
         * starts it — the same startForegroundService path as
         * [start] — and onStartCommand re-posts before this action
         * runs, so the flip still applies immediately.
         */
        const val ACTION_REFRESH_NOTIFICATION = "REFRESH_NOTIFICATION"

        /** GPS is working (or its state is not yet known at service start). */
        const val GPS_UNKNOWN = 0
        const val GPS_OK = 1
        const val GPS_NO_PERMISSION = 2
        const val GPS_OFF = 3
        const val GPS_ERROR = 4

        /**
         * Last GPS state reported by [startGps], read by the live screen.
         * Never claims GPS distance when the state is not [GPS_OK].
         * R8-8: a StateFlow, not a plain @Volatile var — Compose
         * collects it, so the GPS card appears the moment the state
         * changes instead of on the next 1–5 s tick.
         */
        private val _gpsState = MutableStateFlow(GPS_UNKNOWN)
        val gpsState: StateFlow<Int> = _gpsState.asStateFlow()

        /**
         * Epoch ms of the latest AUTO-pause (0 = none / resumed). The live
         * screen shows "Still walking?" only for this stamp, never for a
         * manual pause, and re-prompts when a later auto-pause stamps a
         * new value (H5). R8-8: a StateFlow, not a plain @Volatile var —
         * Compose collects it, so the dialog appears immediately.
         */
        private val _lastAutoPauseAt = MutableStateFlow(0L)
        val lastAutoPauseAt: StateFlow<Long> = _lastAutoPauseAt.asStateFlow()

        /** Clear the auto-pause stamp (discard / manual resume paths). */
        fun clearAutoPause() {
            _lastAutoPauseAt.value = 0L
        }

        /**
         * L-4: true when the sensor auto-resume's DB write failed — the
         * walk stayed paused in the DB while steps kept arriving. The
         * live screen can collect this and tell the user the resume
         * failed, instead of showing a paused walk that gains steps.
         * Cleared by a later successful resume — and on walk finish,
         * discard, and new-walk start (D3), so a stale true never leaks
         * into the next walk.
         */
        private val _autoResumeFailed = MutableStateFlow(false)
        val autoResumeFailed: StateFlow<Boolean> = _autoResumeFailed.asStateFlow()

        /** Clear the auto-resume failure flag (e.g. after a manual resume). */
        fun clearAutoResumeFailed() {
            _autoResumeFailed.value = false
        }

        private const val PREFS_NAME = "mashy_tracking"
        private const val KEY_LAST_VALUE = "step_last_value"
        private const val KEY_CACHED_STEPS = "cached_steps"
        private const val KEY_CACHED_KM = "cached_km"
        private const val KEY_CACHED_PAUSED = "cached_paused"
        private const val KEY_CACHED_WALKING = "cached_walking"
        // Phase 2, workout detection: persisted in-progress bout
        // (start ms, steps, last-step ms, suggested flag) — see
        // WorkoutDetector rule 7. A restart restores the bout instead
        // of losing it; corrupt/absent state restores to no bout.
        private const val KEY_WDT_BOUT_START = "wdt_bout_start_ms"
        private const val KEY_WDT_BOUT_STEPS = "wdt_bout_steps"
        private const val KEY_WDT_BOUT_LAST_STEP = "wdt_bout_last_step_ms"
        private const val KEY_WDT_SUGGESTED = "wdt_bout_suggested"

        /** Start (or re-assert) the foreground tracking service. */
        fun start(context: Context) {
            val intent = Intent(context, TrackingService::class.java).setAction(ACTION_START)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: Exception) {
                try { context.startService(intent) } catch (_: Exception) { }
            }
        }

        /**
         * End the live walk (ACTION_STOP). The service itself keeps running
         * so background step counting continues — this no longer stops the
         * service. Kept for the walk screens / notification Stop action.
         */
        fun stop(context: Context) {
            val intent = Intent(context, TrackingService::class.java).setAction(ACTION_STOP)
            try { context.startService(intent) } catch (_: Exception) { }
        }

        /**
         * Re-post the foreground notification right now, with the
         * channel importance the Profile step-notification toggle just
         * set (see [Notifications.setStepNotificationShown]). Only
         * re-posts — never stops, pauses, or restarts counting.
         */
        fun refreshNotification(context: Context) {
            val intent = Intent(context, TrackingService::class.java)
                .setAction(ACTION_REFRESH_NOTIFICATION)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: Exception) {
                try { context.startService(intent) } catch (_: Exception) { }
            }
        }
    }
}
