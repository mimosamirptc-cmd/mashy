package com.mashy.walkers.ui

import com.mashy.walkers.data.FoodMeal
import com.mashy.walkers.data.FoodSource
import com.mashy.walkers.ui.screens.FoodEntryItem
import com.mashy.walkers.ui.screens.FoodMealSection
import com.mashy.walkers.ui.screens.FoodSampleVariant
import com.mashy.walkers.ui.screens.defaultMealForHour
import com.mashy.walkers.ui.screens.foodSampleState
import com.mashy.walkers.ui.screens.formatQuantity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P3 أكلي state mapping: meal totals, default meal by hour,
 * quantity formatting, and the labelled screenshot samples.
 */
class FoodMappingTest {

    private fun entry(meal: String, kcal: Int) = FoodEntryItem(
        id = kcal.toLong(), meal = meal, name = "x", kcal = kcal,
        portionLabel = "", timeMs = 0L, source = FoodSource.LIST.name
    )

    @Test
    fun mealSectionTotalsSumEntries() {
        val section = FoodMealSection(
            meal = FoodMeal.BREAKFAST.name,
            entries = listOf(
                entry(FoodMeal.BREAKFAST.name, 185),
                entry(FoodMeal.BREAKFAST.name, 80)
            )
        )
        assertEquals(265, section.totalKcal)
        assertEquals(
            0,
            FoodMealSection(FoodMeal.DINNER.name).totalKcal
        )
    }

    @Test
    fun defaultMealFollowsCairoHour() {
        assertEquals("BREAKFAST", defaultMealForHour(5))
        assertEquals("BREAKFAST", defaultMealForHour(10))
        assertEquals("LUNCH", defaultMealForHour(11))
        assertEquals("LUNCH", defaultMealForHour(15))
        assertEquals("DINNER", defaultMealForHour(16))
        assertEquals("DINNER", defaultMealForHour(21))
        assertEquals("SNACK", defaultMealForHour(22))
        assertEquals("SNACK", defaultMealForHour(3))
    }

    @Test
    fun quantityFormattingBothLanguages() {
        assertEquals("1", formatQuantity(1.0, arabic = false))
        assertEquals("1.5", formatQuantity(1.5, arabic = false))
        assertEquals("٢", formatQuantity(2.0, arabic = true))
        assertEquals("١٫٥", formatQuantity(1.5, arabic = true))
    }

    @Test
    fun sampleStatesAreLabelledAndConsistent() {
        val entries = foodSampleState(true, FoodSampleVariant.ENTRIES)
        assertTrue(entries.isSample)
        assertTrue(entries.loaded)
        assertFalse(entries.isEmpty)
        assertEquals(4, entries.meals.size)
        assertEquals(entries.totalKcalIn, entries.calories.kcalIn)
        assertFalse(entries.calories.missingAgeSex)

        val empty = foodSampleState(false, FoodSampleVariant.EMPTY)
        assertTrue(empty.isSample)
        assertTrue(empty.isEmpty)
        assertEquals(0, empty.totalKcalIn)
        // Nothing yesterday either: no repeat buttons.
        assertTrue(empty.meals.none { it.canRepeatYesterday })

        val missing = foodSampleState(
            true, FoodSampleVariant.MISSING_AGE_SEX
        )
        assertTrue(missing.calories.missingAgeSex)
        assertEquals(null, missing.calories.kcalOut)
        // Entries still show; only the numbers wait for age/sex.
        assertFalse(missing.isEmpty)
    }
}
