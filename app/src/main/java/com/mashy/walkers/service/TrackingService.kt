package com.mashy.walkers.service

import android.Manifest
import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.mashy.walkers.AppContainer
import com.mashy.walkers.data.AutoRoutePolicy
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.StepAttribution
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
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors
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
 * - ACTION_STOP ends the live walk; the service then keeps running
 *   for background counting ONLY when permanent counting is opted
 *   in ([StepCountingOptIn]) and the activity permission is granted.
 *   Without the opt-in it stops after the walk is saved — a live
 *   walk the user started never turns into permanent counting they
 *   did not agree to. (Previously STOP always kept counting, and
 *   before that stopSelf() killed counting until the next launch.)
 * - The sensor listener is registered only when ACTIVITY_RECOGNITION is
 *   granted. Without that permission (Android 10+) TYPE_STEP_COUNTER
 *   delivers nothing and registerListener fails silently — so a failed
 *   registration is retried every 30 s until it succeeds, instead of
 *   running forever with a dead listener while the notification claims
 *   steps are being counted.
 * - B0 (QA #2): the service never starts — and never promotes itself —
 *   with a foreground-service type whose runtime prerequisite is not
 *   met. The manifest declares health|location; on Android 14+
 *   claiming both unconditionally (the old two-argument
 *   startForeground) throws SecurityException when either permission
 *   is missing, which is the likely first-open crash. Every entry
 *   point checks ForegroundServicePolicy.canStart BEFORE
 *   startForegroundService, promotion claims only the types met
 *   right now (health for counting, location only during a live
 *   walk), and onStartCommand defensively stops itself if no type
 *   can lawfully be claimed (permission revoked between the start
 *   call and delivery, sticky restart, notification action).
 * - B0.1 (review B0-1): a background (re)start claiming `location`
 *   can still be refused on Android 14 (while-in-use restriction)
 *   even with every prerequisite met. Promotion then retries once
 *   without `location` (`health` only on API 34+, legacy below),
 *   so step counting keeps running and only GPS pauses
 *   ([GPS_PAUSED_BACKGROUND]) until the app returns to the
 *   foreground and `location` is re-claimed. The service stops
 *   only when no lawful retry exists or the retry also fails.
 */
class TrackingService : Service(), SensorEventListener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /**
     * Sensor events MUST be processed in arrival (FIFO) order.
     * Dispatchers.IO + a Mutex does not guarantee that: a later
     * cumulative counter value could win the lock first, then an
     * earlier queued value looked like a sensor reboot and moved
     * the baseline backwards, so the next event credited the
     * same steps again. A single-parallelism dispatcher keeps
     * the queue ordered; sensorMutex remains as the write guard.
     */
    private val sensorExecutor = Executors.newSingleThreadExecutor()
    private val sensorScope = CoroutineScope(
        SupervisorJob() + sensorExecutor.asCoroutineDispatcher()
    )
    private var sensorManager: SensorManager? = null
    private var stepSensor: Sensor? = null
    private var gpsTracker: GpsTracker? = null
    private var autoPauseJob: Job? = null
    private var sensorRetryJob: Job? = null
    private var dayRolloverJob: Job? = null

    /** True once the step listener is actually registered and delivering. */
    @Volatile private var listenerRegistered: Boolean = false

    /** Types claimed by the last successful promotion (B0), so a
     * notification refresh re-promotes with the same types instead of
     * silently dropping `location` mid-walk. */
    @Volatile private var foregroundTypes: Int = ForegroundServicePolicy.TYPE_NONE

    /** True after a successful promotion, false after a refused
     * one. [foregroundTypes] alone cannot say this below API 34,
     * where a lawful legacy promotion claims TYPE_NONE — the GPS
     * retry gate needs to tell "promoted, legacy" apart from
     * "not promoted at all" before it may start GPS. */
    @Volatile private var foregroundPromoted: Boolean = false

    /**
     * B0.1 (review B0-1): true after a promotion that wanted
     * `location` was refused and succeeded only by dropping it
     * (health-only / legacy). While set, GPS must not run — it
     * would be running without a `location` claim — and the
     * background GPS-retry paths (checker, sensor events) must
     * not re-attempt the claim every tick: only a foreground
     * re-claim (app resumed, LiveWalk Retry, any successful
     * non-downgraded promotion) clears it. Step counting is
     * unaffected throughout.
     */
    @Volatile private var locationPausedInBackground: Boolean = false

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
    /** Highest cumulative value already queued, guarded by [sensorQueueLock]. */
    private var highestQueuedSensorValue: Long = 0L
    private val sensorQueueLock = Any()
    /** M3: last time the live walk's GPS distance grew, and the
     * distance/session it belongs to. A GPS-only walk (no step
     * source) auto-pauses on GPS stillness, never on missing
     * steps. 0 = GPS has not moved yet in this session. */
    @Volatile private var lastGpsMovementAt: Long = 0L
    @Volatile private var lastSeenGpsKm: Double = 0.0
    /** Claude 1182502 Major: set on every resume so the checker
     * re-baselines [lastSeenGpsKm] to the session's current
     * distance instead of judging stillness from before the
     * pause (which re-auto-paused a GPS-only walk seconds after
     * a manual Resume / "Yes, keep walking"). */
    @Volatile private var gpsBaselineResetPending: Boolean = false

    /** Restart both idle clocks at a resume: steps and GPS. */
    private fun resetIdleClocksOnResume() {
        val now = System.currentTimeMillis()
        lastStepAt = now
        lastGpsMovementAt = now
        gpsBaselineResetPending = true
    }
    @Volatile private var gpsMovementSessionStartedAt: Long = 0L
    /** M3 (Claude 0345fe5): raw GPS movement while auto-paused.
     * Paused points are not recorded, so session.gpsKm cannot prove
     * the walker moved again; accumulate accepted point-to-point
     * distance here instead. Guarded by [gpsMovementLock]. */
    private val gpsMovementLock = Any()
    private var rawGpsSessionStartedAt: Long = 0L
    private var lastRawGpsLat: Double? = null
    private var lastRawGpsLng: Double? = null
    private var gpsMovementSincePauseM: Double = 0.0
    /** M3 drift time limit: window/gap stamps for the accumulation
     * above (AutoResumePolicy.WINDOW_MS / MAX_SEGMENT_GAP_MS), so
     * stationary drift hours apart can never sum into a resume. */
    private var gpsMovementWindowStartedAtMs: Long = 0L
    private var lastRawGpsAtMs: Long = 0L

    /**
     * Phase 2, automatic workout detection: the stateful bout tracker.
     * Fed only banked BACKGROUND step deltas in
     * [onSensorChanged] (live-walk deltas never feed it — B1), and
     * ticked for idleness by the auto-pause
     * checker. Guarded by [detectorMutex]: the sensor coroutine and
     * the checker coroutine touch it from different threads, and a
     * bout must never be reset mid-feed. It never touches step
     * counting, GPS, auto-pause or the notification itself.
     */
    private val workoutDetector = WorkoutDetector()
    private val detectorMutex = Mutex()
    /** Last detector-reset stamp seen (account-switch clear / backup
     * import, Repository.resetDetectorBout). Guarded by detectorMutex
     * after onCreate seeds it. */
    private var lastDetectorResetAt: Long = 0L
    // Auto-walk route: only while a background bout is open and
    // fine location + GPS are already on. Points are real fixes.
    private var autoGpsTracker: GpsTracker? = null
    private val autoRoutePoints = mutableListOf<Triple<Double, Double, Double?>>()

    /** True while an endLiveWalk save is in flight (H13 idempotency guard). */
    @Volatile private var finishingLiveWalk: Boolean = false

    /**
     * H2: onFinished callbacks of endLiveWalk calls that arrived
     * while a save was already in flight. They are QUEUED here and
     * fired only after that save completes — never from the
     * early-return. The queued callback is typically the GPS-only
     * service's stopSelf(startId) from a second notification Stop:
     * firing it early destroyed the service, onDestroy cancelled
     * the scope, and the in-flight save was cancelled with it.
     * Guarded by [finishLock], which also makes the
     * check-and-set of [finishingLiveWalk] atomic.
     */
    private val finishLock = Any()
    private val pendingFinishCallbacks = mutableListOf<() -> Unit>()

    /**
     * Serialises every setLivePaused write (manual pause/resume, the
     * sensor auto-resume, the auto-pause checker) so they apply in call
     * order: unordered coroutines let a Resume write land before a
     * Pause write, leaving the DB paused while the in-memory flag says
     * resumed.
     */
    private val pauseMutex = Mutex()

    /**
     * Serialises step-sensor event processing (R8-6): sensorScope's
     * single-parallelism queue handles events one at a time, in
     * arrival order, so lastSensorValue is only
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
        isRunning = true
        AppContainer.init(this)
        Notifications.createChannels(this)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        stepSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        lastSensorValue = prefs.getLong(KEY_LAST_VALUE, 0L)
        highestQueuedSensorValue = lastSensorValue
        lastStepAt = System.currentTimeMillis()
        lastDetectorResetAt = prefs.getLong(KEY_WDT_RESET_AT, 0L)
        restoreWorkoutDetectorState()
        startDayRolloverRefresh()
    }

    /** Re-post idle notification at Cairo midnight so yesterday steps/time never linger. */
    private fun startDayRolloverRefresh() {
        dayRolloverJob?.cancel()
        dayRolloverJob = scope.launch {
            while (isActive) {
                delay(Dates.millisUntilNextMidnight(System.currentTimeMillis()) + 1_000L)
                refreshNotification(force = true)
                MashyWidgetProvider.requestUpdate(this@TrackingService)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // B0: which types may be claimed depends on whether a live
        // walk is running. PAUSE/RESUME only exist for a live walk;
        // STOP ends it, so it promotes as background counting (and a
        // GPS-only service with no activity permission then stops —
        // see below); a notification refresh keeps the current
        // claim; a plain start carries the caller's live-walk flag,
        // and a generic re-start while a walk is already running
        // must never downgrade the claim mid-walk.
        //
        // M4: a sticky restart (null intent) of a GPS-only service
        // (no ACTIVITY_RECOGNITION) used to promote as background
        // counting, find no claimable type, and stop itself — the
        // surviving walk session was orphaned with GPS dead. The
        // session cannot be read synchronously here (Room is
        // suspend-only, this is the main thread), so the persisted
        // cached-walking flag is the session-existence proxy: when
        // it says a walk was running, claim `location` first (the
        // policy still requires fine location + services on), then
        // startTracking() aligns the claim with the real session —
        // dropping it, and stopping a GPS-only service, when no
        // session actually exists. With the flag clear, a sticky /
        // background start claims health only, as before.
        val action = intent?.action
        if (action == ACTION_ACCOUNT_DELETED) {
            stopForAccountDeletion(startId)
            return START_NOT_STICKY
        }
        if (action == ACTION_STOP_BACKGROUND_COUNTING) {
            // Explicit opt-out (Settings toggle / notification
            // Turn off): record it first, then stop unless a live
            // walk is running — the walk the user started keeps
            // its service, and ACTION_STOP will not resume
            // background counting afterwards. Handled before any
            // promotion so opting out never posts a fresh
            // foreground notification.
            StepCountingOptIn.setOptedIn(this, false)
            stopBackgroundCounting(startId)
            return START_NOT_STICKY
        }
        val liveWalk = when (action) {
            ACTION_PAUSE, ACTION_RESUME -> true
            ACTION_STOP -> false
            ACTION_REFRESH_NOTIFICATION ->
                walking || cachedWalkingHint() ||
                    (foregroundTypes and ForegroundServicePolicy.TYPE_LOCATION) != 0
            else ->
                intent?.getBooleanExtra(EXTRA_LIVE_WALK, false) == true ||
                    walking ||
                    (intent == null && cachedWalkingHint())
        }
        // Permanent-counting opt-in gate: a background start (app
        // launch, boot, sticky restart, notification refresh) with
        // no live walk runs only when the user opted in. Walk
        // controls (STOP/PAUSE/RESUME) always apply — they belong
        // to a walk the user started. Checked before promotion so
        // a refused start never posts the counting notification.
        if (action != ACTION_STOP && action != ACTION_PAUSE &&
            action != ACTION_RESUME &&
            !StepCountingOptIn.canRunService(
                liveWalk = liveWalk,
                optedIn = StepCountingOptIn.isOptedIn(this)
            )
        ) {
            Log.w(
                "TrackingService",
                "Not starting background counting: permanent " +
                    "counting is not opted in"
            )
            stopSelf(startId)
            return START_NOT_STICKY
        }
        // Keep the persisted proxy honest at the points where the
        // caller has already told us the truth: a live-walk start /
        // pause / resume means a session exists, a Stop means it is
        // ending (endLiveWalk also clears it).
        if (action == ACTION_PAUSE || action == ACTION_RESUME ||
            (action == ACTION_START && liveWalk)
        ) {
            persistWalkingHint(true)
        }
        // Foreground first — Android kills a service that does not
        // promote itself within a few seconds of starting — but only
        // with types whose prerequisites are met (B0/QA #2).
        if (!promoteForeground(liveWalk)) {
            // No lawful type, or promotion was refused: never run
            // unpromoted while claiming to count, and never retry
            // stickily into the same refusal. A STOP still ends the
            // walk in the DB first (the notification Stop path has
            // not saved it in the UI), then the service stops.
            // L4: a PAUSE (and likewise a RESUME) still applies to
            // the DB first if it possibly can — the user's tap must
            // not be dropped just because promotion was refused
            // (GPS-only walk, location switched off). The stop is
            // deferred into the callback: stopping at once would
            // cancel the scope and the pause write with it.
            when (action) {
                ACTION_STOP -> endLiveWalk { stopSelf(startId) }
                ACTION_PAUSE -> pauseSession {
                    clearStaleWalkingHintThenStop(startId)
                }
                ACTION_RESUME -> resumeSession {
                    clearStaleWalkingHintThenStop(startId)
                }
                else -> clearStaleWalkingHintThenStop(startId)
            }
            return START_NOT_STICKY
        }
        when (action) {
            ACTION_STOP -> {
                // End the live walk. The service keeps running for
                // background counting only when permanent counting
                // is opted in AND the activity permission is
                // granted; otherwise (opted out, or a GPS-only
                // service with no background type it may claim) it
                // stops after the walk is saved instead of holding
                // a foreground claim with no walk running.
                if (activityRecognitionGranted(this) &&
                    StepCountingOptIn.isOptedIn(this)
                ) {
                    endLiveWalk()
                } else {
                    endLiveWalk { stopSelf(startId) }
                }
            }
            ACTION_PAUSE -> pauseSession()
            ACTION_RESUME -> resumeSession()
            // Step-counting notification toggle flipped in Profile:
            // onStartCommand above already re-posted the foreground
            // notification via promoteForeground() (with the channel
            // the toggle just recreated), and this forced refresh
            // re-posts it again with fresh DB values, bypassing the
            // 500 ms throttle — so the change applies immediately,
            // not on the next step event. The sensor listener, GPS
            // and foreground status are untouched: counting keeps
            // running in both toggle states.
            ACTION_REFRESH_NOTIFICATION -> {
                // Also (re)start tracking: if the service was not
                // running when the Profile toggle fired
                // refreshNotification(), the service starts here with
                // no step listener registered and counting would
                // never run until the next ACTION_START.
                // startTracking() is idempotent (registerStepListener()
                // returns early when listenerRegistered), so this is
                // a safe no-op when tracking is already running.
                startTracking()
                scope.launch { refreshNotification(force = true) }
            }
            else -> startTracking()
        }
        return START_STICKY
    }

    /**
     * B0.1 (review B0-4): promotion failed and the service is
     * about to stop — but if the persisted walking hint is what
     * made this start claim `location` and no live session
     * actually exists (process died mid-save, walk finished
     * elsewhere), the stale hint would make every later
     * background start claim `location` again, forever. Verify
     * against the DB asynchronously (promotion above was never
     * blocked on this) and clear the hint only when the DB
     * confirms no session; a failed read keeps the hint, because
     * unknown is not "no walk" and clearing it would orphan a
     * real GPS-only walk's recovery. The stop is deferred into
     * the check exactly like the STOP/PAUSE/RESUME failure paths
     * above defer theirs into their DB writes. With the hint
     * already clear there is nothing to verify: stop at once.
     */
    private fun clearStaleWalkingHintThenStop(startId: Int) {
        if (!cachedWalkingHint()) {
            stopSelf(startId)
            return
        }
        scope.launch {
            try {
                if (AppContainer.repository.getLiveSession() == null) {
                    persistWalkingHint(false)
                    // Re-check after clearing: a walk started while
                    // this check was in flight created its session
                    // BEFORE its start persisted the hint, so if
                    // that start's persist(true) landed before the
                    // clear above, the session is visible now and
                    // the hint must be restored — clearing it would
                    // orphan a GPS-only walk's recovery. A walk
                    // started after this re-read persists true
                    // after the clear, so it is safe either way.
                    if (AppContainer.repository.getLiveSession() != null) {
                        persistWalkingHint(true)
                    }
                }
            } catch (e: CancellationException) {
                // R8-4: never swallow cancellation.
                throw e
            } catch (_: Exception) {
                // Session existence unknown: keep the hint.
            } finally {
                stopSelf(startId)
            }
        }
    }

    /**
     * B0: promote to foreground claiming only the types whose
     * runtime prerequisites are met right now
     * ([ForegroundServicePolicy]). The notification is built from
     * the cached state (last known steps/km/flags), never
     * 0.0 km / idle flags: the cached values are refreshed on every
     * notification update in refreshNotification().
     *
     * Returns false — without claiming success — when no type can
     * lawfully be claimed or the system refuses promotion
     * (SecurityException and friends) with no lawful retry.
     * Callers stop the service on false instead of running
     * unpromoted.
     *
     * B0.1 (review B0-1): a refused claim that included
     * `location` is retried once without it
     * ([ForegroundServicePolicy.retryTypesAfterLocationRefusal]):
     * on Android 14 a background (re)start — sticky restart or
     * boot mid-walk — throws SecurityException for the
     * while-in-use `location` type even with the permission
     * granted, and stopping the whole service for that also
     * stopped step counting until the app was next opened. The
     * downgraded promotion keeps counting on `health` (legacy
     * below API 34), stops the GPS tracker, and surfaces
     * [GPS_PAUSED_BACKGROUND]; `location` is re-claimed when the
     * app returns to the foreground (MainActivity.onResume via
     * the refresh path, or LiveWalk Retry). This also shrinks
     * the B0-3 window: a startForegroundService start now almost
     * always does call startForeground successfully.
     */
    private fun promoteForeground(liveWalk: Boolean): Boolean {
        val activity = activityRecognitionGranted(this)
        val fine = fineLocationGranted(this)
        val locationOn = locationServicesEnabled(this)
        val types = ForegroundServicePolicy.foregroundTypes(
            Build.VERSION.SDK_INT, activity, fine, locationOn, liveWalk
        )
        val canStart = ForegroundServicePolicy.canStart(
            Build.VERSION.SDK_INT, activity, fine, locationOn, liveWalk
        )
        if (!canStart) {
            Log.w(
                "TrackingService",
                "Not promoting: no foreground-service type is claimable " +
                    "(activity=$activity, fineLocation=$fine, " +
                    "locationOn=$locationOn, liveWalk=$liveWalk)"
            )
            foregroundTypes = ForegroundServicePolicy.TYPE_NONE
            foregroundPromoted = false
            // Surface why a live walk cannot run, so the live
            // screen shows its allow-location / enable-location
            // card instead of a silently dead walk. A background
            // refusal never overwrites the GPS state.
            if (liveWalk) {
                _gpsState.value = when {
                    !fine -> GPS_NO_PERMISSION
                    !locationOn -> GPS_OFF
                    else -> GPS_ERROR
                }
            }
            return false
        }
        // L4: a throw while building the notification is a failed
        // promotion like any other, not a crash out of
        // onStartCommand — but it is NOT a location refusal, so it
        // never triggers the downgrade retry below.
        val notification = try {
            Notifications.walkNotification(
                this, currentStepsHint(), cachedKmHint(),
                cachedPausedHint(), cachedWalkingHint()
            )
        } catch (e: RuntimeException) {
            return promotionFailed(liveWalk, e)
        }
        return try {
            claimForeground(types, notification)
            foregroundTypes = types
            foregroundPromoted = true
            // A full (non-downgraded) promotion ends any
            // paused-in-background GPS state: either `location`
            // is claimed again, or it is not claimable right now
            // and startGps surfaces the honest reason
            // (GPS_OFF / GPS_NO_PERMISSION) instead.
            locationPausedInBackground = false
            if (!liveWalk && _gpsState.value == GPS_PAUSED_BACKGROUND) {
                // No walk running: nothing is paused any more.
                _gpsState.value = GPS_UNKNOWN
            }
            true
        } catch (e: RuntimeException) {
            // SecurityException (a RuntimeException) is the
            // expected refusal — a prerequisite revoked between
            // the check and the promotion, the platform
            // disagreeing with the policy, or Android 14's
            // while-in-use restriction on a background `location`
            // claim (B0-1). Other RuntimeExceptions (e.g. an
            // invalid-type refusal) get the same one downgrade
            // attempt when `location` was in the claim.
            val retryTypes = ForegroundServicePolicy
                .retryTypesAfterLocationRefusal(Build.VERSION.SDK_INT, types)
                ?: return promotionFailed(liveWalk, e)
            try {
                claimForeground(retryTypes, notification)
            } catch (retryFailure: RuntimeException) {
                Log.w(
                    "TrackingService",
                    "Foreground promotion refused, downgrade retry also failed",
                    retryFailure
                )
                return promotionFailed(liveWalk, e)
            }
            // Downgraded promotion succeeded: counting keeps
            // running, GPS pauses honestly until the app returns
            // to the foreground and `location` is re-claimed.
            // The tracker is stopped here so GPS never runs
            // without a `location` claim, whatever path promoted.
            Log.w(
                "TrackingService",
                "Location claim refused; promoted without it " +
                    "(types=$types, retryTypes=$retryTypes), GPS paused",
                e
            )
            foregroundTypes = retryTypes
            foregroundPromoted = true
            locationPausedInBackground = true
            stopGpsTracker()
            if (liveWalk) _gpsState.value = GPS_PAUSED_BACKGROUND
            true
        }
    }

    /**
     * One startForeground attempt claiming exactly [types].
     * Explicit types on API 29+ — health only, location only, or
     * both, never a type whose prerequisite is missing;
     * TYPE_HEALTH only appears in [types] on API 34+ (the policy
     * guarantees it), where the constant exists.
     * [ForegroundServicePolicy.TYPE_NONE] is the legacy sentinel:
     * pre-34 activity-only counting (health cannot be expressed
     * before API 34), pre-29, or the B0.1 downgrade retry — the
     * two-argument manifest-types promotion Build 36 used on
     * those devices, where the Android 14 prerequisite
     * enforcement does not exist.
     */
    private fun claimForeground(types: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= 29 &&
            types != ForegroundServicePolicy.TYPE_NONE
        ) {
            startForeground(Notifications.NOTIF_WALK_ID, notification, types)
        } else {
            @Suppress("DEPRECATION")
            startForeground(Notifications.NOTIF_WALK_ID, notification)
        }
    }

    /**
     * Promotion failed with no lawful retry left: report failure
     * honestly and let the caller stop the service instead of
     * running unpromoted while claiming to count.
     */
    private fun promotionFailed(liveWalk: Boolean, e: RuntimeException): Boolean {
        Log.w("TrackingService", "Foreground promotion refused", e)
        foregroundTypes = ForegroundServicePolicy.TYPE_NONE
        foregroundPromoted = false
        if (liveWalk) _gpsState.value = GPS_ERROR
        return false
    }

    /**
     * H1/M1: the gate every GPS (re)start outside startTracking
     * must pass. GPS may only run under a live-walk foreground
     * claim: after location was switched off mid-walk the claim
     * dropped to health-only (or the GPS-only service stopped), so
     * when location comes back the `location` type must be
     * re-claimed by promoteForeground(liveWalk = true) BEFORE
     * startGps() — starting the tracker under a health-only claim
     * is exactly the unmet-prerequisite state B0 exists to prevent.
     *
     * Returns true when GPS may start: either the location type is
     * already claimed, or the service is already promoted and
     * location is not claimable right now (startGps then surfaces
     * GPS_OFF / GPS_NO_PERMISSION honestly under the health claim),
     * or a fresh live-walk promotion just succeeded. Returns false
     * — and GPS must not start — when promotion is refused.
     * Callers must already have established that a live session
     * exists; this gate never invents one.
     */
    private fun ensureLiveWalkPromotionForGps(): Boolean {
        // B0.1: GPS is paused because a background `location`
        // claim was refused. The checker / sensor retry paths
        // that call this run in the background, where re-claiming
        // would just be refused again (and re-post the
        // notification every tick) — only the app returning to
        // the foreground re-claims, via a direct promoteForeground
        // in onStartCommand, which clears the flag on success.
        if (locationPausedInBackground) return false
        val locationClaimable = Build.VERSION.SDK_INT >= 29 &&
            fineLocationGranted(this) && locationServicesEnabled(this)
        val locationClaimed =
            (foregroundTypes and ForegroundServicePolicy.TYPE_LOCATION) != 0
        if (locationClaimable && !locationClaimed) {
            // Location is back (or was never claimed for this
            // walk): re-promote as a live walk first. A downgraded
            // promotion (background `location` refused again,
            // B0-1) returns true from promoteForeground — counting
            // survives — but GPS must not start under it, so the
            // gate reports false and gpsState already says
            // GPS_PAUSED_BACKGROUND.
            return promoteForeground(liveWalk = true) &&
                !locationPausedInBackground
        }
        if (foregroundPromoted) return true
        return promoteForeground(liveWalk = true) &&
            !locationPausedInBackground
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * Opt-out stop: stop the service unless a live walk session
     * exists. The session check is async (Room is suspend-only);
     * a failed read keeps the service when the persisted hint says
     * a walk may be running (unknown is not "no walk"), and stops
     * it otherwise. The opt-in is already recorded false by the
     * caller, so even a kept service will not resume background
     * counting when the walk ends.
     */
    private fun stopBackgroundCounting(startId: Int) {
        scope.launch {
            val sessionExists = try {
                AppContainer.repository.getLiveSession() != null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                cachedWalkingHint()
            }
            if (sessionExists) {
                walking = true
                refreshNotification(force = true)
            } else {
                persistWalkingHint(false)
                stopSelf(startId)
            }
        }
    }

    private fun stopForAccountDeletion(startId: Int) {
        walking = false
        paused = false
        lastSeenSessionStartedAt = 0L
        persistWalkingHint(false)
        clearAutoPause()
        clearAutoResumeFailed()
        _gpsState.value = GPS_UNKNOWN
        autoPauseJob?.cancel()
        sensorRetryJob?.cancel()
        dayRolloverJob?.cancel()
        try { sensorManager?.unregisterListener(this) } catch (_: Exception) {}
        listenerRegistered = false
        stopGpsTracker()
        try { autoGpsTracker?.stop() } catch (_: Exception) {}
        autoGpsTracker = null
        synchronized(autoRoutePoints) { autoRoutePoints.clear() }
        Notifications.cancelAccountDeletionNotifications(this)
        try {
            if (Build.VERSION.SDK_INT >= 24) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION") stopForeground(true)
            }
        } catch (_: Exception) {}
        Notifications.cancelAccountDeletionNotifications(this)
        stopSelf(startId)
    }

    override fun onDestroy() {
        isRunning = false
        foregroundTypes = ForegroundServicePolicy.TYPE_NONE
        foregroundPromoted = false
        locationPausedInBackground = false
        // B0.1: the companion gpsState outlives this instance.
        // Every destroy path that leaves a live walk behind has
        // already replaced GPS_PAUSED_BACKGROUND with its honest
        // failure state (GPS_ERROR / GPS_OFF), so a lingering
        // paused value here means the walk is over — clear it
        // instead of leaving MainActivity.onResume re-claiming
        // for a walk that no longer exists.
        if (_gpsState.value == GPS_PAUSED_BACKGROUND) {
            _gpsState.value = GPS_UNKNOWN
        }
        autoPauseJob?.cancel()
        sensorRetryJob?.cancel()
        dayRolloverJob?.cancel()
        try {
            sensorManager?.unregisterListener(this)
        } catch (_: Exception) {
        }
        listenerRegistered = false
        stopGpsTracker()
        scope.cancel()
        sensorScope.cancel()
        sensorExecutor.shutdown()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ tracking

    private fun startTracking() {
        // H2: finishingLiveWalk is deliberately NOT reset here. A
        // re-start arriving while an endLiveWalk save is in flight
        // must not clear the guard and let a second finish race
        // the first; the guard clears when the save completes.
        registerStepListener()
        scope.launch {
            // B0.1 (review B0-4): a failed session read is not
            // "no session". Only a confirmed null may clear the
            // persisted walking hint and drop the `location`
            // claim (the alignment below); on a read failure the
            // hint and claim stay as they are and the checker
            // re-aligns once the DB answers again.
            var sessionReadFailed = false
            val session = try {
                AppContainer.repository.getLiveSession()
            } catch (e: CancellationException) {
                // R8-4: never swallow cancellation — a cancelled start
                // must propagate, not fake "no session" (which would
                // skip GPS and arm the checker for a walk that exists).
                throw e
            } catch (_: Exception) {
                sessionReadFailed = true
                null
            }
            if (sessionReadFailed && (walking || cachedWalkingHint())) {
                // A walk may exist but cannot be confirmed: keep
                // the live-walk claim (downgrading to health-only
                // if the background `location` claim is refused,
                // B0-1), do not clear the hint, do not start GPS
                // for an unconfirmed session, and let the checker
                // align everything on its next successful read.
                walking = true
                if (!promoteForeground(liveWalk = true)) {
                    stopGpsTracker()
                    stopSelf()
                    return@launch
                }
                startAutoPauseChecker()
                return@launch
            }
            walking = session != null
            paused = session?.paused == true
            // M4: persist the session-existence proxy as soon as
            // the truth is known, so a sticky restart / boot can
            // claim `location` for a surviving GPS-only walk (and
            // a finished walk stops claiming it). B0-4: this is
            // also where a stale hint from a walk that no longer
            // exists is cleared at service start — the promotion
            // below then drops the `location` claim and aligns to
            // background counting. The check is async and never
            // blocked the initial promotion in onStartCommand.
            if (!sessionReadFailed) persistWalkingHint(walking)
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
            // B0: now that the session is known, align the claimed
            // types with reality — a sticky restart promoted as
            // background counting must add `location` for the walk
            // it found (before GPS starts), and a stale location
            // claim from a finished walk must drop. If nothing can
            // be claimed any more (permission revoked mid-walk),
            // stop honestly instead of running unpromoted; the
            // session row survives and the live screen shows why.
            if (!walking && !StepCountingOptIn.isOptedIn(this@TrackingService)) {
                // No live session and no permanent-counting
                // opt-in (e.g. the user opted out while this start
                // was in flight, or a refresh start raced the
                // opt-out): do not run background counting.
                stopGpsTracker()
                stopSelf()
                return@launch
            }
            if (!promoteForeground(liveWalk = walking)) {
                // No lawful claim (e.g. a GPS-only walk with
                // location off): stop the tracker too, surface is
                // already set by promoteForeground, and stop
                // honestly — the session row survives for Retry.
                stopGpsTracker()
                stopSelf()
                return@launch
            }
            if (walking) {
                startGps()
            } else {
                // H1: no live session — a tracker still assigned
                // here is leaked from a finished walk (its STOP
                // was missed or raced this re-start). Stop it
                // instead of letting GPS run under a background
                // health-only claim with no walk to record into.
                stopGpsTracker()
            }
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
        // L1: below API 29 the permission does not exist and the
        // sensor needs none — the shared helper treats it as
        // granted instead of retrying forever on a raw denial.
        if (!activityRecognitionGranted(this)) {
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
        if (!listenerRegistered) {
            startSensorRetry()
        } else {
            // B0: the activity permission may have been granted
            // while a GPS-only service was already running — claim
            // `health` now too, instead of waiting for the next
            // start. Best-effort: the service is already promoted,
            // so a refusal here is logged by promoteForeground and
            // counting continues under the existing claim. The
            // persisted hint keeps a manually paused walk's
            // `location` claim from being dropped by a stale
            // in-memory walking flag while its tracker runs.
            promoteForeground(liveWalk = walking || cachedWalkingHint())
        }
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
     *
     * H2: a call arriving while a save is in flight QUEUES its
     * [onFinished] instead of firing it from the early-return —
     * the queued callback is the GPS-only stopSelf, and firing it
     * early cancelled the very save it was waiting for. Queued
     * callbacks fire after the save completes, in arrival order.
     *
     * L4: if the save fails and the session still exists, the
     * service does NOT stop (the queued stop callbacks are dropped,
     * not fired): stopping would orphan the unsaved walk with no
     * service, no GPS and no notification. The walk stays live,
     * GPS is re-claimed/restarted, and the failure is surfaced via
     * [gpsState] / the still-live session so the user can retry.
     */
    private fun endLiveWalk(onFinished: (() -> Unit)? = null) {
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
        // H2: atomic check-and-set. A second STOP while the save
        // is in flight queues its callback and returns WITHOUT
        // invoking it — firing stopSelf here would cancel the
        // in-flight save (onDestroy cancels the scope).
        synchronized(finishLock) {
            if (finishingLiveWalk) {
                if (onFinished != null) pendingFinishCallbacks.add(onFinished)
                return
            }
            finishingLiveWalk = true
        }
        scope.launch {
            var saveFailed = false
            var remainingSession: com.mashy.walkers.data.LiveWalkSessionEntity? = null
            var sessionRemains = false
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
                // The guard/queue are still released: the scope is
                // being torn down, and a stale finishing flag would
                // queue every later STOP forever.
                synchronized(finishLock) {
                    finishingLiveWalk = false
                    pendingFinishCallbacks.clear()
                }
                throw e
            } catch (e: Exception) {
                // L4: a failed save is not a finished walk. Log it
                // and check below whether the session survived.
                Log.w("TrackingService", "Finishing live walk failed", e)
                saveFailed = true
            }
            if (saveFailed) {
                // Did the session survive the failed save? A failed
                // re-read is treated as "still there" — assuming
                // the walk is gone and stopping is the orphaning
                // outcome this guard exists to prevent. Only a
                // re-read that confirms no session (the throw
                // happened after it was cleared) lets the normal
                // completion path below stop the service.
                var reReadFailed = false
                remainingSession = try {
                    AppContainer.repository.getLiveSession()
                } catch (e: CancellationException) {
                    synchronized(finishLock) {
                        finishingLiveWalk = false
                        pendingFinishCallbacks.clear()
                    }
                    throw e
                } catch (_: Exception) {
                    reReadFailed = true
                    null
                }
                sessionRemains = remainingSession != null || reReadFailed
            }
            if (sessionRemains) {
                // L4: do not stop a GPS-only service over an unsaved
                // walk. Drop the queued stop callbacks (firing them
                // is the orphaning stop), restore the live state,
                // surface the error, and re-claim/restart GPS so
                // the walk the user still has keeps recording and
                // can be finished again.
                synchronized(finishLock) {
                    finishingLiveWalk = false
                    pendingFinishCallbacks.clear()
                }
                walking = true
                paused = remainingSession?.paused == true
                persistWalkingHint(true)
                if (ensureLiveWalkPromotionForGps()) {
                    startGps()
                }
                // Surface the failure AFTER the GPS restart attempt
                // (which would otherwise overwrite it with GPS_OK):
                // the live screen's error card + Retry is how the
                // user learns the walk did not save and can act.
                // A Retry re-enters startTracking/startGps, which
                // reports GPS_OK again once GPS is confirmed running.
                _gpsState.value = GPS_ERROR
                refreshNotification()
                return@launch
            }
            // Saved (or confirmed no session): the walk is over.
            persistWalkingHint(false)
            // B0.1: nothing is GPS-paused once the walk is over.
            // A GPS-only STOP never promoted as background counting
            // (no claimable type), so promoteForeground's
            // clear-on-non-live-walk never ran and GPS_PAUSED_
            // BACKGROUND would otherwise linger in the companion
            // state — re-triggering MainActivity.onResume's
            // re-claim (refused for a GPS-only service) and
            // flashing the paused card on the next walk.
            locationPausedInBackground = false
            if (_gpsState.value == GPS_PAUSED_BACKGROUND) {
                _gpsState.value = GPS_UNKNOWN
            }
            try {
                refreshNotification()
            } finally {
                // B0/H2: a GPS-only service stops itself only now,
                // after the walk is saved — and every callback
                // queued by a racing STOP fires now too, in order,
                // never from that STOP's early-return. The guard
                // stays set while callbacks fire, so a callback (or
                // a STOP racing this exact moment) queues behind
                // them instead of starting a second finish that the
                // stopSelf below would then cancel; the loop drains
                // until the queue is empty.
                var ownCallback = onFinished
                while (true) {
                    val toFire = synchronized(finishLock) {
                        val callbacks = listOfNotNull(ownCallback) +
                            pendingFinishCallbacks.toList()
                        pendingFinishCallbacks.clear()
                        callbacks
                    }
                    ownCallback = null
                    for (callback in toFire) {
                        try {
                            callback.invoke()
                        } catch (_: Exception) {
                        }
                    }
                    val drained = synchronized(finishLock) {
                        if (pendingFinishCallbacks.isEmpty()) {
                            finishingLiveWalk = false
                            true
                        } else {
                            false
                        }
                    }
                    if (drained) break
                }
            }
        }
    }

    // R4-2: never drop a pause/resume just because the walking flag is
    // not set yet — startTracking() sets it inside its coroutine, so a
    // PAUSE/RESUME intent arriving before that coroutine runs used to
    // return early and leave the service-side paused flag diverged from
    // the DB. setLivePaused is a no-op when no session exists, and
    // refreshNotification() re-syncs walking/paused from the DB, so the
    // flags self-correct either way.
    private fun pauseSession(onApplied: (() -> Unit)? = null) {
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
            } finally {
                // L4: the deferred stopSelf after a refused
                // promotion fires only once the pause write has
                // had its chance to land.
                onApplied?.invoke()
            }
        }
    }

    private fun resumeSession(onApplied: (() -> Unit)? = null) {
        paused = false
        // L-12: the tracker kept updating lastLocation during the
        // pause, so the first fix after resume would have to clear
        // MIN_DISTANCE_M from a mid-pause fix or be dropped. Forget
        // it, so the first post-resume fix is always kept.
        synchronized(gpsLock) { gpsTracker?.resetLastLocation() }
        // Claude 1182502: also reset the GPS idle clock, or a
        // GPS-only walk auto-pauses again within seconds of a
        // manual Resume / "Yes, keep walking" after a pause
        // longer than the auto-pause window.
        resetIdleClocksOnResume()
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
            } finally {
                // L4: see pauseSession — deferred stop after a
                // refused promotion, once the write has landed.
                onApplied?.invoke()
            }
        }
    }

    // ------------------------------------------------------------------ sensor

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_STEP_COUNTER) return
        if (event.values.isEmpty()) return
        val value = event.values[0].toLong()
        // SensorEvent.timestamp is when the step event happened
        // (elapsed-realtime nanoseconds), which can be well before
        // Android delivers it from a batch/doze. Convert it to wall
        // time for day attribution and the detector; using delivery
        // time credited yesterday's batched steps to today. A
        // missing/implausible sensor timestamp falls back to
        // delivery time, and StepAttribution still refuses to dump
        // a long cross-midnight catch-up into the new day.
        val deliveredAtMs = System.currentTimeMillis()
        val sensorAgeMs = if (event.timestamp > 0L) {
            (SystemClock.elapsedRealtimeNanos() - event.timestamp) /
                1_000_000L
        } else {
            -1L
        }
        val eventAtMs = if (sensorAgeMs in 0L..MAX_SENSOR_EVENT_AGE_MS) {
            deliveredAtMs - sensorAgeMs
        } else {
            deliveredAtMs
        }
        // The idle clock is "steps were seen", not "steps were written":
        // a slow DB write must not let the auto-pause checker fire while
        // the user is walking. (A peek only — the counting delta is
        // computed inside the serialised coroutine below.)
        if (value > lastSensorValue) lastStepAt = deliveredAtMs
        // Drop duplicate/stale cumulative values before queueing.
        // Callbacks themselves arrive in counter order, so a lower
        // value here is a reboot reset (queue it so processing
        // re-baselines); an equal value carries no new steps.
        synchronized(sensorQueueLock) {
            if (value == highestQueuedSensorValue) return
            highestQueuedSensorValue = value
        }
        sensorScope.launch {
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
                        prefs.edit().putLong(KEY_LAST_VALUE, value)
                            .putLong(KEY_LAST_VALUE_AT, eventAtMs).apply()
                        return@withLock
                    }
                    // M1 (Claude ed04673): read the session before
                    // computing any delta. When permanent counting
                    // is not opted in, a baseline stamped before
                    // this walk started (or no walk at all) means
                    // the delta includes steps walked outside the
                    // app — re-baseline and credit nothing, instead
                    // of dumping them into the walk/day. A baseline
                    // stamped during the walk (restart mid-walk)
                    // still counts. See StepBaselinePolicy.
                    val session = AppContainer.repository.getLiveSession()
                    val baselineAtMs = prefs.getLong(KEY_LAST_VALUE_AT, 0L)
                    if (StepBaselinePolicy.shouldRebaseline(
                            baselineAtMs = baselineAtMs,
                            sessionStartedAtMs = session?.startedAt,
                            optedIn = StepCountingOptIn.isOptedIn(
                                this@TrackingService
                            )
                        )
                    ) {
                        lastSensorValue = value
                        prefs.edit().putLong(KEY_LAST_VALUE, value)
                            .putLong(KEY_LAST_VALUE_AT, eventAtMs).apply()
                        return@withLock
                    }
                    // A baseline from the future (clock moved) is
                    // unattributable. A baseline older than 12h is
                    // also not dumped into a live walk: it may hold
                    // steps from before the walk/service death.
                    // Background deltas are handled by date
                    // attribution below instead of the old blanket
                    // 12h discard: same-day catch-up keeps its known
                    // date, a long cross-midnight catch-up stays on
                    // the baseline day, and a multi-midnight span
                    // credits nothing. See StepAttribution.
                    val manualPause = session != null && session.paused &&
                        !session.pausedByAuto
                    if (eventAtMs < baselineAtMs ||
                        (session != null && !manualPause &&
                            eventAtMs - baselineAtMs > STALE_BASELINE_MS)
                    ) {
                        lastSensorValue = value
                        prefs.edit().putLong(KEY_LAST_VALUE, value)
                            .putLong(KEY_LAST_VALUE_AT, eventAtMs).apply()
                        return@withLock
                    }
                    if (value < lastSensorValue) {
                        // Sensor rebooted (counter reset) — re-sync, count nothing.
                        lastSensorValue = value
                        prefs.edit().putLong(KEY_LAST_VALUE, value)
                            .putLong(KEY_LAST_VALUE_AT, eventAtMs).apply()
                        return@withLock
                    }
                    val delta = (value - lastSensorValue).toInt()
                    if (delta <= 0) return@withLock
                    // Date shares for every background routing of
                    // this delta (no session, manual pause, failed
                    // auto-resume, lost-session fallback). An empty
                    // allocation means the interval spans more than
                    // one midnight: background credit is refused
                    // and the counter re-baselines rather than
                    // guessing a day.
                    val allocations = StepAttribution.allocate(
                        delta = delta,
                        baselineAtMs = baselineAtMs,
                        eventAtMs = eventAtMs
                    )
                    if ((session == null || manualPause) &&
                        allocations.isEmpty()
                    ) {
                        lastSensorValue = value
                        prefs.edit().putLong(KEY_LAST_VALUE, value)
                            .putLong(KEY_LAST_VALUE_AT, eventAtMs).apply()
                        return@withLock
                    }
                    val detectorSteps = allocations
                        .firstOrNull { it.date == Dates.dateOf(eventAtMs) }
                        ?.steps ?: 0
                    // R7-4: do NOT snapshot the in-memory `paused` flag
                    // here. The auto-pause checker can pause between
                    // this event and the DB read below, and a decision
                    // based on that stale snapshot dropped the delta. The
                    // coroutine reads session.paused from the DB once and
                    // bases the accept/drop decision — and the
                    // auto-resume — on that single read.
                    // (session was read above, before the delta.)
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
                            resetIdleClocksOnResume()
                            // L-12: same gap as resumeSession — the
                            // tracker kept updating lastLocation during
                            // the auto-pause.
                            synchronized(gpsLock) { gpsTracker?.resetLastLocation() }
                        }
                    }
                    // Phase 2, workout detection: how many of this
                    // delta's steps were banked to the BACKGROUND
                    // bucket on the event's own date. Only those
                    // feed the detector: a catch-up share attributed
                    // to yesterday must not create a bout today, and
                    // a live walk's own deltas never feed it — the
                    // walk itself is the record, and feeding it would
                    // emit a suggestion for the live walk's first 10
                    // minutes whose Save would insert a second
                    // overlapping walk.
                    var detectorStepsToFeed = 0
                    // H1: whether a live session still exists after
                    // this delta is banked — the GPS retry below is
                    // gated on it. A manually paused walk still has
                    // a live session; a background delta does not.
                    var hasLiveSession = session != null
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
                        AppContainer.repository
                            .recordBackgroundStepAllocations(allocations)
                        detectorStepsToFeed = detectorSteps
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
                            hasLiveSession = false
                            when (routeDeltaIfLost(session, delta, allocations)) {
                                LostDeltaRoute.FAILED -> return@withLock
                                LostDeltaRoute.BACKGROUND ->
                                    detectorStepsToFeed = detectorSteps
                                LostDeltaRoute.SAVED_WALK -> { /* in the finished walk */ }
                            }
                        }
                    } else {
                        walking = false
                        AppContainer.repository
                            .recordBackgroundStepAllocations(allocations)
                        detectorStepsToFeed = detectorSteps
                    }
                    // R8-6: advance ONLY after the write succeeded. On
                    // any throw above, lastSensorValue is untouched, so
                    // the next event recomputes the delta including this
                    // one — the failed delta is never lost.
                    lastSensorValue = value
                    prefs.edit().putLong(KEY_LAST_VALUE, value)
                        .putLong(KEY_LAST_VALUE_AT, eventAtMs).apply()
                    // Phase 2, workout detection: feed ONLY a delta
                    // banked to the background bucket. Every delta that
                    // reaches here was committed to exactly one bucket
                    // (live walk or background), and a delta whose
                    // write failed above never reaches here:
                    // lastSensorValue is untouched, the next event
                    // recomputes it, and it is fed once, then. A live
                    // walk's deltas are never fed — detection is for
                    // walking done WITHOUT starting a live walk.
                    if (detectorStepsToFeed > 0) {
                        feedWorkoutDetector(detectorStepsToFeed, eventAtMs)
                    }
                    // Home-screen widget (Phase 1): refresh after a
                    // successful step commit. Throttled to once per 60 s
                    // inside the provider, so step events cannot storm it.
                    MashyWidgetProvider.requestUpdate(this@TrackingService)
                    // R8-7: a transient DB failure at service start left
                    // GPS dead for the whole walk (startTracking skipped
                    // startGps when getLiveSession threw). A live session
                    // with no tracker retries GPS here, best-effort.
                    // H1/M1: the retry is gated on that live session
                    // actually existing AND on a successful live-walk
                    // promotion (ensureLiveWalkPromotionForGps
                    // re-claims `location` after a location-off drop)
                    // — the old unconditional startGps() started GPS
                    // on background steps with no walk at all, under
                    // a health-only claim.
                    if (hasLiveSession && gpsTracker == null) {
                        try {
                            if (ensureLiveWalkPromotionForGps()) {
                                startGps()
                            }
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
        delta: Int,
        allocations: List<StepAttribution.Allocation>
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
            AppContainer.repository
                .recordBackgroundStepAllocations(allocations)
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
     * B1 / QA #7 + #8: feed one banked BACKGROUND step delta to
     * [workoutDetector] and persist the bout state, so a service
     * restart does not lose an in-progress bout. Live-walk deltas
     * never reach here (see onSensorChanged). The detector emits
     * exactly one suggestion per bout, only when the bout ends — so
     * a non-null return here is the PREVIOUS bout, ended by this
     * event's >60 s gap, covering its whole duration/steps. The
     * suggestion write is best-effort like the other fire-and-forget
     * posts in this service: a failed write is logged, never
     * retried, and never blocks step counting. Detection never
     * auto-logs a walk — the suggestion only ever becomes a walk
     * when the user taps Save on the History screen.
     */
    /**
     * B1 re-test fix: an account-switch clear or backup import
     * stamps KEY_WDT_RESET_AT (Repository.resetDetectorBout) and
     * removes the persisted bout, but this running service still
     * holds the old bout in memory. Honour the stamp before any
     * feed/idle tick so the old data's bout can never emit into
     * the fresh/restored data. Caller must hold [detectorMutex].
     */
    private fun checkDetectorResetLocked() {
        val resetAt = try {
            prefs.getLong(KEY_WDT_RESET_AT, 0L)
        } catch (_: Exception) {
            0L
        }
        if (resetAt != lastDetectorResetAt) {
            lastDetectorResetAt = resetAt
            workoutDetector.restore(null)
            persistWorkoutDetectorStateLocked()
        }
    }

    private suspend fun feedWorkoutDetector(delta: Int, eventAtMs: Long) {
        val bout = detectorMutex.withLock {
            checkDetectorResetLocked()
            val emitted = workoutDetector.onSteps(eventAtMs, delta)
            persistWorkoutDetectorStateLocked()
            emitted
        }
        if (bout != null) saveDetectedBout(bout) else ensureAutoGps()
    }

    private fun ensureAutoGps() {
        // F14: opt-in only, and only once the bout is a real
        // walk (300 steps / 3 min) — never GPS from the first
        // step around the house. Turning the setting off stops
        // a running recorder at the next step event.
        if (!AutoRoutePolicy.isEnabled(this)) {
            if (autoGpsTracker != null) takeAutoRoute()
            return
        }
        val bout = workoutDetector.snapshot() ?: return
        if (!AutoRoutePolicy.shouldStartGps(
                optIn = true,
                boutSteps = bout.steps,
                boutDurationMs = bout.lastStepMs - bout.startedAtMs
            )
        ) return
        if (autoGpsTracker != null || gpsTracker != null) return
        if (!fineLocationGranted(this) || !locationServicesEnabled(this)) return
        val tracker = GpsTracker(this)
        synchronized(autoRoutePoints) { autoRoutePoints.clear() }
        if (tracker.start { lat, lng, alt ->
                synchronized(autoRoutePoints) { autoRoutePoints.add(Triple(lat, lng, alt)) }
            }) {
            autoGpsTracker = tracker
        }
    }

    private fun takeAutoRoute(): Pair<String?, Double?> {
        autoGpsTracker?.stop(); autoGpsTracker = null
        val points = synchronized(autoRoutePoints) {
            val copy = autoRoutePoints.toList(); autoRoutePoints.clear(); copy
        }
        if (points.size < 2) return null to null
        var km = 0.0
        for (i in 1 until points.size) {
            val a = android.location.Location("").apply { latitude = points[i-1].first; longitude = points[i-1].second }
            val b = android.location.Location("").apply { latitude = points[i].first; longitude = points[i].second }
            km += a.distanceTo(b) / 1000.0
        }
        val json = points.joinToString(prefix = "[", postfix = "]") { (lat, lng, alt) ->
            if (alt != null) "[$lat,$lng,$alt]" else "[$lat,$lng]"
        }
        return json to km.takeIf { it > 0.0 }
    }

    /** Persist one emitted bout as a pending suggestion (deduped by
     * startedAtMs in the repository, so a re-emission after a restart
     * cannot stack a duplicate card). */
    private fun saveDetectedBout(bout: WorkoutDetector.DetectedBout) {
        val (routeJson, gpsKm) = takeAutoRoute()
        scope.launch {
            try {
                AppContainer.repository.createDetectedWorkout(
                    bout.startedAtMs, bout.endedAtMs, bout.steps, bout.kind, routeJson, gpsKm
                )
            } catch (e: CancellationException) {
                // R8-4: never swallow cancellation.
                throw e
            } catch (e: Exception) {
                Log.w("TrackingService", "Detected workout not saved", e)
            }
        }
    }

    /**
     * B1 / QA #7: end a bout that has been step-free for longer than
     * the gap (the detector's rule 7) and save its one suggestion
     * when it qualifies. Called by the auto-pause checker every
     * 10 s, even with no live walk — detection runs on background
     * steps too, and the checker is the only ticker that runs
     * without step events. The persisted state is rewritten only
     * when a bout was actually ended.
     */
    private suspend fun checkWorkoutDetectorIdle(nowMs: Long) {
        val bout = detectorMutex.withLock {
            checkDetectorResetLocked()
            val wasOpen = workoutDetector.hasBout
            val emitted = workoutDetector.onIdle(nowMs)
            if (wasOpen && !workoutDetector.hasBout) {
                persistWorkoutDetectorStateLocked()
            }
            emitted
        }
        if (bout != null) saveDetectedBout(bout)
        else if (!workoutDetector.hasBout) takeAutoRoute()
    }

    /**
     * Restore an in-progress bout persisted in "mashy_tracking"
     * (bout start ms, steps, last-step ms). Runs in onCreate, before
     * any coroutine can touch the detector, so no lock is needed
     * here. B1: a bout that has been idle since before the restart
     * is already over — ending it now emits its one suggestion
     * (saved like any other) instead of discarding it, so a walk
     * finished while the service was dead is not lost. A bout still
     * within the gap survives and continues with the next steps.
     * Corrupt or absent state restores to no bout (the detector's
     * rule 8): a fresh start, never an invented one.
     */
    private fun restoreWorkoutDetectorState() {
        try {
            workoutDetector.restore(
                WorkoutDetector.BoutState(
                    startedAtMs = prefs.getLong(KEY_WDT_BOUT_START, 0L),
                    steps = prefs.getInt(KEY_WDT_BOUT_STEPS, 0),
                    lastStepMs = prefs.getLong(KEY_WDT_BOUT_LAST_STEP, 0L)
                )
            )
            val wasOpen = workoutDetector.hasBout
            val bout = workoutDetector.onIdle(System.currentTimeMillis())
            if (wasOpen && !workoutDetector.hasBout) {
                persistWorkoutDetectorStateLocked()
            }
            if (bout != null) saveDetectedBout(bout)
        } catch (_: Exception) {
            workoutDetector.restore(null)
        }
    }

    /**
     * Write the detector's current bout to "mashy_tracking" (or
     * clear the keys when no bout is open). Caller must hold
     * [detectorMutex], except for [restoreWorkoutDetectorState],
     * which runs in onCreate before any other thread can reach the
     * detector. A prefs failure is swallowed: detection is inert
     * without persisted state — the in-memory bout still works until
     * a restart, and counting is never affected. The legacy
     * suggested-flag key (pre-B1 emission-at-10-minutes) is removed
     * whenever state is written; it is never read again.
     */
    private fun persistWorkoutDetectorStateLocked() {
        try {
            val state = workoutDetector.snapshot()
            val edit = prefs.edit()
            edit.remove(KEY_WDT_SUGGESTED)
            if (state == null) {
                edit.remove(KEY_WDT_BOUT_START)
                    .remove(KEY_WDT_BOUT_STEPS)
                    .remove(KEY_WDT_BOUT_LAST_STEP)
            } else {
                edit.putLong(KEY_WDT_BOUT_START, state.startedAtMs)
                    .putInt(KEY_WDT_BOUT_STEPS, state.steps)
                    .putLong(KEY_WDT_BOUT_LAST_STEP, state.lastStepMs)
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
            // B0.1: never run GPS while its `location` claim was
            // refused in the background and promotion downgraded
            // to health-only / legacy — that is exactly the
            // unclaimed-type state B0 exists to prevent. The
            // downgrade already stopped any tracker; this guard
            // keeps every caller (startTracking, checker, sensor
            // retry) honest until a foreground re-claim clears it.
            if (locationPausedInBackground) {
                gpsTracker?.stop()
                gpsTracker = null
                _gpsState.value = GPS_PAUSED_BACKGROUND
                return
            }
            if (gpsTracker != null) {
                // An assigned tracker is a started tracker (a failed
                // start clears the field below), so GPS is running:
                // report it, clearing a stale error surface (e.g.
                // the L4 save-failure GPS_ERROR) on a user Retry.
                _gpsState.value = GPS_OK
                return
            }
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
                            if (session == null) {
                                synchronized(gpsMovementLock) {
                                    rawGpsSessionStartedAt = 0L
                                    lastRawGpsLat = null
                                    lastRawGpsLng = null
                                    gpsMovementSincePauseM = 0.0
                                    gpsMovementWindowStartedAtMs = 0L
                                }
                            } else if (!session.paused) {
                                synchronized(gpsMovementLock) {
                                    rawGpsSessionStartedAt = session.startedAt
                                    lastRawGpsLat = lat
                                    lastRawGpsLng = lng
                                    lastRawGpsAtMs = System.currentTimeMillis()
                                    gpsMovementSincePauseM = 0.0
                                    gpsMovementWindowStartedAtMs = 0L
                                }
                                AppContainer.repository.addGpsPoint(lat, lng, alt)
                            } else {
                                // M3: GPS-only auto-resume. The point is
                                // still not recorded while paused, but
                                // sustained accepted movement proves the
                                // walker resumed. Manual pauses never
                                // auto-resume.
                                val movementM = synchronized(gpsMovementLock) {
                                    if (rawGpsSessionStartedAt != session.startedAt) {
                                        rawGpsSessionStartedAt = session.startedAt
                                        lastRawGpsLat = null
                                        lastRawGpsLng = null
                                        gpsMovementSincePauseM = 0.0
                                    gpsMovementWindowStartedAtMs = 0L
                                    }
                                    val prevLat = lastRawGpsLat
                                    val prevLng = lastRawGpsLng
                                    if (prevLat != null && prevLng != null &&
                                        session.pausedByAuto
                                    ) {
                                        val result = FloatArray(1)
                                        android.location.Location.distanceBetween(
                                            prevLat, prevLng, lat, lng, result
                                        )
                                        val nowMs = System.currentTimeMillis()
                                        val acc = AutoResumePolicy.accumulate(
                                            AutoResumePolicy.Accumulation(
                                                gpsMovementSincePauseM,
                                                gpsMovementWindowStartedAtMs
                                            ),
                                            segmentM = result[0].toDouble(),
                                            gapMs = if (lastRawGpsAtMs > 0L) {
                                                nowMs - lastRawGpsAtMs
                                            } else {
                                                Long.MAX_VALUE
                                            },
                                            nowMs = nowMs
                                        )
                                        gpsMovementSincePauseM = acc.metres
                                        gpsMovementWindowStartedAtMs =
                                            acc.windowStartedAtMs
                                    } else if (!session.pausedByAuto) {
                                        gpsMovementSincePauseM = 0.0
                                        gpsMovementWindowStartedAtMs = 0L
                                    }
                                    lastRawGpsLat = lat
                                    lastRawGpsLng = lng
                                    lastRawGpsAtMs = System.currentTimeMillis()
                                    gpsMovementSincePauseM
                                }
                                if (AutoResumePolicy.shouldAutoResume(
                                        paused = session.paused,
                                        pausedByAuto = session.pausedByAuto,
                                        gpsMovementSincePauseM = movementM
                                    )
                                ) {
                                    var resumed = false
                                    pauseMutex.withLock {
                                        val fresh =
                                            AppContainer.repository.getLiveSession()
                                        if (fresh != null &&
                                            fresh.startedAt == session.startedAt &&
                                            fresh.paused && fresh.pausedByAuto
                                        ) {
                                            AppContainer.repository
                                                .setLivePaused(false)
                                            resumed = true
                                        }
                                    }
                                    if (resumed) {
                                        paused = false
                                        _lastAutoPauseAt.value = 0L
                                        lastStepAt = System.currentTimeMillis()
                                        lastGpsMovementAt = lastStepAt
                                        lastSeenGpsKm = session.gpsKm
                                        synchronized(gpsMovementLock) {
                                            gpsMovementSincePauseM = 0.0
                                    gpsMovementWindowStartedAtMs = 0L
                                        }
                                        synchronized(gpsLock) {
                                            gpsTracker?.resetLastLocation()
                                        }
                                        refreshNotification()
                                    }
                                }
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
        // B0: location services going off removes the `location`
        // type's prerequisite mid-walk — drop that claim at once
        // (promoteForeground recomputes without it; the persisted
        // hint covers a manually paused walk whose in-memory flag
        // a sensor delta just cleared). A GPS-only service then
        // has nothing claimable and stops; the walk session
        // survives and Retry restarts the service once location
        // is back on.
        if (!promoteForeground(liveWalk = walking || cachedWalkingHint())) {
            stopSelf()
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
                    // without step events. Ending a qualifying bout
                    // here emits its one suggestion (B1).
                    checkWorkoutDetectorIdle(System.currentTimeMillis())
                    val session = AppContainer.repository.getLiveSession()
                    if (session == null) {
                        // Align with reality: no session means no
                        // GPS and no `location` claim, whatever a
                        // missed STOP left behind (H1). Only when
                        // something is actually stale — a plain
                        // background tick must not re-promote (and
                        // re-post the notification) every 10 s. A
                        // GPS-only service with nothing claimable
                        // then stops instead of holding the claim.
                        val staleClaim = walking || gpsTracker != null ||
                            (foregroundTypes and
                                ForegroundServicePolicy.TYPE_LOCATION) != 0
                        walking = false
                        persistWalkingHint(false)
                        // B0.1: no session confirmed — nothing is
                        // GPS-paused any more, even if the downgraded
                        // claim left no stale location type above.
                        locationPausedInBackground = false
                        if (_gpsState.value == GPS_PAUSED_BACKGROUND) {
                            _gpsState.value = GPS_UNKNOWN
                        }
                        if (staleClaim) {
                            stopGpsTracker()
                            if (!promoteForeground(liveWalk = false)) {
                                stopSelf()
                            }
                        }
                        continue
                    }
                    walking = true
                    persistWalkingHint(true)
                    // R8-7: the checker also finds a live session — if a
                    // transient DB failure at service start left GPS dead,
                    // retry starting it here (best-effort, guarded).
                    // M1: re-promote as a live walk first — after a
                    // location-off drop the claim is health-only, and
                    // GPS must not restart under it when location
                    // comes back.
                    if (gpsTracker == null) {
                        try {
                            if (ensureLiveWalkPromotionForGps()) {
                                startGps()
                            }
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
                    // M3: track GPS movement for this session so a
                    // GPS-only walk (activity permission denied /
                    // no step sensor) is judged on movement, not
                    // on steps that can never arrive.
                    val nowMs = System.currentTimeMillis()
                    if (gpsMovementSessionStartedAt != session.startedAt) {
                        gpsMovementSessionStartedAt = session.startedAt
                        lastSeenGpsKm = session.gpsKm
                        lastGpsMovementAt = 0L
                        gpsBaselineResetPending = false
                    } else if (gpsBaselineResetPending) {
                        // Resume re-baseline: distance recorded
                        // before/during the pause is the new
                        // floor; stillness counts from the resume
                        // stamp in lastGpsMovementAt, not from
                        // before the pause.
                        gpsBaselineResetPending = false
                        lastSeenGpsKm = session.gpsKm
                    } else if (session.gpsKm > lastSeenGpsKm + 0.003) {
                        lastSeenGpsKm = session.gpsKm
                        lastGpsMovementAt = nowMs
                    }
                    val idleFor = nowMs - lastStepAt
                    if (!paused && !session.paused &&
                        AutoPausePolicy.shouldAutoPause(
                            hasStepSource = listenerRegistered &&
                                stepSensor != null,
                            stepIdleMs = idleFor,
                            gpsMovementIdleMs =
                                if (lastGpsMovementAt > 0L) {
                                    nowMs - lastGpsMovementAt
                                } else null,
                            thresholdMs = Constants.AUTO_PAUSE_NO_STEP_MS
                        )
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
        if (!cachedWalkingHint() && prefs.getString(KEY_CACHED_STEPS_DATE, null) != Dates.today()) 0
        else prefs.getInt(KEY_CACHED_STEPS, 0)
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

    /**
     * M4: persist whether a live session exists — the
     * session-existence proxy a sticky restart / boot / background
     * start uses to decide whether it may claim `location` before
     * the DB can be read (see onStartCommand). Written at every
     * point the truth becomes known (startTracking, the checker,
     * endLiveWalk, refreshNotification); a stale true is aligned
     * away by startTracking/the checker as soon as they read the
     * real session.
     */
    private fun persistWalkingHint(walking: Boolean) {
        try {
            prefs.edit().putBoolean(KEY_CACHED_WALKING, walking).apply()
        } catch (_: Exception) {
        }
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
                    .putString(KEY_CACHED_STEPS_DATE, Dates.today())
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

        /**
         * Explicit permanent-counting opt-out (Settings toggle /
         * idle notification Turn off action). Records the opt-in
         * as off and stops the service unless a live walk is
         * running. Never delivered to a non-running service.
         */
        const val ACTION_STOP_BACKGROUND_COUNTING =
            "STOP_BACKGROUND_COUNTING"
        const val ACTION_ACCOUNT_DELETED = "ACCOUNT_DELETED"

        /** GPS is working (or its state is not yet known at service start). */
        const val GPS_UNKNOWN = 0
        const val GPS_OK = 1
        const val GPS_NO_PERMISSION = 2
        const val GPS_OFF = 3
        const val GPS_ERROR = 4

        /**
         * B0.1 (review B0-1): GPS is paused because the service
         * (re)started in the background and Android refused the
         * while-in-use `location` foreground-service type; step
         * counting continues on the downgraded claim. Opening the
         * app re-claims `location` and GPS resumes — the live
         * screen says exactly that instead of a generic GPS error.
         */
        const val GPS_PAUSED_BACKGROUND = 5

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
        private const val KEY_LAST_VALUE_AT = "step_last_value_at"
        private const val STALE_BASELINE_MS = 12L * 60L * 60L * 1000L
        private const val MAX_SENSOR_EVENT_AGE_MS =
            7L * 24L * 60L * 60L * 1000L
        private const val KEY_CACHED_STEPS = "cached_steps"
        private const val KEY_CACHED_STEPS_DATE = "cached_steps_date"
        private const val KEY_CACHED_KM = "cached_km"
        private const val KEY_CACHED_PAUSED = "cached_paused"
        private const val KEY_CACHED_WALKING = "cached_walking"
        // Phase 2, workout detection: persisted in-progress bout
        // (start ms, steps, last-step ms) — see WorkoutDetector
        // rule 8. A restart restores the bout instead of losing it;
        // corrupt/absent state restores to no bout. KEY_WDT_SUGGESTED
        // is the pre-B1 emission flag: never read, removed on write.
        private const val KEY_WDT_BOUT_START = "wdt_bout_start_ms"
        private const val KEY_WDT_BOUT_STEPS = "wdt_bout_steps"
        private const val KEY_WDT_BOUT_LAST_STEP = "wdt_bout_last_step_ms"
        private const val KEY_WDT_SUGGESTED = "wdt_bout_suggested"
        private const val KEY_WDT_RESET_AT = "wdt_reset_at"

        /** Intent extra: this start is for a running live walk, so
         * the `location` type may be claimed when its prerequisites
         * are met. Background starts never carry it. */
        private const val EXTRA_LIVE_WALK = "live_walk"

        /** True while an instance exists. Lets control actions tell
         * "deliver to the running service" apart from "would create
         * a service just to stop/pause nothing" (B0). */
        @Volatile
        private var isRunning: Boolean = false

        /** L1: the one activity-permission check — below API 29
         * the permission does not exist and counts as granted
         * ([ForegroundServicePolicy.isActivityRecognitionGranted]). */
        private fun activityRecognitionGranted(context: Context): Boolean =
            ForegroundServicePolicy.isActivityRecognitionGranted(
                Build.VERSION.SDK_INT,
                ContextCompat.checkSelfPermission(
                    context, Manifest.permission.ACTIVITY_RECOGNITION
                ) == PackageManager.PERMISSION_GRANTED
            )

        /** M4: persisted session-existence proxy (see
         * persistWalkingHint) for starts that cannot read the DB
         * synchronously. */
        private fun persistedWalkingHint(context: Context): Boolean = try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_CACHED_WALKING, false)
        } catch (_: Exception) {
            false
        }

        private fun persistWalkingHint(context: Context, walking: Boolean) {
            try {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putBoolean(KEY_CACHED_WALKING, walking).apply()
            } catch (_: Exception) {
            }
        }

        private fun fineLocationGranted(context: Context): Boolean =
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED

        /** Location services switched on — half of the `location`
         * type's platform prerequisite (the other half is the fine
         * location permission Mashy's GPS needs). */
        private fun locationServicesEnabled(context: Context): Boolean = try {
            val manager =
                context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            if (Build.VERSION.SDK_INT >= 28) {
                manager.isLocationEnabled
            } else {
                manager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                    manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            }
        } catch (_: Exception) {
            false
        }

        /**
         * B0: the single guarded startForegroundService path. The
         * policy check runs BEFORE the start call: starting a
         * foreground service that cannot then promote itself is a
         * crash risk of its own, so "start now, sort permissions
         * out in onStartCommand" is exactly what must not happen.
         * There is deliberately no startService fallback — from the
         * background that throws too, and from the foreground it
         * would create an unpromoted service claiming to count.
         *
         * Returns true only when the start was actually issued.
         * On a live-walk refusal the GPS state is set so the live
         * screen shows the honest card (allow location / turn
         * location on) instead of a silent dead walk.
         */
        private fun startGuarded(
            context: Context,
            intent: Intent,
            liveWalk: Boolean
        ): Boolean {
            val activity = activityRecognitionGranted(context)
            val fine = fineLocationGranted(context)
            val locationOn = locationServicesEnabled(context)
            if (!ForegroundServicePolicy.canStart(
                    Build.VERSION.SDK_INT, activity, fine, locationOn, liveWalk
                )
            ) {
                Log.w(
                    "TrackingService",
                    "Not starting: no foreground-service type is claimable " +
                        "(activity=$activity, fineLocation=$fine, " +
                        "locationOn=$locationOn, liveWalk=$liveWalk)"
                )
                if (liveWalk) {
                    _gpsState.value = when {
                        !fine -> GPS_NO_PERMISSION
                        !locationOn -> GPS_OFF
                        else -> _gpsState.value
                    }
                }
                return false
            }
            return try {
                ContextCompat.startForegroundService(context, intent)
                true
            } catch (e: SecurityException) {
                Log.w("TrackingService", "Foreground service start refused", e)
                false
            } catch (e: IllegalStateException) {
                // Includes ForegroundServiceStartNotAllowedException
                // (API 31+ background-start restrictions): report
                // the refusal, never fake a started service.
                Log.w("TrackingService", "Foreground service start not allowed", e)
                false
            }
        }

        /**
         * Start (or re-assert) the foreground tracking service.
         * [liveWalk] must be true only when a live walk is running
         * or being started (LiveWalk / Buddy start, GPS retry,
         * permission grant during a walk); background counting
         * starts (app launch, boot, permission grant) pass false
         * and claim `health` only. Returns false when the service
         * was not started because no type could lawfully be
         * claimed — callers must not claim counting/GPS is running
         * in that case; the permission cards own the explanation.
         *
         * M4: a background start while the persisted hint says a
         * live session exists is treated as that walk's recovery
         * start — claim `location` first (policy still requires
         * fine location + services on, and a refusal surfaces the
         * GPS state), then startTracking() aligns with the real
         * session. Without this a GPS-only walk whose service died
         * could never be recovered by an app launch / boot start:
         * background health-only has no claimable type for it.
         * With no persisted session the health-only rule is
         * untouched.
         */
        fun start(context: Context, liveWalk: Boolean = false): Boolean {
            val effectiveLiveWalk = liveWalk || persistedWalkingHint(context)
            // Permanent-counting opt-in gate (see StepCountingOptIn):
            // background starts (app launch, boot, permission grant)
            // run only when opted in; a live walk the user started
            // (or its persisted-hint recovery) always may run.
            if (!StepCountingOptIn.canRunService(
                    liveWalk = effectiveLiveWalk,
                    optedIn = StepCountingOptIn.isOptedIn(context)
                )
            ) {
                Log.w(
                    "TrackingService",
                    "Not starting background counting: permanent " +
                        "counting is not opted in"
                )
                return false
            }
            if (effectiveLiveWalk) persistWalkingHint(context, true)
            val intent = Intent(context, TrackingService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_LIVE_WALK, effectiveLiveWalk)
            return startGuarded(context, intent, effectiveLiveWalk)
        }

        /**
         * Deliver a walk control action (ACTION_STOP / PAUSE /
         * RESUME) from the UI. The DB side is already written by
         * the caller, so when the service is not running there is
         * nothing to deliver to for STOP (the walk was saved or
         * discarded in the UI; GPS was never running) — creating a
         * service just to stop it would risk an unpromoted start.
         * PAUSE/RESUME with no running service go through the
         * guarded foreground start so the walk's service (and GPS)
         * actually comes back.
         */
        fun sendAction(context: Context, action: String) {
            val intent = Intent(context, TrackingService::class.java).setAction(action)
            when {
                isRunning -> try {
                    context.startService(intent)
                } catch (e: IllegalStateException) {
                    Log.w("TrackingService", "Control action not delivered: $action", e)
                } catch (e: SecurityException) {
                    Log.w("TrackingService", "Control action refused: $action", e)
                }
                action == ACTION_PAUSE || action == ACTION_RESUME ->
                    startGuarded(context, intent, liveWalk = true)
                else -> Log.w(
                    "TrackingService",
                    "Control action $action not sent: service is not running"
                )
            }
        }

        /**
         * End the live walk (ACTION_STOP). Background counting
         * continues afterwards only when permanent counting is
         * opted in; otherwise the service stops after the save
         * (see onStartCommand). Kept for the walk screens /
         * notification Stop action.
         */
        fun stop(context: Context) {
            sendAction(context, ACTION_STOP)
        }

        /**
         * Turn permanent counting off now (Settings toggle off):
         * records the explicit opt-out and stops the service
         * unless a live walk is running. When the service is not
         * running there is nothing to stop — recording the
         * decision is enough, and no service is created just to
         * stop it.
         */
        fun stopBackgroundCounting(context: Context) {
            StepCountingOptIn.setOptedIn(context, false)
            if (!isRunning) return
            try {
                context.startService(
                    Intent(context, TrackingService::class.java)
                        .setAction(ACTION_STOP_BACKGROUND_COUNTING)
                )
            } catch (e: IllegalStateException) {
                Log.w(
                    "TrackingService",
                    "Opt-out stop not delivered", e
                )
            } catch (e: SecurityException) {
                Log.w(
                    "TrackingService",
                    "Opt-out stop refused", e
                )
            }
        }

        /** Stop counting/walk/GPS and clear walk notifications for deletion. */
        fun stopForAccountDeletion(context: Context) {
            persistWalkingHint(context, false)
            clearAutoPause()
            clearAutoResumeFailed()
            _gpsState.value = GPS_UNKNOWN
            Notifications.cancelAccountDeletionNotifications(context)
            if (isRunning) {
                try {
                    context.startService(
                        Intent(context, TrackingService::class.java)
                            .setAction(ACTION_ACCOUNT_DELETED)
                    )
                } catch (_: Exception) {
                    try { context.stopService(Intent(context, TrackingService::class.java)) } catch (_: Exception) {}
                }
            }
            Notifications.cancelAccountDeletionNotifications(context)
        }

        /**
         * Re-post the foreground notification right now, with the
         * channel importance the Profile step-notification toggle
         * just set (see [Notifications.setStepNotificationShown]).
         * Only re-posts — never stops, pauses, or restarts
         * counting. When the service is not running and no
         * background type can be claimed (activity permission
         * denied), nothing is started just to re-post: the toggle
         * preference is already saved and applies at the next
         * lawful start.
         *
         * L4: the running path goes through the same policy guard
         * as every other start — it used to call
         * startForegroundService unconditionally, so a refresh
         * after a permission revocation forced a promotion the
         * policy would refuse and stopped the service. The
         * persisted hint says whether this refresh is for a live
         * walk (location claimable) or background counting
         * (health only); on refusal nothing is issued and the
         * running service is left alone.
         */
        fun refreshNotification(context: Context): Boolean {
            val liveWalk = persistedWalkingHint(context)
            // Never start the service just to re-post when
            // permanent counting is not opted in and no live walk
            // is running (e.g. the notification-visibility toggle
            // flipped while counting is off): the preference is
            // saved and applies at the next lawful start.
            if (!StepCountingOptIn.canRunService(
                    liveWalk = liveWalk,
                    optedIn = StepCountingOptIn.isOptedIn(context)
                )
            ) {
                return false
            }
            val intent = Intent(context, TrackingService::class.java)
                .setAction(ACTION_REFRESH_NOTIFICATION)
            return startGuarded(context, intent, liveWalk = liveWalk)
        }
    }
}
