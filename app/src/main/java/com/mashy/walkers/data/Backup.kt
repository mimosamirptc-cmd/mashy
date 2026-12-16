package com.mashy.walkers.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Full JSON backup export / import (web parity, hardened):
 * - every table is included, notifications included
 * - an import with a missing profile is refused BEFORE anything changes
 *   (R51/D6: a blank profile NAME is legitimate — a fresh install starts
 *   with an empty name — so blank names import verbatim, not refused)
 * - the current data is auto-backed-up to a file before any replace
 */
object Backup {

    @Serializable
    data class BackupData(
        val version: Int = 1,
        val exportedAt: Long = 0L,
        val profile: ProfileJson? = null,
        val dailySteps: List<DailyStepJson> = emptyList(),
        val walks: List<WalkJson> = emptyList(),
        val walkRequests: List<WalkRequestJson> = emptyList(),
        val messages: List<MessageJson> = emptyList(),
        val posts: List<PostJson> = emptyList(),
        val postComments: List<PostCommentJson> = emptyList(),
        val challenges: List<ChallengeJson> = emptyList(),
        val walkers: List<WalkerJson> = emptyList(),
        val walkerRatings: List<WalkerRatingJson> = emptyList(),
        val trustedContacts: List<TrustedContactJson> = emptyList(),
        val notifications: List<NotificationJson> = emptyList(),
        val groups: List<GroupJson> = emptyList(),
        val routes: List<RouteJson> = emptyList(),
        val healthDaySteps: List<HealthDayStepJson> = emptyList(),
        val blocks: List<String> = emptyList(),
        /** Phase 1 health (v12): defaults keep old backups importable. */
        val weightEntries: List<WeightEntryJson> = emptyList(),
        val waterEntries: List<WaterEntryJson> = emptyList(),
        /** Phase 2 health (v13): manual sleep logs. Detected-workout
         * suggestions are NOT backed up — they are pending prompts,
         * like the live-walk session, not history. Defaults keep old
         * backups importable. */
        val sleepEntries: List<SleepEntryJson> = emptyList(),
        /** P3 (v15): food-diary entries. Default keeps old backups
         * importable (they restore with no food entries). */
        val foodEntries: List<FoodEntryJson> = emptyList(),
        /** L1: best-ever displayed level (milestone title badges).
         * Default 0 keeps old backups importable. */
        val bestLevelEver: Int = 0
    )

    @Serializable data class ProfileJson(
        val name: String, val city: String, val goal: Int, val weightKg: Int,
        val language: String, val stepSource: String, val healthApp: String?,
        val healthConnected: Boolean, val healthLastSync: Long, val streakFreezes: Int,
        val freezeMonth: String, val reminderTime: String,
        val muteFriendNotifications: Boolean, val muteRequestNotifications: Boolean,
        val authMethod: String, val authId: String, val avatarUri: String?,
        /** Illustrated avatar 0..5, -1 = none. Default keeps old backups readable. */
        val avatarIndex: Int = -1,
        /** Phase 1 health (v12): null = height unset. Defaults keep old backups readable. */
        val heightCm: Int? = null, val waterGoalMl: Int = 2000,
        /** Phase 2 health (v13): daily sleep goal in minutes, 480 = 8 h. Default keeps old backups readable. */
        val sleepGoalMin: Int = 480,
        /** P3 (v15): birth YEAR only (never a full date) and sex
         * "MALE"/"FEMALE" for the calories estimate. Defaults keep
         * old backups readable — they restore as null (unset). */
        val birthYear: Int? = null, val sex: String? = null
    )
    @Serializable data class DailyStepJson(val date: String, val steps: Int, val goal: Int, val liveWalkSteps: Int, val healthSteps: Int, val manualSteps: Int, val backgroundSteps: Int = 0)
    // routeJson is carried as an opaque string in both directions
    // (export and import copy it verbatim), so manual-pause segment
    // breaks (`[]` markers, see RouteSegments) survive a round-trip.
    @Serializable data class WalkJson(val startedAt: Long, val endedAt: Long?, val durationSec: Int, val steps: Int, val gpsKm: Double?, val routeJson: String?, val kind: String, val buddyId: String?, val date: String, val status: String, val requestId: Long? = null, val id: Long = 0,
        /** B1: detected-walk marker, so a restored detected walk keeps
         * earning no +50 walk XP. Default keeps old backups readable. */
        val isDetected: Boolean = false)
    @Serializable data class WalkRequestJson(val kind: String, val date: String, val time: String, val area: String, val durationMin: Int, val rangeKm: Int, val status: String, val acceptedBy: String?, val fallbackEnabled: Boolean, val fallbackDate: String?, val fallbackTime: String?, val createdAt: Long, val id: Long = 0, val lookupFailed: Boolean = false)
    @Serializable data class MessageJson(val chatId: String, val isGroup: Boolean, val sender: String, val text: String, val time: Long)
    @Serializable data class PostJson(val author: String, val authorId: String, val text: String, val steps: Int?, val distanceKm: Double?, val kcal: Double?, val time: Long, val isMine: Boolean, val id: Long = 0,
        /** Area C (v11): the walk this post was shared from, if any. Defaults keep old backups readable. */
        val walkId: Long? = null, val kudosCount: Int = 0, val likedByMe: Boolean = false)
    @Serializable data class PostCommentJson(val postId: Long, val author: String, val text: String, val time: Long, val isMine: Boolean)
    @Serializable data class ChallengeJson(val title: String, val type: String, val targetSteps: Int, val targetGoalDays: Int, val startDate: String, val endDate: String, val progressSteps: Int, val goalDaysDone: Int, val joined: Boolean)
    // LOW-2 / LOW-3: lifetimeSteps and weeklyPace were deleted from
    // WalkerEntity — old backups still carrying them import cleanly
    // because the parser below sets ignoreUnknownKeys = true.
    @Serializable data class WalkerJson(val id: String, val name: String, val city: String, val area: String, val distanceKm: Double, val streak: Int, val rating: Double, val ratingCount: Int, val badgesJson: String, val achievementsJson: String, val joinedAt: Long, val avatarIndex: Int)
    @Serializable data class WalkerRatingJson(val walkerId: String, val walkId: Long, val stars: Int, val time: Long)
    @Serializable data class TrustedContactJson(val name: String, val phone: String)
    @Serializable data class NotificationJson(val type: String, val title: String, val body: String, val time: Long, val isRead: Boolean)
    @Serializable data class GroupJson(val id: String, val name: String, val area: String, val memberCount: Int, val joined: Boolean, val memberIds: String = "")
    @Serializable data class RouteJson(val name: String, val area: String, val distanceKm: Double, val pointsJson: String?)
    @Serializable data class HealthDayStepJson(val date: String, val app: String, val reportedSteps: Int, val countedSteps: Int)
    /** Phase 1 health (v12): weigh-in / water rows. No id — nothing references them. */
    @Serializable data class WeightEntryJson(val date: String, val weightKg: Double, val time: Long = 0L)
    @Serializable data class WaterEntryJson(val date: String, val ml: Int, val time: Long = 0L)
    /** Phase 2 health (v13): manual sleep logs. No id — nothing references them. */
    @Serializable data class SleepEntryJson(val nightDate: String, val bedtimeMs: Long, val wakeMs: Long, val source: String = "manual", val time: Long = 0L)
    /** P3 (v15): food-diary rows. No id — nothing references them. */
    @Serializable data class FoodEntryJson(val date: String, val meal: String, val name: String, val kcal: Int, val portionLabel: String = "", val time: Long = 0L, val source: String = "LIST")

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    fun toJson(data: BackupData): String = json.encodeToString(data)

    fun fromJson(raw: String): BackupData = json.decodeFromString(raw)

    /** File used for the automatic backup taken before an import replaces data. */
    fun autoBackupFile(context: Context): File = File(context.filesDir, "mashy-auto-backup.json")

    fun writeAutoBackup(context: Context, jsonText: String) {
        autoBackupFile(context).writeText(jsonText)
    }

    fun readAutoBackup(context: Context): String? {
        val f = autoBackupFile(context)
        return if (f.exists()) f.readText() else null
    }

}

/**
 * Failure kinds for [Backup] import / undo, carried as the exception of the
 * failed [Result] from [Repository.importBackupJson] /
 * [Repository.undoLastImport] so the UI can show the right message instead
 * of one misleading string for every failure:
 * - [InvalidBackupException]: the file is not a valid Mashy backup
 *   (unparseable JSON, or a missing/empty profile) — nothing was changed.
 * - [NoAutoBackupException]: there is no auto-backup to undo to.
 * - any other exception: a DB/IO failure mid-import — the file may have
 *   been valid, so the "not a valid backup" text would be wrong.
 */
class InvalidBackupException : IllegalArgumentException("INVALID_BACKUP")

class NoAutoBackupException : IllegalStateException("NO_AUTO_BACKUP")

/** Final audit: import/undo must never replace the DB under a live
 * walk (the session would vanish while service/GPS/sharing run). */
class LiveWalkActiveException : IllegalStateException("LIVE_WALK_ACTIVE")
