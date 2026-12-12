package com.mashy.walkers.data

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * BZ / QA #9: coarse geohash cells — the only location stored on
 * a walk request. A geohash6 cell is about
 * 1.1 x 0.6 km in Cairo and a geohash5 cell about 4.2 x 4.9 km, so a
 * cell names a neighbourhood-sized area, never a person. Exact
 * coordinates compute the cell on-device and are never stored on
 * the request or shown to other users; nothing in this file stores
 * or uploads them. (District resolution separately uses the
 * platform geocoding service — see DistrictResolver.)
 *
 * Pure Kotlin (no Android types) so every rule here is JVM-tested:
 * encode, cell centre/bounds, neighbours, the cells covering a
 * radius (for the Firestore `whereIn` query), and the approximate
 * distance between two cell centres (the only distance ever shown).
 */
object GeoHash {

    private const val BASE32 = "0123456789bcdefghjkmnpqrstuvwxyz"
    private const val EARTH_RADIUS_KM = 6371.0088

    /** A decoded cell: centre plus its lat/lng bounds. */
    data class Cell(
        val hash: String,
        val centreLat: Double,
        val centreLng: Double,
        val minLat: Double,
        val maxLat: Double,
        val minLng: Double,
        val maxLng: Double
    ) {
        val latHeightDeg: Double get() = maxLat - minLat
        val lngWidthDeg: Double get() = maxLng - minLng
    }

    fun isValid(hash: String): Boolean =
        hash.isNotEmpty() && hash.all { it in BASE32 }

    /**
     * Encode a position to [precision] characters (6 for a request,
     * 5 is its prefix). Latitudes are clamped to the poles and
     * longitudes wrapped, so a fix at the antimeridian still encodes.
     */
    fun encode(latitude: Double, longitude: Double, precision: Int = 6): String {
        require(precision in 1..12) { "precision must be 1..12" }
        val lat = latitude.coerceIn(-90.0, 90.0)
        var lng = longitude
        while (lng > 180.0) lng -= 360.0
        while (lng < -180.0) lng += 360.0
        var latRange = doubleArrayOf(-90.0, 90.0)
        var lngRange = doubleArrayOf(-180.0, 180.0)
        val out = StringBuilder(precision)
        var bits = 0
        var bitsCount = 0
        var evenBit = true // longitude first, per the geohash spec
        while (out.length < precision) {
            if (evenBit) {
                val mid = (lngRange[0] + lngRange[1]) / 2
                if (lng >= mid) {
                    bits = (bits shl 1) or 1
                    lngRange[0] = mid
                } else {
                    bits = bits shl 1
                    lngRange[1] = mid
                }
            } else {
                val mid = (latRange[0] + latRange[1]) / 2
                if (lat >= mid) {
                    bits = (bits shl 1) or 1
                    latRange[0] = mid
                } else {
                    bits = bits shl 1
                    latRange[1] = mid
                }
            }
            evenBit = !evenBit
            bitsCount++
            if (bitsCount == 5) {
                out.append(BASE32[bits])
                bits = 0
                bitsCount = 0
            }
        }
        return out.toString()
    }

    /** Decode [hash] to its cell (centre + bounds). Throws on junk. */
    fun decode(hash: String): Cell {
        require(isValid(hash)) { "not a geohash: $hash" }
        var latRange = doubleArrayOf(-90.0, 90.0)
        var lngRange = doubleArrayOf(-180.0, 180.0)
        var evenBit = true
        for (ch in hash) {
            val value = BASE32.indexOf(ch)
            for (mask in intArrayOf(16, 8, 4, 2, 1)) {
                if (evenBit) {
                    val mid = (lngRange[0] + lngRange[1]) / 2
                    if (value and mask != 0) lngRange[0] = mid else lngRange[1] = mid
                } else {
                    val mid = (latRange[0] + latRange[1]) / 2
                    if (value and mask != 0) latRange[0] = mid else latRange[1] = mid
                }
                evenBit = !evenBit
            }
        }
        return Cell(
            hash = hash,
            centreLat = (latRange[0] + latRange[1]) / 2,
            centreLng = (lngRange[0] + lngRange[1]) / 2,
            minLat = latRange[0],
            maxLat = latRange[1],
            minLng = lngRange[0],
            maxLng = lngRange[1]
        )
    }

    fun centre(hash: String): Pair<Double, Double> {
        val cell = decode(hash)
        return cell.centreLat to cell.centreLng
    }

    /**
     * The 8 neighbouring cells of the same precision (fewer only at
     * the poles, where a neighbour would fall off the map — those are
     * clamped back into the same row and de-duplicated).
     */
    fun neighbours(hash: String): List<String> {
        val cell = decode(hash)
        val result = LinkedHashSet<String>()
        for (dLat in -1..1) {
            for (dLng in -1..1) {
                if (dLat == 0 && dLng == 0) continue
                val lat = (cell.centreLat + dLat * cell.latHeightDeg).coerceIn(-89.999999, 89.999999)
                val lng = wrapLng(cell.centreLng + dLng * cell.lngWidthDeg)
                val neighbour = encode(lat, lng, hash.length)
                if (neighbour != hash) result += neighbour
            }
        }
        return result.toList()
    }

    /**
     * Geohash5 cells that could contain a request whose geohash6
     * centre is within [radiusKm] of [centreHash]'s centre — the
     * Firestore `whereIn("geohash5", ...)` list. A cell is included
     * when the closest point of the cell rectangle is within the
     * radius, so no in-range request centre can be missed; the exact
     * centre-to-centre filter then runs on the client. For the app's
     * 5 km maximum range this stays at or under 12 cells (asserted in
     * tests over Cairo); the list is sorted nearest-first.
     */
    fun cellsCoveringRadius(centreHash: String, radiusKm: Double): List<String> {
        val centre = decode(centreHash)
        val prefix = centreHash.take(5)
        val base = decode(prefix)
        // Candidate offsets: enough rings to reach radiusKm in every
        // direction even from a cell edge. Cell height/width in km at
        // this latitude bound the ring count.
        val cellHeightKm = haversineKm(base.minLat, base.centreLng, base.maxLat, base.centreLng)
        val cellWidthKm = haversineKm(base.centreLat, base.minLng, base.centreLat, base.maxLng)
        val latRings = (radiusKm / max(cellHeightKm, 0.1)).toInt() + 1
        val lngRings = (radiusKm / max(cellWidthKm, 0.1)).toInt() + 1
        val candidates = LinkedHashMap<String, Double>()
        for (dLat in -latRings..latRings) {
            for (dLng in -lngRings..lngRings) {
                val lat = (base.centreLat + dLat * base.latHeightDeg).coerceIn(-89.999999, 89.999999)
                val lng = wrapLng(base.centreLng + dLng * base.lngWidthDeg)
                val hash5 = encode(lat, lng, 5)
                if (hash5 in candidates) continue
                val cell = decode(hash5)
                val nearest = nearestDistanceKm(centre.centreLat, centre.centreLng, cell)
                if (nearest <= radiusKm + 1e-9) {
                    candidates[hash5] = nearest
                }
            }
        }
        return candidates.entries.sortedBy { it.value }.map { it.key }
    }

    /**
     * Approximate distance between two cell centres — the only
     * distance the UI may show ("أقل من ١ كم" under 1 km, otherwise
     * rounded to the nearest km). Never a person-to-person distance.
     */
    fun approxDistanceKm(hashA: String, hashB: String): Double {
        val a = decode(hashA)
        val b = decode(hashB)
        return haversineKm(a.centreLat, a.centreLng, b.centreLat, b.centreLng)
    }

    /**
     * BZ2: the only distance ever stored (private/match doc) —
     * centre-to-centre, rounded to the nearest 0.5 km and capped
     * at 10 km, so the stored number can never triangulate a
     * cell more precisely than half a kilometre. Negative/NaN
     * input (never from [approxDistanceKm]) clamps to 0.
     */
    fun roundApproxDistanceKm(km: Double): Double {
        if (km.isNaN() || km <= 0.0) return 0.0
        // Half-up, not kotlin.math.round's ties-to-even: exactly
        // 0.25 km must store 0.5, not 0.0.
        return (kotlin.math.floor(km * 2.0 + 0.5) / 2.0).coerceIn(0.0, 10.0)
    }

    /** BZ2 stored distance between two geohash6 cells. */
    fun roundedApproxDistanceKm(hashA: String, hashB: String): Double =
        roundApproxDistanceKm(approxDistanceKm(hashA, hashB))

    /** Distance from a point to the closest point of [cell]. */
    private fun nearestDistanceKm(lat: Double, lng: Double, cell: Cell): Double {
        // Longitude difference must wrap at the antimeridian: a cell
        // just across +/-180 is near, not 360 degrees away.
        val nearestLng = when {
            lng in cell.minLng..cell.maxLng -> lng
            kotlin.math.abs(wrapLng(lng - cell.minLng)) <
                kotlin.math.abs(wrapLng(lng - cell.maxLng)) -> cell.minLng
            else -> cell.maxLng
        }
        val nearestLat = lat.coerceIn(cell.minLat, cell.maxLat)
        return haversineKm(lat, lng, nearestLat, nearestLng)
    }

    private fun wrapLng(lng: Double): Double {
        var wrapped = lng
        while (wrapped > 180.0) wrapped -= 360.0
        while (wrapped < -180.0) wrapped += 360.0
        return wrapped
    }

    private fun haversineKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(wrapLng(lng2 - lng1))
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLng / 2) * sin(dLng / 2)
        return 2 * EARTH_RADIUS_KM * asin(min(1.0, sqrt(a)))
    }
}
