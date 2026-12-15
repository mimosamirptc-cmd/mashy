package com.mashy.walkers.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class LeaderboardPolicyTest {
    @Test
    fun totalsUseCairoCalendarPeriods() {
        // 2026-12-15 is a Tuesday; week starts Saturday 2026-12-12.
        val today = LocalDate.of(2026, 12, 15)
        val totals = LeaderboardPolicy.totals(
            today,
            mapOf(
                "2026-12-01" to 1000,
                "2026-12-11" to 2000,
                "2026-12-12" to 3000,
                "2026-12-15" to 4000,
                "2026-11-30" to 9000
            )
        )
        assertEquals("2026-12-15", totals.dayKey)
        assertEquals(4000, totals.dailySteps)
        assertEquals("2026-12-12", totals.weekKey)
        assertEquals(7000, totals.weeklySteps)
        assertEquals("2026-12", totals.monthKey)
        assertEquals(10000, totals.monthlySteps)
    }

    @Test
    fun totalsCapAbsurdValuesAndIgnoreNegatives() {
        val today = LocalDate.of(2026, 12, 15)
        val totals = LeaderboardPolicy.totals(
            today,
            mapOf("2026-12-15" to 999_999, "2026-12-14" to -50)
        )
        assertEquals(LeaderboardPolicy.MAX_DAILY_STEPS, totals.dailySteps)
        assertEquals(999_999, totals.weeklySteps)
    }
}
