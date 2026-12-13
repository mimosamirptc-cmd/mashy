package com.mashy.walkers.data

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Seed directory: walkers and routes. No fake steps, chats, ratings
 * or contacts are ever seeded — those come from real use.
 *
 * B2 (QA #3): [POSTS] and [GROUPS] are NO LONGER seeded. They stay
 * only as the exact-match reference [SeedCleanup] uses to delete the
 * fictional posts/groups older builds already seeded on existing
 * installs. Never insert them again.
 *
 * FINAL-3 (FIX-M51 #3): [ROUTES] likewise — the invented route
 * names/distances were shown to real users as suggested meeting
 * places. No longer seeded; kept only as the exact-match reference
 * [SeedCleanup] uses to delete already-seeded route rows.
 */
object Seed {

    data class SeedWalker(
        val id: String,
        val name: String,
        val area: String,
        val distanceKm: Double,
        val streak: Int,
        val rating: Double,
        val ratingCount: Int,
        val badges: List<String>,
        val achievements: List<String>,
        val avatarIndex: Int
    )

    val WALKERS = listOf(
        SeedWalker(
            "sara", "Sara Mahmoud", "Dokki", 1.2, 21, 4.9, 18,
            listOf("streak-30", "km-500", "walks-100"),
            listOf("30-day streak", "500 km walked"), 0
        ),
        SeedWalker(
            "tarek", "Tarek Samir", "Mohandessin", 2.4, 12, 2.9, 11,
            listOf("streak-14", "km-250"),
            listOf("14-day streak"), 1
        ),
        SeedWalker(
            "omar", "Omar Khaled", "Zamalek", 3.1, 15, 4.7, 22,
            listOf("streak-30", "km-500", "walks-50"),
            listOf("30-day streak", "500 km walked"), 2
        ),
        SeedWalker(
            "huda", "Huda Sameh", "Haram", 1.8, 9, 4.5, 14,
            listOf("streak-7", "km-250"),
            listOf("7-day streak"), 3
        ),
        SeedWalker(
            "yasmin", "Yasmin Adel", "Maadi", 4.5, 18, 4.8, 20,
            listOf("streak-30", "km-500"),
            listOf("30-day streak"), 4
        ),
        SeedWalker(
            "karim", "Karim Nabil", "Nasr City", 5.2, 11, 4.6, 16,
            listOf("streak-14", "km-250"),
            listOf("14-day streak"), 5
        ),
        SeedWalker(
            "nourhan", "Nourhan Fathy", "Faisal", 0.9, 6, 4.4, 9,
            listOf("streak-7", "km-100"),
            listOf("7-day streak"), 0
        )
    )

    fun toEntity(w: SeedWalker, joinedAtEpochMs: Long): WalkerEntity = WalkerEntity(
        id = w.id,
        name = w.name,
        city = Constants.DEFAULT_CITY,
        area = w.area,
        distanceKm = w.distanceKm,
        streak = w.streak,
        rating = w.rating,
        ratingCount = w.ratingCount,
        badgesJson = Json.encodeToString(w.badges),
        achievementsJson = Json.encodeToString(w.achievements),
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
