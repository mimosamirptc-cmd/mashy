package com.mashy.walkers.ui

import com.mashy.walkers.ui.design.MetricSource
import com.mashy.walkers.ui.screens.TodayMapping
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * R2 TodayContent state-to-UI mapping: remaining steps, goal
 * met, missing days as gaps, average over present days only,
 * setup completion, first day, honest source tag.
 */
class TodayMappingTest {

    @Test
    fun remainingStepsCountsDownToZero() {
        assertEquals(1580, TodayMapping.remainingSteps(8420, 10000))
        assertEquals(10000, TodayMapping.remainingSteps(0, 10000))
        assertEquals(0, TodayMapping.remainingSteps(10000, 10000))
        // Over goal never goes negative.
        assertEquals(0, TodayMapping.remainingSteps(12500, 10000))
    }

    @Test
    fun goalMetNeedsPositiveGoal() {
        assertTrue(TodayMapping.goalMet(10000, 10000))
        assertTrue(TodayMapping.goalMet(12500, 10000))
        assertFalse(TodayMapping.goalMet(9999, 10000))
        assertFalse(TodayMapping.goalMet(0, 0))
    }

    @Test
    fun progressClamps() {
        assertEquals(0f, TodayMapping.progress(0, 10000), 0.0001f)
        assertEquals(0.5f, TodayMapping.progress(5000, 10000), 0.0001f)
        assertEquals(1f, TodayMapping.progress(20000, 10000), 0.0001f)
        assertEquals(0f, TodayMapping.progress(5000, 0), 0.0001f)
    }

    @Test
    fun missingDaysAreGapsNotZero() {
        val today = LocalDate.of(2026, 12, 11)
        val days = TodayMapping.weekDays(
            today,
            mapOf(
                "2026-12-05" to 8200,
                // 2026-12-06 missing entirely.
                "2026-12-07" to 0,
                "2026-12-11" to 8420,
                // Outside the window: ignored.
                "2026-12-04" to 9999
            )
        )
        assertEquals(7, days.size)
        assertEquals(LocalDate.of(2026, 12, 5), days.first().date)
        assertEquals(8200, days[0].steps)
        assertNull(days[1].steps)
        // A real recorded 0 stays 0, distinct from missing.
        assertEquals(0, days[2].steps)
        assertEquals(today, days.last().date)
        assertEquals(8420, days.last().steps)
    }

    @Test
    fun averageIgnoresMissingDays() {
        val today = LocalDate.of(2026, 12, 11)
        val days = TodayMapping.weekDays(
            today,
            mapOf("2026-12-10" to 9000, "2026-12-11" to 6000)
        )
        assertEquals(7500, TodayMapping.averageSteps(days))
        assertNull(
            TodayMapping.averageSteps(
                TodayMapping.weekDays(today, emptyMap())
            )
        )
    }

    @Test
    fun setupCompleteNeedsContactAndHealthConnect() {
        assertTrue(TodayMapping.setupComplete(1, true))
        assertFalse(TodayMapping.setupComplete(0, true))
        assertFalse(TodayMapping.setupComplete(1, false))
        assertFalse(TodayMapping.setupComplete(0, false))
    }

    @Test
    fun firstDayOnlyWithNoHistoryAndNoSteps() {
        assertTrue(TodayMapping.isFirstDay(0, false, false))
        assertFalse(TodayMapping.isFirstDay(10, false, false))
        assertFalse(TodayMapping.isFirstDay(0, true, false))
        assertFalse(TodayMapping.isFirstDay(0, false, true))
    }

    @Test
    fun sourceTagIsHonest() {
        assertEquals(
            MetricSource.PHONE_SENSOR,
            TodayMapping.sourceFor(
                phoneSteps = 8420, healthSteps = 0, manualSteps = 0
            )
        )
        assertEquals(
            MetricSource.HEALTH_CONNECT,
            TodayMapping.sourceFor(
                phoneSteps = 0, healthSteps = 8420, manualSteps = 0
            )
        )
        assertEquals(
            MetricSource.MANUAL,
            TodayMapping.sourceFor(
                phoneSteps = 0, healthSteps = 0, manualSteps = 500
            )
        )
        // Several buckets contributed: claiming any single source
        // would be a false tag.
        assertEquals(
            MetricSource.MIXED,
            TodayMapping.sourceFor(
                phoneSteps = 4000, healthSteps = 0, manualSteps = 500
            )
        )
        assertEquals(
            MetricSource.MIXED,
            TodayMapping.sourceFor(
                phoneSteps = 4000, healthSteps = 4420, manualSteps = 0
            )
        )
        // Zero steps: no source claimed at all.
        assertNull(
            TodayMapping.sourceFor(
                phoneSteps = 0, healthSteps = 0, manualSteps = 0
            )
        )
    }
}
