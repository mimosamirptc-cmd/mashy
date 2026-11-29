package com.mashy.walkers.data

/**
 * Levels and badges, generated endlessly (web Build 24 parity).
 * Named levels end at 10,000 km; beyond that thresholds keep growing x1.5
 * as "Eternal walker +N". Badges also generate endlessly past the fixed tiers.
 */
object Levels {

    data class Level(val index: Int, val name: String, val thresholdKm: Double)

    private val NAMED = listOf(
        0.0 to "New walker",
        5.0 to "First steps",
        25.0 to "Getting going",
        50.0 to "Steady walker",
        100.0 to "Regular",
        250.0 to "Committed",
        500.0 to "Strong walker",
        1_000.0 to "Kilometre hunter",
        2_000.0 to "Golden legend",
        5_000.0 to "Marathon soul",
        10_000.0 to "Eternal walker"
    )

    /** Threshold for level [index] (0-based). Endless past the named table. */
    fun thresholdKm(index: Int): Double {
        if (index < NAMED.size) return NAMED[index].first
        var t = 10_000.0
        repeat(index - NAMED.size + 1) { t *= 1.5 }
        return t
    }

    fun levelName(index: Int): String {
        if (index < NAMED.size) return NAMED[index].second
        return "Eternal walker +${index - NAMED.size + 1}"
    }

    fun levelFor(totalKm: Double): Level {
        var idx = 0
        while (thresholdKm(idx + 1) <= totalKm) idx++
        return Level(idx, levelName(idx), thresholdKm(idx))
    }

    fun nextLevelFor(totalKm: Double): Level {
        val cur = levelFor(totalKm)
        val next = cur.index + 1
        return Level(next, levelName(next), thresholdKm(next))
    }

    data class Badge(val id: String, val name: String, val description: String)

    /** Fixed tiers + endless generated tiers. Returns all badges earned. */
    fun badgesFor(
        totalKm: Double,
        bestStreakDays: Int,
        currentStreakDays: Int,
        totalWalks: Int
    ): List<Badge> {
        val earned = mutableListOf<Badge>()
        // Streak badges
        val streakTiers = listOf(3, 7, 14, 30, 60, 90, 180, 365, 730, 1_000)
        for (t in streakTiers) {
            if (bestStreakDays >= t) earned += Badge("streak-$t", "$t-day streak", "Reach a $t-day streak")
        }
        var nextStreak = 1_500
        while (bestStreakDays >= nextStreak) {
            earned += Badge("g-streak-$nextStreak", "$nextStreak-day streak", "Reach a $nextStreak-day streak")
            nextStreak = (nextStreak * 1.5).toInt()
        }
        // Distance badges
        val kmTiers = listOf(1.0, 5.0, 25.0, 50.0, 100.0, 250.0, 500.0, 1_000.0, 2_500.0, 5_000.0, 10_000.0, 25_000.0)
        for (t in kmTiers) {
            if (totalKm >= t) earned += Badge("km-${t.toInt()}", "${t.toInt()} km walked", "Walk ${t.toInt()} km in total")
        }
        var nextKm = 37_500.0
        while (totalKm >= nextKm) {
            earned += Badge("g-km-${nextKm.toInt()}", "${nextKm.toInt()} km walked", "Walk ${nextKm.toInt()} km in total")
            nextKm *= 1.5
        }
        // Walk-count badges
        val walkTiers = listOf(1, 10, 25, 50, 100, 250, 500)
        for (t in walkTiers) {
            if (totalWalks >= t) earned += Badge("walks-$t", "$t walks", "Finish $t walks")
        }
        var nextWalks = 750
        while (totalWalks >= nextWalks) {
            earned += Badge("g-walks-$nextWalks", "$nextWalks walks", "Finish $nextWalks walks")
            nextWalks = (nextWalks * 1.5).toInt()
        }
        // First buddy walk
        if (totalWalks >= 1) earned += Badge("first-walk", "First walk", "Finish your first walk")
        return earned
    }

    /** All badge ids the user could ever earn (for display grids) — fixed tiers only. */
    fun allFixedBadges(): List<Badge> = listOf(
        Badge("streak-3", "3-day streak", "Reach a 3-day streak"),
        Badge("streak-7", "7-day streak", "Reach a 7-day streak"),
        Badge("streak-14", "14-day streak", "Reach a 14-day streak"),
        Badge("streak-30", "30-day streak", "Reach a 30-day streak"),
        Badge("streak-60", "60-day streak", "Reach a 60-day streak"),
        Badge("streak-90", "90-day streak", "Reach a 90-day streak"),
        Badge("streak-180", "180-day streak", "Reach a 180-day streak"),
        Badge("streak-365", "365-day streak", "Reach a 365-day streak"),
        Badge("streak-730", "730-day streak", "Reach a 730-day streak"),
        Badge("streak-1000", "1000-day streak", "Reach a 1000-day streak"),
        Badge("km-1", "1 km walked", "Walk 1 km in total"),
        Badge("km-5", "5 km walked", "Walk 5 km in total"),
        Badge("km-25", "25 km walked", "Walk 25 km in total"),
        Badge("km-50", "50 km walked", "Walk 50 km in total"),
        Badge("km-100", "100 km walked", "Walk 100 km in total"),
        Badge("km-250", "250 km walked", "Walk 250 km in total"),
        Badge("km-500", "500 km walked", "Walk 500 km in total"),
        Badge("km-1000", "1000 km walked", "Walk 1000 km in total"),
        Badge("km-2500", "2500 km walked", "Walk 2500 km in total"),
        Badge("km-5000", "5000 km walked", "Walk 5000 km in total"),
        Badge("km-10000", "10000 km walked", "Walk 10000 km in total"),
        Badge("km-25000", "25000 km walked", "Walk 25000 km in total"),
        Badge("walks-1", "1 walk", "Finish 1 walk"),
        Badge("walks-10", "10 walks", "Finish 10 walks"),
        Badge("walks-25", "25 walks", "Finish 25 walks"),
        Badge("walks-50", "50 walks", "Finish 50 walks"),
        Badge("walks-100", "100 walks", "Finish 100 walks"),
        Badge("walks-250", "250 walks", "Finish 250 walks"),
        Badge("walks-500", "500 walks", "Finish 500 walks"),
        Badge("first-walk", "First walk", "Finish your first walk")
    )
}
