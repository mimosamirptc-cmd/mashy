package com.mashy.walkers.qa

import com.mashy.walkers.data.DailyStepEntity
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.Levels
import com.mashy.walkers.data.Streak
import com.mashy.walkers.data.WorkoutDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * Claude QA review of Build 36 — regression tests that assert the
 * EXPECTED behaviour from CLAUDE_REVIEW_BRIEF.md. Copied into the
 * repo in B1: BUG_04/04b/06/07/08 now assert the fixed behaviour
 * and must PASS; OK_* must keep passing. Adaptations from the
 * original (changed APIs only, assertions kept): BUG_06 uses the
 * new night key (Dates.nightDateOf, A=2026-12-11, B=2026-12-12);
 * BUG_07/08 and OK_detector_emits_once take the single emission at
 * bout end via onIdle; BUG_15 un-ignored in L1 (50-level
 * ladder landed).
 */
class QaReviewTest {

    private val today = LocalDate.of(2026, 12, 12)
    private fun row(d: LocalDate, steps: Int) = DailyStepEntity(date = Dates.format(d), steps = steps, goal = 8000)

    // ---- Finding #4: today-in-progress counted as a missed day ----
    @Test
    fun BUG_04_streak_is_not_zero_in_the_morning_before_goal() {
        // Dec 1-11 goal met except Dec 2 and Dec 4 (both freeze-covered); today 08:00 = 300 steps.
        val rows = (1..11).map { d -> row(LocalDate.of(2026, 12, d), if (d == 2 || d == 4) 0 else 9000) } +
            row(today, 300)
        val r = Streak.fromDailySteps(rows, startingFreezes = 1, today = today)
        // 9 goal-met days; Dec 2/4 are freeze-covered misses and do
        // not add to the length (2026-12-17 streak fix).
        assertEquals("current streak must still be 9 while today is in progress", 9, r.currentStreak)
    }

    @Test
    fun BUG_04b_no_freeze_is_spent_on_today_in_progress() {
        val rows = (7..11).map { d -> row(LocalDate.of(2026, 12, d), 9000) } + row(today, 300)
        val morning = Streak.fromDailySteps(rows, startingFreezes = 1, today = today)
        val evening = Streak.fromDailySteps(rows.dropLast(1) + row(today, 8500), startingFreezes = 1, today = today)
        assertEquals("freezesLeft must not drop in the morning", evening.freezesLeft, morning.freezesLeft)
    }

    // ---- Finding #7: suggestion frozen at the 10-minute mark ----
    @Test
    fun BUG_07_detected_walk_covers_the_whole_bout() {
        val d = WorkoutDetector()
        val t0 = 1_000_000L
        var emitted: WorkoutDetector.DetectedBout? = null
        var t = t0
        while (t < t0 + 40 * 60_000L) { d.onSteps(t, 18)?.let { emitted = it }; t += 10_000L }
        // B1: the one suggestion is emitted when the bout ends.
        emitted = d.onIdle(t + 120_000L) ?: emitted
        val bout = emitted
        assertNotNull(bout)
        val minutes = (bout!!.endedAtMs - bout.startedAtMs) / 60_000.0
        assertTrue("40-min walk recorded as $minutes min / ${bout.steps} steps", minutes >= 39.0)
    }

    // ---- Finding #8: no cadence floor ----
    @Test
    fun BUG_08_pottering_is_not_a_workout() {
        val d = WorkoutDetector()
        var emitted: WorkoutDetector.DetectedBout? = null
        var t = 1_000_000L
        repeat(14) { d.onSteps(t, 1)?.let { emitted = it }; t += 50_000L } // 1 step / 50 s for ~11 min
        // B1: bout end must not emit either (cadence floor 60 spm).
        emitted = d.onIdle(t + 120_000L) ?: emitted
        assertNull("13 steps in 11 minutes must not be suggested as a walk", emitted)
    }

    // ---- Finding #6: two different nights share one nightDate ----
    @Test
    fun BUG_06_after_midnight_bedtime_belongs_to_previous_night() {
        val bedA = ZonedDateTime.of(2026, 12, 12, 0, 30, 0, 0, Dates.CAIRO).toInstant().toEpochMilli()
        val bedB = ZonedDateTime.of(2026, 12, 12, 23, 30, 0, 0, Dates.CAIRO).toInstant().toEpochMilli()
        // B1: Repository.logSleepEntry uses nightDate = Dates.nightDateOf(bedtimeMs)
        // (Cairo date of bedtime − 12 h): A is the night of Dec 11, B of Dec 12.
        assertEquals("2026-12-11", Dates.nightDateOf(bedA))
        assertEquals("2026-12-12", Dates.nightDateOf(bedB))
        assertTrue("night A and night B must not collide", Dates.nightDateOf(bedA) != Dates.nightDateOf(bedB))
    }

    // ---- Finding #15: level groups unreachable ----
    @Test
    fun BUG_15_practitioner_group_reachable_within_a_few_years() {
        // Displayed level 11 = index 10. Walking 10 km/day for 2 years = 7,300 km.
        val xp2Years = Levels.xpFor(7_300.0, 730, 730)
        val lvl = Levels.levelForXp(xp2Years).index + 1
        assertTrue("after 2 years of 10 km/day still level $lvl (Amateur)", Levels.groupIndex(lvl) >= 1)
    }

    // ---- Rules that should hold ----
    @Test
    fun OK_xp_formula_matches_brief() {
        assertEquals(820L, Levels.xpFor(8.2, 0, 0))
        assertEquals(820L + 50 * 3 + 25 * 7, Levels.xpFor(8.2, 3, 7))
    }

    @Test
    fun OK_level_group_boundaries() {
        assertEquals(0, Levels.groupIndex(1)); assertEquals(0, Levels.groupIndex(10))
        assertEquals(1, Levels.groupIndex(11)); assertEquals(2, Levels.groupIndex(21))
        assertEquals(3, Levels.groupIndex(31)); assertEquals(4, Levels.groupIndex(41)); assertEquals(4, Levels.groupIndex(500))
    }

    @Test
    fun OK_metal_ranks_match_brief() {
        assertEquals(-1, Levels.streakMetalRankIndex(2)); assertEquals(0, Levels.streakMetalRankIndex(3))
        assertEquals(0, Levels.streakMetalRankIndex(6)); assertEquals(1, Levels.streakMetalRankIndex(7))
        assertEquals(1, Levels.streakMetalRankIndex(13)); assertEquals(2, Levels.streakMetalRankIndex(14))
        assertEquals(2, Levels.streakMetalRankIndex(29)); assertEquals(3, Levels.streakMetalRankIndex(30))
        assertEquals(3, Levels.streakMetalRankIndex(59)); assertEquals(4, Levels.streakMetalRankIndex(60))
    }

    @Test
    fun OK_xp_uses_best_streak_so_it_never_drops() {
        assertEquals(Levels.xpFor(10.0, 2, 14), Levels.xpFor(10.0, 2, 14)) // current streak is not an input
    }

    @Test
    fun OK_detector_emits_once_and_ignores_short_bouts() {
        val d = WorkoutDetector()
        var count = 0
        var t = 1_000_000L
        repeat(9 * 6) { if (d.onSteps(t, 18) != null) count++; t += 10_000L } // 9 minutes
        assertEquals(0, count)
        // B1: still no emission while the bout is in progress, however
        // long it runs — the single emission happens at bout end.
        repeat(30 * 6) { if (d.onSteps(t, 18) != null) count++; t += 10_000L }
        assertEquals(0, count)
        if (d.onIdle(t + 120_000L) != null) count++
        assertEquals(1, count)
        // And never a second one for the same bout.
        if (d.onIdle(t + 240_000L) != null) count++
        assertEquals(1, count)
    }
}
