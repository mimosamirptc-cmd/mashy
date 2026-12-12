package com.mashy.walkers.data

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZonedDateTime

/**
 * B1: v13 -> v14 migration — sleep night key recompute (QA #6) and
 * profile.lastLinkedUid backfill (QA #12). Additive/recompute only:
 * seeded walks/days/weights/water/sleep counts must be unchanged,
 * and two sleep rows landing on one night are both kept (newest
 * log time wins at read, nothing is deleted by the migration).
 *
 * Instrumented: needs an emulator/device and the exported schema
 * JSON (app/schemas, wired as androidTest assets). It does not run
 * in the JVM unit-test suite.
 */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.Config(sdk = [34], application = android.app.Application::class)
class Migration13To14RobolectricTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        MashyDatabase::class.java
    )

    private fun cairoMs(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, Dates.CAIRO)
            .toInstant().toEpochMilli()

    private fun SupportSQLiteDatabase.count(table: String): Int =
        query("SELECT COUNT(*) FROM $table").use { c ->
            c.moveToFirst()
            c.getInt(0)
        }

    @Test
    fun migrate13To14_preservesCountsAndRecomputesNights() {
        val dbName = "migration-13-14-test"
        helper.createDatabase(dbName, 13).apply {
            // Profile linked to account A (lastLinkedUid backfill).
            // Every NOT NULL column is listed explicitly: the seed
            // must not depend on DDL defaults, which the
            // hand-authored schema JSON may not match Room's real
            // export (Kotlin constructor defaults are not SQL
            // defaults without @ColumnInfo(defaultValue)).
            execSQL(
                "INSERT INTO profile (id, name, city, goal, weightKg, language, stepSource, " +
                    "healthConnected, healthLastSync, streakFreezes, freezeMonth, reminderTime, " +
                    "muteFriendNotifications, muteRequestNotifications, authMethod, authId, " +
                    "firebaseUid, avatarIndex, onboardingDone, waterGoalMl, sleepGoalMin) VALUES " +
                    "(1, 'Account A', 'Giza', 8000, 75, 'en', 'BUILTIN', 0, 0, 2, '2026-12', '20:00', " +
                    "0, 0, 'GOOGLE', 'uid-a', 'uid-a', -1, 1, 2000, 480)"
            )
            execSQL(
                "INSERT INTO daily_steps (date, steps, goal, liveWalkSteps, healthSteps, manualSteps, backgroundSteps) VALUES " +
                    "('2026-12-11', 9000, 8000, 0, 4000, 0, 5000), ('2026-12-12', 300, 8000, 0, 0, 0, 300)"
            )
            execSQL(
                "INSERT INTO walks (startedAt, endedAt, durationSec, steps, kind, date, status, isDetected) VALUES " +
                    "(1000, 2000, 60, 100, 'SOLO', '2026-12-11', 'FINISHED', 0), " +
                    "(3000, 4000, 60, 100, 'SOLO', '2026-12-11', 'FINISHED', 1)"
            )
            execSQL(
                "INSERT INTO weight_entries (date, weightKg, time) VALUES ('2026-12-11', 75.0, 1000)"
            )
            execSQL(
                "INSERT INTO water_entries (date, ml, time) VALUES " +
                    "('2026-12-11', 250, 1000), ('2026-12-11', 250, 2000)"
            )
            // Sleep under the OLD rule (nightDate = Cairo date of
            // bedtime): 00:30 Dec 12 and 23:30 Dec 12 both stored as
            // 2026-12-12. After recompute they are nights Dec 11 and
            // Dec 12. Plus a second row that also lands on Dec 11
            // (23:30 Dec 11) to prove duplicates are kept, not deleted.
            val bedAfterMidnight = cairoMs(2026, 12, 12, 0, 30)
            val bedLateEvening = cairoMs(2026, 12, 12, 23, 30)
            val bedPrevEvening = cairoMs(2026, 12, 11, 23, 30)
            execSQL(
                "INSERT INTO sleep_entries (nightDate, bedtimeMs, wakeMs, source, time) VALUES " +
                    "('2026-12-12', $bedAfterMidnight, ${bedAfterMidnight + 7 * 3600_000L}, 'manual', 1000), " +
                    "('2026-12-12', $bedLateEvening, ${bedLateEvening + 7 * 3600_000L}, 'manual', 2000), " +
                    "('2026-12-11', $bedPrevEvening, ${bedPrevEvening + 7 * 3600_000L}, 'manual', 3000)"
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(dbName, 14, true, MIGRATION_13_14)

        // Nothing deleted: every seeded count is unchanged.
        assertEquals(2, db.count("daily_steps"))
        assertEquals(2, db.count("walks"))
        assertEquals(1, db.count("weight_entries"))
        assertEquals(2, db.count("water_entries"))
        assertEquals(3, db.count("sleep_entries"))
        assertEquals(1, db.count("profile"))

        // Night keys recomputed: Dec 11 x2 (00:30 Dec 12 + 23:30
        // Dec 11), Dec 12 x1 (23:30 Dec 12).
        db.query(
            "SELECT nightDate, COUNT(*) FROM sleep_entries GROUP BY nightDate ORDER BY nightDate"
        ).use { c ->
            assertEquals(true, c.moveToNext())
            assertEquals("2026-12-11", c.getString(0))
            assertEquals(2, c.getInt(1))
            assertEquals(true, c.moveToNext())
            assertEquals("2026-12-12", c.getString(0))
            assertEquals(1, c.getInt(1))
            assertEquals(false, c.moveToNext())
        }

        // lastLinkedUid backfilled from the linked firebaseUid.
        db.query("SELECT lastLinkedUid FROM profile WHERE id = 1").use { c ->
            assertEquals(true, c.moveToFirst())
            assertEquals("uid-a", c.getString(0))
        }
        db.close()
    }
}
