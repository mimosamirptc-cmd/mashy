package com.mashy.walkers.ui

import com.mashy.walkers.data.FirestoreRepository.CloudProfile
import com.mashy.walkers.data.FirestoreRepository.ProfileStats
import com.mashy.walkers.ui.screens.companionTrustStats
import com.mashy.walkers.ui.screens.isValidTrustStats
import com.mashy.walkers.ui.widget.MashyWidgetProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * fx_trust chunk: pure logic only — companion trust stats selection
 * (real cloud ProfileStats, never invented) and the home widget's
 * progress + trailing-edge throttle rules.
 */
class FxTrustWidgetTest {

    private fun profile(
        uid: String,
        stats: ProfileStats?
    ) = CloudProfile(uid = uid, name = uid, stats = stats)

    private val real = ProfileStats(
        totalKm = 42, level = 3, bestStreak = 5, badges = 2
    )

    @Test
    fun trustStats_keepOnlyRealStatsOfOthers() {
        val map = companionTrustStats(
            profiles = listOf(
                profile("other", real),
                profile("pre-bz", null),
                profile("me", real),
                profile("blocked", real),
                profile("", real)
            ),
            myUid = "me",
            blockedIds = setOf("blocked")
        )
        assertEquals(mapOf("other" to real), map)
    }

    @Test
    fun trustStats_dropMalformedInsteadOfInventing() {
        val malformed = listOf(
            ProfileStats(totalKm = -1, level = 3, bestStreak = 0, badges = 0),
            ProfileStats(totalKm = 10, level = 0, bestStreak = 0, badges = 0),
            ProfileStats(totalKm = 10, level = 1, bestStreak = -1, badges = 0),
            ProfileStats(totalKm = 10, level = 1, bestStreak = 0, badges = -1)
        )
        malformed.forEach { assertFalse(isValidTrustStats(it)) }
        val map = companionTrustStats(
            malformed.mapIndexed { i, stats -> profile("u$i", stats) },
            myUid = "me",
            blockedIds = emptySet()
        )
        assertTrue(map.isEmpty())
    }

    @Test
    fun trustStats_newWalkerWithRealZerosIsShown() {
        // Level 1 / 0 km is a real published stat, not a placeholder:
        // it must survive (only absent/malformed stats are omitted).
        val fresh = ProfileStats(
            totalKm = 0, level = 1, bestStreak = 0, badges = 0
        )
        assertTrue(isValidTrustStats(fresh))
        assertEquals(
            mapOf("new" to fresh),
            companionTrustStats(
                listOf(profile("new", fresh)), "me", emptySet()
            )
        )
    }

    @Test
    fun widgetProgress_clampsAndHandlesNoGoal() {
        assertEquals(0, MashyWidgetProvider.progressPercent(0, 10_000))
        assertEquals(50, MashyWidgetProvider.progressPercent(5_000, 10_000))
        assertEquals(100, MashyWidgetProvider.progressPercent(15_000, 10_000))
        assertEquals(0, MashyWidgetProvider.progressPercent(5_000, 0))
        assertEquals(0, MashyWidgetProvider.progressPercent(-10, 10_000))
        assertEquals(0, MashyWidgetProvider.progressPercent(5_000, -1))
    }

    @Test
    fun widgetThrottle_trailingEdgeDelay() {
        val last = 1_000_000L
        // Never updated / window over: run now.
        assertEquals(0L, MashyWidgetProvider.refreshDelayMs(last, 0L))
        assertEquals(
            0L, MashyWidgetProvider.refreshDelayMs(last + 60_000L, last)
        )
        assertEquals(
            0L, MashyWidgetProvider.refreshDelayMs(last + 90_000L, last)
        )
        // Inside the window: wait exactly until it ends (trailing edge,
        // the refresh is scheduled, not dropped).
        assertEquals(
            60_000L, MashyWidgetProvider.refreshDelayMs(last, last)
        )
        assertEquals(
            1L, MashyWidgetProvider.refreshDelayMs(last + 59_999L, last)
        )
        // Clock moved backwards: never wait more than one window.
        assertEquals(
            60_000L,
            MashyWidgetProvider.refreshDelayMs(last - 600_000L, last)
        )
    }
}
