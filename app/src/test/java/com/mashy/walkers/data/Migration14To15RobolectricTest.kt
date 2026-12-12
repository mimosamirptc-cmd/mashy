package com.mashy.walkers.data

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P3: v14 -> v15 migration — food_entries table plus
 * profile.birthYear / profile.sex (birth YEAR only, never a
 * full date). Purely additive: seeded profile/days/walks/
 * weight/water/sleep counts must be unchanged, the new profile
 * columns start NULL (unset — calories shows the age/sex card,
 * nothing is guessed), and food_entries starts empty.
 *
 * Robolectric like the B1 13->14 test; needs the exported
 * schema JSON (app/schemas, wired as test assets).
 */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.Config(sdk = [34], application = android.app.Application::class)
class Migration14To15RobolectricTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        MashyDatabase::class.java
    )

    private fun SupportSQLiteDatabase.count(table: String): Int =
        query("SELECT COUNT(*) FROM $table").use { c ->
            c.moveToFirst()
            c.getInt(0)
        }

    @Test
    fun migrate14To15_preservesCountsAndAddsFoodTable() {
        val dbName = "migration-14-15-test"
        helper.createDatabase(dbName, 14).apply {
            // Every NOT NULL v14 profile column explicitly, like
            // the B1 seed: no dependence on DDL defaults.
            execSQL(
                "INSERT INTO profile (id, name, city, goal, weightKg, language, stepSource, " +
                    "healthConnected, healthLastSync, streakFreezes, freezeMonth, reminderTime, " +
                    "muteFriendNotifications, muteRequestNotifications, authMethod, authId, " +
                    "firebaseUid, avatarIndex, onboardingDone, waterGoalMl, sleepGoalMin, " +
                    "lastLinkedUid) VALUES " +
                    "(1, 'Mahmoud', 'Haram, Giza', 8000, 80, 'ar', 'BUILTIN', 0, 0, 2, '2026-12', '20:00', " +
                    "0, 0, 'GOOGLE', 'uid-a', 'uid-a', -1, 1, 2000, 480, 'uid-a')"
            )
            execSQL(
                "INSERT INTO daily_steps (date, steps, goal, liveWalkSteps, healthSteps, manualSteps, backgroundSteps) VALUES " +
                    "('2026-12-11', 9000, 8000, 0, 4000, 0, 5000), ('2026-12-12', 300, 8000, 0, 0, 0, 300)"
            )
            execSQL(
                "INSERT INTO walks (startedAt, endedAt, durationSec, steps, kind, date, status, isDetected) VALUES " +
                    "(1000, 2000, 60, 100, 'SOLO', '2026-12-11', 'FINISHED', 0)"
            )
            execSQL(
                "INSERT INTO weight_entries (date, weightKg, time) VALUES ('2026-12-11', 80.0, 1000)"
            )
            execSQL(
                "INSERT INTO water_entries (date, ml, time) VALUES ('2026-12-11', 250, 1000)"
            )
            execSQL(
                "INSERT INTO sleep_entries (nightDate, bedtimeMs, wakeMs, source, time) VALUES " +
                    "('2026-12-11', 1000, 2000, 'manual', 1000)"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(dbName, 15, true, MIGRATION_14_15)

        // Nothing deleted: every seeded count is unchanged.
        assertEquals(1, db.count("profile"))
        assertEquals(2, db.count("daily_steps"))
        assertEquals(1, db.count("walks"))
        assertEquals(1, db.count("weight_entries"))
        assertEquals(1, db.count("water_entries"))
        assertEquals(1, db.count("sleep_entries"))

        // New profile columns exist and start NULL (unset).
        db.query("SELECT birthYear, sex FROM profile WHERE id = 1").use { c ->
            assertTrue(c.moveToFirst())
            assertTrue(c.isNull(0))
            assertTrue(c.isNull(1))
        }

        // food_entries exists and starts empty, then accepts a
        // row with the exact v15 column shape.
        assertEquals(0, db.count("food_entries"))
        db.execSQL(
            "INSERT INTO food_entries (date, meal, name, kcal, portionLabel, time, source) VALUES " +
                "('2026-12-12', 'BREAKFAST', 'فول مدمس', 185, 'طبق', 1000, 'LIST')"
        )
        db.query(
            "SELECT meal, name, kcal, source FROM food_entries"
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("BREAKFAST", c.getString(0))
            assertEquals("فول مدمس", c.getString(1))
            assertEquals(185, c.getInt(2))
            assertEquals("LIST", c.getString(3))
        }
        db.close()
    }
}
