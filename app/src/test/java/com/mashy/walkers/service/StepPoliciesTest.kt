package com.mashy.walkers.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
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
    fun missingBaselineTimestampRebaselinesEvenWhenOptedIn() {
        // A pre-timestamp install's first delta could span any
        // number of midnights; trusting it once dumped unknown
        // prior-day steps into today.
        assertTrue(
            StepBaselinePolicy.shouldRebaseline(
                baselineAtMs = 0L,
                sessionStartedAtMs = null,
                optedIn = true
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
    fun gpsDriftCannotAccumulateAcrossTime() {
        // M3: two 10 m drift segments hours apart must not sum
        // past the 15 m resume threshold.
        var acc = AutoResumePolicy.Accumulation(0.0, 0L)
        acc = AutoResumePolicy.accumulate(acc, 10.0, gapMs = 5_000, nowMs = 1_000_000)
        assertEquals(10.0, acc.metres, 0.001)
        // Long silence: segment dropped, window restarts at zero.
        acc = AutoResumePolicy.accumulate(
            acc, 10.0, gapMs = 3_600_000, nowMs = 1_000_000 + 3_600_000
        )
        assertEquals(0.0, acc.metres, 0.001)
        assertFalse(AutoResumePolicy.shouldAutoResume(true, true, acc.metres))
        // Sustained movement inside the window still resumes.
        var fast = AutoResumePolicy.Accumulation(0.0, 0L)
        fast = AutoResumePolicy.accumulate(fast, 10.0, gapMs = 5_000, nowMs = 2_000_000)
        fast = AutoResumePolicy.accumulate(fast, 10.0, gapMs = 5_000, nowMs = 2_005_000)
        assertEquals(20.0, fast.metres, 0.001)
        assertTrue(AutoResumePolicy.shouldAutoResume(true, true, fast.metres))
        // Window expiry restarts instead of summing old movement.
        val stale = AutoResumePolicy.accumulate(
            fast, 10.0, gapMs = 5_000,
            nowMs = 2_000_000 + AutoResumePolicy.WINDOW_MS + 1
        )
        assertEquals(10.0, stale.metres, 0.001)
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
