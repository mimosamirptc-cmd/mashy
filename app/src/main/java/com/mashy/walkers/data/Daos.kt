package com.mashy.walkers.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ProfileDao {
    @Query("SELECT * FROM profile WHERE id = 1")
    suspend fun get(): ProfileEntity?

    @Query("SELECT * FROM profile WHERE id = 1")
    fun observe(): Flow<ProfileEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: ProfileEntity)

    @Update
    suspend fun update(profile: ProfileEntity)
}

@Dao
interface DailyStepDao {
    @Query("SELECT * FROM daily_steps WHERE date = :date")
    suspend fun get(date: String): DailyStepEntity?

    @Query("SELECT * FROM daily_steps WHERE date = :date")
    fun observe(date: String): Flow<DailyStepEntity?>

    @Query("SELECT * FROM daily_steps WHERE date BETWEEN :from AND :to ORDER BY date ASC")
    suspend fun range(from: String, to: String): List<DailyStepEntity>

    @Query("SELECT MIN(date) FROM daily_steps")
    suspend fun earliestDate(): String?

    @Query("SELECT * FROM daily_steps ORDER BY date DESC LIMIT :limit OFFSET :offset")
    suspend fun page(limit: Int, offset: Int): List<DailyStepEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(day: DailyStepEntity)

    @Query("SELECT COUNT(*) FROM daily_steps")
    suspend fun count(): Int

    @Query("DELETE FROM daily_steps")
    suspend fun clearAll()
}

@Dao
interface WalkDao {
    @Insert
    suspend fun insert(walk: WalkEntity): Long

    @Update
    suspend fun update(walk: WalkEntity)

    @Query("SELECT * FROM walks WHERE id = :id")
    suspend fun get(id: Long): WalkEntity?

    @Query("SELECT * FROM walks WHERE startedAt = :startedAt LIMIT 1")
    suspend fun byStartedAt(startedAt: Long): WalkEntity?

    @Query("SELECT * FROM walks ORDER BY startedAt DESC LIMIT :limit OFFSET :offset")
    suspend fun page(limit: Int, offset: Int): List<WalkEntity>

    @Query("SELECT * FROM walks ORDER BY startedAt DESC")
    fun observeAll(): Flow<List<WalkEntity>>

    /**
     * B1: walk count for XP (+50/walk) and walk badges — only
     * non-detected FINISHED walks. A saved detected walk earns its
     * distance XP through the daily steps, never the +50.
     */
    @Query("SELECT COUNT(*) FROM walks WHERE status = 'FINISHED' AND isDetected = 0 AND (steps >= 100 OR COALESCE(gpsKm, 0) >= 0.1)")
    suspend fun count(): Int

    /** Every walk row, detected included (local-data detection). */
    @Query("SELECT COUNT(*) FROM walks")
    suspend fun countAll(): Int

    @Query("SELECT COUNT(*) FROM walks WHERE startedAt >= :from")
    suspend fun countSince(from: Long): Int

    @Query("SELECT * FROM walks WHERE status = 'RUNNING' LIMIT 1")
    suspend fun runningWalk(): WalkEntity?

    /** Finished-walk active seconds for one day (Phase 1 health):
     * the SUM of durationSec over FINISHED walks on that date. */
    @Query("SELECT COALESCE(SUM(durationSec), 0) FROM walks WHERE date = :date AND status = 'FINISHED'")
    suspend fun activeSecondsForDate(date: String): Long

    /** Same as [activeSecondsForDate] over an inclusive date range. */
    @Query("SELECT COALESCE(SUM(durationSec), 0) FROM walks WHERE date BETWEEN :from AND :to AND status = 'FINISHED'")
    suspend fun activeSecondsInRange(from: String, to: String): Long

    /** Finished walks in an inclusive date range. */
    @Query("SELECT COUNT(*) FROM walks WHERE date BETWEEN :from AND :to AND status = 'FINISHED'")
    suspend fun countFinishedInRange(from: String, to: String): Int

    /** Finished walks in an inclusive date range, newest first. */
    @Query("SELECT * FROM walks WHERE date BETWEEN :from AND :to AND status = 'FINISHED' ORDER BY startedAt DESC")
    suspend fun finishedInRange(from: String, to: String): List<WalkEntity>

    /** F5: every finished walk (lifetime GPS-excess km). */
    @Query("SELECT * FROM walks WHERE status = 'FINISHED'")
    suspend fun allFinished(): List<WalkEntity>

    @Delete
    suspend fun delete(walk: WalkEntity)

    @Query("DELETE FROM walks")
    suspend fun clearAll()
}

@Dao
interface WalkRequestDao {
    @Insert
    suspend fun insert(req: WalkRequestEntity): Long

    @Update
    suspend fun update(req: WalkRequestEntity)

    @Query("SELECT * FROM walk_requests WHERE id = :id")
    suspend fun get(id: Long): WalkRequestEntity?

    @Query("SELECT * FROM walk_requests ORDER BY createdAt DESC LIMIT :limit OFFSET :offset")
    suspend fun page(limit: Int, offset: Int): List<WalkRequestEntity>

    /** Live list of all requests, newest first — the Buddy screen collects
     * this so an acceptance landing ~20 s later appears without leaving
     * the tab (previously the list was loaded once and never refreshed). */
    @Query("SELECT * FROM walk_requests ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<WalkRequestEntity>>

    @Query("SELECT * FROM walk_requests WHERE status = 'OPEN' ORDER BY createdAt ASC")
    suspend fun openRequests(): List<WalkRequestEntity>

    @Query("SELECT * FROM walk_requests WHERE status = 'ACCEPTED' AND kind = 'NOW' ORDER BY createdAt DESC LIMIT 1")
    suspend fun latestAcceptedNow(): WalkRequestEntity?

    @Query("SELECT COUNT(*) FROM walk_requests WHERE kind = 'PLANNED' AND status IN ('OPEN', 'ACCEPTED') AND date = :date AND time = :time")
    suspend fun countOpenPlannedAt(date: String, time: String): Int

    /** Currently UNUSED — no caller anywhere in the app or tests.
     * It was the Live NOW duplicate guard for createWalkNow: an
     * OPEN/ACCEPTED NOW row meant a Walk Now send was already out (or
     * accepted), so a second send had to fail with ALREADY_OPEN instead
     * of stacking a second row. That guard no longer exists — Walk Now
     * requests are cloud rows now and createWalkNow is deleted — so
     * this query is kept only as a query, not as a live guard.
     * EXPIRED/CANCELLED rows do not block a re-send. */
    @Query("SELECT COUNT(*) FROM walk_requests WHERE kind = 'NOW' AND status IN ('OPEN', 'ACCEPTED')")
    suspend fun countOpenNow(): Int

    @Query("SELECT COUNT(*) FROM walk_requests")
    suspend fun count(): Int

    @Query("DELETE FROM walk_requests")
    suspend fun clearAll()
}

@Dao
interface MessageDao {
    @Insert
    suspend fun insert(msg: MessageEntity): Long

    @Query("SELECT * FROM messages WHERE chatId = :chatId AND isGroup = :isGroup ORDER BY id DESC LIMIT :limit")
    suspend fun latest(chatId: String, isGroup: Boolean, limit: Int): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE chatId = :chatId AND isGroup = :isGroup AND id < :beforeId ORDER BY id DESC LIMIT :limit")
    suspend fun earlier(chatId: String, isGroup: Boolean, beforeId: Long, limit: Int): List<MessageEntity>

    @Query("SELECT COUNT(*) FROM messages WHERE chatId = :chatId AND isGroup = :isGroup")
    suspend fun count(chatId: String, isGroup: Boolean): Int

    @Query("SELECT COUNT(*) FROM messages")
    suspend fun countAll(): Int

    @Query("DELETE FROM messages")
    suspend fun clearAll()
}

@Dao
interface PostDao {
    @Insert
    suspend fun insert(post: PostEntity): Long

    @Update
    suspend fun update(post: PostEntity)

    @Query("SELECT * FROM posts ORDER BY time DESC LIMIT :limit OFFSET :offset")
    suspend fun page(limit: Int, offset: Int): List<PostEntity>

    @Query("SELECT * FROM posts ORDER BY time DESC")
    fun observeAll(): Flow<List<PostEntity>>

    @Query("SELECT * FROM posts WHERE id = :id")
    suspend fun get(id: Long): PostEntity?

    @Delete
    suspend fun delete(post: PostEntity)

    /** The user's own posts only — seed posts are not user data. */
    @Query("SELECT COUNT(*) FROM posts WHERE isMine = 1")
    suspend fun countMine(): Int

    @Query("DELETE FROM posts")
    suspend fun clearAll()
}

@Dao
interface PostCommentDao {
    @Insert
    suspend fun insert(comment: PostCommentEntity): Long

    @Query("SELECT * FROM post_comments WHERE postId = :postId ORDER BY id DESC LIMIT :limit")
    suspend fun latest(postId: Long, limit: Int): List<PostCommentEntity>

    @Query("SELECT * FROM post_comments WHERE id = :id")
    suspend fun get(id: Long): PostCommentEntity?

    @Query("SELECT * FROM post_comments WHERE postId = :postId AND id < :beforeId ORDER BY id DESC LIMIT :limit")
    suspend fun earlier(postId: Long, beforeId: Long, limit: Int): List<PostCommentEntity>

    @Query("SELECT COUNT(*) FROM post_comments WHERE postId = :postId")
    suspend fun count(postId: Long): Int

    @Delete
    suspend fun delete(comment: PostCommentEntity)

    @Query("DELETE FROM post_comments WHERE postId = :postId")
    suspend fun deleteByPost(postId: Long)

    @Query("DELETE FROM post_comments")
    suspend fun clearAll()
}

@Dao
interface ChallengeDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(ch: ChallengeEntity): Long

    @Update
    suspend fun update(ch: ChallengeEntity)

    @Query("SELECT * FROM challenges ORDER BY startDate DESC")
    fun observeAll(): Flow<List<ChallengeEntity>>

    @Query("SELECT * FROM challenges WHERE id = :id")
    suspend fun get(id: Long): ChallengeEntity?

    @Delete
    suspend fun delete(ch: ChallengeEntity)

    @Query("SELECT COUNT(*) FROM challenges")
    suspend fun count(): Int

    @Query("DELETE FROM challenges")
    suspend fun clearAll()
}

@Dao
interface WalkerDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(walker: WalkerEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(walkers: List<WalkerEntity>)

    @Query("SELECT * FROM walkers ORDER BY distanceKm ASC")
    fun observeAll(): Flow<List<WalkerEntity>>

    @Query("SELECT * FROM walkers")
    suspend fun all(): List<WalkerEntity>

    @Query("SELECT * FROM walkers WHERE id = :id")
    suspend fun get(id: String): WalkerEntity?

    @Query("DELETE FROM walkers")
    suspend fun clearAll()
}

@Dao
interface WalkerRatingDao {
    @Insert
    suspend fun insert(rating: WalkerRatingEntity): Long

    @Query("SELECT * FROM walker_ratings WHERE walkerId = :walkerId")
    suspend fun forWalker(walkerId: String): List<WalkerRatingEntity>

    @Query("DELETE FROM walker_ratings")
    suspend fun clearAll()
}

@Dao
interface TrustedContactDao {
    @Insert
    suspend fun insert(contact: TrustedContactEntity): Long

    @Query("SELECT * FROM trusted_contacts ORDER BY id ASC")
    fun observeAll(): Flow<List<TrustedContactEntity>>

    @Query("SELECT * FROM trusted_contacts ORDER BY id ASC")
    suspend fun all(): List<TrustedContactEntity>

    @Query("SELECT COUNT(*) FROM trusted_contacts")
    suspend fun count(): Int

    @Delete
    suspend fun delete(contact: TrustedContactEntity)

    @Query("DELETE FROM trusted_contacts")
    suspend fun clearAll()
}

@Dao
interface NotificationDao {
    @Insert
    suspend fun insert(n: NotificationEntity): Long

    @Query("SELECT * FROM notifications ORDER BY time DESC LIMIT :limit OFFSET :offset")
    suspend fun page(limit: Int, offset: Int): List<NotificationEntity>

    @Query("SELECT COUNT(*) FROM notifications WHERE isRead = 0")
    suspend fun unreadCount(): Int

    @Query("SELECT COUNT(*) FROM notifications")
    suspend fun count(): Int

    @Query("UPDATE notifications SET isRead = 1 WHERE isRead = 0")
    suspend fun markAllRead()

    @Query("DELETE FROM notifications WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM notifications")
    suspend fun clearAll()
}

@Dao
interface GroupDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(group: GroupEntity)

    @Query("SELECT * FROM groups ORDER BY name ASC")
    fun observeAll(): Flow<List<GroupEntity>>

    @Query("SELECT * FROM groups WHERE id = :id")
    suspend fun get(id: String): GroupEntity?

    @Delete
    suspend fun delete(group: GroupEntity)

    @Query("DELETE FROM groups")
    suspend fun clearAll()
}

@Dao
interface RouteDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(route: RouteEntity): Long

    @Query("SELECT * FROM routes ORDER BY name ASC")
    fun observeAll(): Flow<List<RouteEntity>>

    @Query("DELETE FROM routes")
    suspend fun clearAll()
}

@Dao
interface HealthDayStepDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: HealthDayStepEntity)

    @Query("SELECT * FROM health_day_steps WHERE date = :date")
    suspend fun get(date: String): HealthDayStepEntity?

    @Query("SELECT COUNT(*) FROM health_day_steps")
    suspend fun count(): Int

    @Query("DELETE FROM health_day_steps")
    suspend fun clearAll()
}

@Dao
interface BlockDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun block(block: BlockEntity)

    @Query("DELETE FROM blocks WHERE walkerId = :walkerId")
    suspend fun unblock(walkerId: String)

    @Query("SELECT walkerId FROM blocks")
    suspend fun allBlocked(): List<String>

    @Query("SELECT EXISTS(SELECT 1 FROM blocks WHERE walkerId = :walkerId)")
    suspend fun isBlocked(walkerId: String): Boolean

    @Query("SELECT COUNT(*) FROM blocks")
    suspend fun count(): Int

    @Query("DELETE FROM blocks")
    suspend fun clearAll()
}

@Dao
interface LiveWalkSessionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(session: LiveWalkSessionEntity)

    @Query("SELECT * FROM live_walk_session WHERE id = 1")
    suspend fun get(): LiveWalkSessionEntity?

    @Query("SELECT COUNT(*) FROM live_walk_session")
    suspend fun count(): Int

    @Query("DELETE FROM live_walk_session WHERE id = 1")
    suspend fun clear()
}

@Dao
interface WeightEntryDao {
    @Insert
    suspend fun insert(entry: WeightEntryEntity): Long

    /** Newest entry overall (latest date, then latest log time). */
    @Query("SELECT * FROM weight_entries ORDER BY date DESC, time DESC LIMIT 1")
    suspend fun latest(): WeightEntryEntity?

    /** Weigh-in history, newest first. */
    @Query("SELECT * FROM weight_entries ORDER BY date DESC, time DESC LIMIT :limit")
    suspend fun history(limit: Int): List<WeightEntryEntity>

    /** All entries, oldest first (backup export order). */
    @Query("SELECT * FROM weight_entries ORDER BY id ASC")
    suspend fun all(): List<WeightEntryEntity>

    @Query("SELECT COUNT(*) FROM weight_entries")
    suspend fun count(): Int

    @Query("DELETE FROM weight_entries WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM weight_entries")
    suspend fun clearAll()
}

@Dao
interface WaterEntryDao {
    @Insert
    suspend fun insert(entry: WaterEntryEntity): Long

    /** Total ml drunk on one day, 0 when nothing was logged. */
    @Query("SELECT COALESCE(SUM(ml), 0) FROM water_entries WHERE date = :date")
    suspend fun totalForDate(date: String): Int

    /** Live total for one day — the water UI collects this. */
    @Query("SELECT COALESCE(SUM(ml), 0) FROM water_entries WHERE date = :date")
    fun observeTotalForDate(date: String): Flow<Int>

    /** One day's drinks, newest first. */
    @Query("SELECT * FROM water_entries WHERE date = :date ORDER BY time DESC, id DESC")
    suspend fun entriesForDate(date: String): List<WaterEntryEntity>

    /** Drinks in an inclusive date range, newest first. */
    @Query("SELECT * FROM water_entries WHERE date BETWEEN :from AND :to ORDER BY date DESC, time DESC, id DESC")
    suspend fun entriesInRange(from: String, to: String): List<WaterEntryEntity>

    /** All entries, oldest first (backup export order). */
    @Query("SELECT * FROM water_entries ORDER BY id ASC")
    suspend fun all(): List<WaterEntryEntity>

    @Query("SELECT COUNT(*) FROM water_entries")
    suspend fun count(): Int

    @Query("DELETE FROM water_entries WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM water_entries")
    suspend fun clearAll()
}

@Dao
interface SleepEntryDao {
    @Insert
    suspend fun insert(entry: SleepEntryEntity): Long

    /**
     * The logged night for one date, if any. B1 / QA #6: the
     * v13→v14 night recompute can leave two rows on one night
     * (nothing is deleted) — the newest log time wins at read.
     */
    @Query("SELECT * FROM sleep_entries WHERE nightDate = :nightDate ORDER BY time DESC, id DESC LIMIT 1")
    suspend fun sleepEntryForNight(nightDate: String): SleepEntryEntity?

    /**
     * Nights in an inclusive date range, newest first. Duplicate
     * nights (see above) order newest-log-first within the night;
     * the repository dedupes to one row per night.
     */
    @Query("SELECT * FROM sleep_entries WHERE nightDate BETWEEN :from AND :to ORDER BY nightDate DESC, time DESC, id DESC")
    suspend fun entriesInRange(from: String, to: String): List<SleepEntryEntity>

    @Query("SELECT COUNT(*) FROM sleep_entries")
    suspend fun count(): Int

    @Query("DELETE FROM sleep_entries WHERE nightDate = :nightDate")
    suspend fun deleteByNight(nightDate: String)

    /** All entries, oldest first (backup export order). */
    @Query("SELECT * FROM sleep_entries ORDER BY id ASC")
    suspend fun all(): List<SleepEntryEntity>

    @Query("DELETE FROM sleep_entries WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM sleep_entries")
    suspend fun clearAll()
}

@Dao
interface DetectedWorkoutDao {
    @Insert
    suspend fun insert(workout: DetectedWorkoutEntity): Long

    @Query("SELECT * FROM detected_workouts WHERE id = :id")
    suspend fun get(id: Long): DetectedWorkoutEntity?

    /** Pending suggestions, newest first. */
    @Query("SELECT * FROM detected_workouts ORDER BY startedAtMs DESC")
    suspend fun pending(): List<DetectedWorkoutEntity>

    /** The suggestion for one start instant, if any (dedupe lookup). */
    @Query("SELECT * FROM detected_workouts WHERE startedAtMs = :startedAtMs LIMIT 1")
    suspend fun byStartedAt(startedAtMs: Long): DetectedWorkoutEntity?

    @Query("DELETE FROM detected_workouts WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT COUNT(*) FROM detected_workouts")
    suspend fun count(): Int

    @Query("DELETE FROM detected_workouts")
    suspend fun clearAll()
}

@Dao
interface FoodEntryDao {
    @Insert
    suspend fun insert(entry: FoodEntryEntity): Long

    /** One day's entries in log order (oldest first). */
    @Query("SELECT * FROM food_entries WHERE date = :date ORDER BY time ASC, id ASC")
    suspend fun entriesForDate(date: String): List<FoodEntryEntity>

    /** Live one-day list — the food screen collects this. */
    @Query("SELECT * FROM food_entries WHERE date = :date ORDER BY time ASC, id ASC")
    fun observeEntriesForDate(date: String): Flow<List<FoodEntryEntity>>

    /** One meal of one day, log order (repeat-yesterday source). */
    @Query("SELECT * FROM food_entries WHERE date = :date AND meal = :meal ORDER BY time ASC, id ASC")
    suspend fun entriesForMeal(date: String, meal: String): List<FoodEntryEntity>

    /** Total kcal logged on one day, 0 when nothing was logged. */
    @Query("SELECT COALESCE(SUM(kcal), 0) FROM food_entries WHERE date = :date")
    suspend fun totalKcalForDate(date: String): Int

    /** Live day total — Today / Health hub tiles collect this. */
    @Query("SELECT COALESCE(SUM(kcal), 0) FROM food_entries WHERE date = :date")
    fun observeTotalKcalForDate(date: String): Flow<Int>

    /** All entries, oldest first (backup export order). */
    @Query("SELECT * FROM food_entries ORDER BY id ASC")
    suspend fun all(): List<FoodEntryEntity>

    @Query("SELECT COUNT(*) FROM food_entries")
    suspend fun count(): Int

    @Query("DELETE FROM food_entries WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM food_entries")
    suspend fun clearAll()
}
