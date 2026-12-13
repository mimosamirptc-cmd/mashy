package com.mashy.walkers.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GpsTrackerPolicyTest {
    @Test fun `low accuracy indoor fix is rejected`() {
        assertFalse(GpsTracker.isUsableFix(true, 40f))
        assertFalse(GpsTracker.isUsableFix(false, 5f))
        assertTrue(GpsTracker.isUsableFix(true, 12f))
    }

    @Test fun `indoor drift inside accuracy radius is rejected`() {
        assertFalse(GpsTracker.shouldAcceptMovement(30f, 25f, 25f, 21_000))
        assertFalse(GpsTracker.shouldAcceptMovement(8f, 5f, 5f, 10_000))
    }

    @Test fun `real walking movement is accepted`() {
        assertTrue(GpsTracker.shouldAcceptMovement(20f, 8f, 8f, 15_000))
    }
}
