package com.mashy.walkers.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActiveMinutesMathTest {
    @Test
    fun stepsOutsideSavedWalkAreNotZero() {
        val result = ActiveMinutesMath.forDay(
            totalSteps = 2979,
            manualSteps = 0,
            walks = emptyList()
        )
        assertEquals(30, result.minutes)
        assertTrue(result.estimated)
    }

    @Test
    fun savedWalkStepsAreNotEstimatedAgain() {
        val result = ActiveMinutesMath.forDay(
            totalSteps = 5000,
            manualSteps = 0,
            walks = listOf(
                ActiveMinutesMath.WalkPart(steps = 4000, durationSec = 2400)
            )
        )
        // 40 recorded minutes + about 10 for the other 1,000 steps.
        assertEquals(50, result.minutes)
        assertTrue(result.estimated)
    }

    @Test
    fun manualStepsDoNotInventActiveTime() {
        val result = ActiveMinutesMath.forDay(
            totalSteps = 3000,
            manualSteps = 3000,
            walks = emptyList()
        )
        assertEquals(0, result.minutes)
        assertFalse(result.estimated)
    }
}
