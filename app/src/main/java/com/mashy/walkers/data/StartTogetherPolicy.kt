package com.mashy.walkers.data

/**
 * When "Start walking together" makes sense (pure, JVM-tested).
 *
 * - A PLANNED walk cannot start before its window opens
 *   (30 minutes before the slot — the same window live location
 *   uses), so a walk planned for tomorrow cannot start today.
 * - It also cannot start after the window closes
 *   (plannedAt + duration + 30 min grace = request expiry).
 * - On the meetup surface, a known live distance over
 *   [MAX_START_DISTANCE_M] means they have not met yet — starting
 *   "together" kilometres apart is illogical. Unknown distance
 *   (not sharing) does not block: they may be standing together
 *   without sharing location.
 */
object StartTogetherPolicy {

    const val MAX_START_DISTANCE_M = 500.0
    const val EARLY_WINDOW_MS = 30L * 60L * 1000L
    const val LATE_GRACE_MS = 30L * 60L * 1000L

    enum class Gate { OK, TOO_EARLY, TOO_LATE, TOO_FAR }

    fun gate(
        kind: String,
        plannedAtMs: Long?,
        durationMin: Int,
        nowMs: Long,
        knownDistanceM: Double? = null
    ): Gate {
        if (kind == RequestKind.PLANNED.name) {
            val plannedAt = plannedAtMs ?: return Gate.TOO_EARLY
            if (nowMs < plannedAt - EARLY_WINDOW_MS) return Gate.TOO_EARLY
            val closesAt = plannedAt +
                durationMin.coerceAtLeast(0) * 60_000L + LATE_GRACE_MS
            if (nowMs > closesAt) return Gate.TOO_LATE
        }
        if (knownDistanceM != null && knownDistanceM.isFinite() &&
            knownDistanceM > MAX_START_DISTANCE_M
        ) {
            return Gate.TOO_FAR
        }
        return Gate.OK
    }
}
