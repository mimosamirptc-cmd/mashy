package com.mashy.walkers.ui

import com.mashy.walkers.ui.design.FitTextScales
import com.mashy.walkers.ui.design.fitTextScale
import org.junit.Assert.assertEquals
import org.junit.Test

/** R1: FitText pure fit-step logic (D12 shrink before ellipsis). */
class FitTextTest {

    @Test
    fun fitsAtFullSize() {
        assertEquals(1f, fitTextScale(100f, 100f), 0.0001f)
        assertEquals(1f, fitTextScale(80f, 100f), 0.0001f)
    }

    @Test
    fun stepsDownToFirstFittingScale() {
        // 105 wide in 100: 0.95 -> 99.75 fits.
        assertEquals(0.95f, fitTextScale(105f, 100f), 0.0001f)
        // 120 wide in 100: 0.85 -> 102 no; 0.8 -> 96 fits.
        assertEquals(0.8f, fitTextScale(120f, 100f), 0.0001f)
        // 133 wide in 100: 0.75 -> 99.75 fits at the floor.
        assertEquals(0.75f, fitTextScale(133f, 100f), 0.0001f)
    }

    @Test
    fun floorIs75PercentThenEllipsis() {
        assertEquals(0.75f, FitTextScales.last(), 0.0001f)
        // Even the floor overflows: stay at floor, ellipsis applies.
        assertEquals(0.75f, fitTextScale(400f, 100f), 0.0001f)
    }

    @Test
    fun degenerateWidthsStayFullSize() {
        assertEquals(1f, fitTextScale(0f, 100f), 0.0001f)
        assertEquals(1f, fitTextScale(100f, 0f), 0.0001f)
        assertEquals(1f, fitTextScale(100f, -5f), 0.0001f)
    }

    @Test
    fun scalesAreDescending() {
        assertEquals(FitTextScales.sortedDescending(), FitTextScales)
    }
}
