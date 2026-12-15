package com.mashy.walkers.data

import java.time.LocalDate

/** Daily / weekly / monthly step ranking periods (Cairo dates). */
enum class LeaderboardPeriod { DAY, WEEK, MONTH }

data class LeaderboardTotals(
    val dayKey: String,
    val dailySteps: Int,
    val weekKey: String,
    val weeklySteps: Int,
    val monthKey: String,
    val monthlySteps: Int
) {
    fun keyFor(period: LeaderboardPeriod): String = when (period) {
        LeaderboardPeriod.DAY -> dayKey
        LeaderboardPeriod.WEEK -> weekKey
        LeaderboardPeriod.MONTH -> monthKey
    }

    fun stepsFor(period: LeaderboardPeriod): Int = when (period) {
        LeaderboardPeriod.DAY -> dailySteps
        LeaderboardPeriod.WEEK -> weeklySteps
        LeaderboardPeriod.MONTH -> monthlySteps
    }
}

object LeaderboardPolicy {
    const val MAX_DAILY_STEPS = 200_000
    const val MAX_WEEKLY_STEPS = 1_000_000
    const val MAX_MONTHLY_STEPS = 3_000_000

    fun totals(today: LocalDate, rowsByDate: Map<String, Int>): LeaderboardTotals {
        val weekStart = Dates.weekStart(today)
        val monthStart = Dates.monthStart(today)
        fun sum(from: LocalDate, to: LocalDate): Int {
            var total = 0L
            var day = from
            while (!day.isAfter(to)) {
                total += (rowsByDate[Dates.format(day)] ?: 0).coerceAtLeast(0)
                day = day.plusDays(1)
            }
            return total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
        return LeaderboardTotals(
            dayKey = Dates.format(today),
            dailySteps = sum(today, today).coerceAtMost(MAX_DAILY_STEPS),
            weekKey = Dates.format(weekStart),
            weeklySteps = sum(weekStart, today).coerceAtMost(MAX_WEEKLY_STEPS),
            monthKey = Dates.monthOf(today),
            monthlySteps = sum(monthStart, today).coerceAtMost(MAX_MONTHLY_STEPS)
        )
    }

    /** Earliest row needed to compute all three totals for [today]. */
    fun rangeStart(today: LocalDate): LocalDate =
        minOf(Dates.weekStart(today), Dates.monthStart(today))
}
