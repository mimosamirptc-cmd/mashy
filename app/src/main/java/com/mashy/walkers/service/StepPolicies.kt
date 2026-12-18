package com.mashy.walkers.service

/**
 * Pure step-counting decisions (JVM-tested), split out of
 * TrackingService so the stale-baseline and auto-pause rules
 * Claude flagged (M1/M3, review ed04673) have unit tests.
 */
object StepBaselinePolicy {

    /**
     * True when the next sensor event must become the new
     * baseline and credit nothing.
     *
     * The hardware counter is cumulative since boot, so a delta
     * is only meaningful for the period the app was actually
     * counting. When permanent counting is NOT opted in, steps
     * walked outside a live walk must never be credited: not to
     * the background/day bucket (no session), and not wholesale
     * to a walk that started after the baseline was stamped
     * (baseline older than the session start). A baseline stamped
     * during the walk (service restart mid-walk) keeps counting,
     * so steps walked while the service was dead still land in
     * the walk. A missing timestamp cannot be attributed, so it
     * re-baselines instead of being trusted once.
     *
     * Opted-in background counting credits its deltas by day
     * attribution (StepAttribution), but a missing baseline
     * timestamp is still unattributable for everyone: the delta
     * could span any number of midnights, so it re-baselines
     * instead of being trusted once and dumped into today.
     */
    fun shouldRebaseline(
        baselineAtMs: Long,
        sessionStartedAtMs: Long?,
        optedIn: Boolean
    ): Boolean {
        if (baselineAtMs <= 0L) return true
        if (optedIn) return false
        if (sessionStartedAtMs == null) return true
        return baselineAtMs < sessionStartedAtMs
    }
}

object AutoPausePolicy {

    /**
     * True when a live walk may auto-pause for inactivity.
     *
     * With a step source, [stepIdleMs] decides (GPS movement
     * also counts as activity, so either idle clock being fresh
     * keeps the walk running). Without a step source (activity
     * permission denied / no sensor — Claude M3) missing steps
     * prove nothing: only a GPS track that was moving and then
     * stopped for the whole window may auto-pause, and a walk
     * with neither source never auto-pauses.
     */
    fun shouldAutoPause(
        hasStepSource: Boolean,
        stepIdleMs: Long,
        gpsMovementIdleMs: Long?,
        thresholdMs: Long
    ): Boolean {
        val gpsIdle = gpsMovementIdleMs
        return if (hasStepSource) {
            stepIdleMs > thresholdMs &&
                (gpsIdle == null || gpsIdle > thresholdMs)
        } else {
            gpsIdle != null && gpsIdle > thresholdMs
        }
    }
}

object AutoResumePolicy {
    /** Sustained GPS movement needed to undo an auto-pause. */
    const val GPS_RESUME_DISTANCE_M = 15.0

    /**
     * M3 (Claude 3b7c6f9): the movement must be SUSTAINED, not
     * accumulated forever. Stationary GPS drift emits an accepted
     * point every so often; with no time limit two drift points
     * hours apart summed past [GPS_RESUME_DISTANCE_M] and undid
     * the auto-pause while the walker never moved. Movement only
     * counts inside one [WINDOW_MS] window, and a segment spanning
     * a silence longer than [MAX_SEGMENT_GAP_MS] is a re-baseline
     * (drift/teleport), never counted distance.
     */
    const val WINDOW_MS = 120_000L
    const val MAX_SEGMENT_GAP_MS = 60_000L

    data class Accumulation(val metres: Double, val windowStartedAtMs: Long)

    /**
     * Fold one accepted point-to-point [segmentM] (arriving at
     * [nowMs], [gapMs] after the previous raw point) into the
     * running accumulation. Expired window or over-long gap
     * restarts the window; an over-long-gap segment itself is
     * dropped, so drift after silence starts from zero.
     */
    fun accumulate(
        current: Accumulation,
        segmentM: Double,
        gapMs: Long,
        nowMs: Long
    ): Accumulation {
        if (segmentM <= 0.0 || !segmentM.isFinite()) return current
        if (gapMs < 0L || gapMs > MAX_SEGMENT_GAP_MS) {
            return Accumulation(0.0, nowMs)
        }
        if (current.windowStartedAtMs <= 0L ||
            nowMs - current.windowStartedAtMs > WINDOW_MS
        ) {
            return Accumulation(segmentM, nowMs)
        }
        return Accumulation(current.metres + segmentM, current.windowStartedAtMs)
    }

    fun shouldAutoResume(
        paused: Boolean,
        pausedByAuto: Boolean,
        gpsMovementSincePauseM: Double
    ): Boolean = paused && pausedByAuto &&
        gpsMovementSincePauseM >= GPS_RESUME_DISTANCE_M
}
