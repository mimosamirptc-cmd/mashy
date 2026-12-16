package com.mashy.walkers.data

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Segment-aware route encoding for a walk's routeJson.
 *
 * A route is a JSON array of points, each `[lat, lng]` or
 * `[lat, lng, alt]`. An EMPTY array element (`[]`) is a segment
 * break: the route line must not join across it, and no distance
 * or elevation gain is credited across it. A break is written when
 * a MANUAL pause ends (see MashyRepository.setLivePaused): GPS is
 * not recorded while paused, so without a break the first point
 * after resume would credit all the movement made during the
 * pause as walked distance and draw a straight line across it.
 *
 * Explicit decision: an AUTO pause gets NO break. Auto-pause only
 * fires after a no-steps/no-movement idle stretch and auto-resumes
 * on movement, so the gap it spans is treated as part of the walk
 * and its movement stays credited. Only a pause the user chose
 * cuts the route.
 *
 * Old routes (written before breaks existed) contain no `[]`
 * elements and decode as a single segment, unchanged. Backup
 * export/import carries routeJson as an opaque string, so breaks
 * survive a round-trip verbatim.
 *
 * Pure functions, no Android dependencies, never throw: malformed
 * JSON decodes as an empty route.
 */
object RouteSegments {

    /** Result of [appendPoint]: the re-encoded route and the
     * distance this point added (0.0 for the first point of a
     * segment, including the first point after a break). */
    data class AppendResult(val routeJson: String, val addedKm: Double)

    private fun rawEntries(json: String?): List<List<Double>>? {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            Json.decodeFromString<List<List<Double>>>(json)
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Decode a route into its segments: maximal runs of points
     * separated by `[]` break markers. Empty segments (leading,
     * trailing or repeated breaks) are dropped, as are malformed
     * entries with fewer than 2 numbers (other than the break
     * marker itself, which is exactly the empty entry). A route
     * with no breaks decodes as one segment; no route decodes as
     * an empty list.
     */
    fun decodeSegments(json: String?): List<List<Pair<Double, Double>>> {
        val entries = rawEntries(json) ?: return emptyList()
        val segments = mutableListOf<List<Pair<Double, Double>>>()
        var current = mutableListOf<Pair<Double, Double>>()
        for (entry in entries) {
            when {
                entry.isEmpty() -> {
                    if (current.isNotEmpty()) segments += current
                    current = mutableListOf()
                }
                entry.size >= 2 -> current += entry[0] to entry[1]
                // A 1-number entry is malformed data, not a break:
                // skip it without cutting the segment.
            }
        }
        if (current.isNotEmpty()) segments += current
        return segments
    }

    /** All route points flattened across segments, in order.
     * Breaks are dropped — use [decodeSegments] wherever the line
     * itself is drawn or measured. */
    fun decodePoints(json: String?): List<Pair<Double, Double>> =
        decodeSegments(json).flatten()

    /**
     * Append a segment break, unless the route has no points yet
     * (nothing to cut — the first point after resume simply starts
     * the route) or already ends with a break (pause/resume twice
     * with no GPS point between must not stack markers). A
     * malformed route is returned unchanged rather than rewritten.
     */
    fun appendBreak(routeJson: String): String {
        val entries = rawEntries(routeJson) ?: return routeJson
        if (entries.none { it.size >= 2 }) return routeJson
        if (entries.lastOrNull()?.isEmpty() == true) return routeJson
        return Json.encodeToString(entries + listOf(emptyList<Double>()))
    }

    /**
     * Append one GPS point. Distance is measured only from the
     * previous entry when that entry is a point in the same
     * segment: after a break (or at the very start) the point
     * opens a new segment and adds no distance, so movement made
     * while manually paused is never credited. Existing entries —
     * breaks and altitudes included — are preserved verbatim. A
     * malformed stored route restarts from this point, matching
     * the old decode-or-empty behaviour.
     */
    fun appendPoint(
        routeJson: String,
        lat: Double,
        lng: Double,
        alt: Double? = null
    ): AppendResult {
        val entries = rawEntries(routeJson) ?: emptyList()
        val prev = entries.lastOrNull()?.takeIf { it.size >= 2 }
        val addedKm = if (prev != null) {
            haversineKm(prev[0], prev[1], lat, lng)
        } else {
            0.0
        }
        val point = if (alt != null) listOf(lat, lng, alt) else listOf(lat, lng)
        return AppendResult(Json.encodeToString(entries + listOf(point)), addedKm)
    }

    fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2) * sin(dLon / 2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }
}
