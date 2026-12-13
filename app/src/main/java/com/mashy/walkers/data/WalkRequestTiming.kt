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

    /**
     * Fallback message lifetime when the parent request has no
     * deleteAt (pre-BZ doc). firestore.rules
     * (validMessageDeleteAt) allows a message deleteAt equal to
     * the parent's, or in (request.time, request.time + 30d].
     * 29 days keeps the client inside the 30-day bound even if
     * the device clock runs ahead of server time.
     */
    const val MESSAGE_FALLBACK_DELETE_MS = 29L * 24 * 60 * 60 * 1000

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

    /**
     * deleteAt for a chat message under a walk request: exactly
     * the parent request's deleteAt when it has one (even if
     * already past — the rules allow the parent value as-is, and
     * TTL then cleans the message with its request), otherwise
     * now + [MESSAGE_FALLBACK_DELETE_MS] (inside the rules'
     * 30-day bound). Never absent: a message without deleteAt
     * would outlive its request forever (parent TTL does not
     * cascade into subcollections).
     */
    fun messageDeleteAtMs(parentDeleteAtMs: Long?, nowMs: Long): Long =
        parentDeleteAtMs ?: (nowMs + MESSAGE_FALLBACK_DELETE_MS)

    /** True when an OPEN request is past its expiry (or has none —
     * a pre-BZ request carries no expiresAt and must never be shown
     * as live or accepted). */
    fun isExpired(expiresAtMs: Long?, nowMs: Long): Boolean =
        expiresAtMs == null || expiresAtMs <= nowMs
}
