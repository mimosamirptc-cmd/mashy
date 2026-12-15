package com.mashy.walkers.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Direct inbox unread state + consented live-location decisions:
 * sharing window, freshness/accuracy gates, and the <=100 m
 * “Did you find them?” anti-spam rules.
 */
class LiveLocationPolicyTest {

    @Test
    fun directUnreadOnlyForOtherSenderNewerThanMyRead() {
        assertTrue(DirectChatPolicy.isUnread("me", "other", 200L, 100L))
        assertTrue(DirectChatPolicy.isUnread("me", "other", 200L, null))
        assertFalse(DirectChatPolicy.isUnread("me", "me", 200L, 100L))
        assertFalse(DirectChatPolicy.isUnread("me", "other", 100L, 100L))
        assertFalse(DirectChatPolicy.isUnread("me", null, 200L, null))
        assertFalse(DirectChatPolicy.isUnread("me", "other", null, null))
    }

    @Test
    fun distanceIsRealHaversine() {
        // ~111 m per 0.001 degree latitude.
        val d = LiveLocationPolicy.distanceMeters(
            30.0, 31.0, 30.001, 31.0
        )
        assertEquals(111.2, d, 1.0)
        assertEquals(
            0.0,
            LiveLocationPolicy.distanceMeters(30.0, 31.0, 30.0, 31.0),
            0.001
        )
    }

    @Test
    fun sharingWindowAcceptedOnlyAndPlannedBounded() {
        val plannedAt = 10_000_000_000L
        assertTrue(
            LiveLocationPolicy.isSharingWindowOpen(
                "ACCEPTED", "NOW", null, 45, plannedAt
            )
        )
        assertFalse(
            LiveLocationPolicy.isSharingWindowOpen(
                "OPEN", "NOW", null, 45, plannedAt
            )
        )
        assertFalse(
            LiveLocationPolicy.isSharingWindowOpen(
                "COMPLETED", "NOW", null, 45, plannedAt
            )
        )
        // Planned: closed a day early, open 30 min before, closed
        // after duration + 2 h.
        assertFalse(
            LiveLocationPolicy.isSharingWindowOpen(
                "ACCEPTED", "PLANNED", plannedAt, 45,
                plannedAt - 24L * 60 * 60 * 1000
            )
        )
        assertTrue(
            LiveLocationPolicy.isSharingWindowOpen(
                "ACCEPTED", "PLANNED", plannedAt, 45,
                plannedAt - 30L * 60 * 1000
            )
        )
        assertFalse(
            LiveLocationPolicy.isSharingWindowOpen(
                "ACCEPTED", "PLANNED", plannedAt, 45,
                plannedAt + (45L + 121L) * 60 * 1000
            )
        )
    }

    @Test
    fun freshnessAndPublishAccuracyGates() {
        val now = 1_000_000L
        assertTrue(
            LiveLocationPolicy.isFresh(now - 30_000, now + 60_000, now)
        )
        assertFalse(
            LiveLocationPolicy.isFresh(now - 61_000, now + 60_000, now)
        )
        assertFalse(
            LiveLocationPolicy.isFresh(now - 1_000, now - 1, now)
        )
        assertTrue(LiveLocationPolicy.canPublish(50.0, 10_000))
        assertFalse(LiveLocationPolicy.canPublish(101.0, 10_000))
        assertFalse(LiveLocationPolicy.canPublish(50.0, 31_000))
        assertFalse(
            LiveLocationPolicy.canPublish(Double.NaN, 10_000)
        )
    }

    private fun near(
        state: LiveLocationPolicy.ProximityState,
        nowMs: Long,
        distanceM: Double = 80.0,
        ownAcc: Double? = 20.0,
        partnerAcc: Double? = 20.0,
        ownAge: Long? = 5_000,
        partnerAge: Long? = 5_000
    ) = LiveLocationPolicy.evaluateProximity(
        state, distanceM, ownAcc, partnerAcc, ownAge, partnerAge, nowMs
    )

    @Test
    fun promptNeedsTwoAccurateFreshSamplesFourSecondsApart() {
        val t0 = 1_000_000L
        val first = near(LiveLocationPolicy.ProximityState(), t0)
        assertFalse(first.showPrompt)
        // Too soon: same GPS moment must not count twice.
        val tooSoon = near(first.state, t0 + 2_000)
        assertFalse(tooSoon.showPrompt)
        val second = near(tooSoon.state, t0 + 5_000)
        assertTrue(second.showPrompt)
        // Cooldown starts on show: immediate re-evaluation is quiet.
        val again = near(second.state, t0 + 10_000)
        assertFalse(again.showPrompt)
    }

    @Test
    fun poorAccuracyOrStaleFixNeverPrompts() {
        val t0 = 1_000_000L
        var state = LiveLocationPolicy.ProximityState()
        repeat(3) { i ->
            val r = near(state, t0 + i * 5_000L, ownAcc = 160.0)
            assertFalse(r.showPrompt)
            state = r.state
        }
        // Combined accuracy too poor even if each is under 50.
        state = LiveLocationPolicy.ProximityState()
        repeat(3) { i ->
            val r = near(
                state, t0 + i * 5_000L,
                ownAcc = 120.0, partnerAcc = 120.0
            )
            assertFalse(r.showPrompt)
            state = r.state
        }
        // Stale partner fix.
        state = LiveLocationPolicy.ProximityState()
        repeat(3) { i ->
            val r = near(state, t0 + i * 5_000L, partnerAge = 45_000)
            assertFalse(r.showPrompt)
            state = r.state
        }
        // Beyond 100 m never prompts.
        state = LiveLocationPolicy.ProximityState()
        repeat(3) { i ->
            val r = near(state, t0 + i * 5_000L, distanceM = 180.0)
            assertFalse(r.showPrompt)
            state = r.state
        }
    }

    @Test
    fun screenshotCase31mCombined125Prompts() {
        val t0 = 1_000_000L
        val first = near(LiveLocationPolicy.ProximityState(), t0,
            distanceM = 31.0, ownAcc = 65.0, partnerAcc = 60.0)
        assertFalse(first.showPrompt)
        assertTrue(near(first.state, t0 + 5_000,
            distanceM = 31.0, ownAcc = 65.0, partnerAcc = 60.0).showPrompt)
    }

    @Test
    fun noRequiresCooldownAndRearmBeyond150m() {
        val t0 = 1_000_000L
        var state = LiveLocationPolicy.onPromptNo(
            LiveLocationPolicy.ProximityState(), t0
        )
        // Still near after cooldown: needs rearm, no prompt.
        val afterCooldown = t0 +
            LiveLocationPolicy.PROMPT_COOLDOWN_MS + 10_000
        var r = near(state, afterCooldown)
        assertFalse(r.showPrompt)
        r = near(r.state, afterCooldown + 5_000)
        assertFalse(r.showPrompt)
        // Move beyond 150 m re-arms; returning near prompts again
        // after two fresh samples.
        r = near(r.state, afterCooldown + 10_000, distanceM = 200.0)
        assertFalse(r.showPrompt)
        r = near(r.state, afterCooldown + 15_000)
        assertFalse(r.showPrompt)
        r = near(r.state, afterCooldown + 20_000)
        assertTrue(r.showPrompt)
    }

    @Test
    fun yesAndDismissSuppressPrompt() {
        val t0 = 1_000_000L
        val answered = LiveLocationPolicy.onPromptYes(
            LiveLocationPolicy.ProximityState()
        )
        assertFalse(near(answered, t0).showPrompt)
        assertFalse(near(answered, t0 + 5_000).showPrompt)

        val snoozed = LiveLocationPolicy.onPromptDismissed(
            LiveLocationPolicy.ProximityState(), t0
        )
        assertFalse(near(snoozed, t0 + 60_000).showPrompt)
        assertFalse(near(snoozed, t0 + 65_000).showPrompt)
    }
}
