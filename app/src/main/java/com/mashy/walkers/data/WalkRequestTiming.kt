package com.mashy.walkers.data

import java.time.LocalDateTime
import java.time.LocalTime

/**
 * BZ / QA #10: walk-request expiry arithmetic, pure and JVM-tested.
 *
 * - NOW expires 30 minutes after creation.
 * - PLANNED expires at plannedAt + duration + 30 minutes, where
 *   plannedAt is the chosen Cairo date/time slot.
 * - deleteAt (Firestore TTL) is expiresAt + 7 days.
 *
 * The rules enforce the same relations against server time, so this
 * object and `validRequestV2` in firestore.rules must agree exactly.
 */
object WalkRequestTiming {

    const val NOW_TTL_MS = 30L * 60 * 1000
    const val PLANNED_GRACE_MS = 30L * 60 * 1000
    const val DELETE_AFTER_MS = 7L * 24 * 60 * 60 * 1000

    /** Epoch ms of a Cairo yyyy-MM-dd + HH:mm slot, or null if junk. */
    fun plannedAtMs(date: String, time: String): Long? = try {
        val localDate = Dates.parse(date)
        val minutes = Dates.minutesOf(time)
        require(minutes in 0 until 24 * 60)
        LocalDateTime.of(localDate, LocalTime.of(minutes / 60, minutes % 60))
            .atZone(Dates.CAIRO)
            .toInstant()
            .toEpochMilli()
    } catch (_: Exception) {
        null
    }

    fun expiresAtMs(kind: String, createdAtMs: Long, plannedAtMs: Long?, durationMin: Int): Long =
        if (kind == RequestKind.PLANNED.name && plannedAtMs != null) {
            plannedAtMs + durationMin * 60_000L + PLANNED_GRACE_MS
        } else {
            createdAtMs + NOW_TTL_MS
        }

    fun deleteAtMs(expiresAtMs: Long): Long = expiresAtMs + DELETE_AFTER_MS

    /** True when an OPEN request is past its expiry (or has none —
     * a pre-BZ request carries no expiresAt and must never be shown
     * as live or accepted). */
    fun isExpired(expiresAtMs: Long?, nowMs: Long): Boolean =
        expiresAtMs == null || expiresAtMs <= nowMs
}
