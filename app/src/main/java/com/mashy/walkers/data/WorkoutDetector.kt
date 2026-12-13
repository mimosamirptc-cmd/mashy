package com.mashy.walkers.data

/**
 * Automatic workout detection (Phase 2, B1 / QA #7 + #8) — pure
 * Kotlin, no Android dependencies, like [HealthMath] / [Levels].
 *
 * A bout is one stretch of continuous stepping, fed one banked
 * BACKGROUND step delta at a time by the tracking service. Live-walk
 * deltas never reach the detector (the live walk is already the
 * record). The detector only ever reports real counted steps: no
 * fake data, no simulated sessions, nothing is invented.
 *
 * Rules (each is one rule, in order):
 *
 * 1. A bout starts on the first step event after no bout is open.
 *    Its start is that event's time; its step count is that delta.
 * 2. A gap with no steps LONGER than [Constants.AUTO_PAUSE_NO_STEP_MS]
 *    (60 s, the same threshold as live-walk auto-pause) ENDS the
 *    bout. A gap of exactly 60 s does not end it — the rule is
 *    "longer than", matching the auto-pause checker's test. The gap
 *    is observed either by the next step event ([onSteps]) or by
 *    the idle ticker ([onIdle]) when no further steps arrive.
 * 3. Exactly ONE suggestion is emitted per bout, and only when the
 *    bout ENDS (rule 2) — never at the 10-minute mark. The
 *    suggestion covers the WHOLE bout: start, last step time, and
 *    every step in between. (QA #7: emitting at 10 minutes froze a
 *    40-minute walk as a 10-minute suggestion.) A bout that ends
 *    before qualifying emits nothing, and a bout still in progress
 *    emits nothing yet, however long it has run.
 * 4. A bout qualifies only when BOTH hold over the whole bout:
 *    duration (last step − first step) >= [MIN_BOUT_MS] (10 min)
 *    AND average cadence >= [MIN_CADENCE_SPM] (60 steps/min).
 *    (QA #8: without the cadence floor, one step every 50 s around
 *    the house for 11 minutes suggested a "walk" of 13 steps.)
 * 5. Kind by average cadence over the whole bout:
 *    >= [RUN_CADENCE_SPM] (140 steps/min) is "RUN", anything below
 *    (but at/above the floor) is "WALK". The 140 boundary sits
 *    between walking (~100–130 spm) and running (~150+ spm).
 * 6. Duplicate / zero deltas (delta <= 0: a repeated sensor value,
 *    a reboot re-sync) are ignored entirely — they add no steps,
 *    they do not extend the bout, and they do not end it either, so
 *    they can neither invent steps nor keep a dead bout alive nor
 *    trigger its suggestion early. An event dated before the last
 *    step event is ignored the same way (clock moved back, never
 *    rewind a bout).
 * 7. [onIdle] ends a bout that has been step-free for longer than
 *    the gap when no further step event arrives to end it — e.g.
 *    the user stops walking for good — and returns its suggestion
 *    when it qualifies (rule 3), null otherwise. It is also what
 *    closes a bout restored after a service restart that has been
 *    idle since before the restart.
 * 8. Persistence: [snapshot] / [restore] carry the whole bout
 *    (start ms, steps, last-step ms) so a service restart does not
 *    lose an in-progress bout: it either continues with the next
 *    steps or ends via [onIdle] and emits its one suggestion then.
 *    A corrupt or absent snapshot (non-positive start, non-positive
 *    steps, last step before the start) restores to no bout — a
 *    fresh start, never an invented one.
 *
 * The detector never auto-logs anything: it only hands the caller a
 * [DetectedBout], and saving it as a walk is always the user's tap
 * on the History screen.
 */
class WorkoutDetector {

    companion object {
        /** Legacy minimum, kept for callers/tests; qualification is steps. */
        const val MIN_BOUT_MS = 600_000L
        /** Mahmoud: a continuous bout over 500 steps is a walk. */
        const val MIN_BOUT_STEPS = 501
        /** Average cadence floor: below this it is pottering, not a workout. */
        const val MIN_CADENCE_SPM = 60.0
        /** Cadence at/above which a bout is a run (steps per minute). */
        const val RUN_CADENCE_SPM = 140.0
    }

    /** A finished bout the detector has emitted for its caller to persist. */
    data class DetectedBout(
        val startedAtMs: Long,
        val endedAtMs: Long,
        val steps: Int,
        /** "WALK" or "RUN" — the same values the repository stores. */
        val kind: String
    )

    /** Persistable bout state (see rule 8). */
    data class BoutState(
        val startedAtMs: Long,
        val steps: Int,
        val lastStepMs: Long
    )

    private var boutStartMs: Long = 0L
    private var boutSteps: Int = 0
    private var lastStepMs: Long = 0L

    /** True while a bout is open. */
    val hasBout: Boolean get() = boutStartMs > 0L

    /**
     * Feed one banked background step delta, dated [nowMs] (the
     * sensor event's arrival time). Returns the PREVIOUS bout's
     * suggestion when this event's gap ended that bout and it
     * qualified (rules 2–4) — this event then starts a fresh bout.
     * Returns null in every other case, including while a long bout
     * is still in progress: emission happens at bout end only.
     */
    fun onSteps(nowMs: Long, delta: Int): DetectedBout? {
        // Rule 6: duplicate / zero deltas invent nothing, extend
        // nothing, end nothing.
        if (delta <= 0 || nowMs <= 0L) return null
        var emitted: DetectedBout? = null
        if (hasBout) {
            // Rule 6: an event dated before the last step is ignored,
            // never rewinding the bout.
            if (nowMs < lastStepMs) return null
            if (nowMs - lastStepMs > Constants.AUTO_PAUSE_NO_STEP_MS) {
                // Rule 2: the gap ends the old bout; rule 3 emits its
                // one suggestion now, covering the whole bout. This
                // event starts the fresh bout below.
                emitted = finishBout()
            } else {
                boutSteps += delta
                lastStepMs = nowMs
                return null
            }
        }
        // No bout open (or the old one just ended on a gap): this
        // event starts a fresh bout.
        boutStartMs = nowMs
        boutSteps = delta
        lastStepMs = nowMs
        return emitted
    }

    /**
     * No steps have arrived: end a bout that has been step-free for
     * longer than the gap (rule 7) and return its suggestion when it
     * qualifies, null when there is no bout, the gap has not elapsed
     * yet, or the bout does not qualify. The caller persists the
     * cleared state whenever a bout was open before the call and
     * [hasBout] is false after it.
     */
    fun onIdle(nowMs: Long): DetectedBout? {
        if (!hasBout) return null
        if (nowMs < lastStepMs) return null
        if (nowMs - lastStepMs > Constants.AUTO_PAUSE_NO_STEP_MS) {
            return finishBout()
        }
        return null
    }

    /**
     * Close the open bout and return its suggestion when it
     * qualifies (rules 3–5), null otherwise. Always resets, so a
     * bout can emit at most once.
     */
    private fun finishBout(): DetectedBout? {
        val startedAtMs = boutStartMs
        val endedAtMs = lastStepMs
        val steps = boutSteps
        reset()
        val durationMs = endedAtMs - startedAtMs
        if (steps < MIN_BOUT_STEPS || durationMs <= 0L) return null
        val cadence = steps / (durationMs / 60_000.0)
        if (cadence < MIN_CADENCE_SPM) return null
        return DetectedBout(
            startedAtMs = startedAtMs,
            endedAtMs = endedAtMs,
            steps = steps,
            kind = if (cadence >= RUN_CADENCE_SPM) "RUN" else "WALK"
        )
    }

    /** The current bout as persistable state, or null when no bout is open. */
    fun snapshot(): BoutState? =
        if (!hasBout) null else BoutState(boutStartMs, boutSteps, lastStepMs)

    /**
     * Restore a persisted bout (rule 8). A null or corrupt snapshot
     * restores to no bout — a fresh start, never an invented one.
     */
    fun restore(state: BoutState?) {
        reset()
        if (state == null) return
        if (state.startedAtMs <= 0L) return
        if (state.steps <= 0) return
        if (state.lastStepMs < state.startedAtMs) return
        boutStartMs = state.startedAtMs
        boutSteps = state.steps
        lastStepMs = state.lastStepMs
    }

    private fun reset() {
        boutStartMs = 0L
        boutSteps = 0
        lastStepMs = 0L
    }
}
