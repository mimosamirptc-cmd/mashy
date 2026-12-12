package com.mashy.walkers.ui

import com.mashy.walkers.data.BmiCategory
import com.mashy.walkers.data.HealthMath
import com.mashy.walkers.ui.screens.WaterUndo
import com.mashy.walkers.ui.screens.activeWeekProgress
import com.mashy.walkers.ui.screens.bmiBandFraction
import com.mashy.walkers.ui.screens.bmiBandSegments
import com.mashy.walkers.ui.screens.WeightChangeKind
import com.mashy.walkers.ui.screens.deriveSleepLog
import com.mashy.walkers.ui.screens.deriveSleepLogForNight
import com.mashy.walkers.ui.screens.formatHoursMinutes
import com.mashy.walkers.ui.screens.weightChangeKind
import com.mashy.walkers.ui.screens.shortWeekLabel
import com.mashy.walkers.ui.screens.weightDelta30
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** R4b mapping tests: sleep night rule, BMI boundaries,
 * water undo window, 30-day weight delta, short week label. */
class HealthMappingTest {

    @Test
    fun sleepSheetEveningBedtimeBelongsToThatNight() {
        val draft = deriveSleepLog("2026-12-11", "23:00", "07:00", Long.MAX_VALUE)!!
        assertEquals("2026-12-11", draft.nightDate)
        assertEquals(480, draft.durationMin)
        assertTrue(draft.wakeNextDay)
    }

    @Test
    fun sleepSheetAfterMidnightBelongsToPreviousNight() {
        val draft = deriveSleepLog("2026-12-12", "01:00", "08:30", Long.MAX_VALUE)!!
        assertEquals("2026-12-11", draft.nightDate)
        assertEquals(450, draft.durationMin)
        assertFalse(draft.wakeNextDay)
    }

    @Test
    fun sleepSheetNoonBoundary() {
        // Bedtime at noon belongs to that evening's night;
        // 11:59 still belongs to the previous night.
        assertEquals(
            "2026-12-12",
            deriveSleepLog("2026-12-12", "12:00", "20:00", Long.MAX_VALUE)!!.nightDate
        )
        assertEquals(
            "2026-12-11",
            deriveSleepLog("2026-12-12", "11:59", "19:59", Long.MAX_VALUE)!!.nightDate
        )
    }

    @Test
    fun sleepSheetRejectsInvalidDurations() {
        assertNull(deriveSleepLog("2026-12-11", "23:00", "23:15"))
        assertNull(deriveSleepLog("2026-02-30", "23:00", "07:00"))
        assertNull(deriveSleepLog("2026-12-11", "07:00", "07:00"))
        // Future wake is rejected.
        assertNull(
            deriveSleepLog(
                "2026-12-11", "23:00", "07:00",
                nowMs = deriveSleepLog(
                    "2026-12-11", "23:00", "07:00", Long.MAX_VALUE
                )!!.wakeMs - 1
            )
        )
    }

    @Test
    fun bmiCategoryBoundaries() {
        assertEquals(BmiCategory.UNDERWEIGHT, HealthMath.bmiCategory(18.49))
        assertEquals(BmiCategory.NORMAL, HealthMath.bmiCategory(18.5))
        assertEquals(BmiCategory.NORMAL, HealthMath.bmiCategory(24.99))
        assertEquals(BmiCategory.OVERWEIGHT, HealthMath.bmiCategory(25.0))
        assertEquals(BmiCategory.OVERWEIGHT, HealthMath.bmiCategory(29.99))
        assertEquals(BmiCategory.OBESE, HealthMath.bmiCategory(30.0))
        assertNull(HealthMath.bmiCategory(Double.NaN))
        assertNull(HealthMath.bmi(75.0, null))
    }

    @Test
    fun bmiBandFractionClampsToScale() {
        assertEquals(0f, bmiBandFraction(10.0), 0.001f)
        assertEquals(1f, bmiBandFraction(45.0), 0.001f)
        assertEquals(
            (24.5f - 14f) / 26f, bmiBandFraction(24.5), 0.001f
        )
        assertEquals(1f, bmiBandSegments().sum(), 0.001f)
        assertEquals(4, bmiBandSegments().size)
    }

    @Test
    fun waterUndoWindowFiveSeconds() {
        val undo = WaterUndo.afterAdd(7L, 250, nowMs = 1_000L)
        assertTrue(undo.isVisible(1_000L))
        assertTrue(undo.isVisible(5_999L))
        assertFalse(undo.isVisible(6_000L))
        assertFalse(WaterUndo().isVisible(1_000L))
        // A newer add replaces the undoable entry.
        val newer = WaterUndo.afterAdd(8L, 500, nowMs = 2_000L)
        assertEquals(8L, newer.entryId)
        assertEquals(500, newer.amountMl)
    }

    @Test
    fun weightDelta30UsesClosestEntryInWindow() {
        val entries = listOf(
            "2026-12-12" to 75.0,
            "2026-12-05" to 75.4,
            "2026-11-12" to 76.5,
            "2026-10-13" to 77.8
        )
        assertEquals(-1.5, weightDelta30(entries)!!, 0.001)
    }

    @Test
    fun weightDelta30NullWithoutReference() {
        assertNull(weightDelta30(listOf("2026-12-12" to 75.0)))
        // 60 days old is outside the 21..45 window: never
        // presented as a 30-day change.
        assertNull(
            weightDelta30(
                listOf("2026-12-12" to 75.0, "2026-10-13" to 77.8)
            )
        )
        assertNull(weightDelta30(emptyList()))
    }

    @Test
    fun shortWeekLabelSameMonth() {
        val start = LocalDate.of(2026, 12, 5)
        val end = LocalDate.of(2026, 12, 11)
        assertEquals("5–11 Dec 2026", shortWeekLabel(start, end, false))
        val arabic = shortWeekLabel(start, end, true)
        assertTrue(arabic.contains("٥"))
        assertTrue(arabic.contains("١١"))
        assertTrue(arabic.contains("٢٠٢٦"))
    }

    @Test
    fun shortWeekLabelSpanningMonthsAndYears() {
        val spanning = shortWeekLabel(
            LocalDate.of(2026, 11, 28), LocalDate.of(2026, 12, 4), false
        )
        assertTrue(spanning.contains("Nov"))
        assertTrue(spanning.contains("Dec"))
        assertTrue(spanning.endsWith("2026"))
        val newYear = shortWeekLabel(
            LocalDate.of(2026, 12, 27), LocalDate.of(2027, 1, 2), false
        )
        assertTrue(newYear.contains("2026"))
        assertTrue(newYear.contains("2027"))
    }

    @Test
    fun activeWeekProgressClamps() {
        assertEquals(0f, activeWeekProgress(0), 0.001f)
        assertEquals(0.5f, activeWeekProgress(75), 0.001f)
        assertEquals(1f, activeWeekProgress(300), 0.001f)
    }

    // R4b.1: the sheet picks the NIGHT date (default
    // yesterday = 2026-12-11); bedtime calendar date is
    // derived so the night always equals the chosen night.
    @Test
    fun sleepNightPickerAfterMidnight() {
        val draft = deriveSleepLogForNight(
            "2026-12-11", "01:30", "09:00", Long.MAX_VALUE
        )!!
        assertEquals("2026-12-11", draft.nightDate)
        assertEquals(450, draft.durationMin)
    }

    @Test
    fun sleepNightPickerEvening() {
        val draft = deriveSleepLogForNight(
            "2026-12-11", "23:00", "07:00", Long.MAX_VALUE
        )!!
        assertEquals("2026-12-11", draft.nightDate)
        assertEquals(480, draft.durationMin)
    }

    @Test
    fun sleepNightPickerNoonAndInvalid() {
        val noon = deriveSleepLogForNight(
            "2026-12-11", "12:00", "20:00", Long.MAX_VALUE
        )!!
        assertEquals("2026-12-11", noon.nightDate)
        assertNull(
            deriveSleepLogForNight(
                "not-a-date", "23:00", "07:00", Long.MAX_VALUE
            )
        )
    }

    @Test
    fun weightChangeKindWords() {
        assertEquals(WeightChangeKind.DOWN, weightChangeKind(-1.5))
        assertEquals(WeightChangeKind.UP, weightChangeKind(0.8))
        assertEquals(WeightChangeKind.SAME, weightChangeKind(0.0))
        assertEquals(WeightChangeKind.SAME, weightChangeKind(-0.03))
    }

    @Test
    fun durationsDropZeroParts() {
        assertEquals("٨ س", formatHoursMinutes(480, true))
        assertEquals("٢٥ د", formatHoursMinutes(25, true))
        assertEquals("٧ س ٣٠ د", formatHoursMinutes(450, true))
        assertEquals("8h", formatHoursMinutes(480, false))
        assertEquals("25m", formatHoursMinutes(25, false))
        assertEquals("7h 30m", formatHoursMinutes(450, false))
        assertEquals("0m", formatHoursMinutes(0, false))
    }
}
