package com.mashy.walkers.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Permanent step-counting opt-in policy: new installs default OFF
 * (undecided, background service must not run), existing counting
 * installs are preserved ON, an explicit OFF always wins, and a
 * live walk the user started never needs the opt-in.
 */
class StepCountingOptInTest {

    @Test
    fun `fresh install is undecided and background counting stays off`() {
        assertNull(
            StepCountingOptIn.resolve(
                stored = null,
                activityGranted = false,
                existingCountingEvidence = false
            )
        )
        // Permission granted in isolation (e.g. system Settings
        // before the in-app explanation) is not an opt-in either.
        assertNull(
            StepCountingOptIn.resolve(
                stored = null,
                activityGranted = true,
                existingCountingEvidence = false
            )
        )
        assertFalse(
            StepCountingOptIn.canRunService(liveWalk = false, optedIn = false)
        )
    }

    @Test
    fun `existing counting install is preserved on`() {
        assertEquals(
            true,
            StepCountingOptIn.resolve(
                stored = null,
                activityGranted = true,
                existingCountingEvidence = true
            )
        )
    }

    @Test
    fun `evidence without permission does not opt in`() {
        // Denied/later on the old flow: the banner keeps offering,
        // counting does not start.
        assertNull(
            StepCountingOptIn.resolve(
                stored = null,
                activityGranted = false,
                existingCountingEvidence = true
            )
        )
    }

    @Test
    fun `stored decision always wins over preserve migration`() {
        assertEquals(
            false,
            StepCountingOptIn.resolve(
                stored = false,
                activityGranted = true,
                existingCountingEvidence = true
            )
        )
        assertEquals(
            true,
            StepCountingOptIn.resolve(
                stored = true,
                activityGranted = false,
                existingCountingEvidence = false
            )
        )
    }

    @Test
    fun `live walk runs without opt-in, background needs it`() {
        assertTrue(
            StepCountingOptIn.canRunService(liveWalk = true, optedIn = false)
        )
        assertTrue(
            StepCountingOptIn.canRunService(liveWalk = true, optedIn = true)
        )
        assertTrue(
            StepCountingOptIn.canRunService(liveWalk = false, optedIn = true)
        )
        assertFalse(
            StepCountingOptIn.canRunService(liveWalk = false, optedIn = false)
        )
    }
}
