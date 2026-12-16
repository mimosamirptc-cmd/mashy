package com.mashy.walkers.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HealthMathTest {

    // ------------------------------------------------------------------ bmi
    @Test
    fun `bmi is weight over height squared`() {
        // 75 kg / 1.80 m ^ 2 = 23.148...
        assertEquals(23.148, HealthMath.bmi(75.0, 180)!!, 0.001)
        assertEquals(20.0, HealthMath.bmi(80.0, 200)!!, 0.001)
    }

    @Test
    fun `bmi is null when height is unset or invalid`() {
        assertNull(HealthMath.bmi(75.0, null))
        assertNull(HealthMath.bmi(75.0, 0))
        assertNull(HealthMath.bmi(75.0, -180))
    }

    @Test
    fun `bmi is null when weight is not positive`() {
        assertNull(HealthMath.bmi(0.0, 180))
        assertNull(HealthMath.bmi(-75.0, 180))
    }

    @Test
    fun `bmi is null for a non-finite weight`() {
        assertNull(HealthMath.bmi(Double.NaN, 180))
        assertNull(HealthMath.bmi(Double.POSITIVE_INFINITY, 180))
    }

    // ------------------------------------------------------------------ bmiCategory
    @Test
    fun `bmiCategory follows WHO cutoffs`() {
        assertEquals(BmiCategory.UNDERWEIGHT, HealthMath.bmiCategory(17.0))
        assertEquals(BmiCategory.NORMAL, HealthMath.bmiCategory(22.0))
        assertEquals(BmiCategory.OVERWEIGHT, HealthMath.bmiCategory(27.0))
        assertEquals(BmiCategory.OBESE, HealthMath.bmiCategory(32.0))
    }

    @Test
    fun `bmiCategory boundaries belong to the higher band`() {
        assertEquals(BmiCategory.UNDERWEIGHT, HealthMath.bmiCategory(18.49))
        assertEquals(BmiCategory.NORMAL, HealthMath.bmiCategory(18.5))
        assertEquals(BmiCategory.NORMAL, HealthMath.bmiCategory(24.99))
        assertEquals(BmiCategory.OVERWEIGHT, HealthMath.bmiCategory(25.0))
        assertEquals(BmiCategory.OVERWEIGHT, HealthMath.bmiCategory(29.99))
        assertEquals(BmiCategory.OBESE, HealthMath.bmiCategory(30.0))
    }

    @Test
    fun `bmiCategory is null for a non-finite bmi`() {
        // NaN used to fall through every cutoff to OBESE.
        assertNull(HealthMath.bmiCategory(Double.NaN))
        assertNull(HealthMath.bmiCategory(Double.POSITIVE_INFINITY))
    }

    // ------------------------------------------------------------------ paceMinPerKm
    @Test
    fun `paceMinPerKm divides minutes by km`() {
        // 30 min over 5 km = 6 min/km
        assertEquals(6.0, HealthMath.paceMinPerKm(5.0, 1800)!!, 0.001)
        assertEquals(10.0, HealthMath.paceMinPerKm(3.0, 1800)!!, 0.001)
    }

    @Test
    fun `paceMinPerKm is null without usable distance or duration`() {
        assertNull(HealthMath.paceMinPerKm(null, 1800))
        assertNull(HealthMath.paceMinPerKm(0.0, 1800))
        assertNull(HealthMath.paceMinPerKm(-5.0, 1800))
        assertNull(HealthMath.paceMinPerKm(5.0, 0))
        assertNull(HealthMath.paceMinPerKm(5.0, -60))
    }

    // ------------------------------------------------------------------ elevationGainM
    @Test
    fun `elevationGainM sums climbs from 3-element points`() {
        // 100 -> 110 (+10), 110 -> 105 (descent, ignored), 105 -> 120 (+15)
        val json = "[[0.0,0.0,100.0],[0.0,0.0,110.0],[0.0,0.0,105.0],[0.0,0.0,120.0]]"
        assertEquals(25.0, HealthMath.elevationGainM(json)!!, 0.001)
    }

    @Test
    fun `elevationGainM is null for 2-element points`() {
        assertNull(HealthMath.elevationGainM("[[0.0,0.0],[0.0,0.0],[0.0,0.0]]"))
    }

    @Test
    fun `elevationGainM is null with fewer than 2 altitude points`() {
        // Only one point carries altitude.
        assertNull(HealthMath.elevationGainM("[[0.0,0.0,100.0],[0.0,0.0]]"))
        assertNull(HealthMath.elevationGainM("[[0.0,0.0,100.0]]"))
    }

    @Test
    fun `elevationGainM uses altitude points in mixed arrays`() {
        // 2-element points are skipped; 100 -> 110 is +10.
        val json = "[[0.0,0.0],[0.0,0.0,100.0],[0.0,0.0],[0.0,0.0,110.0]]"
        assertEquals(10.0, HealthMath.elevationGainM(json)!!, 0.001)
    }

    @Test
    fun `elevationGainM ignores sub-2m rises as GPS noise`() {
        // Rises of 1.5 m each are jitter, not climbs.
        val json = "[[0.0,0.0,100.0],[0.0,0.0,101.5],[0.0,0.0,103.0]]"
        assertEquals(0.0, HealthMath.elevationGainM(json)!!, 0.001)
    }

    @Test
    fun `elevationGainM counts a rise at exactly the 2m gate`() {
        // 1.9 m ignored, then +2.0 m counted.
        val json = "[[0.0,0.0,100.0],[0.0,0.0,101.9],[0.0,0.0,103.9]]"
        assertEquals(2.0, HealthMath.elevationGainM(json)!!, 0.001)
    }

    @Test
    fun `elevationGainM is null for empty or malformed JSON`() {
        assertNull(HealthMath.elevationGainM(null))
        assertNull(HealthMath.elevationGainM(""))
        assertNull(HealthMath.elevationGainM("[]"))
        assertNull(HealthMath.elevationGainM("not json"))
        assertNull(HealthMath.elevationGainM("[[0.0]]"))
    }

    @Test
    fun `elevationGainM is zero for a flat walk`() {
        val json = "[[0.0,0.0,100.0],[0.0,0.0,100.0],[0.0,0.0,100.0]]"
        assertEquals(0.0, HealthMath.elevationGainM(json)!!, 0.001)
    }

    @Test
    fun `elevationGainM does not count a climb across a manual-pause break`() {
        // 100 -> 110 (+10) before the break; the jump to 160 was
        // made while manually paused and must not count; 160 -> 165
        // (+5) after resume counts. Total 15, not 65.
        val json = "[[0.0,0.0,100.0],[0.0,0.0,110.0],[],[0.0,0.0,160.0],[0.0,0.0,165.0]]"
        assertEquals(15.0, HealthMath.elevationGainM(json)!!, 0.001)
    }

    @Test
    fun `elevationGainM is zero when altitude points sit across a break`() {
        // One altitude point each side: measurable, but no
        // within-segment climb exists to credit.
        val json = "[[0.0,0.0,100.0],[],[0.0,0.0,160.0]]"
        assertEquals(0.0, HealthMath.elevationGainM(json)!!, 0.001)
    }
}
