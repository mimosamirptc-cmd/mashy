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
import androidx.core.content.ContextCompat
import com.mashy.walkers.AppContainer
import com.mashy.walkers.data.Constants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground service that owns the hardware step sensor and GPS while the
 * user walks — the heart of the native app.
 *
 * - Steps come from TYPE_STEP_COUNTER (cumulative since boot). The baseline
 *   is stored in SharedPreferences so a service restart never recounts
 *   old steps, and a sensor reboot (value drops) is detected and handled.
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
    private var baseline: Long? = null
    private var lastSensorValue: Long = 0L

    private val prefs by lazy {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    override fun onCreate() {
        super.onCreate()
        AppContainer.init(this)
        Notifications.createChannels(this)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        stepSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        baseline = prefs.getLong(KEY_BASELINE, -1L).takeIf { it >= 0 }
        lastSensorValue = prefs.getLong(KEY_LAST_VALUE, 0L)
        lastStepAt = System.currentTimeMillis()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Foreground first — Android kills a service that does not promote
        // itself within a few seconds of starting.
        startForeground(
            Notifications.NOTIF_WALK_ID,
            Notifications.walkNotification(this, currentStepsHint(), 0.0, paused, walking)
        )
        when (intent?.action) {
            ACTION_STOP -> {
                // End the live walk only — the service itself keeps running
                // so background step counting never stops (see endLiveWalk).
                endLiveWalk()
            }
            ACTION_PAUSE -> pauseSession()
            ACTION_RESUME -> resumeSession()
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
        gpsTracker?.stop()
        gpsTracker = null
        scope.cancel()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ tracking

    private fun startTracking() {
        registerStepListener()
        scope.launch {
            val session = try { AppContainer.repository.getLiveSession() } catch (_: Exception) { null }
            walking = session != null
            paused = session?.paused == true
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
     */
    private fun endLiveWalk() {
        gpsTracker?.stop()
        gpsTracker = null
        walking = false
        paused = false
        scope.launch {
            try { AppContainer.repository.finishLiveWalk() } catch (_: Exception) { }
            refreshNotification()
        }
    }

    private fun pauseSession() {
        if (!walking) return
        paused = true
        scope.launch {
            try { AppContainer.repository.setLivePaused(true) } catch (_: Exception) { }
            refreshNotification()
        }
    }

    private fun resumeSession() {
        if (!walking) return
        paused = false
        lastStepAt = System.currentTimeMillis()
        scope.launch {
            try { AppContainer.repository.setLivePaused(false) } catch (_: Exception) { }
            refreshNotification()
        }
    }

    // ------------------------------------------------------------------ sensor

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_STEP_COUNTER) return
        if (event.values.isEmpty()) return
        val value = event.values[0].toLong()
        if (baseline == null) {
            // First reading ever: this is the counter's origin, not steps.
            baseline = value
            lastSensorValue = value
            prefs.edit().putLong(KEY_BASELINE, value).putLong(KEY_LAST_VALUE, value).apply()
            return
        }
        if (value < lastSensorValue) {
            // Sensor rebooted (counter reset) — re-baseline, count nothing.
            baseline = value
            lastSensorValue = value
            prefs.edit().putLong(KEY_BASELINE, value).putLong(KEY_LAST_VALUE, value).apply()
            return
        }
        val delta = (value - lastSensorValue).toInt()
        if (delta <= 0) return
        lastSensorValue = value
        lastStepAt = System.currentTimeMillis()
        prefs.edit().putLong(KEY_LAST_VALUE, value).apply()
        var resumed = false
        if (paused) {
            // Steps prove the user is walking again — auto-resume.
            paused = false
            resumed = true
            scope.launch {
                try { AppContainer.repository.setLivePaused(false) } catch (_: Exception) { }
            }
        }
        scope.launch {
            try {
                val session = AppContainer.repository.getLiveSession()
                if (session != null) {
                    walking = true
                    // The steps that triggered the resume belong to the walk:
                    // the session row was read before the resume, so its
                    // stale paused flag must not drop this delta.
                    if (!session.paused || resumed) AppContainer.repository.addLiveSteps(delta)
                } else {
                    walking = false
                    AppContainer.repository.recordBackgroundSteps(delta)
                }
                refreshNotification()
            } catch (_: Exception) {
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    // ------------------------------------------------------------------ GPS

    private fun startGps() {
        if (gpsTracker != null) return
        val tracker = GpsTracker(this)
        val ok = tracker.start { lat, lng ->
            scope.launch {
                try {
                    val session = AppContainer.repository.getLiveSession()
                    if (session != null && !session.paused && !paused) {
                        AppContainer.repository.addGpsPoint(lat, lng)
                    }
                } catch (_: Exception) {
                }
            }
        }
        if (ok) gpsTracker = tracker
        // When GPS is off or permission is missing the walk still counts
        // steps; the live screen shows the retry / enable-location state.
    }

    // ------------------------------------------------------------------ auto-pause

    private fun startAutoPauseChecker() {
        autoPauseJob?.cancel()
        autoPauseJob = scope.launch {
            while (isActive) {
                delay(10_000L)
                try {
                    val session = AppContainer.repository.getLiveSession()
                    if (session == null) {
                        walking = false
                        continue
                    }
                    walking = true
                    val idleFor = System.currentTimeMillis() - lastStepAt
                    if (!paused && !session.paused &&
                        idleFor > Constants.AUTO_PAUSE_NO_STEP_MS
                    ) {
                        paused = true
                        AppContainer.repository.setLivePaused(true)
                        refreshNotification()
                        postStillWalkingAlert()
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun postStillWalkingAlert() {
        scope.launch {
            try {
                val profile = AppContainer.repository.getProfile()
                val arabic = profile.language == "ar"
                val title = if (arabic) "لسه ماشي؟" else "Still walking?"
                val body = if (arabic) {
                    "مفيش خطوات من دقيقة — التمشية اتوقفت مؤقتًا. دوس استئناف لو لسه ماشي."
                } else {
                    "No steps for a minute — your walk is paused. Tap Resume if you are still walking."
                }
                Notifications.show(
                    this@TrackingService, Notifications.NOTIF_STILL_WALKING_ID, title, body
                )
            } catch (_: Exception) {
            }
        }
    }

    // ------------------------------------------------------------------ notification

    /** Steps shown in the foreground notification before the first DB read. */
    private fun currentStepsHint(): Int = 0

    private suspend fun refreshNotification() {
        // Throttle: the sensor can fire every step; the notification does
        // not need to refresh more than twice a second.
        val now = System.currentTimeMillis()
        if (now - lastNotifyAt < 500L) return
        lastNotifyAt = now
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
            walking = isWalking
            paused = isPaused
            val notification = Notifications.walkNotification(this, steps, km, isPaused, isWalking)
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            manager.notify(Notifications.NOTIF_WALK_ID, notification)
        } catch (_: Exception) {
        }
    }

    companion object {
        const val ACTION_START = "START"
        const val ACTION_STOP = "STOP"
        const val ACTION_PAUSE = "PAUSE"
        const val ACTION_RESUME = "RESUME"

        private const val PREFS_NAME = "mashy_tracking"
        private const val KEY_BASELINE = "step_baseline"
        private const val KEY_LAST_VALUE = "step_last_value"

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
    }
}
