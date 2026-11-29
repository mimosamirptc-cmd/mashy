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
     * @param days sorted ascending list of (date, goalMet)
     * @param startingFreezes freezes held at the start of [days]
     * @param startMonth yyyy-MM of the first day (a grant is given for it)
     */
    fun simulate(
        days: List<Pair<LocalDate, Boolean>>,
        startingFreezes: Int,
        startMonth: String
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

    /** Convenience: simulate from daily-step rows (date -> steps, goal). */
    fun fromDailySteps(
        rows: List<DailyStepEntity>,
        startingFreezes: Int = 1,
        today: LocalDate
    ): Result {
        val map = rows.associate { Dates.parse(it.date) to (it.steps >= it.goal) }
        val first = rows.minOfOrNull { Dates.parse(it.date) } ?: today
        val days = mutableListOf<Pair<LocalDate, Boolean>>()
        var d = first
        while (!d.isAfter(today)) {
            days += d to (map[d] ?: false)
            d = d.plusDays(1)
        }
        return simulate(days, startingFreezes, Dates.monthOf(first))
    }
}
