package com.mashy.walkers.data

import com.mashy.walkers.data.FirestoreRepository.CloudWalkRequest
import org.junit.Assert.assertEquals
import org.junit.Test

class AcceptGuardPolicyTest {

    private val now = 1_800_000_000_000L
    private val min = 60_000L
    private val me = "me"

    private fun req(
        id: String,
        kind: RequestKind,
        status: RequestStatus,
        creator: String = "other",
        accepter: String = "",
        plannedAt: Long? = null,
        durationMin: Int = 45,
        expiresAt: Long? = now + 30 * min
    ) = CloudWalkRequest(
        id = id, creatorUid = creator, accepterUid = accepter,
        kind = kind.name, status = status.name,
        plannedAt = plannedAt, durationMin = durationMin,
        expiresAt = expiresAt
    )

    @Test
    fun acceptingNowWithOwnOpenNowNeedsConfirmation() {
        val incoming = req("in", RequestKind.NOW, RequestStatus.OPEN)
        val mine = req(
            "mine", RequestKind.NOW, RequestStatus.OPEN, creator = me
        )
        assertEquals(
            AcceptGuardPolicy.Decision.CONFIRM_CANCEL_OWN,
            AcceptGuardPolicy.decide(incoming, listOf(mine), me, now)
        )
    }

    @Test
    fun acceptingNowWhileAlreadyAcceptedIsBlocked() {
        val incoming = req("in", RequestKind.NOW, RequestStatus.OPEN)
        // I accepted someone else's walk already.
        val booked = req(
            "b", RequestKind.NOW, RequestStatus.ACCEPTED,
            creator = "other", accepter = me
        )
        assertEquals(
            AcceptGuardPolicy.Decision.ALREADY_BOOKED,
            AcceptGuardPolicy.decide(incoming, listOf(booked), me, now)
        )
        // Someone accepted MY walk already — same block.
        val bookedMine = req(
            "b2", RequestKind.NOW, RequestStatus.ACCEPTED,
            creator = me, accepter = "other"
        )
        assertEquals(
            AcceptGuardPolicy.Decision.ALREADY_BOOKED,
            AcceptGuardPolicy.decide(incoming, listOf(bookedMine), me, now)
        )
    }

    @Test
    fun plannedOverlapWithAcceptedPlannedIsBlocked() {
        val slot = now + 24 * 60 * min
        val incoming = req(
            "in", RequestKind.PLANNED, RequestStatus.OPEN,
            plannedAt = slot, expiresAt = slot + 75 * min
        )
        val booked = req(
            "b", RequestKind.PLANNED, RequestStatus.ACCEPTED,
            accepter = me, plannedAt = slot + 30 * min,
            expiresAt = slot + 105 * min
        )
        assertEquals(
            AcceptGuardPolicy.Decision.ALREADY_BOOKED,
            AcceptGuardPolicy.decide(incoming, listOf(booked), me, now)
        )
        val far = booked.copy(
            plannedAt = slot + 24 * 60 * min,
            expiresAt = slot + 24 * 60 * min + 75 * min
        )
        assertEquals(
            AcceptGuardPolicy.Decision.OK,
            AcceptGuardPolicy.decide(incoming, listOf(far), me, now)
        )
    }

    @Test
    fun plannedOverlapWithOwnOpenPlannedNeedsConfirmation() {
        val slot = now + 24 * 60 * min
        val incoming = req(
            "in", RequestKind.PLANNED, RequestStatus.OPEN,
            plannedAt = slot, expiresAt = slot + 75 * min
        )
        val mine = req(
            "mine", RequestKind.PLANNED, RequestStatus.OPEN,
            creator = me, plannedAt = slot + 15 * min,
            expiresAt = slot + 90 * min
        )
        assertEquals(
            AcceptGuardPolicy.Decision.CONFIRM_CANCEL_OWN,
            AcceptGuardPolicy.decide(incoming, listOf(mine), me, now)
        )
    }

    @Test
    fun staleAcceptedNowStopsBlockingAfterGrace() {
        val incoming = req("in", RequestKind.NOW, RequestStatus.OPEN)
        // Accepted Walk Now whose expiry passed long ago and whose
        // partner never finished/cancelled: must not block forever.
        val stale = req(
            "stale", RequestKind.NOW, RequestStatus.ACCEPTED,
            creator = "other", accepter = me,
            expiresAt = now - 24 * 60 * min
        ).copy(createdAt = now - 25 * 60 * min)
        assertEquals(
            AcceptGuardPolicy.Decision.OK,
            AcceptGuardPolicy.decide(incoming, listOf(stale), me, now)
        )
        // Inside expiry + grace it still blocks.
        val recent = stale.copy(
            expiresAt = now - 60 * min,
            createdAt = now - 90 * min
        )
        assertEquals(
            AcceptGuardPolicy.Decision.ALREADY_BOOKED,
            AcceptGuardPolicy.decide(incoming, listOf(recent), me, now)
        )
    }

    @Test
    fun expiredOwnOpenDoesNotBlock() {
        val incoming = req("in", RequestKind.NOW, RequestStatus.OPEN)
        val mine = req(
            "mine", RequestKind.NOW, RequestStatus.OPEN, creator = me,
            expiresAt = now - min
        )
        assertEquals(
            AcceptGuardPolicy.Decision.OK,
            AcceptGuardPolicy.decide(incoming, listOf(mine), me, now)
        )
    }
}
