package com.mashy.walkers.data

/**
 * B1 / QA #1: Health Connect double-count fix — pure Kotlin, no
 * Android dependencies, like [Streak] / [WorkoutDetector].
 *
 * The built-in sensor and Health Connect count THE SAME steps, so a
 * day's total is never their sum:
 *
 *     total = max(builtIn + manual, hcTotal)
 *
 * where builtIn = liveWalkSteps + backgroundSteps. The stored
 * [Buckets.health] bucket is only the part of the HC total that the
 * phone has not counted itself yet:
 *
 *     health = max(0, hcTotal - (live + background + manual))
 *
 * recomputed from scratch on every sync — it may SHRINK when HC
 * reports less than before or the built-in counter has caught up.
 *
 * When a later sensor / live-walk (or manual) delta arrives, it is
 * absorbed into the health bucket first: those steps were already
 * in the total via the HC import, so counting them again on top is
 * exactly the QA #1 double count (sync 9,000 after 5,000 built-in,
 * then the sensor catches up 4,000 and the total must stay 9,000,
 * not become 13,000). Only the part of the delta beyond the health
 * bucket grows the total.
 *
 * Invariant: [Buckets.total] is always the sum of the four buckets,
 * so the backup import's bucket-sum validation keeps holding.
 */
object DayStepMath {

    /** The four per-source buckets of one day row. All values >= 0. */
    data class Buckets(
        val live: Int = 0,
        val background: Int = 0,
        val manual: Int = 0,
        val health: Int = 0
    ) {
        /** Steps the phone counted itself (live walk + background). */
        val builtIn: Int get() = live + background

        /** Everything except the HC-imported remainder. */
        val nonHealth: Int get() = live + background + manual

        val total: Int get() = nonHealth + health
    }

    /** Which non-health bucket a delta belongs to. */
    enum class DeltaBucket { LIVE, BACKGROUND, MANUAL }

    /**
     * Recompute the health bucket from an HC day total. The result's
     * total is max(builtIn + manual, hcTotal): when the built-in
     * counter is already ahead of HC nothing changes (health = 0,
     * total untouched); when HC is ahead only the difference is
     * held in [Buckets.health]. A negative [hcTotal] (corrupt read)
     * is treated as 0, which can only shrink health to 0 — it never
     * removes built-in or manual steps.
     */
    fun sync(
        current: Buckets,
        hcTotal: Int,
        unbankedLiveSteps: Int = 0
    ): Buckets {
        // A live walk's steps are not in the day row until Finish,
        // but Health Connect already includes them in its total.
        // They must therefore reduce the health remainder now;
        // otherwise Finish banks the same walk a second time.
        // The stored total still excludes the unbanked walk until
        // Finish moves it into the live bucket (absorbing any
        // health remainder first).
        val accounted = current.nonHealth + unbankedLiveSteps.coerceAtLeast(0)
        val health = maxOf(0, hcTotal.coerceAtLeast(0) - accounted)
        return current.copy(health = health)
    }

    /**
     * Bank one non-health delta into [bucket], absorbing it into the
     * health bucket first (see class KDoc). The bucket itself always
     * grows by the full delta — the steps really were counted by
     * that source — while health shrinks by the absorbed part, so
     * the total grows only by delta - absorbed. A non-positive
     * delta changes nothing.
     */
    fun addDelta(current: Buckets, delta: Int, bucket: DeltaBucket): Buckets {
        if (delta <= 0) return current
        val absorbed = minOf(delta, current.health)
        val grown = when (bucket) {
            DeltaBucket.LIVE -> current.copy(live = current.live + delta)
            DeltaBucket.BACKGROUND -> current.copy(background = current.background + delta)
            DeltaBucket.MANUAL -> current.copy(manual = current.manual + delta)
        }
        return grown.copy(health = current.health - absorbed)
    }
}
