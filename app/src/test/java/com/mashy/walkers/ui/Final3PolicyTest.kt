package com.mashy.walkers.ui

import com.mashy.walkers.ui.screens.WeightChartState
import com.mashy.walkers.ui.screens.loginTimeoutActuallySignedIn
import com.mashy.walkers.ui.screens.weightChartState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * FINAL-3 pure policy: login timeout re-check and the weight
 * chart empty state.
 */
class Final3PolicyTest {

    @Test
    fun loginTimeoutWithSignedInUserIsSuccess() {
        // The request landed, only the reply was slow: a current
        // uid at timeout means navigate, not a timeout error.
        assertTrue(loginTimeoutActuallySignedIn("uid-123"))
        assertFalse(loginTimeoutActuallySignedIn(null))
        assertFalse(loginTimeoutActuallySignedIn(""))
        assertFalse(loginTimeoutActuallySignedIn("  "))
    }

    @Test
    fun weightChartNeedsTwoEntries() {
        assertEquals(WeightChartState.NO_ENTRIES, weightChartState(0))
        // One entry must not read "No weight entries yet".
        assertEquals(WeightChartState.NEED_TWO, weightChartState(1))
        assertEquals(WeightChartState.CHART, weightChartState(2))
        assertEquals(WeightChartState.CHART, weightChartState(30))
    }
}
