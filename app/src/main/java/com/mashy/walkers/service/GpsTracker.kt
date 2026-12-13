package com.mashy.walkers.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat

/**
 * Live GPS tracking for walks, owned by the user on their own phone.
 *
 * Uses the GPS provider only (no network provider, so points are real fixes,
 * not coarse estimates). Points are delivered to the caller, which stores
 * them through the repository — this class never touches the database.
 * A point is only emitted when it moved at least [MIN_DISTANCE_M] from the
 * previous one, so standing still does not grow the route.
 *
 * [onProviderDisabled] fires when the GPS provider is turned off mid-walk:
 * the old code only cleared [hasFix] (which nobody read), so the route
 * silently stopped growing and Retry could never recover — the tracker
 * stayed registered, so the service's startGps() early-returned. The
 * caller stops the tracker in this callback, so a retry can start fresh.
 */
class GpsTracker(
    private val context: Context,
    private val onProviderDisabled: (() -> Unit)? = null
) {

    private var locationManager: LocationManager? = null
    private var listener: LocationListener? = null

    @Volatile
    var lastLocation: Location? = null
        private set

    @Volatile
    var hasFix: Boolean = false
        private set

    /** Why the last [start] failed ([FAILURE_NONE] when it succeeded). */
    @Volatile
    var startFailure: Int = FAILURE_NONE
        private set

    /**
     * Start listening. Returns false when location permission is missing or
     * the GPS provider is disabled — the caller must surface that to the
     * user (retry / enable-location) instead of failing silently.
     */
    fun start(onPoint: (lat: Double, lng: Double, alt: Double?) -> Unit): Boolean {
        if (ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_FINE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            startFailure = FAILURE_NO_PERMISSION
            // R6-4: clear stale hasFix / lastLocation on a reused instance.
            resetState()
            return false
        }
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        if (!manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            startFailure = FAILURE_GPS_OFF
            // R6-4: clear stale hasFix / lastLocation on a reused instance.
            resetState()
            return false
        }
        locationManager = manager
        // Offer the last known fix immediately — but ONLY when it is fresh
        // (under 5 minutes old, same rule as the SOS path). A stale fix
        // must never become point 1, add to gpsKm, or latch gpsReliable:
        // the first fix was recorded hours ago, not where the user is now.
        // R4-6: the fix is only CAPTURED here and emitted AFTER the
        // listener is successfully registered below — emitting it before
        // requestLocationUpdates (which can throw) left point 1 in the
        // route of a start() that returned false / GPS_ERROR.
        var freshFix: Location? = null
        try {
            manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { fix ->
                if (isFresh(fix)) freshFix = fix
            }
        } catch (_: SecurityException) {
            startFailure = FAILURE_NO_PERMISSION
            resetState()
            return false
        } catch (_: Exception) {
            // Any other runtime throw used to propagate to
            // TrackingService.startGps(), which calls start() with no
            // try/catch. R6-9: start() is synchronous, so there is no
            // coroutine to cancel — no CancellationException rethrow.
            startFailure = FAILURE_OTHER
            resetState()
            return false
        }
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val prev = lastLocation
                if (!isUsableFix(location.hasAccuracy(), location.accuracy)) return
                hasFix = true
                if (prev == null || shouldAcceptMovement(
                        prev.distanceTo(location),
                        prev.accuracy,
                        location.accuracy,
                        location.time - prev.time
                    )
                ) {
                    lastLocation = location
                    onPoint(
                        location.latitude,
                        location.longitude,
                        if (location.hasAltitude()) location.altitude else null
                    )
                }
            }

            override fun onProviderDisabled(provider: String) {
                hasFix = false
                // R7-2: surface the loss to the caller (the listener is
                // only ever registered for GPS, but guard the name anyway).
                // The caller stops this tracker and reports GPS_OFF, so
                // the live screen shows the GPS card and Retry can start
                // a fresh tracker instead of early-returning on the dead
                // one. stop() is not called here: this callback runs on
                // the listener, and the caller owns the tracker's lifecycle.
                if (provider == LocationManager.GPS_PROVIDER) {
                    onProviderDisabled?.invoke()
                }
            }

            override fun onProviderEnabled(provider: String) = Unit
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        this.listener = listener
        return try {
            manager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER, MIN_TIME_MS, MIN_DISTANCE_M, listener, Looper.getMainLooper()
            )
            startFailure = FAILURE_NONE
            // Listener registered: now the captured fresh fix may become
            // point 1 (see R4-6 above).
            freshFix?.let { fix ->
                if (!isUsableFix(fix.hasAccuracy(), fix.accuracy)) return true
                lastLocation = fix
                hasFix = true
                onPoint(
                    fix.latitude,
                    fix.longitude,
                    if (fix.hasAltitude()) fix.altitude else null
                )
            }
            true
        } catch (_: SecurityException) {
            startFailure = FAILURE_NO_PERMISSION
            resetState()
            false
        } catch (_: IllegalArgumentException) {
            startFailure = FAILURE_OTHER
            resetState()
            false
        } catch (_: Exception) {
            // Any other runtime throw from registration must fail the
            // start cleanly, not propagate to the caller uncaught.
            // R6-9: start() is synchronous — no CancellationException
            // rethrow (see the getLastKnownLocation catch above).
            startFailure = FAILURE_OTHER
            resetState()
            false
        }
    }

    /**
     * Clear all tracking state: on a failed start the listener /
     * manager were already assigned and hasFix / lastLocation may hold
     * stale values from a previous start; stop() clears them too, so a
     * later start never inherits a dead listener or an old fix.
     */
    private fun resetState() {
        // R6-7: remove updates BEFORE nulling the listener — if
        // requestLocationUpdates threw after partially registering,
        // nulling first leaked the listener and stop() could never
        // remove it (reference gone). Guarded: removal itself must
        // never throw out of a cleanup path.
        try {
            listener?.let { locationManager?.removeUpdates(it) }
        } catch (_: Exception) {
        }
        listener = null
        locationManager = null
        hasFix = false
        lastLocation = null
    }

    fun stop() {
        try {
            listener?.let { locationManager?.removeUpdates(it) }
        } catch (_: Exception) {
        }
        resetState()
    }

    /**
     * Forget the last fix, so the next fix is emitted regardless of
     * distance. Called when a paused walk resumes: fixes arriving
     * during the pause kept advancing [lastLocation] (the service
     * drops them, but the tracker still records them), so without
     * this the first post-resume fix would have to be >= [MIN_DISTANCE_M]
     * from a fix seen mid-pause and could be dropped, leaving a gap
     * at the start of the resumed leg.
     */
    fun resetLastLocation() {
        lastLocation = null
    }

    /**
     * Last known GPS fix without starting tracking (used by SOS so the
     * alert can carry a position even when no walk is running). Returns
     * null when permission is missing, no fix was ever recorded, or the
     * fix is stale (older than [MAX_FIX_AGE_MS]) — a stale position must
     * never be sent as where the user is now.
     */
    fun lastKnownFix(): Location? {
        if (ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_FINE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) return null
        return try {
            val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            // N7: GPS provider only — a network fix is a coarse estimate,
            // not a GPS position, and must never be sent as where the user
            // is (the class doc already promised GPS-only).
            val fix = manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            if (fix != null && isFresh(fix)) fix else null
        } catch (_: Exception) {
            null
        }
    }

    /** True when [fix] was recorded in the last [MAX_FIX_AGE_MS]. */
    private fun isFresh(fix: Location): Boolean {
        if (fix.time <= 0L) return false
        val ageMs = System.currentTimeMillis() - fix.time
        return ageMs in 0..MAX_FIX_AGE_MS
    }

    companion object {
        const val MIN_TIME_MS = 5_000L
        const val MIN_DISTANCE_M = 5f
        const val MAX_ACCURACY_M = 25f
        const val MAX_WALK_SPEED_MPS = 4.0

        fun isUsableFix(hasAccuracy: Boolean, accuracyM: Float): Boolean =
            hasAccuracy && accuracyM in 1f..MAX_ACCURACY_M

        fun shouldAcceptMovement(
            distanceM: Float,
            previousAccuracyM: Float,
            accuracyM: Float,
            elapsedMs: Long
        ): Boolean {
            val threshold = maxOf(
                10f,
                (previousAccuracyM + accuracyM) * 0.75f
            )
            if (distanceM < threshold) return false
            if (elapsedMs <= 0L) return false
            return distanceM / (elapsedMs / 1000.0) <= MAX_WALK_SPEED_MPS
        }
        /** A fix older than this is stale and must never be used as a position. */
        const val MAX_FIX_AGE_MS = 5 * 60 * 1000L
        /** [start] succeeded. */
        const val FAILURE_NONE = 0
        /** Location permission missing. */
        const val FAILURE_NO_PERMISSION = 1
        /** GPS provider disabled. */
        const val FAILURE_GPS_OFF = 2
        /** Any other start failure. */
        const val FAILURE_OTHER = 3
    }
}
