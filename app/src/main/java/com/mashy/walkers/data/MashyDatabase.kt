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
 *
 * Every migration below is defensive: each ALTER TABLE runs only when
 * PRAGMA table_info shows the column missing. There is no v1 schema
 * snapshot, so a column a migration adds may already exist (a partial or
 * unexpected upgrade path), and with the destructive fallback removed
 * there is no recovery from a duplicate-column crash — re-running a
 * migration, or upgrading a DB that already has the column, must be a
 * no-op instead of a crash.
 */
/** Add [column] to [table] only when it is not already there. */
private fun SupportSQLiteDatabase.addColumnIfMissing(
    table: String,
    column: String,
    definition: String
) {
    query("PRAGMA table_info($table)").use { c ->
        val nameIndex = c.getColumnIndex("name")
        while (c.moveToNext()) {
            if (nameIndex >= 0 && c.getString(nameIndex) == column) return
        }
    }
    execSQL("ALTER TABLE $table ADD COLUMN $column $definition")
}

val MIGRATION_1_2: Migration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.addColumnIfMissing("profile", "avatarIndex", "INTEGER NOT NULL DEFAULT -1")
        db.addColumnIfMissing("daily_steps", "backgroundSteps", "INTEGER NOT NULL DEFAULT 0")
        // onboardingDone is not covered by any migration, and no v1 schema
        // snapshot exists to prove v1 had it: if a v1 profile table lacked
        // it, Room's schema check would crash the upgrade the same way a
        // duplicate column would. Guard it too (a no-op when present).
        db.addColumnIfMissing("profile", "onboardingDone", "INTEGER NOT NULL DEFAULT 0")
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
        LiveWalkSessionEntity::class
    ],
    version = 8,
    exportSchema = false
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
}
