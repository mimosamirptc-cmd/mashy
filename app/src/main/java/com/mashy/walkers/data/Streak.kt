package com.mashy.walkers.data

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

/**
 * Streak engine (web parity): walks history chronologically, grants one
 * freeze per month (max [Constants.MAX_STREAK_FREEZES]), and actually
 * CONSUMES a freeze on a missed day inside a running streak.
 *
 * A day counts as "goal met" when steps >= that day's goal and the
 * goal is positive (a legacy row with goal <= 0 never counts as met).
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
     *
     * B1 / QA #4: [today] is still in progress, so it is NOT simulated
     * as a missed day — the simulation runs up to yesterday, and today
     * is added only when its goal is already met. This morning the
     * streak therefore still shows yesterday's number and no freeze is
     * spent on a day that has not finished. [periodEnd] (default
     * [today]) is the last day of a viewed period: a period that ended
     * before today is complete, so all of its days — including its
     * last — are simulated normally; only a period reaching today
     * gets the in-progress treatment.
     */
    fun fromDailySteps(
        rows: List<DailyStepEntity>,
        startingFreezes: Int = 1,
        today: LocalDate,
        periodStart: LocalDate? = null,
        periodEnd: LocalDate = today
    ): Result {
        // Round 24 LOW-4: a DB restored from a pre-round-22 backup can
        // still hold a daily_steps row whose date does not parse — the
        // import guard only stops NEW bad rows. Dates.parse throws on
        // such a row, which used to fail every streak computation:
        // ReminderWorker.doWork only catches it in its outer try, so
        // the reminder + freeze refresh silently never ran. Skip
        // unparseable rows here, mirroring Repository.isValidBackupDate,
        // so every consumer benefits. No caller depends on the throw
        // (Repository.computeStreak and ReportScreen both treat the
        // result as data; ReportScreen catches exceptions itself).
        val validRows = rows.filter { isStrictDate(it.date) }
        // A legacy row can carry goal <= 0 (pre-round-24 hand-edited
        // backup; import clamps now, no backfill) — 0 >= 0 must not
        // count as goal-met, so require a positive goal.
        val map = validRows.associate { Dates.parse(it.date) to (it.goal > 0 && it.steps >= it.goal) }
        val firstRow = validRows.minOfOrNull { Dates.parse(it.date) }
        // Round 44: [periodStart], when given, IS the first simulated
        // day (see KDoc) — never start before it, even if a row
        // predates it. Behaviourally identical for both current
        // callers: ReportScreen passes rows already range-filtered
        // to [periodStart, periodEnd], and computeStreak passes none.
        val first = periodStart ?: firstRow ?: today
        // B1 / QA #4: complete days only. A period reaching today
        // simulates up to yesterday; today joins only if already met.
        // A period that ended before today simulates every day.
        val reachesToday = !periodEnd.isBefore(today)
        val lastComplete = if (reachesToday) today.minusDays(1) else periodEnd
        val days = mutableListOf<Pair<LocalDate, Boolean>>()
        var d = first
        while (!d.isAfter(lastComplete)) {
            days += d to (map[d] ?: false)
            d = d.plusDays(1)
        }
        val todayMet = reachesToday && !today.isBefore(first) && map[today] == true
        if (todayMet) {
            days += today to true
        }
        val result = simulate(days, startingFreezes)
        // Today in progress must not consume a freeze or break the
        // streak (above), but its monthly freeze grant is still due:
        // on the 1st, the morning balance includes the new month's
        // freeze, exactly as it will once today's goal is met (when
        // simulate grants it for today's month). Without this the
        // balance would jump by one mid-day for no reason.
        val grantDue = reachesToday && !todayMet && !today.isBefore(first) &&
            (days.isEmpty() || Dates.monthOf(days.last().first) != Dates.monthOf(today))
        return if (grantDue) {
            result.copy(
                freezesLeft = minOf(Constants.MAX_STREAK_FREEZES, result.freezesLeft + 1)
            )
        } else {
            result
        }
    }

    /**
     * Strict yyyy-MM-dd check, mirroring
     * Repository.isValidBackupDate: exact shape plus ISO_LOCAL_DATE,
     * which rejects a day-of-month the month does not have (unlike
     * Dates.parse's SMART resolve, which would collapse "2026-02-30"
     * onto 2026-02-28 instead of throwing).
     */
    private fun isStrictDate(date: String): Boolean {
        if (!Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(date)) return false
        return try {
            LocalDate.parse(date, DateTimeFormatter.ISO_LOCAL_DATE.withResolverStyle(ResolverStyle.STRICT))
            true
        } catch (_: Exception) {
            false
        }
    }
}
