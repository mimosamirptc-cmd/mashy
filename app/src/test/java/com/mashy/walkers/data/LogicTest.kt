package com.mashy.walkers.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class StreakTest {

    private fun day(date: String, met: Boolean) =
        LocalDate.parse(date) to met

    @Test
    fun `perfect 30 days gives streak 30`() {
        val days = (1..30).map { day("2026-11-%02d".format(it), true) }
        val r = Streak.simulate(days, 1)
        assertEquals(30, r.currentStreak)
        assertEquals(30, r.longestStreak)
    }

    @Test
    fun `one missed day per month is covered by the monthly freeze`() {
        // 120 days Aug-Nov 2026, missed the 15th of each month.
        val days = mutableListOf<Pair<LocalDate, Boolean>>()
        var d = LocalDate.of(2026, 8, 1)
        val end = LocalDate.of(2026, 11, 28)
        while (!d.isAfter(end)) {
            days += d to (d.dayOfMonth != 15)
            d = d.plusDays(1)
        }
        val r = Streak.simulate(days, 1)
        // 120 calendar days, 4 freeze-covered misses: only the 116
        // goal-met days count towards the streak length.
        assertEquals(116, r.currentStreak)
        assertEquals(116, r.longestStreak)
        assertEquals(1, r.freezesLeft) // start 1 + 4 grants - 4 consumed
    }

    @Test
    fun `missed day with no freeze breaks the streak`() {
        // One freeze is granted for November (see the monthly grant in simulate),
        // so the first missed day is covered by it; the second missed day
        // finds no freeze left and breaks the streak.
        val days = (1..10).map { day("2026-11-%02d".format(it), it != 5 && it != 8) }
        val r = Streak.simulate(days, 0)
        // Days 1-4 met (streak 4), day 5 freeze-covered (survives,
        // still 4), days 6-7 met (streak 6), day 8 missed with no
        // freeze -> break, days 9-10 streak 2.
        assertEquals(2, r.currentStreak)
        assertEquals(6, r.longestStreak)
    }

    @Test
    fun `freeze-covered missed days do not add to streak length`() {
        // Mahmoud 2026-12-17: Mon goal met, Tue/Wed missed (both
        // freeze-covered), Thu still in progress -> 1-day streak,
        // not 3. Starting 1 + December grant = 2 freezes, both spent.
        val rows = listOf(
            DailyStepEntity(date = "2026-12-14", steps = 9000, goal = 8000),
            DailyStepEntity(date = "2026-12-15", steps = 1000, goal = 8000),
            DailyStepEntity(date = "2026-12-16", steps = 1000, goal = 8000),
            DailyStepEntity(date = "2026-12-17", steps = 500, goal = 8000)
        )
        val r = Streak.fromDailySteps(
            rows, startingFreezes = 1, today = LocalDate.of(2026, 12, 17)
        )
        assertEquals(1, r.currentStreak)
        assertEquals(1, r.longestStreak)
        assertEquals(0, r.freezesLeft)
        // Meeting Thu then adds exactly one day.
        val met = Streak.fromDailySteps(
            rows.dropLast(1) + rows.last().copy(steps = 9000),
            startingFreezes = 1, today = LocalDate.of(2026, 12, 17)
        )
        assertEquals(2, met.currentStreak)
    }

    @Test
    fun `missed days before any streak do not consume freezes`() {
        val days = listOf(day("2026-11-01", false), day("2026-11-02", true), day("2026-11-03", true))
        val r = Streak.simulate(days, 1)
        assertEquals(2, r.currentStreak)
        assertEquals(2, r.freezesLeft)
    }
}

class LevelsTest {

    @Test
    fun `levels grow endlessly past level 50`() {
        // 5,220 km = 522,000 XP = displayed level 51 (Legend +1).
        val l = Levels.levelFor(5_220.0)
        assertEquals("Legend +1", l.name)
        val next = Levels.nextLevelFor(5_220.0)
        assertEquals(5_460.0, next.thresholdKm, 0.001)
    }

    @Test
    fun `badges generate endlessly past fixed tiers`() {
        val badges = Levels.badgesFor(totalKm = 40_000.0, bestStreakDays = 1600, currentStreakDays = 1600, totalWalks = 800)
        val ids = badges.map { it.id }
        assertTrue(ids.contains("km-37500"))
        assertTrue(ids.contains("streak-1500"))
        assertTrue(ids.contains("walks-750"))
    }

    @Test
    fun `2277 km is expert tier on the 50-level ladder`() {
        // 227,700 XP: >= 219,000 (level 34) and < 233,000 (level 35),
        // so displayed level 34 = Expert 4.
        assertEquals("Expert 4", Levels.levelFor(2_277.0).name)
    }
}

class ConstantsTest {

    @Test
    fun `single source of truth factors`() {
        assertEquals(0.7, Constants.kmForSteps(900), 0.05)
        assertEquals(0.00078, Constants.KM_PER_STEP, 0.0)
        assertEquals(0.044, Constants.KCAL_PER_STEP_AT_70KG, 0.0)
        // R48: 824 steps -> 36.256 kcal (flat 0.044 kcal/step for
        // everyone; weightKg is ignored by design — see Constants.kt).
        assertEquals(36.256, Constants.kcalForSteps(824, 75), 0.001)
        assertEquals(8000, Constants.GOAL_PRESETS[1])
    }

    @Test
    fun `millis until next Cairo midnight`() {
        val before = java.time.ZonedDateTime.of(2026, 12, 15, 23, 57, 0, 0, Dates.CAIRO)
            .toInstant().toEpochMilli()
        assertEquals(3 * 60 * 1000L, Dates.millisUntilNextMidnight(before))
        val after = java.time.ZonedDateTime.of(2026, 12, 16, 1, 55, 0, 0, Dates.CAIRO)
            .toInstant().toEpochMilli()
        assertEquals((22 * 60 + 5) * 60 * 1000L, Dates.millisUntilNextMidnight(after))
    }

    @Test
    fun `week starts on Saturday`() {
        // 2026-11-28 is a Saturday
        val sat = LocalDate.of(2026, 11, 28)
        assertEquals(sat, Dates.weekStart(sat))
        assertEquals(sat, Dates.weekStart(LocalDate.of(2026, 11, 30)))
    }
}
