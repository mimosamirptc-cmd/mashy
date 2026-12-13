package com.mashy.walkers.ui

import com.mashy.walkers.ui.screens.isShortWalk
import com.mashy.walkers.ui.screens.shouldShowStillWalking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B17/B18 pure policy: the "Still walking?" dialog never
 * stacks over another overlay, and the summary short-walk
 * note needs both thresholds.
 */
class LiveWalkPolicyTest {

    @Test
    fun stillWalkingShowsOnlyWithNoOverlay() {
        assertTrue(
            shouldShowStillWalking(
                base = true,
                locationExplainer = false,
                locationPermissionBusy = false,
                sosOpen = false,
                showDiscardConfirm = false
            )
        )
        assertFalse(
            shouldShowStillWalking(
                base = false,
                locationExplainer = false,
                locationPermissionBusy = false,
                sosOpen = false,
                showDiscardConfirm = false
            )
        )
    }

    @Test
    fun stillWalkingHiddenUnderEachOverlay() {
        assertFalse(
            shouldShowStillWalking(
                base = true,
                locationExplainer = true,
                locationPermissionBusy = false,
                sosOpen = false,
                showDiscardConfirm = false
            )
        )
        assertFalse(
            shouldShowStillWalking(
                base = true,
                locationExplainer = false,
                locationPermissionBusy = true,
                sosOpen = false,
                showDiscardConfirm = false
            )
        )
        assertFalse(
            shouldShowStillWalking(
                base = true,
                locationExplainer = false,
                locationPermissionBusy = false,
                sosOpen = true,
                showDiscardConfirm = false
            )
        )
        assertFalse(
            shouldShowStillWalking(
                base = true,
                locationExplainer = false,
                locationPermissionBusy = false,
                sosOpen = false,
                showDiscardConfirm = true
            )
        )
        assertFalse(
            shouldShowStillWalking(
                base = true,
                locationExplainer = false,
                locationPermissionBusy = false,
                sosOpen = false,
                showDiscardConfirm = false,
                finishConfirmOpen = true
            )
        )
    }

    @Test
    fun shortWalkNeedsBothThresholds() {
        assertTrue(isShortWalk(steps = 0, km = 0.0))
        assertTrue(isShortWalk(steps = 99, km = 0.09))
        assertFalse(isShortWalk(steps = 100, km = 0.09))
        assertFalse(isShortWalk(steps = 99, km = 0.1))
        assertFalse(isShortWalk(steps = 5_000, km = 3.5))
    }
}
