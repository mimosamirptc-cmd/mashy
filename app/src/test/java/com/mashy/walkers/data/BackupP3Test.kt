package com.mashy.walkers.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P3 backup format: food entries + profile birthYear/sex
 * round-trip, and a pre-P3 backup (no foodEntries, no
 * birthYear/sex keys at all) still imports with both unset.
 */
class BackupP3Test {

    private fun profile(
        birthYear: Int? = 1996,
        sex: String? = "MALE"
    ) = Backup.ProfileJson(
        name = "Mahmoud", city = "Haram, Giza", goal = 8000,
        weightKg = 80, language = "ar", stepSource = "BUILTIN",
        healthApp = null, healthConnected = false,
        healthLastSync = 0L, streakFreezes = 2,
        freezeMonth = "2026-12", reminderTime = "20:00",
        muteFriendNotifications = false,
        muteRequestNotifications = false,
        authMethod = "GOOGLE", authId = "uid-a",
        avatarUri = null, birthYear = birthYear, sex = sex
    )

    @Test
    fun newFormatRoundTripsFoodAndAgeSex() {
        val data = Backup.BackupData(
            profile = profile(),
            foodEntries = listOf(
                Backup.FoodEntryJson(
                    date = "2026-12-12", meal = "BREAKFAST",
                    name = "فول مدمس", kcal = 185,
                    portionLabel = "١ × طبق (١٧٠ جم)",
                    time = 1234L, source = "LIST"
                ),
                Backup.FoodEntryJson(
                    date = "2026-12-12", meal = "LUNCH",
                    name = "كشري", kcal = 450,
                    portionLabel = "", time = 5678L,
                    source = "MANUAL"
                )
            )
        )
        val restored = Backup.fromJson(Backup.toJson(data))
        assertEquals(1996, restored.profile?.birthYear)
        assertEquals("MALE", restored.profile?.sex)
        assertEquals(2, restored.foodEntries.size)
        assertEquals("فول مدمس", restored.foodEntries[0].name)
        assertEquals(185, restored.foodEntries[0].kcal)
        assertEquals("BREAKFAST", restored.foodEntries[0].meal)
        assertEquals("MANUAL", restored.foodEntries[1].source)
        assertEquals(450, restored.foodEntries[1].kcal)
    }

    @Test
    fun oldFormatImportsWithAgeSexNullAndNoFood() {
        // A pre-P3 export: no foodEntries key, no birthYear/sex
        // keys inside the profile. Must import cleanly with
        // both unset — never guessed.
        val oldJson = """
            {
              "version": 1,
              "exportedAt": 1000,
              "profile": {
                "name": "Mahmoud",
                "city": "Haram, Giza",
                "goal": 8000,
                "weightKg": 80,
                "language": "ar",
                "stepSource": "BUILTIN",
                "healthApp": null,
                "healthConnected": false,
                "healthLastSync": 0,
                "streakFreezes": 2,
                "freezeMonth": "2026-12",
                "reminderTime": "20:00",
                "muteFriendNotifications": false,
                "muteRequestNotifications": false,
                "authMethod": "GOOGLE",
                "authId": "uid-a",
                "avatarUri": null
              }
            }
        """.trimIndent()
        val restored = Backup.fromJson(oldJson)
        assertEquals("Mahmoud", restored.profile?.name)
        assertNull(restored.profile?.birthYear)
        assertNull(restored.profile?.sex)
        assertTrue(restored.foodEntries.isEmpty())
    }

    @Test
    fun unsetAgeSexRoundTripsAsNull() {
        val data = Backup.BackupData(
            profile = profile(birthYear = null, sex = null)
        )
        val restored = Backup.fromJson(Backup.toJson(data))
        assertNull(restored.profile?.birthYear)
        assertNull(restored.profile?.sex)
        assertTrue(restored.foodEntries.isEmpty())
    }
}
