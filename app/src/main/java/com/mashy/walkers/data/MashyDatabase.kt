package com.mashy.walkers.data

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v1 -> v2: the two columns v2 code already reads. v1 shipped without an
 * illustrated-avatar column on profile and without the background-steps
 * bucket on daily_steps (both were added in the v2 entities); the defaults
 * match the entity defaults (-1 = no illustrated avatar, 0 steps).
 * D5 (round 51): the same migration also guards onboardingDone, and when
 * it adds that column it sets it to 1 for the rows already present —
 * they predate onboarding tracking, so an install-over upgrade must not
 * send their owners back through onboarding. See MIGRATION_1_2.
 * v2 -> v3: live-walk pause accounting ([LiveWalkSessionEntity.totalPausedMs]).
 * v3 -> v4: persisted pause start ([LiveWalkSessionEntity.pausedSinceMs]).
 * v4 -> v5: auto-pause flag ([LiveWalkSessionEntity.pausedByAuto]).
 * v5 -> v6: last-step timestamp on the live-walk session
 * ([LiveWalkSessionEntity.lastStepAtMs]) and the per-group member
 * roster ([GroupEntity.memberIds], comma-separated walker ids).
 * v6 -> v7: nullable request id on walks ([WalkEntity.requestId]) —
 * the walk request a finished Buddy walk belongs to, so the
 * rating / completion binding can match by id instead of by
 * closest start time.
 * v7 -> v8: walker-lookup-failure marker on walk requests
 * ([WalkRequestEntity.lookupFailed]) — an EXPIRED NOW row whose
 * lookup threw is a send failure, not "no walkers in range".
 * v8 -> v9: Firebase Auth link on the profile
 * ([ProfileEntity.firebaseUid]) — the Firebase UID the local
 * profile is linked to, "" when not linked. The column only ADDS;
 * existing profiles keep name/city/goal/steps/walks untouched.
 * v9 -> v10: drop the dead walker columns lifetimeSteps and
 * weeklyPace ([WalkerEntity]) — LOW-2 / LOW-3. SQLite DROP COLUMN is
 * not safe on every bundled SQLite version, so the table is
 * recreated without the columns and every surviving column is
 * copied verbatim; no other table changes. See MIGRATION_9_10.
 * v10 -> v11 (Area C): post -> walk link + kudos ([PostEntity.walkId],
 * [PostEntity.kudosCount], [PostEntity.likedByMe]) — the route map
 * and the feed's kudos button. All three columns only ADD; existing
 * posts keep text/steps/time untouched, pre-v11 posts have no walk
 * (null) and no kudos (0 / false). See MIGRATION_10_11.
 * v11 -> v12 (Phase 1 health): new tables [WeightEntryEntity] and
 * [WaterEntryEntity], plus [ProfileEntity.heightCm] (nullable, unset)
 * and [ProfileEntity.waterGoalMl] (2000 ml default). The new tables
 * are created with CREATE TABLE IF NOT EXISTS and the profile columns
 * only ADD; existing profiles keep everything, with height unset
 * (null) and the 2000 ml water goal. See MIGRATION_11_12.
 * v12 -> v13 (Phase 2 health): new tables [SleepEntryEntity] and
 * [DetectedWorkoutEntity], plus [ProfileEntity.sleepGoalMin] (480 min
 * default, 8 h) and the [WalkEntity.isDetected] marker (false for
 * every pre-v13 walk: only walks saved from a detected-workout
 * suggestion are marked). The new tables are created with CREATE TABLE IF NOT
 * EXISTS and the profile column only ADDs; existing profiles keep
 * everything, with the 8 h sleep goal. No table is dropped and no
 * existing row is touched. See MIGRATION_12_13.
 * v13 -> v14 (B1): [ProfileEntity.lastLinkedUid] (QA #12, backfilled
 * from the currently linked firebaseUid) and the sleep night key
 * recompute (QA #6: nightDate = Cairo date of bedtime − 12 h for
 * every existing sleep row). Recompute only — no row is deleted,
 * even when two rows land on the same night (reads take the newest
 * log time). See MIGRATION_13_14.
 * v14 -> v15 (P3 food diary + calories): new table
 * [FoodEntryEntity], plus [ProfileEntity.birthYear] (birth YEAR
 * only, nullable) and [ProfileEntity.sex] (nullable). The table
 * is created with CREATE TABLE IF NOT EXISTS and the profile
 * columns only ADD; existing profiles keep everything, with
 * birth year / sex unset (null) — the calories card asks for
 * them, nothing is guessed. See MIGRATION_14_15.
 *
 * Every migration below is defensive: each ALTER TABLE runs only when
 * PRAGMA table_info shows the column missing. There is no v1 schema
 * snapshot, so a column a migration adds may already exist (a partial or
 * unexpected upgrade path), and with the destructive fallback removed
 * there is no recovery from a duplicate-column crash — re-running a
 * migration, or upgrading a DB that already has the column, must be a
 * no-op instead of a crash.
 */
/** True when [table] already has a column named [column]. */
private fun SupportSQLiteDatabase.hasColumn(table: String, column: String): Boolean {
    query("PRAGMA table_info($table)").use { c ->
        val nameIndex = c.getColumnIndex("name")
        while (c.moveToNext()) {
            if (nameIndex >= 0 && c.getString(nameIndex) == column) return true
        }
    }
    return false
}

/** Add [column] to [table] only when it is not already there.
 * Returns true when the column was actually added (i.e. it was missing). */
private fun SupportSQLiteDatabase.addColumnIfMissing(
    table: String,
    column: String,
    definition: String
): Boolean {
    query("PRAGMA table_info($table)").use { c ->
        val nameIndex = c.getColumnIndex("name")
        while (c.moveToNext()) {
            if (nameIndex >= 0 && c.getString(nameIndex) == column) return false
        }
    }
    execSQL("ALTER TABLE $table ADD COLUMN $column $definition")
    return true
}

val MIGRATION_1_2: Migration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.addColumnIfMissing("profile", "avatarIndex", "INTEGER NOT NULL DEFAULT -1")
        db.addColumnIfMissing("daily_steps", "backgroundSteps", "INTEGER NOT NULL DEFAULT 0")
        // onboardingDone is not covered by any migration, and no v1 schema
        // snapshot exists to prove v1 had it: if a v1 profile table lacked
        // it, Room's schema check would crash the upgrade the same way a
        // duplicate column would. Guard it too (a no-op when present).
        // D5 (round 51): when this migration ADDS the column, every row
        // present predates onboarding tracking — the pre-v2 app had no
        // such column, so those users were already using the app and an
        // install-over upgrade must not send them back through
        // onboarding (MainActivity gates on onboardingDone, and the ADD
        // COLUMN DEFAULT 0 above would otherwise leave them false).
        // The UPDATE runs ONLY when the column was just added: when the
        // column already exists this is a no-op and a stored false — a
        // user who genuinely never finished onboarding — is left
        // untouched. This is not a blanket "set all false to true" on
        // every launch; it runs once, inside this migration, and never
        // again for this DB. The column definition itself is unchanged
        // (DEFAULT 0, matching the entity default), so Room's schema
        // validation sees exactly what it saw before — only row values
        // change. DB version is now 11 (MIGRATION_9_10, drop dead
        // walker columns): no extra migration version was needed for
        // this guard,
        // because a v8->v9 migration could not tell a row the
        // 1->2 step just gave the column from a row that already had a
        // genuine false. (No device has ever executed this migration —
        // every install so far was a fresh v8 create — so editing it in
        // place cannot strand a half-migrated DB.)
        if (db.addColumnIfMissing("profile", "onboardingDone", "INTEGER NOT NULL DEFAULT 0")) {
            db.execSQL("UPDATE profile SET onboardingDone = 1")
        }
    }
}

val MIGRATION_2_3: Migration = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.addColumnIfMissing("live_walk_session", "totalPausedMs", "INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_3_4: Migration = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.addColumnIfMissing("live_walk_session", "pausedSinceMs", "INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_4_5: Migration = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.addColumnIfMissing("live_walk_session", "pausedByAuto", "INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_5_6: Migration = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.addColumnIfMissing("live_walk_session", "lastStepAtMs", "INTEGER NOT NULL DEFAULT 0")
        db.addColumnIfMissing("groups", "memberIds", "TEXT NOT NULL DEFAULT ''")
    }
}

val MIGRATION_6_7: Migration = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Nullable, no default: walks finished before v7 (and solo
        // walks) have no request, so the column stores NULL for them.
        db.addColumnIfMissing("walks", "requestId", "INTEGER")
    }
}

val MIGRATION_7_8: Migration = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // False for every pre-v8 row: no expired row predating the
        // marker can claim to be a lookup failure.
        db.addColumnIfMissing("walk_requests", "lookupFailed", "INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_8_9: Migration = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // "" for every pre-v9 row: existing profiles stay unlinked
        // (local-only) and keep every other column untouched — the
        // migration only ADDS this column, it never wipes or rewrites
        // profile data. Defensive like the rest: a no-op when the
        // column is already there (re-run / partial upgrade path).
        db.addColumnIfMissing("profile", "firebaseUid", "TEXT NOT NULL DEFAULT ''")
    }
}

val MIGRATION_9_10: Migration = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // LOW-2 / LOW-3: drop the dead walker columns lifetimeSteps and
        // weeklyPace from WalkerEntity. SQLite DROP COLUMN needs
        // SQLite 3.35+, which not every bundled version has, so the
        // safe table-recreate pattern is used: build a new table
        // without the columns, copy every surviving column verbatim,
        // drop the old table, rename. No walker row is lost and no
        // other table is touched; local profile / steps / walks /
        // requests data survives untouched. Defensive like the rest:
        // when neither column exists (re-run / partial upgrade path)
        // this is a no-op. The new table's DDL mirrors Room's generated
        // DDL for the v10 WalkerEntity exactly (same column order,
        // types, NOT NULL, defaults and single-column PK) so Room's
        // schema validation passes.
        val hasLifetimeSteps = db.hasColumn("walkers", "lifetimeSteps")
        val hasWeeklyPace = db.hasColumn("walkers", "weeklyPace")
        if (!hasLifetimeSteps && !hasWeeklyPace) return
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `walkers_new` (" +
                "`id` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                "`city` TEXT NOT NULL DEFAULT 'Giza', `area` TEXT NOT NULL DEFAULT '', " +
                "`distanceKm` REAL NOT NULL DEFAULT 0.0, `streak` INTEGER NOT NULL DEFAULT 0, " +
                "`rating` REAL NOT NULL DEFAULT 0.0, `ratingCount` INTEGER NOT NULL DEFAULT 0, " +
                "`badgesJson` TEXT NOT NULL DEFAULT '[]', `achievementsJson` TEXT NOT NULL DEFAULT '[]', " +
                "`joinedAt` INTEGER NOT NULL DEFAULT 0, `avatarIndex` INTEGER NOT NULL DEFAULT 0, " +
                "PRIMARY KEY(`id`))"
        )
        db.execSQL(
            "INSERT INTO `walkers_new` (`id`, `name`, `city`, `area`, `distanceKm`, `streak`, `rating`, `ratingCount`, `badgesJson`, `achievementsJson`, `joinedAt`, `avatarIndex`) " +
                "SELECT `id`, `name`, `city`, `area`, `distanceKm`, `streak`, `rating`, `ratingCount`, `badgesJson`, `achievementsJson`, `joinedAt`, `avatarIndex` FROM `walkers`"
        )
        db.execSQL("DROP TABLE IF EXISTS `walkers`")
        db.execSQL("ALTER TABLE `walkers_new` RENAME TO `walkers`")
    }
}

val MIGRATION_10_11: Migration = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Area C: the post -> walk link (nullable: pre-v11 posts and
        // plain-text posts have no walk) and the kudos counters
        // (0 / false for every pre-v11 row: no post predating kudos
        // can claim a kudo). Defensive like the rest: a no-op when
        // a column is already there (re-run / partial upgrade path).
        db.addColumnIfMissing("posts", "walkId", "INTEGER")
        db.addColumnIfMissing("posts", "kudosCount", "INTEGER NOT NULL DEFAULT 0")
        db.addColumnIfMissing("posts", "likedByMe", "INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_11_12: Migration = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Phase 1 health: two new tables + two profile columns.
        // Defensive like the rest: CREATE TABLE IF NOT EXISTS is a
        // no-op when the table already exists (re-run / partial
        // upgrade path), and the profile columns only ADD when
        // missing. The new tables' DDL mirrors Room's generated DDL
        // for the v12 entities exactly (same backticked names,
        // column order, types, NOT NULL, defaults and PK) so Room's
        // schema validation passes. A pre-v12 profile keeps
        // everything: height is NULL (unset, never invented) and
        // the water goal defaults to 2000 ml.
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `weight_entries` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`date` TEXT NOT NULL, `weightKg` REAL NOT NULL, " +
                "`time` INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `water_entries` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`date` TEXT NOT NULL, `ml` INTEGER NOT NULL, " +
                "`time` INTEGER NOT NULL DEFAULT 0)"
        )
        db.addColumnIfMissing("profile", "heightCm", "INTEGER")
        db.addColumnIfMissing("profile", "waterGoalMl", "INTEGER NOT NULL DEFAULT 2000")
    }
}

val MIGRATION_12_13: Migration = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Phase 2 health: two new tables + one profile column.
        // Defensive like the rest: CREATE TABLE IF NOT EXISTS is a
        // no-op when the table already exists (re-run / partial
        // upgrade path), and the profile column only ADDs when
        // missing. The new tables' DDL mirrors Room's generated DDL
        // for the v13 entities exactly (same backticked names,
        // column order, types, NOT NULL, defaults and PK) so Room's
        // schema validation passes. A pre-v13 profile keeps
        // everything, with the 8 h sleep goal (480 min). No table is
        // dropped and no existing row is touched: walks, steps,
        // weights and water survive the upgrade untouched.
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `sleep_entries` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`nightDate` TEXT NOT NULL, `bedtimeMs` INTEGER NOT NULL, " +
                "`wakeMs` INTEGER NOT NULL, `source` TEXT NOT NULL DEFAULT 'manual', " +
                "`time` INTEGER NOT NULL DEFAULT 0)"
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `detected_workouts` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`startedAtMs` INTEGER NOT NULL, `endedAtMs` INTEGER NOT NULL, " +
                "`steps` INTEGER NOT NULL, `kind` TEXT NOT NULL)"
        )
        db.addColumnIfMissing("profile", "sleepGoalMin", "INTEGER NOT NULL DEFAULT 480")
        db.addColumnIfMissing("walks", "isDetected", "INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_13_14: Migration = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // B1 / QA #12: last-linked UID, backfilled from the current
        // link so an already-linked user's data is recognised as
        // theirs if a different account signs in later. A profile
        // signed out at upgrade time has no link to backfill from
        // (firebaseUid is "") and keeps "" — there is no other
        // record of which account the local data belonged to.
        if (db.addColumnIfMissing("profile", "lastLinkedUid", "TEXT NOT NULL DEFAULT ''")) {
            db.execSQL(
                "UPDATE profile SET lastLinkedUid = firebaseUid WHERE firebaseUid <> ''"
            )
        }
        // B1 / QA #6: recompute every sleep row's night key as the
        // Cairo date of (bedtime − 12 h). Done in Kotlin, not SQL:
        // Cairo's UTC offset changes with DST, and Dates.nightDateOf
        // is the single derivation every other path uses. DELETE
        // NOTHING: two rows may land on one night (e.g. 00:30 and
        // the previous 23:30 were both stored under the old rule);
        // reads resolve duplicates newest-log-time-first. A row
        // whose bedtime cannot be converted (corrupt hand-edited
        // value) keeps its stored nightDate rather than failing the
        // whole upgrade.
        val rows = mutableListOf<Pair<Long, Long>>()
        db.query("SELECT id, bedtimeMs FROM sleep_entries").use { c ->
            while (c.moveToNext()) {
                rows += c.getLong(0) to c.getLong(1)
            }
        }
        for ((id, bedtimeMs) in rows) {
            val nightDate = try {
                Dates.nightDateOf(bedtimeMs)
            } catch (_: Exception) {
                continue
            }
            db.execSQL(
                "UPDATE sleep_entries SET nightDate = ? WHERE id = ?",
                arrayOf<Any>(nightDate, id)
            )
        }
    }
}

val MIGRATION_14_15: Migration = object : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // P3 food diary + calories: one new table + two profile
        // columns. Defensive like the rest: CREATE TABLE IF NOT
        // EXISTS is a no-op when the table already exists (re-run /
        // partial upgrade path), and the profile columns only ADD
        // when missing. The new table's DDL mirrors Room's
        // generated DDL for the v15 entity exactly (same backticked
        // names, column order, types, NOT NULL, defaults and PK)
        // so Room's schema validation passes. A pre-v15 profile
        // keeps everything: birthYear and sex are NULL (unset,
        // never invented) until the user gives them.
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `food_entries` (" +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`date` TEXT NOT NULL, `meal` TEXT NOT NULL, " +
                "`name` TEXT NOT NULL, `kcal` INTEGER NOT NULL, " +
                "`portionLabel` TEXT NOT NULL, " +
                "`time` INTEGER NOT NULL, " +
                "`source` TEXT NOT NULL)"
        )
        db.addColumnIfMissing("profile", "birthYear", "INTEGER")
        db.addColumnIfMissing("profile", "sex", "TEXT")
    }
}

// R17: the @Database annotation must sit directly on the database
// class — at the top of the file it attached to the top-level
// addColumnIfMissing function below it instead ("annotation is not
// applicable to target 'top level function'"). Entities/version
// unchanged.
@Database(
    entities = [
        ProfileEntity::class,
        DailyStepEntity::class,
        WalkEntity::class,
        WalkRequestEntity::class,
        MessageEntity::class,
        PostEntity::class,
        PostCommentEntity::class,
        ChallengeEntity::class,
        WalkerEntity::class,
        WalkerRatingEntity::class,
        TrustedContactEntity::class,
        NotificationEntity::class,
        GroupEntity::class,
        RouteEntity::class,
        HealthDayStepEntity::class,
        BlockEntity::class,
        LiveWalkSessionEntity::class,
        WeightEntryEntity::class,
        WaterEntryEntity::class,
        SleepEntryEntity::class,
        DetectedWorkoutEntity::class,
        FoodEntryEntity::class
    ],
    version = 15,
    exportSchema = true
)
abstract class MashyDatabase : RoomDatabase() {
    abstract fun profileDao(): ProfileDao
    abstract fun dailyStepDao(): DailyStepDao
    abstract fun walkDao(): WalkDao
    abstract fun walkRequestDao(): WalkRequestDao
    abstract fun messageDao(): MessageDao
    abstract fun postDao(): PostDao
    abstract fun postCommentDao(): PostCommentDao
    abstract fun challengeDao(): ChallengeDao
    abstract fun walkerDao(): WalkerDao
    abstract fun walkerRatingDao(): WalkerRatingDao
    abstract fun trustedContactDao(): TrustedContactDao
    abstract fun notificationDao(): NotificationDao
    abstract fun groupDao(): GroupDao
    abstract fun routeDao(): RouteDao
    abstract fun healthDayStepDao(): HealthDayStepDao
    abstract fun blockDao(): BlockDao
    abstract fun liveWalkSessionDao(): LiveWalkSessionDao
    abstract fun weightEntryDao(): WeightEntryDao
    abstract fun waterEntryDao(): WaterEntryDao
    abstract fun sleepEntryDao(): SleepEntryDao
    abstract fun detectedWorkoutDao(): DetectedWorkoutDao
    abstract fun foodEntryDao(): FoodEntryDao
}
