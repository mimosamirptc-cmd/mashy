package com.mashy.walkers.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/**
 * Regression tests for the 2026-12-18 day-attribution defect:
 * Mahmoud woke to 2,979 steps on Friday with no movement after
 * midnight, rising past 4,000 against Samsung Health's ~1,400.
 * A cumulative-counter delta delivered after midnight must not
 * be credited wholesale to the new day.
 *
 * 2026-12-17 is a Thursday and 2026-12-18 a Friday (Africa/Cairo).
 */
class StepAttributionTest {

    private fun cairoMs(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int
    ): Long = LocalDateTime.of(year, month, day, hour, minute)
        .atZone(Dates.CAIRO).toInstant().toEpochMilli()

    @Test
    fun `overnight catch-up delta is not credited to the new day`() {
        // Baseline Thursday evening, service dead overnight, first
        // event Friday morning carrying 2,979 steps: none of them
        // may land on Friday.
        val allocations = StepAttribution.allocate(
            delta = 2_979,
            baselineAtMs = cairoMs(2026, 12, 17, 21, 40),
            eventAtMs = cairoMs(2026, 12, 18, 7, 33)
        )
        assertEquals(
            listOf(StepAttribution.Allocation("2026-12-17", 2_979)),
            allocations
        )
    }

    @Test
    fun `baseline just before midnight delivered in the morning stays yesterday`() {
        val allocations = StepAttribution.allocate(
            delta = 640,
            baselineAtMs = cairoMs(2026, 12, 17, 23, 50),
            eventAtMs = cairoMs(2026, 12, 18, 8, 5)
        )
        assertEquals(
            listOf(StepAttribution.Allocation("2026-12-17", 640)),
            allocations
        )
    }

    @Test
    fun `continuous walking across midnight splits proportionally`() {
        // 23:55 -> 00:05, 1,000 steps: five minutes each side.
        val allocations = StepAttribution.allocate(
            delta = 1_000,
            baselineAtMs = cairoMs(2026, 12, 17, 23, 55),
            eventAtMs = cairoMs(2026, 12, 18, 0, 5)
        )
        assertEquals(
            listOf(
                StepAttribution.Allocation("2026-12-17", 500),
                StepAttribution.Allocation("2026-12-18", 500)
            ),
            allocations
        )
        assertEquals(1_000, allocations.sumOf { it.steps })
    }

    @Test
    fun `short crossing split sums exactly with uneven minutes`() {
        // 23:58 -> 00:07 (2 min before, 7 after), 901 steps.
        val allocations = StepAttribution.allocate(
            delta = 901,
            baselineAtMs = cairoMs(2026, 12, 17, 23, 58),
            eventAtMs = cairoMs(2026, 12, 18, 0, 7)
        )
        assertEquals(901, allocations.sumOf { it.steps })
        assertEquals("2026-12-17", allocations[0].date)
        assertEquals(200, allocations[0].steps)
        assertEquals("2026-12-18", allocations[1].date)
        assertEquals(701, allocations[1].steps)
    }

    @Test
    fun `same-day catch-up after long service death stays on that day`() {
        // Service dead 09:00 -> 21:00 the same day: the date is
        // known, so the steps are credited, not discarded by the
        // old blanket 12-hour stale-baseline rule.
        val allocations = StepAttribution.allocate(
            delta = 5_493,
            baselineAtMs = cairoMs(2026, 12, 18, 9, 0),
            eventAtMs = cairoMs(2026, 12, 18, 21, 0)
        )
        assertEquals(
            listOf(StepAttribution.Allocation("2026-12-18", 5_493)),
            allocations
        )
    }

    @Test
    fun `interval spanning two midnights credits nothing`() {
        val allocations = StepAttribution.allocate(
            delta = 9_000,
            baselineAtMs = cairoMs(2026, 12, 16, 22, 0),
            eventAtMs = cairoMs(2026, 12, 18, 8, 0)
        )
        assertTrue(allocations.isEmpty())
    }

    @Test
    fun `missing baseline timestamp credits nothing`() {
        assertTrue(
            StepAttribution.allocate(
                delta = 2_979,
                baselineAtMs = 0L,
                eventAtMs = cairoMs(2026, 12, 18, 7, 33)
            ).isEmpty()
        )
    }

    @Test
    fun `clock moving backwards credits nothing`() {
        assertTrue(
            StepAttribution.allocate(
                delta = 500,
                baselineAtMs = cairoMs(2026, 12, 18, 8, 0),
                eventAtMs = cairoMs(2026, 12, 18, 7, 0)
            ).isEmpty()
        )
    }

    @Test
    fun `non-positive delta credits nothing`() {
        assertTrue(
            StepAttribution.allocate(
                delta = 0,
                baselineAtMs = cairoMs(2026, 12, 18, 7, 0),
                eventAtMs = cairoMs(2026, 12, 18, 8, 0)
            ).isEmpty()
        )
    }

    @Test
    fun `known walk interval spanning two midnights gives middle day its share`() {
        // Thursday 23:00 -> Saturday 01:00 is 26 hours:
        // 1 h Thursday, 24 h Friday, 1 h Saturday.
        val shares = StepAttribution.splitInterval(
            steps = 2_600,
            startedAtMs = cairoMs(2026, 12, 17, 23, 0),
            endedAtMs = cairoMs(2026, 12, 19, 1, 0)
        )
        assertEquals(
            listOf(
                StepAttribution.IntervalAllocation(
                    "2026-12-17", 100, 3_600_000L
                ),
                StepAttribution.IntervalAllocation(
                    "2026-12-18", 2_400, 86_400_000L
                ),
                StepAttribution.IntervalAllocation(
                    "2026-12-19", 100, 3_600_000L
                )
            ),
            shares
        )
        assertEquals(2_600, shares.sumOf { it.steps })
    }

    @Test
    fun `event exactly at midnight belongs to the new day when continuous`() {
        // 23:59 -> 00:00 with 100 steps: all before midnight.
        val allocations = StepAttribution.allocate(
            delta = 100,
            baselineAtMs = cairoMs(2026, 12, 17, 23, 59),
            eventAtMs = cairoMs(2026, 12, 18, 0, 0)
        )
        assertEquals(
            listOf(StepAttribution.Allocation("2026-12-17", 100)),
            allocations
        )
    }
}
