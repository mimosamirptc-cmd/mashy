package com.mashy.walkers.data

/**
 * Automatic workout detection (Phase 2) — pure Kotlin, no Android
 * dependencies, like [HealthMath] / [Levels].
 *
 * A bout is one stretch of continuous stepping, fed one banked step
 * delta at a time by the tracking service (live-walk AND background
 * deltas — detection runs whenever step counting runs, not only
 * during live walks). The detector only ever reports real counted
 * steps: no fake data, no simulated sessions, nothing is invented.
 *
 * Rules (each is one rule, in order):
 *
 * 1. A bout starts on the first step event after no bout is open.
 *    Its start is that event's time; its step count is that delta.
 * 2. A gap with no steps LONGER than [Constants.AUTO_PAUSE_NO_STEP_MS]
 *    (60 s, the same threshold as live-walk auto-pause) ENDS the bout.
 *    A gap of exactly 60 s does not end it — the rule is "longer
 *    than", matching the auto-pause checker's `idleFor > ...` test.
 *    Ending a bout emits nothing for it unless rule 3 already fired:
 *    a bout that stopped before 10 minutes never suggests anything
 *    (a 9:59 bout emits nothing; a 61 s gap ends a short bout with
 *    no suggestion).
 * 3. A bout that reaches 10 minutes of continuous stepping
 *    ([MIN_BOUT_MS] = 600_000 ms) EMITS exactly one suggestion for
 *    that bout, at the step event that crosses the 10-minute mark.
 *    The suggestion covers the bout from its start up to that
 *    crossing event — a walk that keeps going past 10 minutes is
 *    still ONE suggestion for its first 10 minutes, never a second
 *    one: the [suggested] flag is the first guard, and the
 *    repository's dedupe on startedAtMs is the second. (Trade-off,
 *    stated plainly: a 25-minute walk suggests a 10-minute walk;
 *    the steps after the crossing stay in the day total and in the
 *    live walk if one is running — they are never lost, they just
 *    are not part of the suggested walk. Emitting at the crossing,
 *    rather than waiting for the bout to end, is what lets the
 *    suggestion appear while the user is still walking, and what
 *    makes the persisted suggested flag load-bearing: a service
 *    restart mid-bout must not re-emit for the same bout.)
 * 4. Kind by cadence = steps / bout minutes at the crossing event:
 *    >= [RUN_CADENCE_SPM] (140 steps/min) is "RUN", anything below
 *    is "WALK". The 140 boundary sits between walking (~100–130
 *    spm) and running (~150+ spm). Worked: 1,200 steps over 10 min
 *    = 120 spm -> WALK; 1,500 steps over 10 min = 150 spm -> RUN.
 * 5. Duplicate / zero deltas (delta <= 0: a repeated sensor value,
 *    a reboot re-sync) are ignored entirely — they add no steps and
 *    they do not extend the bout, so they can neither invent steps
 *    nor keep a dead bout alive. An event dated before the last
 *    step event is ignored the same way (clock moved back, never
 *    rewind a bout).
 * 6. [onIdle] ends a bout that has been step-free for longer than
 *    the gap (rule 2) when no further step event arrives to end it
 *    — e.g. the user stops walking for good. It never emits: a bout
 *    that reached 10 minutes already emitted under rule 3, and a
 *    shorter one has nothing to suggest. It returns true when it
 *    actually ended a bout, so the caller knows the persisted state
 *    changed and is worth rewriting.
 * 7. Persistence: [snapshot] / [restore] carry the whole bout
 *    (start ms, steps, last-step ms, suggested flag) so a service
 *    restart does not lose an in-progress bout. A corrupt or absent
 *    snapshot (non-positive start, non-positive steps, last step
 *    before the start) restores to no bout — a fresh start, never
 *    an invented one.
 *
 * The detector never auto-logs anything: it only hands the caller a
 * [DetectedBout], and saving it as a walk is always the user's tap
 * on the History screen.
 */
class WorkoutDetector {

    companion object {
        /** A bout must step continuously for at least this long to suggest. */
        const val MIN_BOUT_MS = 600_000L
        /** Cadence at/above which a bout is a run (steps per minute). */
        const val RUN_CADENCE_SPM = 140.0
    }

    /** A bout the detector has emitted for its caller to persist. */
    data class DetectedBout(
        val startedAtMs: Long,
        val endedAtMs: Long,
        val steps: Int,
        /** "WALK" or "RUN" — the same values the repository stores. */
        val kind: String
    )

    /** Persistable bout state (see rule 7). Null start = no bout open. */
    data class BoutState(
        val startedAtMs: Long,
        val steps: Int,
        val lastStepMs: Long,
        val suggested: Boolean
    )

    private var boutStartMs: Long = 0L
    private var boutSteps: Int = 0
    private var lastStepMs: Long = 0L
    private var suggested: Boolean = false

    /** True while a bout is open. */
    val hasBout: Boolean get() = boutStartMs > 0L

    /**
     * Feed one banked step delta, dated [nowMs] (the sensor event's
     * arrival time). Returns the emitted [DetectedBout] when this
     * event crosses the 10-minute mark (rule 3), null otherwise —
     * including when the event ends a previous bout (rule 2) and
     * starts a fresh one: the old bout never suggests on ending.
     */
    fun onSteps(nowMs: Long, delta: Int): DetectedBout? {
        // Rule 5: duplicate / zero deltas invent nothing, extend nothing.
        if (delta <= 0 || nowMs <= 0L) return null
        if (hasBout) {
            // Rule 5: an event dated before the last step is ignored,
            // never rewinding the bout.
            if (nowMs < lastStepMs) return null
            if (nowMs - lastStepMs > Constants.AUTO_PAUSE_NO_STEP_MS) {
                // Rule 2: the gap ends the old bout with no suggestion
                // (it either already suggested under rule 3, or it
                // stopped before 10 minutes and has nothing to say).
                // This event starts the fresh bout below.
                reset()
            } else {
                boutSteps += delta
                lastStepMs = nowMs
                // Rule 3: exactly one emission per bout, at the
                // crossing event. The flag is set before returning so
                // a later step in the same bout can never re-emit.
                if (!suggested && nowMs - boutStartMs >= MIN_BOUT_MS) {
                    suggested = true
                    return DetectedBout(
                        startedAtMs = boutStartMs,
                        endedAtMs = nowMs,
                        steps = boutSteps,
                        kind = kindFor(boutSteps, nowMs - boutStartMs)
                    )
                }
                return null
            }
        }
        // No bout open (or the old one just ended on a gap): this
        // event starts a fresh bout. One event alone is 0 ms long, so
        // it can never cross the 10-minute mark here.
        boutStartMs = nowMs
        boutSteps = delta
        lastStepMs = nowMs
        suggested = false
        return null
    }

    /**
     * No steps have arrived: end a bout that has been step-free for
     * longer than the gap (rule 6). Never emits. Returns true when a
     * bout was actually ended (persisted state changed).
     */
    fun onIdle(nowMs: Long): Boolean {
        if (!hasBout) return false
        if (nowMs < lastStepMs) return false
        if (nowMs - lastStepMs > Constants.AUTO_PAUSE_NO_STEP_MS) {
            reset()
            return true
        }
        return false
    }

    /** The current bout as persistable state, or null when no bout is open. */
    fun snapshot(): BoutState? =
        if (!hasBout) null else BoutState(boutStartMs, boutSteps, lastStepMs, suggested)

    /**
     * Restore a persisted bout (rule 7). A null or corrupt snapshot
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
        suggested = state.suggested
    }

    private fun reset() {
        boutStartMs = 0L
        boutSteps = 0
        lastStepMs = 0L
        suggested = false
    }

    /**
     * Rule 4: cadence = steps / bout minutes. [durationMs] is always
     * >= [MIN_BOUT_MS] at the only call site, so the divisor is
     * never zero; the guard is belt-and-braces for any future caller.
     */
    private fun kindFor(steps: Int, durationMs: Long): String {
        if (durationMs <= 0L) return "WALK"
        val minutes = durationMs / 60_000.0
        val cadence = steps / minutes
        return if (cadence >= RUN_CADENCE_SPM) "RUN" else "WALK"
    }
}
