package com.mashy.walkers.data

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Seed directory: walkers, friends' posts, groups and routes.
 * These are the same directory entries as the web app. No fake steps,
 * chats, ratings or contacts are ever seeded — those come from real use.
 */
object Seed {

    data class SeedWalker(
        val id: String,
        val name: String,
        val area: String,
        val distanceKm: Double,
        val lifetimeSteps: Long,
        val streak: Int,
        val rating: Double,
        val ratingCount: Int,
        val badges: List<String>,
        val achievements: List<String>,
        val weeklyPace: Int,
        val avatarIndex: Int
    )

    val WALKERS = listOf(
        SeedWalker(
            "sara", "Sara Mahmoud", "Dokki", 1.2, 612_000, 21, 4.9, 18,
            listOf("streak-30", "km-500", "walks-100"),
            listOf("30-day streak", "500 km walked"), 52_000, 0
        ),
        SeedWalker(
            "tarek", "Tarek Samir", "Mohandessin", 2.4, 480_000, 12, 2.9, 11,
            listOf("streak-14", "km-250"),
            listOf("14-day streak"), 45_000, 1
        ),
        SeedWalker(
            "omar", "Omar Khaled", "Zamalek", 3.1, 540_000, 15, 4.7, 22,
            listOf("streak-30", "km-500", "walks-50"),
            listOf("30-day streak", "500 km walked"), 61_000, 2
        ),
        SeedWalker(
            "huda", "Huda Sameh", "Haram", 1.8, 390_000, 9, 4.5, 14,
            listOf("streak-7", "km-250"),
            listOf("7-day streak"), 38_000, 3
        ),
        SeedWalker(
            "yasmin", "Yasmin Adel", "Maadi", 4.5, 610_000, 18, 4.8, 20,
            listOf("streak-30", "km-500"),
            listOf("30-day streak"), 57_000, 4
        ),
        SeedWalker(
            "karim", "Karim Nabil", "Nasr City", 5.2, 455_000, 11, 4.6, 16,
            listOf("streak-14", "km-250"),
            listOf("14-day streak"), 47_000, 5
        ),
        SeedWalker(
            "nourhan", "Nourhan Fathy", "Faisal", 0.9, 310_000, 6, 4.4, 9,
            listOf("streak-7", "km-100"),
            listOf("7-day streak"), 33_000, 0
        )
    )

    /** Deterministic weekly variation 0.75–1.25 from a name hash. Values
     * differ from the web app's JS-double computation; only the documented
     * range matches. */
    fun weeklyFactor(walkerId: String, weekStart: String): Double {
        var h = 7L
        for (c in (walkerId + weekStart)) h = h * 31 + c.code
        // NEW-M1: h overflows Long (7·31^14 ≈ 5.5·10^21 > Long.MAX), so
        // h is often negative and Kotlin's % keeps the dividend's sign
        // — the old (h % 1000) could be -999..999, not 0..999. Normalise
        // the remainder so v is always 0..999 / 1000.
        val v = (((h % 1000) + 1000) % 1000).toDouble() / 1000.0 // 0.0..0.999
        return 0.75 + v * 0.5 // 0.75..1.2495, inside the documented 0.75–1.25
    }

    fun toEntity(w: SeedWalker, joinedAtEpochMs: Long): WalkerEntity = WalkerEntity(
        id = w.id,
        name = w.name,
        city = Constants.DEFAULT_CITY,
        area = w.area,
        distanceKm = w.distanceKm,
        lifetimeSteps = w.lifetimeSteps,
        streak = w.streak,
        rating = w.rating,
        ratingCount = w.ratingCount,
        badgesJson = Json.encodeToString(w.badges),
        achievementsJson = Json.encodeToString(w.achievements),
        weeklyPace = w.weeklyPace,
        joinedAt = joinedAtEpochMs,
        avatarIndex = w.avatarIndex
    )

    val POSTS = listOf(
        Triple("sara", "Sara Mahmoud", "Morning walk done! 6,200 steps before 9am. Who is joining tomorrow?"),
        Triple("omar", "Omar Khaled", "New route along the Nile Corniche — 4.5 km and beautiful at sunset."),
        Triple("huda", "Huda Sameh", "Hit my weekly goal early this week! Keep walking everyone.")
    )

    val GROUPS = listOf(
        Triple("g1", "Giza Morning Walkers", "Giza"),
        Triple("g2", "Nile Corniche Crew", "Zamalek"),
        Triple("g3", "Haram Weekend Walkers", "Haram")
    )

    val ROUTES = listOf(
        Triple("Nile Corniche Sunset", "Zamalek", 4.5),
        Triple("Dokki Loop", "Dokki", 3.2),
        Triple("Haram Park Circuit", "Haram", 2.8)
    )
}
