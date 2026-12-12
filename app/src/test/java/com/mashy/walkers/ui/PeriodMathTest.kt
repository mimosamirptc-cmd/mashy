package com.mashy.walkers.ui

import com.mashy.walkers.data.DailyStepEntity
import com.mashy.walkers.ui.screens.DaySource
import com.mashy.walkers.ui.screens.PeriodKind
import com.mashy.walkers.ui.screens.PeriodMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * R4a period mapping tests: goal days, gaps vs real zero,
 * Cairo calendar boundaries (Saturday week, month/year
 * edges, leap February), year month bars, shift clamps.
 * All dates are Cairo yyyy-MM-dd by construction.
 */
class PeriodMathTest {

    private val today = LocalDate.of(2026, 12, 12) // Saturday

    private fun row(
        date: String, steps: Int, goal: Int = 10000,
        background: Int = 0, live: Int = 0,
        health: Int = 0, manual: Int = 0
    ) = DailyStepEntity(
        date = date, steps = steps, goal = goal,
        liveWalkSteps = live, healthSteps = health,
        manualSteps = manual, backgroundSteps = background
    )

    @Test
    fun weekRangeIsSaturdayToFriday() {
        val range = PeriodMath.rangeFor(PeriodKind.WEEK, today)
        assertEquals(LocalDate.of(2026, 12, 12), range.start)
        assertEquals(LocalDate.of(2026, 12, 18), range.end)
        // Wednesday belongs to the week that started Saturday.
        val wed = PeriodMath.rangeFor(
            PeriodKind.WEEK, LocalDate.of(2026, 12, 16)
        )
        assertEquals(LocalDate.of(2026, 12, 12), wed.start)
    }

    @Test
    fun monthRangeHandlesLeapFebruary() {
        val range = PeriodMath.rangeFor(
            PeriodKind.MONTH, LocalDate.of(2028, 2, 15)
        )
        assertEquals(LocalDate.of(2028, 2, 1), range.start)
        assertEquals(LocalDate.of(2028, 2, 29), range.end)
        assertEquals(29, range.allDays().size)
    }

    @Test
    fun elapsedDaysExcludeFuture() {
        val range = PeriodMath.rangeFor(PeriodKind.MONTH, today)
        val elapsed = range.elapsedDays(today)
        assertEquals(12, elapsed.size)
        assertEquals(today, elapsed.last())
        val year = PeriodMath.rangeFor(PeriodKind.YEAR, today)
        assertEquals(346, year.elapsedDays(today).size)
    }

    @Test
    fun missingDayIsGapStoredZeroIsReal() {
        val range = PeriodMath.rangeFor(PeriodKind.WEEK, today)
        val bars = PeriodMath.dayBars(
            range,
            listOf(row("2026-12-12", 0)),
            today
        )
        assertEquals(1, bars.size) // elapsed only (Saturday = today)
        assertEquals(0, bars[0].steps)
        val pastWeek = PeriodMath.rangeFor(
            PeriodKind.WEEK, LocalDate.of(2026, 12, 5)
        )
        val pastBars = PeriodMath.dayBars(
            pastWeek,
            listOf(row("2026-12-05", 8000), row("2026-12-07", 0)),
            today
        )
        assertEquals(7, pastBars.size)
        assertEquals(8000, pastBars[0].steps)
        assertNull(pastBars[1].steps) // gap, never zero
        assertEquals(0, pastBars[2].steps) // stored zero
    }

    @Test
    fun goalDaysCountElapsedOnly() {
        val range = PeriodMath.rangeFor(PeriodKind.MONTH, today)
        val rows = listOf(
            row("2026-12-01", 12000),
            row("2026-12-02", 5000),
            row("2026-12-12", 10000),
            row("2026-12-20", 20000) // future, must not count
        )
        val (met, elapsed) = PeriodMath.goalDays(range, rows, today)
        assertEquals(2, met)
        assertEquals(12, elapsed)
    }

    @Test
    fun goalMetNeedsPositiveGoal() {
        val range = PeriodMath.rangeFor(PeriodKind.DAY, today)
        val bars = PeriodMath.dayBars(
            range, listOf(row("2026-12-12", 5000, goal = 0)), today
        )
        assertFalse(bars[0].goalMet)
    }

    @Test
    fun yearBarsSumMonthsAndGapEmptyMonths() {
        val range = PeriodMath.rangeFor(PeriodKind.YEAR, today)
        val rows = listOf(
            row("2026-01-05", 10000),
            row("2026-01-06", 6000),
            row("2026-12-12", 8420)
        )
        val bars = PeriodMath.monthBars(range, rows, today)
        assertEquals(12, bars.size) // Jan..Dec, no future months
        assertEquals(16000, bars[0].steps)
        assertEquals(1, bars[0].goalDays)
        assertNull(bars[1].steps) // February gap
        assertEquals(8420, bars[11].steps)
    }

    @Test
    fun shiftClampsToCurrentAnd2020() {
        // Cannot shift into the future.
        assertEquals(
            PeriodMath.rangeFor(PeriodKind.MONTH, today).start,
            PeriodMath.shift(PeriodKind.MONTH, today, 1, today)
        )
        assertFalse(PeriodMath.canShift(PeriodKind.MONTH, today, 1, today))
        assertTrue(PeriodMath.canShift(PeriodKind.MONTH, today, -1, today))
        // Cannot shift before Jan 2020.
        val jan2020 = LocalDate.of(2020, 1, 15)
        assertEquals(
            LocalDate.of(2020, 1, 1),
            PeriodMath.shift(PeriodKind.MONTH, jan2020, -5, today)
        )
        assertFalse(PeriodMath.canShift(PeriodKind.YEAR, jan2020, -1, today))
        // Day shift across month boundary.
        assertEquals(
            LocalDate.of(2026, 11, 30),
            PeriodMath.shift(
                PeriodKind.DAY, LocalDate.of(2026, 12, 1), -1, today
            )
        )
    }

    @Test
    fun sourceOfBuckets() {
        assertEquals(
            DaySource.PHONE,
            PeriodMath.sourceOf(row("2026-12-12", 100, background = 100))
        )
        assertEquals(
            DaySource.HEALTH_CONNECT,
            PeriodMath.sourceOf(row("2026-12-12", 100, health = 100))
        )
        assertEquals(
            DaySource.MANUAL,
            PeriodMath.sourceOf(row("2026-12-12", 100, manual = 100))
        )
        assertEquals(
            DaySource.MIXED,
            PeriodMath.sourceOf(
                row("2026-12-12", 200, background = 100, health = 100)
            )
        )
    }

    @Test
    fun totalStepsClampsNegative() {
        assertEquals(
            5000,
            PeriodMath.totalSteps(
                listOf(row("2026-12-11", -50), row("2026-12-12", 5000))
            )
        )
    }
}
