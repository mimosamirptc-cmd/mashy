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
 */
class GpsTracker(private val context: Context) {

    private var locationManager: LocationManager? = null
    private var listener: LocationListener? = null

    @Volatile
    var lastLocation: Location? = null
        private set

    @Volatile
    var hasFix: Boolean = false
        private set

    /**
     * Start listening. Returns false when location permission is missing or
     * the GPS provider is disabled — the caller must surface that to the
     * user (retry / enable-location) instead of failing silently.
     */
    fun start(onPoint: (lat: Double, lng: Double) -> Unit): Boolean {
        if (ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_FINE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) return false
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        if (!manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) return false
        locationManager = manager
        // Offer the last known fix immediately so the map is never empty
        // while the first fresh fix is still coming in.
        try {
            manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { fix ->
                lastLocation = fix
                hasFix = true
                onPoint(fix.latitude, fix.longitude)
            }
        } catch (_: SecurityException) {
            return false
        }
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val prev = lastLocation
                lastLocation = location
                hasFix = true
                if (prev == null || location.distanceTo(prev) >= MIN_DISTANCE_M) {
                    onPoint(location.latitude, location.longitude)
                }
            }

            override fun onProviderDisabled(provider: String) {
                hasFix = false
            }

            override fun onProviderEnabled(provider: String) = Unit
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        this.listener = listener
        return try {
            manager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER, MIN_TIME_MS, MIN_DISTANCE_M, listener, Looper.getMainLooper()
            )
            true
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    fun stop() {
        try {
            listener?.let { locationManager?.removeUpdates(it) }
        } catch (_: Exception) {
        }
        listener = null
        locationManager = null
    }

    /**
     * Last known GPS fix without starting tracking (used by SOS so the
     * alert can carry a position even when no walk is running). Returns
     * null when permission is missing or no fix was ever recorded.
     */
    fun lastKnownFix(): Location? {
        if (ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_FINE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) return null
        return try {
            val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        const val MIN_TIME_MS = 5_000L
        const val MIN_DISTANCE_M = 5f
    }
}
