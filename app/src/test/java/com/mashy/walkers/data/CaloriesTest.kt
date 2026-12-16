package com.mashy.walkers.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime

/**
 * P3 calories-out math, hand-computed:
 * BMR Mifflin-St Jeor male 10·kg + 6.25·cm − 5·age + 5,
 * female … − 161. Today so far = BMR × elapsed fraction of
 * the Cairo day + steps kcal via Constants.kcalForSteps
 * (flat 0.044/step — never a second formula).
 */
class CaloriesTest {

    private fun cairoMs(
        year: Int, month: Int, day: Int, hour: Int, minute: Int = 0
    ): Long = ZonedDateTime.of(year, month, day, hour, minute, 0, 0, Dates.CAIRO)
        .toInstant().toEpochMilli()

    // 2026-12-12 is not a DST day in Cairo: noon = half the day.
    private val noon = cairoMs(2026, 12, 12, 12)
    private val midnight = cairoMs(2026, 12, 12, 0)

    @Test
    fun bmrMaleHandComputed() {
        // 10·80 + 6.25·180 − 5·30 + 5 = 800 + 1125 − 150 + 5.
        assertEquals(
            1780.0,
            Calories.bmr("MALE", 80, 180, 30)!!, 0.001
        )
    }

    @Test
    fun bmrFemaleHandComputed() {
        // 10·65 + 6.25·165 − 5·30 − 161
        // = 650 + 1031.25 − 150 − 161 = 1370.25.
        assertEquals(
            1370.25,
            Calories.bmr("FEMALE", 65, 165, 30)!!, 0.001
        )
    }

    @Test
    fun maleNoonSummaryHandComputed() {
        // BMR 1780 × 0.5 = 890; 10,000 steps × 0.044 = 440;
        // out = 1330. Age: 2026 − 1996 = 30.
        val s = Calories.summary(
            kcalIn = 1450, steps = 10_000, weightKg = 80,
            heightCm = 180, birthYear = 1996, sex = "MALE",
            nowMs = noon
        )
        assertFalse(s.missingAgeSex)
        assertFalse(s.missingHeightWeight)
        assertEquals(1450, s.kcalIn)
        assertEquals(1330, s.kcalOut)
        assertEquals(120, s.difference)
    }

    @Test
    fun femaleNoonSummaryHandComputed() {
        // BMR 1370.25 × 0.5 = 685.125; steps 440;
        // out = 1125.125 → 1125.
        val s = Calories.summary(
            kcalIn = 900, steps = 10_000, weightKg = 65,
            heightCm = 165, birthYear = 1996, sex = "FEMALE",
            nowMs = noon
        )
        assertEquals(1125, s.kcalOut)
        assertEquals(-225, s.difference)
    }

    @Test
    fun midnightCountsStepsOnly() {
        // Elapsed fraction 0 at local midnight: BMR part is 0,
        // out = 10,000 × 0.044 = 440.
        assertEquals(0.0, Calories.elapsedFractionOfDay(midnight), 0.0)
        val s = Calories.summary(
            kcalIn = 0, steps = 10_000, weightKg = 80,
            heightCm = 180, birthYear = 1996, sex = "MALE",
            nowMs = midnight
        )
        assertEquals(440, s.kcalOut)
    }

    @Test
    fun noonIsHalfTheDay() {
        assertEquals(0.5, Calories.elapsedFractionOfDay(noon), 0.0001)
    }

    @Test
    fun missingHeightOrWeightHidesOutAndDifference() {
        // No height: out/difference hidden until data complete.
        val noHeight = Calories.summary(
            kcalIn = 500, steps = 10_000, weightKg = 80,
            heightCm = null, birthYear = 1996, sex = "MALE",
            nowMs = noon
        )
        assertNull(noHeight.kcalOut)
        assertNull(noHeight.difference)
        assertTrue(noHeight.missingHeightWeight)
        assertFalse(noHeight.missingAgeSex)

        // Weight unset (0 sentinel): same honest fallback.
        val noWeight = Calories.summary(
            kcalIn = 500, steps = 10_000, weightKg = 0,
            heightCm = 180, birthYear = 1996, sex = "MALE",
            nowMs = noon
        )
        assertNull(noWeight.kcalOut)
        assertNull(noWeight.difference)
        assertTrue(noWeight.missingHeightWeight)
    }

    @Test
    fun missingAgeSexShowsCardNotNumbers() {
        for ((year, sex) in listOf(
            null to "MALE",
            1996 to null,
            null to null,
            1996 to "OTHER"
        )) {
            val s = Calories.summary(
                kcalIn = 500, steps = 10_000, weightKg = 80,
                heightCm = 180, birthYear = year, sex = sex,
                nowMs = noon
            )
            assertTrue(s.missingAgeSex)
            assertNull(s.kcalOut)
            assertNull(s.difference)
            // kcalIn still reports what was logged.
            assertEquals(500, s.kcalIn)
        }
    }

    @Test
    fun implausibleBirthYearIsMissingNotGuessed() {
        // P3.1: MIN_AGE 13 (Mifflin is an adult formula).
        // Age 12 and age 200 are both outside 13..120.
        assertFalse(Calories.isValidBirthYear(2014, 2026))
        assertFalse(Calories.isValidBirthYear(1826, 2026))
        assertTrue(Calories.isValidBirthYear(2013, 2026))
        assertTrue(Calories.isValidBirthYear(1906, 2026))
        // m5: under-13 is its own message, not "invalid".
        assertTrue(Calories.isUnderMinAge(2015, 2026))
        assertTrue(Calories.isUnderMinAge(2026, 2026))
        assertFalse(Calories.isUnderMinAge(2013, 2026))
        assertFalse(Calories.isUnderMinAge(1826, 2026))
        assertFalse(Calories.isUnderMinAge(null, 2026))
        val s = Calories.summary(
            kcalIn = 0, steps = 0, weightKg = 80,
            heightCm = 180, birthYear = 2023, sex = "MALE",
            nowMs = noon
        )
        assertTrue(s.missingAgeSex)
        assertNull(s.kcalOut)
    }

    @Test
    fun pastDayCountsFullBmr() {
        // fullDay: whole BMR 1780 + steps 440 = 2220, whatever
        // the clock says; age from the viewed day's year.
        val s = Calories.summary(
            kcalIn = 2000, steps = 10_000, weightKg = 80,
            heightCm = 180, birthYear = 1996, sex = "MALE",
            nowMs = midnight, fullDay = true, referenceYear = 2026
        )
        assertEquals(2220, s.kcalOut)
        assertEquals(-220, s.difference)
    }

    @Test
    fun pastYearBeforeMinAgeDoesNotResurrectMissingCard() {
        // Viewing a day in 1999 (age 3 then, 30 now): age/sex
        // were given, so numbers show with the age clamped to
        // MIN_AGE 13 — BMR male 80kg/180cm/age13 =
        // 800+1125-65+5 = 1865, full day + 440 steps = 2305.
        val s = Calories.summary(
            kcalIn = 0, steps = 10_000, weightKg = 80,
            heightCm = 180, birthYear = 1996, sex = "MALE",
            nowMs = noon, fullDay = true, referenceYear = 1999
        )
        assertFalse(s.missingAgeSex)
        assertEquals(2305, s.kcalOut)
    }

    @Test
    fun ageComesFromBirthYearOnly() {
        assertEquals(30, Calories.age(1996, 2026))
        assertNull(Calories.age(null, 2026))
    }
}
