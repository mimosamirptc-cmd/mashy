package com.mashy.walkers.service

import android.content.Context
import android.location.Geocoder
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * BZ: the district label stored on a walk request. Resolved via Android's Geocoder
 * with Android's [Geocoder] in the device's default locale (no forced
 * locale — Mahmoud's decision 2026-12-12): `subLocality`, else
 * `locality`, stored exactly as returned and never translated, so a
 * viewer may see "Dokki" from an English-locale phone. On any failure
 * (no backend, timeout, empty result) the profile city is used with
 * source "city" and the UI says "في <city>" instead of a district.
 * Honest limit: Android's Geocoder is usually backed by the
 * platform's geocoding service, so the fix is sent there to resolve
 * the district name — it is never stored in Firestore and never
 * shown to other users; only the district text and the coarse
 * geohash cell are stored.
 */
object DistrictResolver {

    data class District(val name: String, val source: String)

    const val SOURCE_GEOCODER = "geocoder"
    const val SOURCE_CITY = "city"

    /** Rules cap district at 60 chars; trim here so a long geocoder
     * label can never make the whole request write fail. */
    private const val MAX_DISTRICT_CHARS = 60
    private const val TIMEOUT_MS = 5_000L

    /** take() by code points, so truncation never splits a
     * surrogate pair (rules size() counts code points too). */
    private fun String.takeCodePoints(max: Int): String =
        if (codePointCount(0, length) <= max) this
        else substring(0, offsetByCodePoints(0, max))

    suspend fun resolve(context: Context, latitude: Double, longitude: Double, fallbackCity: String): District {
        val fallback = District(fallbackCity.trim().takeCodePoints(MAX_DISTRICT_CHARS), SOURCE_CITY)
        if (!Geocoder.isPresent()) return fallback
        return try {
            withTimeoutOrNull(TIMEOUT_MS) {
                withContext(Dispatchers.IO) {
                    // Default-locale Geocoder: Geocoder(context) uses
                    // Locale.getDefault() — deliberately not forced to
                    // Arabic or English (decision above). The sync
                    // getFromLocation is deprecated on API 33+ in
                    // favour of a listener, but it is the only form
                    // available on minSdk 26 and it runs on IO here,
                    // bounded by the timeout above.
                    @Suppress("DEPRECATION")
                    val addresses = Geocoder(context.applicationContext)
                        .getFromLocation(latitude, longitude, 1)
                    val address = addresses?.firstOrNull()
                    val name = address?.subLocality?.trim()?.takeIf { it.isNotBlank() }
                        ?: address?.locality?.trim()?.takeIf { it.isNotBlank() }
                    if (name == null) fallback
                    else District(name.takeCodePoints(MAX_DISTRICT_CHARS), SOURCE_GEOCODER)
                }
            } ?: fallback
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("DistrictResolver", "Geocoder failed; using profile city", e)
            fallback
        }
    }
}
