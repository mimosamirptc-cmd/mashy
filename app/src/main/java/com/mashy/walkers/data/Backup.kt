package com.mashy.walkers.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Full JSON backup export / import (web parity, hardened):
 * - every table is included, notifications included
 * - an import with an empty/missing profile is refused BEFORE anything changes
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
        val blocks: List<String> = emptyList()
    )

    @Serializable data class ProfileJson(
        val name: String, val city: String, val goal: Int, val weightKg: Int,
        val language: String, val stepSource: String, val healthApp: String?,
        val healthConnected: Boolean, val healthLastSync: Long, val streakFreezes: Int,
        val freezeMonth: String, val reminderTime: String,
        val muteFriendNotifications: Boolean, val muteRequestNotifications: Boolean,
        val authMethod: String, val authId: String, val avatarUri: String?,
        /** Illustrated avatar 0..5, -1 = none. Default keeps old backups readable. */
        val avatarIndex: Int = -1
    )
    @Serializable data class DailyStepJson(val date: String, val steps: Int, val goal: Int, val liveWalkSteps: Int, val healthSteps: Int, val manualSteps: Int, val backgroundSteps: Int = 0)
    @Serializable data class WalkJson(val startedAt: Long, val endedAt: Long?, val durationSec: Int, val steps: Int, val gpsKm: Double?, val routeJson: String?, val kind: String, val buddyId: String?, val date: String, val status: String, val requestId: Long? = null, val id: Long = 0)
    @Serializable data class WalkRequestJson(val kind: String, val date: String, val time: String, val area: String, val durationMin: Int, val rangeKm: Int, val status: String, val acceptedBy: String?, val fallbackEnabled: Boolean, val fallbackDate: String?, val fallbackTime: String?, val createdAt: Long, val id: Long = 0, val lookupFailed: Boolean = false)
    @Serializable data class MessageJson(val chatId: String, val isGroup: Boolean, val sender: String, val text: String, val time: Long)
    @Serializable data class PostJson(val author: String, val authorId: String, val text: String, val steps: Int?, val distanceKm: Double?, val kcal: Double?, val time: Long, val isMine: Boolean, val id: Long = 0)
    @Serializable data class PostCommentJson(val postId: Long, val author: String, val text: String, val time: Long, val isMine: Boolean)
    @Serializable data class ChallengeJson(val title: String, val type: String, val targetSteps: Int, val targetGoalDays: Int, val startDate: String, val endDate: String, val progressSteps: Int, val goalDaysDone: Int, val joined: Boolean)
    @Serializable data class WalkerJson(val id: String, val name: String, val city: String, val area: String, val distanceKm: Double, val lifetimeSteps: Long, val streak: Int, val rating: Double, val ratingCount: Int, val badgesJson: String, val achievementsJson: String, val weeklyPace: Int, val joinedAt: Long, val avatarIndex: Int)
    @Serializable data class WalkerRatingJson(val walkerId: String, val walkId: Long, val stars: Int, val time: Long)
    @Serializable data class TrustedContactJson(val name: String, val phone: String)
    @Serializable data class NotificationJson(val type: String, val title: String, val body: String, val time: Long, val isRead: Boolean)
    @Serializable data class GroupJson(val id: String, val name: String, val area: String, val memberCount: Int, val joined: Boolean, val memberIds: String = "")
    @Serializable data class RouteJson(val name: String, val area: String, val distanceKm: Double, val pointsJson: String?)
    @Serializable data class HealthDayStepJson(val date: String, val app: String, val reportedSteps: Int, val countedSteps: Int)

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    fun toJson(data: BackupData): String = json.encodeToString(data)

    fun fromJson(raw: String): BackupData = json.decodeFromString(raw)

    /** File used for the automatic backup taken before an import replaces data.
     * The clear-test-walks snapshot has its own file (see
     * [clearAutoBackupFile]) so a clear can no longer overwrite this one. */
    fun autoBackupFile(context: Context): File = File(context.filesDir, "mashy-auto-backup.json")

    fun writeAutoBackup(context: Context, jsonText: String) {
        autoBackupFile(context).writeText(jsonText)
    }

    fun readAutoBackup(context: Context): String? {
        val f = autoBackupFile(context)
        return if (f.exists()) f.readText() else null
    }

    /**
     * Separate auto-backup file for the clear-test-walks path (H-6).
     * clearTestWalks used to write its snapshot to the same
     * mashy-auto-backup.json the import path uses, so import → clear →
     * Undo restored the pre-clear state instead of the pre-import
     * state. The clear snapshot now lives here; undoLastImport still
     * reads only the import file, so an intervening clear can no
     * longer destroy the import undo. Nothing restores this file yet
     * — it is kept for a future undo-clear.
     */
    fun clearAutoBackupFile(context: Context): File = File(context.filesDir, "mashy-clear-auto-backup.json")

    fun writeClearAutoBackup(context: Context, jsonText: String) {
        clearAutoBackupFile(context).writeText(jsonText)
    }

    fun readClearAutoBackup(context: Context): String? {
        val f = clearAutoBackupFile(context)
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
