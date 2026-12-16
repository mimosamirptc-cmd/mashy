package com.mashy.walkers.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StepPoliciesTest {

    // ---- M1: stale baseline between walks ----

    @Test
    fun baselineBeforeWalkStartRebaselinesWhenNotOptedIn() {
        // Walk finished 09:00 (baseline), 4,000 steps outside the
        // app, new walk 13:00: the delta must not land in it.
        assertTrue(
            StepBaselinePolicy.shouldRebaseline(
                baselineAtMs = 9_000L,
                sessionStartedAtMs = 13_000L,
                optedIn = false
            )
        )
    }

    @Test
    fun baselineDuringWalkKeepsCounting() {
        // Service restart mid-walk: baseline stamped during the
        // walk, steps while dead still belong to it.
        assertFalse(
            StepBaselinePolicy.shouldRebaseline(
                baselineAtMs = 13_500L,
                sessionStartedAtMs = 13_000L,
                optedIn = false
            )
        )
    }

    @Test
    fun noSessionAndNotOptedInCreditsNothing() {
        assertTrue(
            StepBaselinePolicy.shouldRebaseline(
                baselineAtMs = 9_000L,
                sessionStartedAtMs = null,
                optedIn = false
            )
        )
    }

    @Test
    fun missingBaselineTimestampRebaselines() {
        assertTrue(
            StepBaselinePolicy.shouldRebaseline(
                baselineAtMs = 0L,
                sessionStartedAtMs = 13_000L,
                optedIn = false
            )
        )
    }

    @Test
    fun optedInBackgroundCountingUntouched() {
        assertFalse(
            StepBaselinePolicy.shouldRebaseline(
                baselineAtMs = 9_000L,
                sessionStartedAtMs = 13_000L,
                optedIn = true
            )
        )
        assertFalse(
            StepBaselinePolicy.shouldRebaseline(
                baselineAtMs = 9_000L,
                sessionStartedAtMs = null,
                optedIn = true
            )
        )
    }

    // ---- M3: auto-pause without a step source ----

    @Test
    fun noStepSourceNeverAutoPausesOnMissingSteps() {
        assertFalse(
            AutoPausePolicy.shouldAutoPause(
                hasStepSource = false,
                stepIdleMs = 10 * 60_000L,
                gpsMovementIdleMs = null,
                thresholdMs = 60_000L
            )
        )
    }

    @Test
    fun gpsOnlyWalkAutoPausesAfterMovementStops() {
        assertFalse(
            AutoPausePolicy.shouldAutoPause(
                hasStepSource = false,
                stepIdleMs = 10 * 60_000L,
                gpsMovementIdleMs = 30_000L,
                thresholdMs = 60_000L
            )
        )
        assertTrue(
            AutoPausePolicy.shouldAutoPause(
                hasStepSource = false,
                stepIdleMs = 10 * 60_000L,
                gpsMovementIdleMs = 61_000L,
                thresholdMs = 60_000L
            )
        )
    }

    @Test
    fun gpsMovementAutoResumesOnlyAutoPause() {
        assertFalse(AutoResumePolicy.shouldAutoResume(true, true, 14.9))
        assertTrue(AutoResumePolicy.shouldAutoResume(true, true, 15.0))
        assertFalse(AutoResumePolicy.shouldAutoResume(true, false, 100.0))
        assertFalse(AutoResumePolicy.shouldAutoResume(false, true, 100.0))
    }

    @Test
    fun stepSourceIdlePausesUnlessGpsStillMoving() {
        assertTrue(
            AutoPausePolicy.shouldAutoPause(
                hasStepSource = true,
                stepIdleMs = 61_000L,
                gpsMovementIdleMs = null,
                thresholdMs = 60_000L
            )
        )
        assertFalse(
            AutoPausePolicy.shouldAutoPause(
                hasStepSource = true,
                stepIdleMs = 61_000L,
                gpsMovementIdleMs = 5_000L,
                thresholdMs = 60_000L
            )
        )
        assertFalse(
            AutoPausePolicy.shouldAutoPause(
                hasStepSource = true,
                stepIdleMs = 5_000L,
                gpsMovementIdleMs = 61_000L,
                thresholdMs = 60_000L
            )
        )
    }
}
