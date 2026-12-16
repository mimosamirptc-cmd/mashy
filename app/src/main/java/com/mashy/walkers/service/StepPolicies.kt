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
     * Opted-in background counting is untouched: its deltas are
     * the day total by design.
     */
    fun shouldRebaseline(
        baselineAtMs: Long,
        sessionStartedAtMs: Long?,
        optedIn: Boolean
    ): Boolean {
        if (optedIn) return false
        if (sessionStartedAtMs == null) return true
        if (baselineAtMs <= 0L) return true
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

    fun shouldAutoResume(
        paused: Boolean,
        pausedByAuto: Boolean,
        gpsMovementSincePauseM: Double
    ): Boolean = paused && pausedByAuto &&
        gpsMovementSincePauseM >= GPS_RESUME_DISTANCE_M
}
