package com.mashy.walkers.ui.screens

import com.mashy.walkers.data.GeoHash
import com.mashy.walkers.data.RequestStatus
import com.mashy.walkers.data.WalkRequestTiming
import com.mashy.walkers.ui.formatPace
import com.mashy.walkers.ui.toArabicDigits

/**
 * R3a pure mapping helpers for Live walk + Walk Now — no
 * Android, no Compose, unit-tested in WalkMappingTest.
 * Screens stay stateless Content + thin wrapper, like R4.
 */

/** What the Walk Now overlay card shows. */
enum class WalkNowCardState {
    SEARCHING, NO_ONE_YET, ACCEPTED, EXPIRED,
    CANCELLED, COMPLETED, GONE
}

/**
 * Walk-request status → card state. An OPEN request past its
 * expiry reads EXPIRED even while the server status is still
 * OPEN (the flip is cleanup). [searchTimedOut] only splits
 * OPEN into searching vs nobody-yet; the request stays OPEN.
 */
fun walkNowCardState(
    status: String,
    expiresAtMs: Long?,
    nowMs: Long,
    searchTimedOut: Boolean = false
): WalkNowCardState = when (status) {
    RequestStatus.OPEN.name -> when {
        WalkRequestTiming.isExpired(expiresAtMs, nowMs) ->
            WalkNowCardState.EXPIRED
        searchTimedOut -> WalkNowCardState.NO_ONE_YET
        else -> WalkNowCardState.SEARCHING
    }
    RequestStatus.ACCEPTED.name -> WalkNowCardState.ACCEPTED
    RequestStatus.CANCELLED.name -> WalkNowCardState.CANCELLED
    RequestStatus.EXPIRED.name -> WalkNowCardState.EXPIRED
    RequestStatus.COMPLETED.name -> WalkNowCardState.COMPLETED
    else -> WalkNowCardState.GONE
}

/**
 * Approximate distance between two geohash6 cells (centre to
 * centre, BZ) — the only distance Walk Now may show. Null
 * when either cell is missing/invalid: never invent one.
 */
fun approxDistanceKmOrNull(
    myGeohash6: String?,
    requestGeohash6: String?
): Double? {
    if (myGeohash6.isNullOrBlank() || requestGeohash6.isNullOrBlank()) {
        return null
    }
    if (myGeohash6.length != 6 || requestGeohash6.length != 6) return null
    if (!GeoHash.isValid(myGeohash6) || !GeoHash.isValid(requestGeohash6)) {
        return null
    }
    return GeoHash.approxDistanceKm(myGeohash6, requestGeohash6)
}

/**
 * Approximate distance value text, localized digits, always
 * one decimal: BZ2 distances are 0.5 multiples, so "١٫٥" /
 * "٠٫٥" — never "0.50" (formatKm's sub-km two decimals).
 */
fun formatApproxDistanceKm(km: Double, arabic: Boolean): String {
    val text = "%.1f".format(
        java.util.Locale.US, km.coerceAtLeast(0.0)
    )
    return if (arabic) {
        toArabicDigits(text.replace('.', '٫'))
    } else {
        text
    }
}

/**
 * Pace in minutes per km, or null until the walk has covered
 * enough ground for the number to mean anything (a pace from
 * 10 metres is noise, not data).
 */
fun paceMinPerKm(elapsedSec: Long, distanceKm: Double): Double? {
    if (elapsedSec <= 0L || distanceKm < 0.05) return null
    return (elapsedSec / 60.0) / distanceKm
}

/** Pace label value "6:30" (unit rendered separately), or null. */
fun formatPaceLabel(
    elapsedSec: Long,
    distanceKm: Double,
    arabic: Boolean
): String? = paceMinPerKm(elapsedSec, distanceKm)?.let {
    formatPace(it, arabic)
}

/**
 * SOS long-press: 2 s hold with a visible progress ring.
 * Pure threshold/progress so the rule is unit-tested; the
 * button feeds held time in and triggers exactly once.
 */
object SosLongPress {
    const val THRESHOLD_MS = 2_000L

    /**
     * FINAL-3 (FIX-M51 #5): held time is measured on the clock
     * (SystemClock.uptimeMillis at press start vs now), never by
     * counting delay-loop iterations — on a slow/janky device each
     * iteration takes far longer than its nominal delay, which
     * stretched a 2 s hold past 15 s on the emulator. A clock
     * reading before the start (never expected for uptime) clamps
     * to 0 instead of going negative.
     */
    fun heldMs(startUptimeMs: Long, nowUptimeMs: Long): Long =
        (nowUptimeMs - startUptimeMs).coerceAtLeast(0L)

    fun progress(heldMs: Long): Float =
        (heldMs.toFloat() / THRESHOLD_MS).coerceIn(0f, 1f)

    fun shouldTrigger(heldMs: Long, alreadyTriggered: Boolean): Boolean =
        !alreadyTriggered && heldMs >= THRESHOLD_MS
}
