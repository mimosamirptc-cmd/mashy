package com.mashy.walkers.data

import java.time.LocalDate

/**
 * Streak engine (web parity): walks history chronologically, grants one
 * freeze per month (max [Constants.MAX_STREAK_FREEZES]), and actually
 * CONSUMES a freeze on a missed day inside a running streak.
 *
 * A day counts as "goal met" when steps >= that day's goal.
 */
object Streak {

    data class Result(
        val currentStreak: Int,
        val longestStreak: Int,
        /** freezes left after the simulation */
        val freezesLeft: Int
    )

    /**
     * Simulates a streak over [days] (sorted ascending, date to goal-met).
     * One freeze is granted for each new calendar month encountered in
     * [days] (up to [Constants.MAX_STREAK_FREEZES] held at once).
     *
     * A missed day BEFORE any goal-met day consumes no freeze and breaks
     * nothing — there is no streak yet to protect. Only a missed day
     * AFTER a streak has started consumes a freeze (if one is held; the
     * day still counts towards the streak length) or breaks the streak
     * (if none is held).
     *
     * @param days sorted ascending list of (date, goalMet)
     * @param startingFreezes freezes held at the start of [days]
     */
    fun simulate(
        days: List<Pair<LocalDate, Boolean>>,
        startingFreezes: Int
    ): Result {
        var balance = startingFreezes
        var grantedMonth = ""
        var current = 0
        var longest = 0
        var inStreak = false
        for ((date, met) in days) {
            val month = Dates.monthOf(date)
            if (month != grantedMonth) {
                grantedMonth = month
                balance = minOf(Constants.MAX_STREAK_FREEZES, balance + 1)
            }
            if (met) {
                current++
                inStreak = true
                longest = maxOf(longest, current)
            } else {
                if (inStreak && balance > 0) {
                    // Freeze covers the missed day: streak survives AND the
                    // day still counts towards the streak length (web parity:
                    // a 120-day run with one freeze-covered day per month is
                    // still a 120-day streak).
                    balance -= 1
                    current++
                    longest = maxOf(longest, current)
                } else if (inStreak) {
                    current = 0
                    inStreak = false
                }
                // Missed day before any streak started: nothing to protect.
            }
        }
        return Result(current, longest, balance)
    }

    /**
     * Convenience: simulate from daily-step rows (date -> steps, goal).
     * Missing days inside the range count as 0 steps (goal not met). A
     * gap at the START of the range — before the first goal-met day —
     * consumes no freeze and breaks nothing, because no streak exists
     * yet to protect; only a gap after a streak has started consumes a
     * freeze or breaks it (see [simulate]). [periodStart], when given,
     * is the first simulated day — pass the viewed period's start, not
     * the first recorded row, or unrecorded days at the period start are
     * silently skipped. Without it the simulation starts at the earliest
     * row (the legacy behaviour used by
     * [com.mashy.walkers.data.Repository.computeStreak], where there is
     * no viewed period). Callers that want "no data at all → no streak
     * line" must check rows.isEmpty() themselves: an all-missed range
     * still returns a Result (0 days, freezes granted for its months).
     */
    fun fromDailySteps(
        rows: List<DailyStepEntity>,
        startingFreezes: Int = 1,
        today: LocalDate,
        periodStart: LocalDate? = null
    ): Result {
        val map = rows.associate { Dates.parse(it.date) to (it.steps >= it.goal) }
        val firstRow = rows.minOfOrNull { Dates.parse(it.date) }
        val first = listOfNotNull(periodStart, firstRow).minOrNull() ?: today
        val days = mutableListOf<Pair<LocalDate, Boolean>>()
        var d = first
        while (!d.isAfter(today)) {
            days += d to (map[d] ?: false)
            d = d.plusDays(1)
        }
        return simulate(days, startingFreezes)
    }
}
