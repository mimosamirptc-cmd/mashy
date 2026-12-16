package com.mashy.walkers.data

import com.mashy.walkers.data.FirestoreRepository.CloudWalkRequest

/**
 * Double-booking guard for accepting a walk (pure, JVM-tested).
 *
 * - Accepting while I already have an ACCEPTED walk that is
 *   still live (NOW accepted, or a PLANNED walk overlapping the
 *   incoming one) is blocked with an explanation — one person,
 *   one walk at a time, in both directions (walks I created and
 *   walks I accepted both count).
 * - Accepting a Walk Now while my own Walk Now request is still
 *   OPEN cancels mine (existing behaviour) — but that must be
 *   confirmed first, never silent.
 * - Accepting a PLANNED walk that overlaps my own still-OPEN
 *   planned request is likewise a confirmation (mine would
 *   double-book me if someone accepts it), not a silent pass.
 */
object AcceptGuardPolicy {

    enum class Decision { OK, CONFIRM_CANCEL_OWN, ALREADY_BOOKED }

    private fun interval(req: CloudWalkRequest): LongRange? {
        val start = req.plannedAt ?: return null
        val end = start + req.durationMin.coerceAtLeast(0) * 60_000L
        return start..end
    }

    private fun overlaps(a: CloudWalkRequest, b: CloudWalkRequest): Boolean {
        val ia = interval(a) ?: return false
        val ib = interval(b) ?: return false
        return ia.first < ib.last && ib.first < ia.last
    }

    /** A NOW walk is live until it expires/completes; an ACCEPTED
     * NOW walk has no meaningful expiry for booking purposes
     * (the walk may run past discovery expiry), so it counts
     * until it leaves ACCEPTED. A PLANNED accepted walk counts
     * only while its window is still ahead/running. */
    private fun acceptedStillCounts(
        mine: CloudWalkRequest,
        incoming: CloudWalkRequest,
        nowMs: Long
    ): Boolean {
        if (mine.status != RequestStatus.ACCEPTED.name) return false
        return when {
            incoming.kind == RequestKind.NOW.name ->
                // Any live accepted walk blocks a second "now".
                mine.kind == RequestKind.NOW.name ||
                    (mine.plannedAt != null &&
                        nowMs >= mine.plannedAt -
                        StartTogetherPolicy.EARLY_WINDOW_MS &&
                        nowMs <= mine.plannedAt +
                        mine.durationMin.coerceAtLeast(0) * 60_000L +
                        StartTogetherPolicy.LATE_GRACE_MS)
            else -> mine.kind == RequestKind.PLANNED.name &&
                overlaps(mine, incoming)
        }
    }

    /** My own still-OPEN requests that accepting [incoming]
     * would cancel (confirmed by the user first). */
    fun ownOpenConflicts(
        incoming: CloudWalkRequest,
        myRequests: List<CloudWalkRequest>,
        myUid: String,
        nowMs: Long
    ): List<CloudWalkRequest> = myRequests.filter { mine ->
        mine.id != incoming.id &&
            mine.creatorUid == myUid &&
            mine.status == RequestStatus.OPEN.name &&
            !WalkRequestTiming.isExpired(mine.expiresAt, nowMs) &&
            when {
                incoming.kind == RequestKind.NOW.name ->
                    mine.kind == RequestKind.NOW.name
                else -> mine.kind == RequestKind.PLANNED.name &&
                    overlaps(mine, incoming)
            }
    }

    fun decide(
        incoming: CloudWalkRequest,
        myRequests: List<CloudWalkRequest>,
        myUid: String,
        nowMs: Long
    ): Decision {
        val others = myRequests.filter { it.id != incoming.id }
        if (others.any { acceptedStillCounts(it, incoming, nowMs) }) {
            return Decision.ALREADY_BOOKED
        }
        return if (ownOpenConflicts(incoming, myRequests, myUid, nowMs)
                .isNotEmpty()
        ) Decision.CONFIRM_CANCEL_OWN else Decision.OK
    }
}
