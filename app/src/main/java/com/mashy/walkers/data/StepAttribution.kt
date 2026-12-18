package com.mashy.walkers.data

/**
 * Day attribution for one cumulative hardware-counter delta.
 *
 * TYPE_STEP_COUNTER only reports "steps since boot". A delta is
 * therefore known to have happened somewhere in the interval
 * (baselineAtMs, eventAtMs], not necessarily on the calendar day
 * on which Android happened to deliver it. The old code credited
 * the whole delta to Dates.today() at delivery time. If the
 * service was dead, the phone was dozing, or delivery was batched
 * across Cairo midnight, yesterday evening's steps were dumped
 * into today (Mahmoud, 2026-12-18: 2,979 steps on Friday morning
 * with no movement after midnight, later >4,000 against Samsung
 * Health's ~1,400).
 *
 * Rules, in order:
 *  - No usable interval (missing baseline, clock moved backwards,
 *    non-positive delta): credit nothing; the caller re-baselines.
 *  - Interval inside one Cairo day: all steps belong to that day,
 *    however long the service was dead. The date is known even if
 *    the exact hour is not.
 *  - Interval crosses exactly one Cairo midnight and is short
 *    (<= [CONTINUOUS_CROSSING_MS]): this is continuous walking
 *    across midnight, so split proportionally by the time on each
 *    side. The shares always sum to the delta.
 *  - Interval crosses exactly one Cairo midnight and is long:
 *    a catch-up delta. The counter cannot prove any of it happened
 *    after midnight, so none of it is credited to the new day.
 *    It is preserved on the baseline day instead of being lost;
 *    Health Connect can still top the new day up to its real
 *    total, and DayStepMath's large-excess repair can pull an
 *    overstated background bucket back to the Health Connect
 *    figure. Crediting it to the new day is the bug being fixed.
 *  - Interval crosses more than one midnight: unattributable.
 *    Credit nothing and re-baseline; Health Connect reconciliation
 *    is the only honest recovery for such a span.
 */
object StepAttribution {

    /** One dated share of a sensor delta. */
    data class Allocation(val date: String, val steps: Int)

    /** One dated share of a known walk interval. */
    data class IntervalAllocation(
        val date: String,
        val steps: Int,
        val segmentMs: Long
    )

    /**
     * Longest baseline-to-event interval still treated as
     * continuous walking across midnight. Sensor events normally
     * arrive every few steps while the service is alive; a gap
     * longer than this means delivery was interrupted and the
     * timing inside the interval is unknown.
     */
    const val CONTINUOUS_CROSSING_MS: Long = 15L * 60L * 1000L

    fun allocate(
        delta: Int,
        baselineAtMs: Long,
        eventAtMs: Long
    ): List<Allocation> {
        if (delta <= 0) return emptyList()
        if (baselineAtMs <= 0L || eventAtMs < baselineAtMs) {
            return emptyList()
        }

        val baselineDate = Dates.dateOf(baselineAtMs)
        val eventDate = Dates.dateOf(eventAtMs)
        if (baselineDate == eventDate) {
            return listOf(Allocation(eventDate, delta))
        }

        val baselineDay = Dates.parse(baselineDate)
        val eventDay = Dates.parse(eventDate)
        // More than one midnight inside the interval: the steps
        // could belong to any of several days.
        if (eventDay != baselineDay.plusDays(1)) return emptyList()

        val gapMs = eventAtMs - baselineAtMs
        if (gapMs > CONTINUOUS_CROSSING_MS) {
            // Catch-up across midnight: never inflate the new day
            // with steps that cannot be proven to belong to it.
            return listOf(Allocation(baselineDate, delta))
        }

        val midnightMs = eventDay.atStartOfDay(Dates.CAIRO)
            .toInstant().toEpochMilli()
        val beforeMs = (midnightMs - baselineAtMs).coerceIn(0L, gapMs)
        // Nearest-step proportional split; the two shares always
        // sum to the delta exactly.
        val beforeSteps = if (gapMs <= 0L) {
            0
        } else {
            ((delta.toLong() * beforeMs + gapMs / 2L) / gapMs)
                .toInt().coerceIn(0, delta)
        }
        val afterSteps = delta - beforeSteps
        return buildList {
            if (beforeSteps > 0) add(Allocation(baselineDate, beforeSteps))
            if (afterSteps > 0) add(Allocation(eventDate, afterSteps))
        }
    }

    /**
     * Split a known walk interval across every Cairo date it
     * touches, proportionally by elapsed time in each date.
     * Unlike a background catch-up delta, a live/detected walk has
     * known start/end instants, so a walk spanning two midnights
     * must give the middle day its share instead of dumping the
     * remainder on the end date. Shares sum to [steps] exactly;
     * zero-step walks still return their dated segments so active
     * duration can be split the same way.
     */
    fun splitInterval(
        steps: Int,
        startedAtMs: Long,
        endedAtMs: Long
    ): List<IntervalAllocation> {
        val safeSteps = steps.coerceAtLeast(0)
        if (endedAtMs <= startedAtMs) {
            return listOf(
                IntervalAllocation(
                    date = Dates.dateOf(startedAtMs),
                    steps = safeSteps,
                    segmentMs = 0L
                )
            )
        }
        val totalMs = endedAtMs - startedAtMs
        val result = mutableListOf<IntervalAllocation>()
        var cursorMs = startedAtMs
        var allocatedSteps = 0
        while (cursorMs < endedAtMs) {
            val date = Dates.dateOf(cursorMs)
            val nextMidnightMs = Dates.parse(date).plusDays(1)
                .atStartOfDay(Dates.CAIRO).toInstant().toEpochMilli()
            val segmentEndMs = minOf(endedAtMs, nextMidnightMs)
            val cumulativeMs = segmentEndMs - startedAtMs
            val cumulativeSteps = if (segmentEndMs == endedAtMs) {
                safeSteps
            } else {
                ((safeSteps.toLong() * cumulativeMs + totalMs / 2L) /
                    totalMs).toInt().coerceIn(allocatedSteps, safeSteps)
            }
            result += IntervalAllocation(
                date = date,
                steps = cumulativeSteps - allocatedSteps,
                segmentMs = segmentEndMs - cursorMs
            )
            allocatedSteps = cumulativeSteps
            cursorMs = segmentEndMs
        }
        return result
    }
}
