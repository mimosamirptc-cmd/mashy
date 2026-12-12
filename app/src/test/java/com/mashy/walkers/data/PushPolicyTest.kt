package com.mashy.walkers.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BP: push decisions — configured gate, topic naming, the Walk
 * Now receive filter, Buddy copy choice, clock-skew threshold and
 * the blank-name create block. Cells are the GeoHash parity
 * vectors (Dokki stq4yh, Haram stq4s3 — ~7 km apart).
 */
class PushPolicyTest {

    @Test
    fun pushDisabledUntilWorkerUrlSet() {
        assertFalse(PushPolicy.isPushConfigured(""))
        assertFalse(PushPolicy.isPushConfigured("   "))
        assertTrue(PushPolicy.isPushConfigured("https://mashy-push.example.workers.dev"))
        // Plaintext would leak the ID token every notify carries.
        assertFalse(PushPolicy.isPushConfigured("http://mashy-push.example.workers.dev"))
        // Worker deployed 2026-12-12 on Cloudflare free plan.
        assertEquals("https://mashy-push.mimosamirptc.workers.dev", com.mashy.walkers.BuildConfig.PUSH_WORKER_URL)
        assertTrue(PushPolicy.isPushConfigured())
    }

    @Test
    fun topicNameIsWnPlusGeohash5() {
        assertEquals("wn_stq4y", PushPolicy.topicForCell("stq4y"))
    }

    @Test
    fun walkNowShownOnlyWithinRange() {
        // Same cell: distance 0, inside every range.
        assertTrue(PushPolicy.shouldShowWalkNow("stq4yh", "stq4yh", 1))
        // Dokki -> Haram cells are ~7 km apart: outside 5 km.
        assertFalse(PushPolicy.shouldShowWalkNow("stq4s3", "stq4yh", 5))
        assertFalse(PushPolicy.shouldShowWalkNow("stq4s3", "stq4yh", 3))
        // Neighbouring cell centre within 3 km shows at range 3.
        val neighbour = GeoHash.neighbours("stq4yh").first()
        assertTrue(PushPolicy.shouldShowWalkNow(neighbour, "stq4yh", 3))
    }

    @Test
    fun walkNowDroppedWhenCellOrRangeUnknown() {
        assertFalse(PushPolicy.shouldShowWalkNow(null, "stq4yh", 3))
        assertFalse(PushPolicy.shouldShowWalkNow("", "stq4yh", 3))
        assertFalse(PushPolicy.shouldShowWalkNow("stq4yh", null, 3))
        assertFalse(PushPolicy.shouldShowWalkNow("stq4yh", "stq4yh", null))
        assertFalse(PushPolicy.shouldShowWalkNow("stq4yh", "stq4yh", 0))
        assertFalse(PushPolicy.shouldShowWalkNow("!!!!!!", "stq4yh", 3))
        assertFalse(PushPolicy.shouldShowWalkNow("stq4yh", "not-a-cell", 3))
    }

    @Test
    fun buddyPushCopyNeedsUrlAndOptIn() {
        val url = "https://mashy-push.example.workers.dev"
        assertTrue(PushPolicy.usePushBuddyCopy(url, optedIn = true))
        assertFalse(PushPolicy.usePushBuddyCopy(url, optedIn = false))
        assertFalse(PushPolicy.usePushBuddyCopy("", optedIn = true))
        assertFalse(PushPolicy.usePushBuddyCopy("", optedIn = false))
    }

    @Test
    fun clockSkewThresholdIsFiveMinutes() {
        val server = 1_700_000_000_000L
        assertFalse(PushPolicy.isClockSkewed(server, server))
        assertFalse(PushPolicy.isClockSkewed(server + 5 * 60 * 1000L, server))
        assertTrue(PushPolicy.isClockSkewed(server + 5 * 60 * 1000L + 1, server))
        assertTrue(PushPolicy.isClockSkewed(server - 6 * 60 * 1000L, server))
    }

    @Test
    fun blankProfileNameCannotCreate() {
        assertFalse(PushPolicy.canCreateWithName(null))
        assertFalse(PushPolicy.canCreateWithName(""))
        assertFalse(PushPolicy.canCreateWithName("   "))
        assertTrue(PushPolicy.canCreateWithName("محمود"))
        assertTrue(PushPolicy.canCreateWithName(" Mahmoud "))
    }

    @Test
    fun walkNowDroppedForSelfExpiredAndOutOfBandRange() {
        val now = 1_700_000_000_000L
        // Own request returning through my own topic subscription.
        assertFalse(
            PushPolicy.shouldShowWalkNow(
                "stq4yh", "stq4yh", 3,
                creatorUid = "me", myUid = "me",
                expiresAtMs = now + 60_000, nowMs = now
            )
        )
        // Someone else's, still live: shows.
        assertTrue(
            PushPolicy.shouldShowWalkNow(
                "stq4yh", "stq4yh", 3,
                creatorUid = "other", myUid = "me",
                expiresAtMs = now + 60_000, nowMs = now
            )
        )
        // Held by FCM past the request's expiry: dropped.
        assertFalse(
            PushPolicy.shouldShowWalkNow(
                "stq4yh", "stq4yh", 3,
                creatorUid = "other", myUid = "me",
                expiresAtMs = now - 1, nowMs = now
            )
        )
        // Range outside the offered 1..5 km never widens alerts.
        assertFalse(PushPolicy.shouldShowWalkNow("stq4s3", "stq4yh", 50))
        assertFalse(PushPolicy.shouldShowWalkNow("stq4yh", "stq4yh", -1))
        // Non-geohash6 cells are not Worker payloads.
        assertFalse(PushPolicy.shouldShowWalkNow("stq4y", "stq4yh", 3))
        assertFalse(PushPolicy.shouldShowWalkNow("stq4yh", "stq4yhz", 3))
    }

    @Test
    fun acceptAndMessagePushesOnlyForCurrentAccount() {
        assertTrue(PushPolicy.isForCurrentUser("me", "me"))
        assertFalse(PushPolicy.isForCurrentUser("previous-account", "me"))
        assertFalse(PushPolicy.isForCurrentUser("me", null))
        assertFalse(PushPolicy.isForCurrentUser(null, "me"))
        assertFalse(PushPolicy.isForCurrentUser("", ""))
    }
}
