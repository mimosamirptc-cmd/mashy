package com.mashy.walkers.data

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.Timestamp
import java.util.Date
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.mashy.walkers.service.NotificationPrefs
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Firestore data access: cloud profiles, walk requests and chat
 * messages. Everything is suspend / Flow, and nothing here ever throws
 * into the UI (except [CancellationException], always rethrown):
 * suspend functions return false / "" on failure and Flows emit
 * [Result.failure] on listener error — callers must treat a failure as
 * "unknown / unavailable" (and show it), never as "nobody exists".
 * A listener stays registered after an error, so a later snapshot can
 * still deliver a success; a failed listener is re-registered by
 * re-collecting (the screens' retry does exactly that). Failures are
 * logged with [Log.w].
 *
 * Honest limits:
 * - No users are ever invented and no message is ever fabricated: every
 *   row comes from the server, and an empty result only means the query
 *   returned nothing (or failed — check logcat).
 * - Composite indexes: [observeIncomingRequests] (status + kind +
 *   geohash5 + expiresAt) and [observeMyRequests]
 *   (creatorUid/accepterUid + createdAt) need Firestore composite
 *   indexes. Until they are created in the console,
 *   those listeners fail with FAILED_PRECONDITION and emit
 *   [Result.failure] — never a silent empty list. The first failure's
 *   logcat line carries the console link to create the index.
 * - [observeProfiles] excludes nothing here: callers filter out the
 *   signed-in user themselves and blocked walkers.
 * - The FCM token is NOT stored in the public profile doc (rules cannot
 *   restrict reads to single fields, so any signed-in user could read
 *   it there). It lives in the owner-only subcollection
 *   `profiles/{uid}/private/token` (see [updateMyFcmToken]); when no
 *   token is stored yet, nothing is written. [upsertMyProfile] also
 *   deletes a legacy `fcmToken` field from the public doc, so a token
 *   written by an older app version does not stay readable.
 * - Times are client epoch ms (same convention as the local DB), not
 *   server timestamps — except [CloudProfile.updatedAt], which is a
 *   server timestamp used only for ordering.
 *
 * Awaiting Tasks: `kotlinx.coroutines.tasks.await` is NOT used —
 * kotlinx-coroutines-play-services is not in the dependencies and no
 * new dependency is added here. [awaitTask] (bottom of this file,
 * shared with AuthRepository) wraps addOnCompleteListener in
 * [suspendCancellableCoroutine] instead.
 */

private fun DocumentSnapshot.safeString(field: String): String? =
    get(field) as? String
private fun DocumentSnapshot.safeLong(field: String): Long? =
    (get(field) as? Number)?.toLong()
private fun DocumentSnapshot.safeDouble(field: String): Double? =
    (get(field) as? Number)?.toDouble()
private fun DocumentSnapshot.safeTimestamp(field: String): Timestamp? =
    get(field) as? Timestamp

class FirestoreRepository(context: Context) {
    private val appContext = context.applicationContext
    /** Serialises block-outbox read-modify-write cycles. */
    private val blockOutboxMutex = Mutex()
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()

    // ------------------------------------------------------------------ profiles

    /** Real, rounded lifetime stats published on the profile (BZ).
     * Computed from Room by the caller; never invented, and no
     * location ever rides along. Null on profiles written before BZ. */
    data class ProfileStats(
        val totalKm: Int,
        val level: Int,
        val bestStreak: Int,
        val badges: Int
    )

    /** A real user's public profile, as stored in `profiles/{uid}`. */
    data class CloudProfile(
        val uid: String = "",
        val name: String = "",
        val city: String = "",
        val goal: Int = Constants.DEFAULT_GOAL,
        val avatarIndex: Int = -1,
        /** No longer stored in the public profile doc (the FCM token
         * lives in the owner-only `private/token` subcollection), so a
         * server-read profile always has this empty. Kept so existing
         * callers keep compiling; nothing reads it. */
        val fcmToken: String = "",
        /** Server timestamp; null while the write is still pending. */
        val updatedAt: Long? = null,
        /** BZ stats; null until that user runs a BZ build. */
        val stats: ProfileStats? = null
    )

    private fun DocumentSnapshot.toCloudProfile(): CloudProfile {
        val statsMap = get("stats") as? Map<*, *>
        fun statInt(key: String): Int? = (statsMap?.get(key) as? Number)?.toInt()
        val totalKm = statInt("totalKm")
        val level = statInt("level")
        val bestStreak = statInt("bestStreak")
        val badges = statInt("badges")
        return CloudProfile(
            uid = id,
            name = safeString("name").orEmpty(),
            city = safeString("city").orEmpty(),
            goal = safeLong("goal")?.toInt() ?: Constants.DEFAULT_GOAL,
            avatarIndex = safeLong("avatarIndex")?.toInt() ?: -1,
            fcmToken = safeString("fcmToken").orEmpty(),
            updatedAt = safeTimestamp("updatedAt")?.toDate()?.time,
            stats = if (totalKm != null && level != null && bestStreak != null && badges != null) {
                ProfileStats(totalKm, level, bestStreak, badges)
            } else {
                null
            }
        )
    }

    private fun storedFcmToken(): String = try {
        appContext.getSharedPreferences("mashy_prefs", Context.MODE_PRIVATE)
            .getString("fcm_token", "").orEmpty()
    } catch (_: Exception) {
        ""
    }

    /**
     * Create or update my profile doc (`profiles/{uid}`, merge — never
     * overwrites fields another write set). No-op when the local
     * profile is not linked ([ProfileEntity.firebaseUid] blank): an
     * unlinked profile has no cloud identity and must not create a doc.
     * The FCM token is written to the owner-only `private/token`
     * subcollection, not the public doc (see the class KDoc); a legacy
     * `fcmToken` field left in the public doc by an older app version
     * is deleted here, and a blank stored token never overwrites the
     * stored one.
     */
    suspend fun upsertMyProfile(profile: ProfileEntity, stats: ProfileStats? = null) {
        val uid = profile.firebaseUid
        if (uid.isBlank()) return
        try {
            val fields = mutableMapOf<String, Any>(
                "name" to profile.name.take(120),
                "city" to profile.city.take(80),
                "goal" to profile.goal,
                "avatarIndex" to profile.avatarIndex,
                "fcmToken" to FieldValue.delete(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (stats != null) {
                // BZ: real rounded Room values only (see ProfileStats).
                // Merge-write of the whole stats map so a stale partial
                // map can never survive.
                fields["stats"] = mapOf(
                    "totalKm" to stats.totalKm.coerceAtLeast(0),
                    "level" to stats.level.coerceAtLeast(1),
                    "bestStreak" to stats.bestStreak.coerceAtLeast(0),
                    "badges" to stats.badges.coerceAtLeast(0),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            }
            try {
                db.collection(COLLECTION_PROFILES).document(uid)
                    .set(fields, SetOptions.merge()).awaitTask()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "upsertMyProfile failed (uid=$uid)", e)
            }
            // Token write is decoupled: a profile-write failure must
            // not block FCM token refresh, and vice versa.
            try {
            val token = storedFcmToken()
            if (token.isNotBlank()) {
                db.collection(COLLECTION_PROFILES).document(uid)
                    .collection(COLLECTION_PRIVATE).document(DOC_TOKEN)
                    .set(
                        mapOf<String, Any>(
                            "fcmToken" to token,
                            "updatedAt" to FieldValue.serverTimestamp()
                        ) + NotificationPrefs.serverFields(appContext),
                        SetOptions.merge()
                    ).awaitTask()
            }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "upsertMyProfile token write failed (uid=$uid)", e)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "upsertMyProfile failed (uid=$uid)", e)
        }
    }

    /**
     * Update only my FCM token (called by MashyMessagingService when a
     * new token arrives), in the owner-only `private/token`
     * subcollection — never in the public profile doc. No-op for a
     * blank uid or token — a blank token must never overwrite a stored
     * one.
     */
    suspend fun updateMyFcmToken(uid: String, token: String) {
        if (uid.isBlank() || token.isBlank()) return
        try {
            db.collection(COLLECTION_PROFILES).document(uid)
                .collection(COLLECTION_PRIVATE).document(DOC_TOKEN)
                .set(
                    mapOf<String, Any>(
                        "fcmToken" to token,
                        "updatedAt" to FieldValue.serverTimestamp()
                    ) + NotificationPrefs.serverFields(appContext),
                    SetOptions.merge()
                ).awaitTask()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "updateMyFcmToken failed (uid=$uid)", e)
        }
    }

    /**
     * Sync only my notification-category preferences to the private
     * token doc, so the push Worker can honour a chat mute before
     * sending a system-displayed payload (which never reaches the
     * local mute check when the app is killed). Called when a
     * category switch flips; the token writes above also carry the
     * full snapshot, so an existing mute syncs on the next foreground
     * token refresh even if this write is missed. The stored token
     * rides along when present so the write also satisfies the rules
     * shape on a not-yet-created doc. Best-effort: local prefs stay
     * authoritative on-device either way.
     */
    suspend fun syncNotificationPrefs(uid: String) {
        if (uid.isBlank()) return
        try {
            val fields = mutableMapOf<String, Any>(
                "updatedAt" to FieldValue.serverTimestamp()
            )
            fields.putAll(NotificationPrefs.serverFields(appContext))
            storedFcmToken().takeIf { it.isNotBlank() }
                ?.let { fields["fcmToken"] = it }
            db.collection(COLLECTION_PROFILES).document(uid)
                .collection(COLLECTION_PRIVATE).document(DOC_TOKEN)
                .set(fields, SetOptions.merge()).awaitTask()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "syncNotificationPrefs failed (uid=$uid)", e)
        }
    }

    // ------------------------------------------------------------------ server block (BZ)

    /**
     * BZ: mirror a block to `profiles/{uid}/blocked/{blockedUid}` so
     * the rules can refuse that user's accepts of my requests (local
     * hiding alone could not). Owner-only subcollection; the doc
     * carries only `createdAt`. Callers must already have passed the
     * account-switch gate (profile linked to [uid]) — this function
     * trusts [uid] is the signed-in, linked account. Returns false on
     * failure (e.g. rules not yet published); the local block still
     * stands and [syncServerBlocks] retries on the next Buddy visit.
     */
    suspend fun writeServerBlock(uid: String, blockedUid: String): Boolean {
        if (uid.isBlank() || blockedUid.isBlank() || uid == blockedUid) return false
        return try {
            db.collection(COLLECTION_PROFILES).document(uid)
                .collection(COLLECTION_BLOCKED).document(blockedUid)
                .set(mapOf("createdAt" to FieldValue.serverTimestamp()))
                .awaitTask()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "writeServerBlock failed", e)
            false
        }
    }

    /** BZ: remove the server block mirror on unblock. Same gate and
     * failure contract as [writeServerBlock]. */
    suspend fun deleteServerBlock(uid: String, blockedUid: String): Boolean {
        if (uid.isBlank() || blockedUid.isBlank()) return false
        return try {
            db.collection(COLLECTION_PROFILES).document(uid)
                .collection(COLLECTION_BLOCKED).document(blockedUid)
                .delete().awaitTask()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "deleteServerBlock failed", e)
            false
        }
    }

    /**
     * BZ: re-mirror every locally blocked cloud uid (retry path for
     * blocks made before the rules were published or while offline).
     * [blockedUids] must contain cloud uids only — callers intersect
     * the local block list with known cloud profiles/participants so
     * legacy local walker ids never pollute the subcollection.
     * Best-effort per id; returns how many writes succeeded.
     */
    suspend fun syncServerBlocks(uid: String, blockedUids: Collection<String>): Int {
        var written = 0
        for (blockedUid in blockedUids.distinct()) {
            if (writeServerBlock(uid, blockedUid)) written++
        }
        return written
    }

    // BZ block outbox: block/unblock intents that could not reach
    // the server yet (offline, rules unpublished, signed out) are
    // queued on-device and drained on the next Buddy visit, so a
    // mirror is never silently missing (blocked user accepts) or
    // silently stale (unblocked user refused forever). Entries are
    // "uid|blockedUid|1" (block) / "uid|blockedUid|0" (unblock);
    // only entries for the currently linked uid are drained.
    private fun blockOutboxPrefs() =
        appContext.getSharedPreferences("mashy_prefs", Context.MODE_PRIVATE)

    fun queueServerBlock(uid: String, blockedUid: String, block: Boolean) {
        if (uid.isBlank() || blockedUid.isBlank() || uid == blockedUid) return
        val prefs = blockOutboxPrefs()
        val entries = (prefs.getStringSet(KEY_BLOCK_OUTBOX, emptySet()) ?: emptySet())
            .filterNot { it.startsWith("$uid|$blockedUid|") }
            .toMutableSet()
        entries += "$uid|$blockedUid|${if (block) 1 else 0}"
        prefs.edit().putStringSet(KEY_BLOCK_OUTBOX, entries).commit()
    }

    /** True when a queued intent for this pair is still pending. */
    fun hasQueuedServerBlock(uid: String, blockedUid: String): Boolean =
        (blockOutboxPrefs().getStringSet(KEY_BLOCK_OUTBOX, emptySet()) ?: emptySet())
            .any { it.startsWith("$uid|$blockedUid|") }

    /** Drain queued intents for [uid]; returns how many remain.
     * Serialised by [blockOutboxMutex] and merged on write-back:
     * entries queued while a drain was in flight are never erased. */
    suspend fun drainBlockOutbox(uid: String): Int {
        if (uid.isBlank()) return 0
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { blockOutboxMutex.withLock {
            val prefs = blockOutboxPrefs()
            val snapshot = (prefs.getStringSet(KEY_BLOCK_OUTBOX, emptySet()) ?: emptySet())
            val completed = mutableSetOf<String>()
            for (entry in snapshot.filter { it.startsWith("$uid|") }) {
                val parts = entry.split("|")
                if (parts.size != 3 || parts[1].isBlank() || parts[1] == uid ||
                    (parts[2] != "1" && parts[2] != "0")
                ) {
                    completed += entry // malformed: drop, never guess
                    continue
                }
                val done = if (parts[2] == "1") {
                    writeServerBlock(uid, parts[1])
                } else {
                    deleteServerBlock(uid, parts[1])
                }
                if (done) completed += entry
            }
            // Merge: re-read so intents queued during the drain stay.
            val current = (prefs.getStringSet(KEY_BLOCK_OUTBOX, emptySet()) ?: emptySet())
                .toMutableSet()
            current.removeAll(completed)
            prefs.edit().putStringSet(KEY_BLOCK_OUTBOX, current).commit()
            current.count { it.startsWith("$uid|") }
        } }
    }

    /**
     * All cloud profiles, newest-updated first, capped at 50. The
     * caller filters out the signed-in user and blocked walkers — this
     * function excludes nobody. A listener error emits
     * [Result.failure] (the listener stays registered); callers show
     * the error instead of treating it as "no walkers".
     */
    fun observeProfiles(): Flow<Result<List<CloudProfile>>> = callbackFlow {
        val registration = db.collection(COLLECTION_PROFILES)
            .orderBy("updatedAt", Query.Direction.DESCENDING)
            .limit(50)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w(TAG, "observeProfiles failed", error)
                    trySend(Result.failure(error))
                    return@addSnapshotListener
                }
                trySend(Result.success(snapshot?.documents?.map { it.toCloudProfile() } ?: emptyList()))
            }
        awaitClose { registration.remove() }
    }

    // ------------------------------------------------------------------ leaderboard

    /** One opt-in ranking row (`leaderboard/{uid}`). Existence of
     * the doc IS the consent; leaving ranking deletes it. */
    data class LeaderboardEntry(
        val uid: String = "",
        val name: String = "",
        val city: String = "",
        val avatarIndex: Int = -1,
        val level: Int = 1,
        val dailySteps: Int = 0,
        val weeklySteps: Int = 0,
        val monthlySteps: Int = 0
    ) {
        fun stepsFor(period: LeaderboardPeriod): Int = when (period) {
            LeaderboardPeriod.DAY -> dailySteps
            LeaderboardPeriod.WEEK -> weeklySteps
            LeaderboardPeriod.MONTH -> monthlySteps
        }
    }

    private fun DocumentSnapshot.toLeaderboardEntry() = LeaderboardEntry(
        uid = id,
        name = safeString("name").orEmpty(),
        city = safeString("city").orEmpty(),
        avatarIndex = safeLong("avatarIndex")?.toInt() ?: -1,
        level = (safeLong("level")?.toInt() ?: 1).coerceAtLeast(1),
        dailySteps = (safeLong("dailySteps")?.toInt() ?: 0).coerceAtLeast(0),
        weeklySteps = (safeLong("weeklySteps")?.toInt() ?: 0).coerceAtLeast(0),
        monthlySteps = (safeLong("monthlySteps")?.toInt() ?: 0).coerceAtLeast(0)
    )

    /** Top 50 for the current period key, most steps first. Stale
     * docs from an earlier day/week/month never match the key. */
    fun observeLeaderboard(
        period: LeaderboardPeriod,
        periodKey: String
    ): Flow<Result<List<LeaderboardEntry>>> = callbackFlow {
        val (keyField, stepsField) = when (period) {
            LeaderboardPeriod.DAY -> "dayKey" to "dailySteps"
            LeaderboardPeriod.WEEK -> "weekKey" to "weeklySteps"
            LeaderboardPeriod.MONTH -> "monthKey" to "monthlySteps"
        }
        val registration = db.collection(COLLECTION_LEADERBOARD)
            .whereEqualTo(keyField, periodKey)
            .orderBy(stepsField, Query.Direction.DESCENDING)
            .limit(50)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w(TAG, "observeLeaderboard failed", error)
                    trySend(Result.failure(error))
                    return@addSnapshotListener
                }
                trySend(
                    Result.success(
                        snapshot?.documents?.map { it.toLeaderboardEntry() }
                            ?: emptyList()
                    )
                )
            }
        awaitClose { registration.remove() }
    }

    /**
     * Joined-state from the server row itself: true iff
     * `leaderboard/{uid}` exists. Device-local opt-in prefs can
     * disagree after reinstall / another phone / a delete
     * elsewhere, so they must never be the source of truth.
     */
    fun observeOwnLeaderboardRow(uid: String): Flow<Result<Boolean>> =
        callbackFlow {
            if (uid.isBlank()) {
                trySend(Result.success(false))
                awaitClose { }
                return@callbackFlow
            }
            val registration = db.collection(COLLECTION_LEADERBOARD)
                .document(uid)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w(TAG, "observeOwnLeaderboardRow failed", error)
                        trySend(Result.failure(error))
                        return@addSnapshotListener
                    }
                    trySend(Result.success(snapshot?.exists() == true))
                }
            awaitClose { registration.remove() }
        }

    /** Publish my ranking row. Caller must have explicit opt-in. */
    suspend fun syncLeaderboard(
        profile: ProfileEntity,
        totals: LeaderboardTotals,
        level: Int
    ): Boolean {
        val uid = profile.firebaseUid
        if (uid.isBlank() || profile.name.isBlank()) return false
        return try {
            db.collection(COLLECTION_LEADERBOARD).document(uid).set(
                mapOf(
                    "name" to profile.name.take(120),
                    "city" to profile.city.take(80),
                    "avatarIndex" to profile.avatarIndex,
                    "level" to level.coerceAtLeast(1),
                    "dayKey" to totals.dayKey,
                    "dailySteps" to totals.dailySteps,
                    "weekKey" to totals.weekKey,
                    "weeklySteps" to totals.weeklySteps,
                    "monthKey" to totals.monthKey,
                    "monthlySteps" to totals.monthlySteps,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).awaitTask()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "syncLeaderboard failed", e)
            false
        }
    }

    /** Leave ranking: delete the public row entirely. */
    suspend fun deleteLeaderboard(uid: String): Boolean {
        if (uid.isBlank()) return false
        return try {
            db.collection(COLLECTION_LEADERBOARD).document(uid)
                .delete().awaitTask()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "deleteLeaderboard failed", e)
            false
        }
    }

    // ------------------------------------------------------------------ walk requests

    /** A walk request in `walkRequests/{id}`. `kind` / `status` are the
     * [RequestKind] / [RequestStatus] names; `createdAt` is epoch ms. */
    data class CloudWalkRequest(
        val id: String = "",
        val creatorUid: String = "",
        val creatorName: String = "",
        val creatorCity: String = "",
        val kind: String = RequestKind.NOW.name,
        /** yyyy-MM-dd */
        val date: String = "",
        /** HH:mm */
        val time: String = "",
        val area: String = "",
        val durationMin: Int = 45,
        val rangeKm: Int = Constants.DEFAULT_WALK_NOW_RANGE_KM,
        val status: String = RequestStatus.OPEN.name,
        val accepterUid: String = "",
        val accepterName: String = "",
        val createdAt: Long = 0L,
        // BZ schemaVersion 2. Exact coordinates are NEVER stored:
        // geohash6 is a ~1.1 x 0.6 km cell, geohash5 its prefix.
        // Pre-BZ docs have these blank/null and are treated as
        // expired (never shown live, never acceptable).
        val geohash6: String = "",
        val geohash5: String = "",
        val district: String = "",
        /** "geocoder" | "city" (see DistrictResolver). */
        val districtSource: String = "",
        /** Epoch ms; null on pre-BZ docs. */
        val expiresAt: Long? = null,
        /** Epoch ms, PLANNED only; null for NOW and pre-BZ docs. */
        val plannedAt: Long? = null,
        val schemaVersion: Int = 1
    )

    private fun DocumentSnapshot.toCloudWalkRequest(): CloudWalkRequest = CloudWalkRequest(
        id = id,
        creatorUid = safeString("creatorUid").orEmpty(),
        creatorName = safeString("creatorName").orEmpty(),
        creatorCity = safeString("creatorCity").orEmpty(),
        kind = safeString("kind") ?: RequestKind.NOW.name,
        date = safeString("date").orEmpty(),
        time = safeString("time").orEmpty(),
        area = safeString("area").orEmpty(),
        durationMin = safeLong("durationMin")?.toInt() ?: 45,
        rangeKm = safeLong("rangeKm")?.toInt() ?: Constants.DEFAULT_WALK_NOW_RANGE_KM,
        status = safeString("status") ?: RequestStatus.OPEN.name,
        accepterUid = safeString("accepterUid").orEmpty(),
        accepterName = safeString("accepterName").orEmpty(),
        createdAt = safeLong("createdAt") ?: 0L,
        geohash6 = safeString("geohash6").orEmpty(),
        geohash5 = safeString("geohash5").orEmpty(),
        district = safeString("district").orEmpty(),
        districtSource = safeString("districtSource").orEmpty(),
        expiresAt = safeTimestamp("expiresAt")?.toDate()?.time,
        plannedAt = safeTimestamp("plannedAt")?.toDate()?.time,
        schemaVersion = safeLong("schemaVersion")?.toInt() ?: 1
    )

    /**
     * BP carry-over (REVIEW_BZ): create outcome. [ClockSkew] is the
     * measured case — the rules refused the write
     * (PERMISSION_DENIED) AND the phone clock differs from server
     * time by more than 5 minutes, so the UI can say "check the
     * phone time is set automatically" instead of a generic error.
     */
    sealed interface CreateRequestResult {
        data class Success(val id: String) : CreateRequestResult
        data object ClockSkew : CreateRequestResult
        data object Failed : CreateRequestResult
    }

    /**
     * Create a walk request (BZ schemaVersion 2). The doc id is
     * auto-generated and returned in [CreateRequestResult.Success];
     * [CreateRequestResult.Failed] means the write failed (logged)
     * or the request was refused locally, and
     * [CreateRequestResult.ClockSkew] is the measured clock case.
     * The stored status
     * is always OPEN, whatever the caller passed.
     *
     * The caller supplies the coarse cell + district computed from a
     * fresh fix on-device; exact coordinates never reach this
     * function. Expiry is derived here (WalkRequestTiming) so every
     * create path agrees with the rules: NOW = createdAt + 30 min,
     * PLANNED = plannedAt + duration + 30 min, deleteAt = expiresAt
     * + 7 days (TTL). A request without a valid geohash6/district is
     * refused locally — writing it would only fail the rules, and a
     * location-less request is exactly the phantom BZ removes.
     * `area` mirrors `district` for old readers.
     */
    suspend fun createRequest(req: CloudWalkRequest): CreateRequestResult {
        val geohash6 = req.geohash6.trim().lowercase()
        val district = req.district.trim().let {
            if (it.codePointCount(0, it.length) <= 60) it
            else it.substring(0, it.offsetByCodePoints(0, 60))
        }
        if (geohash6.length != 6 || !GeoHash.isValid(geohash6) || district.isBlank()) {
            Log.w(TAG, "createRequest refused locally: missing geohash6/district")
            return CreateRequestResult.Failed
        }
        val createdAt = if (req.createdAt != 0L) req.createdAt else System.currentTimeMillis()
        val plannedAtMs = if (req.kind == RequestKind.PLANNED.name) {
            req.plannedAt ?: WalkRequestTiming.plannedAtMs(req.date, req.time)
        } else {
            null
        }
        if (req.kind == RequestKind.PLANNED.name && plannedAtMs == null) {
            Log.w(TAG, "createRequest refused locally: unparseable planned slot")
            return CreateRequestResult.Failed
        }
        val expiresAtMs = WalkRequestTiming.expiresAtMs(req.kind, createdAt, plannedAtMs, req.durationMin)
        if (expiresAtMs <= System.currentTimeMillis()) {
            Log.w(TAG, "createRequest refused locally: already expired")
            return CreateRequestResult.Failed
        }
        return try {
            val fields = mapOf<String, Any?>(
                "creatorUid" to req.creatorUid,
                "creatorName" to req.creatorName.take(120),
                "creatorCity" to req.creatorCity.take(80),
                "kind" to req.kind,
                "date" to req.date,
                "time" to req.time,
                "area" to district,
                "durationMin" to req.durationMin,
                "rangeKm" to req.rangeKm,
                "status" to RequestStatus.OPEN.name,
                "accepterUid" to "",
                "accepterName" to "",
                "createdAt" to createdAt,
                "geohash6" to geohash6,
                "geohash5" to geohash6.take(5),
                "district" to district,
                "districtSource" to if (req.districtSource == "city") "city" else "geocoder",
                "expiresAt" to Timestamp(Date(expiresAtMs)),
                "plannedAt" to plannedAtMs?.let { Timestamp(Date(it)) },
                "schemaVersion" to 2,
                "deleteAt" to Timestamp(Date(WalkRequestTiming.deleteAtMs(expiresAtMs)))
            )
            CreateRequestResult.Success(db.collection(COLLECTION_REQUESTS).add(fields).awaitTask().id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "createRequest failed", e)
            // BP: a rules refusal plus a measured >5 min clock
            // difference is the clock-skew case (the rules compare
            // expiresAt/plannedAt against server time). Anything
            // else stays the generic failure.
            if (e is FirebaseFirestoreException &&
                e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED &&
                isClockSkewedVsServer()
            ) {
                CreateRequestResult.ClockSkew
            } else {
                CreateRequestResult.Failed
            }
        }
    }

    /**
     * BP: measure the phone clock against server time via the
     * `Date` header of firestore.googleapis.com (1-second
     * resolution — plenty against a 5-minute threshold). Only
     * called after a PERMISSION_DENIED create. Any probe failure
     * returns false: skew is claimed only when measured, never
     * guessed.
     */
    private suspend fun isClockSkewedVsServer(): Boolean = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            connection = URL("https://firestore.googleapis.com/")
                .openConnection() as HttpURLConnection
            connection.requestMethod = "HEAD"
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            connection.responseCode // forces the request; status is irrelevant
            val dateHeader = connection.getHeaderField("Date") ?: return@withContext false
            val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)
            format.timeZone = TimeZone.getTimeZone("GMT")
            val serverMs = format.parse(dateHeader)?.time ?: return@withContext false
            PushPolicy.isClockSkewed(System.currentTimeMillis(), serverMs)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "clock-skew probe failed", e)
            false
        } finally {
            connection?.disconnect()
        }
    }

    /**
     * BZ / QA #9+#10: incoming OPEN requests of one [kind] whose
     * geohash5 cell is in [cells] (the viewer's own cells covering a
     * 5 km radius, computed on-device — the viewer's cell is used
     * only as query input and is never written anywhere) and that
     * have not expired, soonest-expiring first, capped at 50. The
     * caller then filters by centre-to-centre distance against each
     * creator's chosen rangeKm.
     *
     * Needs the composite index (status, kind, geohash5, expiresAt);
     * without it this emits [Result.failure] (FAILED_PRECONDITION),
     * never a silent empty list. An empty [cells] list is a caller
     * bug / no-fix state and emits an empty success without querying
     * (Firestore whereIn rejects empty lists).
     */
    fun observeIncomingRequests(
        kind: String,
        cells: List<String>,
        nowMs: Long = System.currentTimeMillis()
    ): Flow<Result<List<CloudWalkRequest>>> = callbackFlow {
        if (cells.isEmpty()) {
            trySend(Result.success(emptyList()))
            awaitClose { }
            return@callbackFlow
        }
        val registration = db.collection(COLLECTION_REQUESTS)
            .whereEqualTo("status", RequestStatus.OPEN.name)
            .whereEqualTo("kind", kind)
            .whereIn("geohash5", cells.distinct().take(30))
            .whereGreaterThan("expiresAt", Timestamp(Date(nowMs)))
            .orderBy("expiresAt", Query.Direction.ASCENDING)
            .limit(50)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w(TAG, "observeIncomingRequests($kind) failed", error)
                    trySend(Result.failure(error))
                    return@addSnapshotListener
                }
                trySend(Result.success(snapshot?.documents?.map { it.toCloudWalkRequest() } ?: emptyList()))
            }
        awaitClose { registration.remove() }
    }

    /**
     * Requests I created OR accepted, newest first (no cap — a user's
     * own request history is small). Firestore has no OR across two
     * fields in one query on this SDK version, so two listeners run
     * (creatorUid == uid, accepterUid == uid) and merge by id; a
     * request I both created and accepted appears once. Each side needs
     * a composite index (creatorUid/accepterUid + createdAt desc) — see
     * the class KDoc.
     *
     * Error rule: a side that errors emits [Result.failure] and keeps
     * its last-good map — the other side's data is NOT cleared, and
     * the failure tells the UI the merged list may be stale. The
     * erroring side's map is only rebuilt on its next successful
     * snapshot, so a cancelled/deleted doc on that side disappears
     * then, not on the error.
     */
    fun observeMyRequests(uid: String): Flow<Result<List<CloudWalkRequest>>> = callbackFlow {
        if (uid.isBlank()) {
            trySend(Result.success(emptyList()))
            awaitClose { }
            return@callbackFlow
        }
        // Two listeners, two maps, one merged emission: each listener
        // rebuilds only its own map from its fresh snapshot (so a
        // cancelled/deleted doc disappears instead of lingering), and
        // the merge dedups by id — a request I both created and
        // accepted appears once.
        val byCreatorMap = LinkedHashMap<String, CloudWalkRequest>()
        val byAccepterMap = LinkedHashMap<String, CloudWalkRequest>()
        fun emitMerged() {
            val merged = LinkedHashMap<String, CloudWalkRequest>()
            merged.putAll(byCreatorMap)
            merged.putAll(byAccepterMap)
            trySend(Result.success(merged.values.sortedByDescending { it.createdAt }))
        }
        val byCreator = db.collection(COLLECTION_REQUESTS)
            .whereEqualTo("creatorUid", uid)
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w(TAG, "observeMyRequests (creator) failed", error)
                    trySend(Result.failure(error))
                    return@addSnapshotListener
                }
                byCreatorMap.clear()
                snapshot?.documents?.forEach { byCreatorMap[it.id] = it.toCloudWalkRequest() }
                emitMerged()
            }
        val byAccepter = db.collection(COLLECTION_REQUESTS)
            .whereEqualTo("accepterUid", uid)
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w(TAG, "observeMyRequests (accepter) failed", error)
                    trySend(Result.failure(error))
                    return@addSnapshotListener
                }
                byAccepterMap.clear()
                snapshot?.documents?.forEach { byAccepterMap[it.id] = it.toCloudWalkRequest() }
                emitMerged()
            }
        awaitClose {
            byCreator.remove()
            byAccepter.remove()
        }
    }

    /** One request by id, participant-readable under the rules. */
    fun observeRequest(
        requestId: String
    ): Flow<Result<CloudWalkRequest?>> = callbackFlow {
        if (requestId.isBlank()) {
            trySend(Result.success(null))
            awaitClose { }
            return@callbackFlow
        }
        val registration = db.collection(COLLECTION_REQUESTS)
            .document(requestId)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    trySend(Result.failure(error))
                    return@addSnapshotListener
                }
                trySend(
                    Result.success(
                        snapshot?.takeIf { it.exists() }
                            ?.toCloudWalkRequest()
                    )
                )
            }
        awaitClose { registration.remove() }
    }

    /**
     * Accept outcome (R3b re-test M2, BZ2.1): a lost race, an
     * unavailable request, an expired request, a missing
     * approximate location and a network/rules failure are
     * different facts and the UI must not report one as
     * another — offline or a rules refusal must never read as
     * "someone else beat you to it". [AcceptRequestResult.TAKEN]
     * is only for a transaction that actually read a status
     * other than OPEN; PERMISSION_DENIED (the request may have
     * been accepted/cancelled, the creator may have blocked
     * this caller, or the rules may be stale) is
     * [AcceptRequestResult.UNAVAILABLE] — "الطلب ده مبقاش متاح".
     */
    enum class AcceptRequestResult {
        ACCEPTED, TAKEN, UNAVAILABLE, EXPIRED,
        NEEDS_LOCATION, FAILED
    }

    /**
     * BZ2 private match info (`walkRequests/{id}/private/match`),
     * written by the accepter in the accept transaction and
     * readable by the two participants only. The accepter's own
     * geohash cell is NEVER stored — only their district text
     * and the centre-to-centre distance rounded to 0.5 km.
     * Null for old (pre-BZ2) requests: the UI then shows the
     * name only, never an invented district/distance.
     */
    data class MatchInfo(
        val acceptorDistrict: String = "",
        val approxDistanceKm: Double = 0.0
    )

    private fun DocumentSnapshot.toMatchInfo(): MatchInfo = MatchInfo(
        acceptorDistrict = safeString("acceptorDistrict").orEmpty(),
        // Missing distance = malformed doc: NaN makes the
        // mapping show name only, never an invented 0.0.
        approxDistanceKm = safeDouble("approxDistanceKm")
            ?: Double.NaN
    )

    /**
     * BZ2: live private match info for one request. A missing
     * doc (old request, or not accepted yet) emits success
     * null; a listener error emits [Result.failure] and the UI
     * falls back to name-only rather than inventing values.
     */
    fun observeMatchInfo(requestId: String): Flow<Result<MatchInfo?>> =
        callbackFlow {
            if (requestId.isBlank()) {
                trySend(Result.success(null))
                awaitClose { }
                return@callbackFlow
            }
            val registration = db.collection(COLLECTION_REQUESTS)
                .document(requestId)
                .collection(COLLECTION_PRIVATE)
                .document(DOC_MATCH)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w(TAG, "observeMatchInfo failed", error)
                        trySend(Result.failure(error))
                        return@addSnapshotListener
                    }
                    trySend(
                        Result.success(
                            if (snapshot?.exists() == true) {
                                snapshot.toMatchInfo()
                            } else {
                                null
                            }
                        )
                    )
                }
            awaitClose { registration.remove() }
        }

    /**
     * Accept a request. Transactional: only a request still OPEN is
     * accepted, and the BZ2 private match doc (accepter district
     * + rounded distance, computed here from [accepterGeohash6]
     * centre to the request cell centre — the accepter cell
     * itself is never written) lands in the SAME transaction, so
     * an accepted request can never exist without its match doc
     * or vice versa. [AcceptRequestResult.TAKEN] = the
     * transaction read a status other than OPEN
     * (accepted/cancelled/completed by someone else) — the only
     * lost-race proof (M2); [AcceptRequestResult.UNAVAILABLE] =
     * the doc is gone, or the read was PERMISSION_DENIED, so
     * nothing specific is known (accepted/cancelled, a creator
     * block, or stale rules all look the same and a block is
     * never revealed); [AcceptRequestResult.EXPIRED] = past
     * expiry (or pre-BZ, no expiry);
     * [AcceptRequestResult.NEEDS_LOCATION] = no valid accepter
     * cell, so no honest distance exists;
     * [AcceptRequestResult.FAILED] = the transaction itself
     * failed (network, blank ids) and nothing is known about
     * the state.
     *
     * BZ2 read narrowing: once someone else accepts, this caller
     * may no longer read the request at all, so the transaction
     * read is PERMISSION_DENIED — BZ2.1 maps that to
     * UNAVAILABLE, never TAKEN (see [AcceptErrorMapping]).
     */
    suspend fun acceptRequest(
        requestId: String,
        accepterUid: String,
        accepterName: String,
        accepterDistrict: String,
        accepterGeohash6: String
    ): AcceptRequestResult {
        val cell = accepterGeohash6.trim().lowercase()
        if (requestId.isBlank() || accepterUid.isBlank() ||
            accepterName.isBlank()
        ) {
            return AcceptRequestResult.FAILED
        }
        // BZ2.1: a blank/invalid own cell is its own outcome —
        // the UI asks for the approximate location and offers
        // the location settings, never a generic failure.
        if (cell.length != 6 || !GeoHash.isValid(cell)) {
            return AcceptRequestResult.NEEDS_LOCATION
        }
        val district = accepterDistrict.trim().let {
            if (it.codePointCount(0, it.length) <= 60) it
            else it.substring(0, it.offsetByCodePoints(0, 60))
        }
        return try {
            db.runTransaction { transaction ->
                val ref = db.collection(COLLECTION_REQUESTS).document(requestId)
                val snapshot = transaction.get(ref)
                val status = snapshot.safeString("status")
                // BZ2.1/M2: TAKEN only when this read proved a
                // status other than OPEN; a missing doc is
                // UNAVAILABLE, not a lost race.
                val readResult = AcceptErrorMapping.resultForRead(
                    snapshot.exists(), status
                )
                when {
                    readResult != null -> readResult
                    // BZ / QA #10: an expired request is never
                    // acceptable, even if it is still OPEN in the
                    // list the user saw. Pre-BZ docs have no
                    // expiresAt and are refused too. The rules
                    // enforce the same against server time.
                    WalkRequestTiming.isExpired(
                        snapshot.safeTimestamp("expiresAt")?.toDate()?.time,
                        System.currentTimeMillis()
                    ) -> AcceptRequestResult.EXPIRED
                    else -> {
                        val requestCell =
                            snapshot.safeString("geohash6").orEmpty()
                        val deleteAt = snapshot
                            .safeTimestamp("deleteAt")
                        if (requestCell.length != 6 ||
                            !GeoHash.isValid(requestCell) ||
                            deleteAt == null
                        ) {
                            // No honest distance / deleteAt
                            // exists; refuse rather than store
                            // an invented one (rules require
                            // deleteAt == the request's).
                            AcceptRequestResult.FAILED
                        } else {
                            transaction.set(
                                ref.collection(COLLECTION_PRIVATE)
                                    .document(DOC_MATCH),
                                mapOf(
                                    "acceptorDistrict" to district,
                                    "approxDistanceKm" to
                                        GeoHash.roundedApproxDistanceKm(
                                            cell, requestCell
                                        ),
                                    "deleteAt" to deleteAt
                                )
                            )
                            transaction.update(
                                ref,
                                mapOf(
                                    "status" to RequestStatus.ACCEPTED.name,
                                    "accepterUid" to accepterUid,
                                    "accepterName" to accepterName.take(120)
                                )
                            )
                            AcceptRequestResult.ACCEPTED
                        }
                    }
                }
            }.awaitTask()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "acceptRequest failed (requestId=$requestId)", e)
            AcceptErrorMapping.resultFor(e)
        }
    }

    /**
     * Mutual Walk Now claim, one transaction: accept the earlier
     * request and cancel my later request. Re-validates both docs,
     * ranges and deterministic winner inside the transaction, so
     * simultaneous claims cannot create two matches.
     */
    suspend fun claimMutualMatch(
        myRequestId: String,
        otherRequestId: String,
        uid: String,
        name: String,
        district: String
    ): Boolean {
        if (myRequestId.isBlank() || otherRequestId.isBlank() ||
            myRequestId == otherRequestId || uid.isBlank() || name.isBlank()
        ) return false
        val cleanDistrict = district.trim().let {
            if (it.codePointCount(0, it.length) <= 60) it
            else it.substring(0, it.offsetByCodePoints(0, 60))
        }
        return try {
            db.runTransaction { transaction ->
                val mineRef = db.collection(COLLECTION_REQUESTS).document(myRequestId)
                val otherRef = db.collection(COLLECTION_REQUESTS).document(otherRequestId)
                val mine = transaction.get(mineRef)
                val other = transaction.get(otherRef)
                val now = System.currentTimeMillis()
                fun validOpenNow(snap: DocumentSnapshot) =
                    snap.exists() &&
                        snap.safeString("status") == RequestStatus.OPEN.name &&
                        snap.safeString("kind") == RequestKind.NOW.name &&
                        !WalkRequestTiming.isExpired(
                            snap.safeTimestamp("expiresAt")?.toDate()?.time, now
                        )
                if (!validOpenNow(mine) || !validOpenNow(other)) {
                    false
                } else if (mine.safeString("creatorUid") != uid ||
                    other.safeString("creatorUid").isNullOrBlank() ||
                    other.safeString("creatorUid") == uid
                ) {
                    false
                } else {
                    val myCell = mine.safeString("geohash6").orEmpty()
                    val otherCell = other.safeString("geohash6").orEmpty()
                    val myCreated = mine.safeLong("createdAt") ?: Long.MAX_VALUE
                    val otherCreated = other.safeLong("createdAt") ?: Long.MAX_VALUE
                    val otherWins = otherCreated < myCreated ||
                        (otherCreated == myCreated &&
                            ((other.safeString("creatorUid") ?: "") < uid ||
                                (other.safeString("creatorUid") == uid &&
                                    otherRequestId < myRequestId)))
                    val distance = if (myCell.length == 6 && otherCell.length == 6 &&
                        GeoHash.isValid(myCell) && GeoHash.isValid(otherCell)
                    ) GeoHash.approxDistanceKm(myCell, otherCell) else Double.NaN
                    val maxRange = minOf(
                        mine.safeLong("rangeKm")?.toInt() ?: 0,
                        other.safeLong("rangeKm")?.toInt() ?: 0
                    )
                    val deleteAt = other.safeTimestamp("deleteAt")
                    if (!otherWins || distance.isNaN() || distance > maxRange ||
                        deleteAt == null
                    ) {
                        false
                    } else {
                        transaction.set(
                            otherRef.collection(COLLECTION_PRIVATE).document(DOC_MATCH),
                            mapOf(
                                "acceptorDistrict" to cleanDistrict,
                                "approxDistanceKm" to
                                    GeoHash.roundedApproxDistanceKm(myCell, otherCell),
                                "deleteAt" to deleteAt
                            )
                        )
                        transaction.update(
                            otherRef,
                            mapOf(
                                "status" to RequestStatus.ACCEPTED.name,
                                "accepterUid" to uid,
                                "accepterName" to name.take(120)
                            )
                        )
                        transaction.update(
                            mineRef, "status", RequestStatus.CANCELLED.name
                        )
                        true
                    }
                }
            }.awaitTask()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "claimMutualMatch failed", e)
            false
        }
    }

    /**
     * BZ: flip an OPEN request past its expiry to EXPIRED (status
     * only). Any signed-in user may do this — the rules allow exactly
     * this transition after expiresAt — so the first client to notice
     * cleans up for everyone. Best-effort: false when not expired,
     * already transitioned, or the write failed (e.g. rules not yet
     * published); the query/client filters hide it either way.
     */
    suspend fun expireRequest(requestId: String): Boolean {
        if (requestId.isBlank()) return false
        return try {
            db.runTransaction { transaction ->
                val ref = db.collection(COLLECTION_REQUESTS).document(requestId)
                val snapshot = transaction.get(ref)
                val expiresAtMs = snapshot.safeTimestamp("expiresAt")?.toDate()?.time
                if (!snapshot.exists()) false
                else if (snapshot.safeString("status") != RequestStatus.OPEN.name) false
                else if (expiresAtMs == null || expiresAtMs > System.currentTimeMillis()) false
                else {
                    transaction.update(ref, "status", RequestStatus.EXPIRED.name)
                    true
                }
            }.awaitTask()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "expireRequest failed (requestId=$requestId)", e)
            false
        }
    }

    /**
     * BZ: auto-cancel my own still-OPEN Walk Now request when I leave
     * the search screen without an accept (QA #10). Transactional and
     * narrow: only OPEN + NOW + creator == [uid] flips to CANCELLED;
     * an accepted/planned/other user's request is untouched.
     */
    suspend fun autoCancelOwnNowRequest(requestId: String, uid: String): Boolean {
        if (requestId.isBlank() || uid.isBlank()) return false
        return try {
            db.runTransaction { transaction ->
                val ref = db.collection(COLLECTION_REQUESTS).document(requestId)
                val snapshot = transaction.get(ref)
                if (!snapshot.exists()) false
                else if (snapshot.safeString("status") != RequestStatus.OPEN.name) false
                else if (snapshot.safeString("kind") != RequestKind.NOW.name) false
                else if (snapshot.safeString("creatorUid") != uid) false
                else {
                    transaction.update(ref, "status", RequestStatus.CANCELLED.name)
                    true
                }
            }.awaitTask()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "autoCancelOwnNowRequest failed (requestId=$requestId)", e)
            false
        }
    }

    /**
     * Cancel a request. Only the creator or the accepter may cancel,
     * and only a request that is still OPEN or ACCEPTED — a COMPLETED
     * or already-CANCELLED request returns false and is untouched.
     */
    suspend fun cancelRequest(requestId: String, uid: String): Boolean {
        if (requestId.isBlank() || uid.isBlank()) return false
        val ok = try {
            db.runTransaction { transaction ->
                val ref = db.collection(COLLECTION_REQUESTS).document(requestId)
                val snapshot = transaction.get(ref)
                if (!snapshot.exists()) false
                else {
                    val status = snapshot.safeString("status")
                    val isCreator = snapshot.safeString("creatorUid") == uid
                    val isAccepter = snapshot.safeString("accepterUid") == uid
                    if (!isCreator && !isAccepter) false
                    else if (status != RequestStatus.OPEN.name && status != RequestStatus.ACCEPTED.name) false
                    else {
                        transaction.update(ref, "status", RequestStatus.CANCELLED.name)
                        true
                    }
                }
            }.awaitTask()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "cancelRequest failed (requestId=$requestId)", e)
            false
        }
        if (ok) com.mashy.walkers.service.PushNotifier.requestEnded(requestId, uid)
        return ok
    }

    /**
     * Mark an accepted request COMPLETED after the Buddy walk finished.
     * Only a participant (creator or accepter) may complete, and only a
     * request still ACCEPTED — an OPEN/COMPLETED/CANCELLED request
     * returns false and is untouched. Called by BuddyScreen's
     * reconcilePendingCloudRequest once the finished walk is found;
     * the rules allow ACCEPTED -> COMPLETED by a participant with
     * only `status` changing.
     */
    suspend fun completeRequest(requestId: String, uid: String): Boolean {
        if (requestId.isBlank() || uid.isBlank()) return false
        val ok = try {
            db.runTransaction { transaction ->
                val ref = db.collection(COLLECTION_REQUESTS).document(requestId)
                val snapshot = transaction.get(ref)
                if (!snapshot.exists()) false
                else {
                    val status = snapshot.safeString("status")
                    val isCreator = snapshot.safeString("creatorUid") == uid
                    val isAccepter = snapshot.safeString("accepterUid") == uid
                    if (!isCreator && !isAccepter) false
                    else if (status != RequestStatus.ACCEPTED.name) false
                    else {
                        transaction.update(ref, "status", RequestStatus.COMPLETED.name)
                        true
                    }
                }
            }.awaitTask()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "completeRequest failed (requestId=$requestId)", e)
            false
        }
        if (ok) com.mashy.walkers.service.PushNotifier.requestEnded(requestId, uid)
        return ok
    }

    /**
     * The current `status` of a walk request, or null when the doc does
     * not exist or cannot be read. Direct doc read — no composite index
     * needed. Used by BuddyScreen's reconcile: [completeRequest] returns
     * false both when the flip genuinely failed and when the request is
     * already COMPLETED, and only the status tells them apart.
     */
    suspend fun getRequestStatus(requestId: String): String? {
        if (requestId.isBlank()) return null
        return try {
            val snapshot = db.collection(COLLECTION_REQUESTS)
                .document(requestId).get().awaitTask()
            if (!snapshot.exists()) null else snapshot.safeString("status")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "getRequestStatus failed (requestId=$requestId)", e)
            null
        }
    }

    // ------------------------------------------------------------------ messages

    /** One chat message in `walkRequests/{requestId}/messages/{id}`. */
    data class CloudMessage(
        val id: String = "",
        val senderUid: String = "",
        val senderName: String = "",
        val text: String = "",
        /** Epoch ms, client clock (same convention as local messages). */
        val time: Long = 0L,
        /**
         * True while this doc exists only in the local cache —
         * the write is queued (e.g. offline) and the server has
         * NOT acknowledged it (snapshot metadata.hasPendingWrites).
         * Such a message must render ⏳, never ✓ sent (H1).
         */
        val hasPendingWrites: Boolean = false
    )

    private fun DocumentSnapshot.toCloudMessage(): CloudMessage = CloudMessage(
        id = id,
        senderUid = safeString("senderUid").orEmpty(),
        senderName = safeString("senderName").orEmpty(),
        text = safeString("text").orEmpty(),
        time = safeLong("time") ?: 0L,
        hasPendingWrites = metadata.hasPendingWrites()
    )

    /**
     * Messages of one walk-request chat: the LATEST 100, emitted
     * oldest first for display (M5: ascending+limit returned the
     * oldest 100 forever, so message 101+ never appeared and the
     * chats-tab preview froze). Locally queued writes appear with
     * [CloudMessage.hasPendingWrites] set; MetadataChanges.INCLUDE
     * makes the listener fire again when the server acknowledges
     * them, so ⏳ flips to ✓ only on real acknowledgement (H1).
     * A listener error emits [Result.failure] (same pattern as
     * the other observers), never a silent empty list.
     */
    fun observeMessages(requestId: String): Flow<Result<List<CloudMessage>>> = callbackFlow {
        if (requestId.isBlank()) {
            trySend(Result.success(emptyList()))
            awaitClose { }
            return@callbackFlow
        }
        val registration = db.collection(COLLECTION_REQUESTS)
            .document(requestId)
            .collection(COLLECTION_MESSAGES)
            .orderBy("time", Query.Direction.DESCENDING)
            .limit(100)
            .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
                if (error != null) {
                    Log.w(TAG, "observeMessages failed (requestId=$requestId)", error)
                    trySend(Result.failure(error))
                    return@addSnapshotListener
                }
                trySend(
                    Result.success(
                        snapshot?.documents
                            ?.map { it.toCloudMessage() }
                            ?.reversed()
                            ?: emptyList()
                    )
                )
            }
        awaitClose { registration.remove() }
    }

    /**
     * Send a chat message. Blank text — or text over the BZ
     * 1000-character cap the rules enforce — returns "" and is
     * never stored (the chat UI caps input at the same limit, so
     * this is a backstop, never a silent truncation). Returns the
     * new message doc id only when the server write succeeded
     * (BP: the id is what the push Worker verifies), "" otherwise.
     *
     * The message always carries deleteAt aligned with
     * firestore.rules validMessageDeleteAt: the parent request's
     * own deleteAt when it has one, else now + 29 days (inside
     * the rules' 30-day bound) for a pre-BZ parent. The parent
     * doc is read first; if that read fails the send fails ("")
     * rather than storing a message with no deletion date that
     * would outlive its request (parent TTL does not cascade
     * into the messages subcollection). NOTE: these rules must
     * be published before this client ships — older rules whose
     * message whitelist has no deleteAt would reject every send.
     */
    suspend fun sendMessage(requestId: String, senderUid: String, senderName: String, text: String): String {
        if (requestId.isBlank() || text.isBlank() || text.codePointCount(0, text.length) > 1000) return ""
        return try {
            val requestRef = db.collection(COLLECTION_REQUESTS)
                .document(requestId)
            val parentDeleteAtMs = requestRef.get().awaitTask()
                .safeTimestamp("deleteAt")?.toDate()?.time
            val nowMs = System.currentTimeMillis()
            val fields = mapOf(
                "senderUid" to senderUid,
                "senderName" to senderName.take(120),
                "text" to text,
                "time" to nowMs,
                "deleteAt" to Timestamp(
                    Date(
                        WalkRequestTiming.messageDeleteAtMs(
                            parentDeleteAtMs, nowMs
                        )
                    )
                )
            )
            requestRef
                .collection(COLLECTION_MESSAGES)
                .add(fields).awaitTask().id
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "sendMessage failed (requestId=$requestId)", e)
            ""
        }
    }

    // ------------------------------------------------------------------ friends + direct chat

    /** Friend ids the owner added (profiles/{uid}/friends). */
    fun observeFriendIds(uid: String): Flow<Result<Set<String>>> = callbackFlow {
        if (uid.isBlank()) {
            trySend(Result.success(emptySet()))
            awaitClose { }
            return@callbackFlow
        }
        val registration = db.collection(COLLECTION_PROFILES).document(uid)
            .collection(COLLECTION_FRIENDS)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    trySend(Result.failure(error))
                    return@addSnapshotListener
                }
                trySend(Result.success(
                    snapshot?.documents?.map { it.id }?.toSet() ?: emptySet()
                ))
            }
        awaitClose { registration.remove() }
    }

    data class WalkerRating(
        val id: String = "",
        val raterUid: String = "",
        val raterName: String = "",
        val requestId: String = "",
        val stars: Int = 0,
        val comment: String = "",
        val createdAtMs: Long? = null
    )

    suspend fun getWalkerRatings(uid: String): List<WalkerRating> {
        if (uid.isBlank()) return emptyList()
        return try {
            db.collection(COLLECTION_PROFILES).document(uid)
                .collection("ratings").limit(50).get().awaitTask()
                .documents.mapNotNull { doc ->
                    val stars = doc.safeLong("stars")?.toInt() ?: return@mapNotNull null
                    if (stars !in 1..5) null else WalkerRating(
                        id = doc.id,
                        raterUid = doc.safeString("raterUid").orEmpty(),
                        raterName = doc.safeString("raterName").orEmpty(),
                        requestId = doc.safeString("requestId").orEmpty(),
                        stars = stars,
                        comment = doc.safeString("comment").orEmpty(),
                        createdAtMs = doc.safeTimestamp("createdAt")?.toDate()?.time
                    )
                }.sortedByDescending { it.createdAtMs ?: 0L }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { Log.w(TAG, "getWalkerRatings failed", e); emptyList() }
    }

    /** Stars of my existing rating for this walk, or null. The
     * rating doc id is deterministic, so re-entry can detect the
     * already-rated state instead of offering the form again and
     * failing on the rules' no-update denial. */
    suspend fun existingWalkerRatingStars(
        raterUid: String, ratedUid: String, requestId: String
    ): Int? {
        if (raterUid.isBlank() || ratedUid.isBlank() ||
            requestId.isBlank()) return null
        return try {
            val doc = db.collection(COLLECTION_PROFILES)
                .document(ratedUid).collection("ratings")
                .document("${raterUid}_$requestId").get().awaitTask()
            if (!doc.exists()) null
            else doc.safeLong("stars")?.toInt()?.takeIf { it in 1..5 }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            Log.w(TAG, "existingWalkerRatingStars failed", e); null
        }
    }

    suspend fun submitWalkerRating(
        raterUid: String, ratedUid: String, requestId: String,
        raterName: String, stars: Int, comment: String = ""
    ): Boolean {
        if (raterUid.isBlank() || ratedUid.isBlank() || raterUid == ratedUid ||
            requestId.isBlank() || stars !in 1..5) return false
        return try {
            // Idempotent: an existing rating is success, not an
            // error. Rules deny rating updates, so a blind set()
            // on the deterministic doc would fail and the UI would
            // show an error for a rating that already saved.
            if (existingWalkerRatingStars(raterUid, ratedUid, requestId)
                != null) return true
            // Rules require raterName == the rater's public profile
            // name (no free-text impersonation), so read it back
            // instead of trusting the local name, which may differ
            // after an offline edit. No profile name = no rating.
            val profileName = db.collection(COLLECTION_PROFILES)
                .document(raterUid).get().awaitTask()
                .safeString("name")?.trim().orEmpty()
            if (profileName.isBlank()) return false
            db.collection(COLLECTION_PROFILES).document(ratedUid)
                .collection("ratings").document("${raterUid}_$requestId")
                .set(mapOf(
                    "raterUid" to raterUid,
                    "raterName" to profileName.take(120),
                    "requestId" to requestId,
                    "stars" to stars,
                    "comment" to comment.trim().take(300),
                    "createdAt" to FieldValue.serverTimestamp()
                )).awaitTask()
            true
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { Log.w(TAG, "submitWalkerRating failed", e); false }
    }

    /** Delete one rating. Rules allow only the rater (their own
     * rating) or the rated profile owner (ratings on their
     * profile); anyone else gets false. */
    suspend fun deleteWalkerRating(ratedUid: String, ratingId: String): Boolean {
        if (ratedUid.isBlank() || ratingId.isBlank() || '/' in ratingId) return false
        return try {
            db.collection(COLLECTION_PROFILES).document(ratedUid)
                .collection("ratings").document(ratingId)
                .delete().awaitTask()
            true
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { Log.w(TAG, "deleteWalkerRating failed", e); false }
    }

    /** Report a public rating/comment. Rules load the exact
     * rating ("<ratedUid>/<ratingId>") and prove [reportedUid]
     * authored it; one report per reporter per rating. */
    suspend fun submitRatingReport(
        reporterUid: String,
        ratedUid: String,
        ratingId: String,
        reportedUid: String,
        reason: String
    ): Boolean {
        if (reporterUid.isBlank() || reporterUid.length > 128 ||
            ratedUid.isBlank() || ratedUid.length > 128 ||
            ratingId.isBlank() || ratingId.length > 200 ||
            '/' in ratingId || '/' in ratedUid ||
            reportedUid.isBlank() || reportedUid.length > 128 ||
            reporterUid == reportedUid ||
            reason !in REPORT_REASONS
        ) return false
        return try {
            db.collection(COLLECTION_REPORTS)
                .document("${reporterUid}_rating_${ratedUid}_$ratingId")
                .set(
                    mapOf(
                        "reporterUid" to reporterUid,
                        "reportedUid" to reportedUid,
                        "requestId" to "$ratedUid/$ratingId",
                        "contextType" to "rating",
                        "reason" to reason,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).awaitTask()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "submitRatingReport failed", e)
            false
        }
    }

    suspend fun setFriend(uid: String, friendUid: String, added: Boolean): Boolean {
        if (uid.isBlank() || friendUid.isBlank() || uid == friendUid) return false
        return try {
            val ref = db.collection(COLLECTION_PROFILES).document(uid)
                .collection(COLLECTION_FRIENDS).document(friendUid)
            if (added) {
                ref.set(mapOf("createdAt" to Timestamp.now())).awaitTask()
            } else {
                ref.delete().awaitTask()
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "setFriend failed", e)
            false
        }
    }

    /** Deterministic direct-chat doc id for a uid pair. */
    fun directChatId(uid: String, otherUid: String): String =
        listOf(uid, otherUid).sorted().joinToString("_")

    /**
     * Inbox metadata on directChats/{chatId}. The parent is written
     * in the same batch as the message it previews; rules verify
     * lastMessageId/text/sender against that message, so a client
     * cannot forge an inbox preview. Legacy parents without these
     * fields map with null preview/read state — never invented.
     */
    data class DirectChatSummary(
        val chatId: String = "",
        val otherUid: String = "",
        val participantUids: List<String> = emptyList(),
        val lastMessageId: String? = null,
        val lastMessageText: String? = null,
        val lastSenderUid: String? = null,
        val lastMessageAtMs: Long? = null,
        val updatedAtMs: Long? = null,
        val myReadAtMs: Long? = null
    ) {
        val unread: Boolean
            get() = DirectChatPolicy.isUnread(
                myUid = participantUids.firstOrNull {
                    it != otherUid
                }.orEmpty(),
                lastSenderUid = lastSenderUid,
                lastMessageAtMs = lastMessageAtMs,
                myReadAtMs = myReadAtMs
            )
    }

    private fun DocumentSnapshot.toDirectChatSummary(
        myUid: String
    ): DirectChatSummary? {
        val participants = (get("participantUids") as? List<*>)
            ?.mapNotNull { it as? String }
            ?.filter { it.isNotBlank() }
            ?.distinct()
            .orEmpty()
        if (participants.size != 2 || myUid !in participants) {
            return null
        }
        val otherUid = participants.first { it != myUid }
        val readField = if (participants[0] == myUid) {
            "readAt0"
        } else {
            "readAt1"
        }
        return DirectChatSummary(
            chatId = id,
            otherUid = otherUid,
            participantUids = participants,
            lastMessageId = safeString("lastMessageId")
                ?.takeIf { it.isNotBlank() },
            lastMessageText = safeString("lastMessageText")
                ?.takeIf { it.isNotBlank() },
            lastSenderUid = safeString("lastSenderUid")
                ?.takeIf { it.isNotBlank() },
            lastMessageAtMs = safeTimestamp("lastMessageAt")
                ?.toDate()?.time,
            updatedAtMs = safeTimestamp("updatedAt")?.toDate()?.time,
            myReadAtMs = safeTimestamp(readField)?.toDate()?.time
        )
    }

    /**
     * All direct chats for [uid], newest first. Array-contains only
     * (no orderBy), sorted on-device, so no new composite index is
     * needed. Blocked filtering is the caller's job.
     */
    fun observeDirectChats(
        uid: String
    ): Flow<Result<List<DirectChatSummary>>> = callbackFlow {
        if (uid.isBlank()) {
            trySend(Result.success(emptyList()))
            awaitClose { }
            return@callbackFlow
        }
        val registration = db.collection(COLLECTION_DIRECT_CHATS)
            .whereArrayContains("participantUids", uid)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w(TAG, "observeDirectChats failed", error)
                    trySend(Result.failure(error))
                    return@addSnapshotListener
                }
                val chats = snapshot?.documents
                    ?.mapNotNull { it.toDirectChatSummary(uid) }
                    ?.sortedByDescending {
                        it.lastMessageAtMs ?: it.updatedAtMs ?: 0L
                    }
                    ?.take(100)
                    ?: emptyList()
                trySend(Result.success(chats))
            }
        awaitClose { registration.remove() }
    }

    /** Mark a direct chat read for [uid] only. */
    suspend fun markDirectChatRead(
        uid: String,
        otherUid: String
    ): Boolean {
        if (uid.isBlank() || otherUid.isBlank() || uid == otherUid) {
            return false
        }
        val participants = listOf(uid, otherUid).sorted()
        val readField = if (participants[0] == uid) {
            "readAt0"
        } else {
            "readAt1"
        }
        val chatRef = db.collection(COLLECTION_DIRECT_CHATS)
            .document(directChatId(uid, otherUid))
        return try {
            db.runTransaction { transaction ->
                val snapshot = transaction.get(chatRef)
                if (!snapshot.exists()) return@runTransaction false
                val lastMessageAt = snapshot
                    .safeTimestamp("lastMessageAt")?.toDate()?.time
                    ?: return@runTransaction true
                val readAt = snapshot.safeTimestamp(readField)
                    ?.toDate()?.time ?: 0L
                if (readAt < lastMessageAt) {
                    transaction.update(
                        chatRef,
                        readField,
                        FieldValue.serverTimestamp()
                    )
                }
                true
            }.awaitTask()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "markDirectChatRead failed", e)
            false
        }
    }

    fun observeDirectMessages(
        uid: String,
        otherUid: String
    ): Flow<Result<List<CloudMessage>>> = callbackFlow {
        if (uid.isBlank() || otherUid.isBlank() || uid == otherUid) {
            trySend(Result.success(emptyList()))
            awaitClose { }
            return@callbackFlow
        }
        val registration = db.collection(COLLECTION_DIRECT_CHATS)
            .document(directChatId(uid, otherUid))
            .collection(COLLECTION_MESSAGES)
            .orderBy("time", Query.Direction.DESCENDING)
            .limit(100)
            .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
                if (error != null) {
                    trySend(Result.failure(error))
                    return@addSnapshotListener
                }
                trySend(Result.success(
                    snapshot?.documents?.map { it.toCloudMessage() }
                        ?.reversed() ?: emptyList()
                ))
            }
        awaitClose { registration.remove() }
    }

    suspend fun sendDirectMessage(
        senderUid: String,
        otherUid: String,
        senderName: String,
        text: String
    ): String {
        if (senderUid.isBlank() || otherUid.isBlank() ||
            senderUid == otherUid || text.isBlank() ||
            text.codePointCount(0, text.length) > 1000
        ) return ""
        return try {
            val participants = listOf(senderUid, otherUid).sorted()
            val chatRef = db.collection(COLLECTION_DIRECT_CHATS)
                .document(directChatId(senderUid, otherUid))
            val messageRef = chatRef.collection(COLLECTION_MESSAGES)
                .document()
            val nowMs = System.currentTimeMillis()
            val deleteAt = Timestamp(
                Date(nowMs + 29L * 24 * 60 * 60 * 1000)
            )
            val readField = if (participants[0] == senderUid) {
                "readAt0"
            } else {
                "readAt1"
            }
            // Atomic inbox metadata + message. Rules use getAfter()
            // on both sides, so neither half can be forged alone.
            val batch = db.batch()
            batch.set(
                chatRef,
                mapOf(
                    "participantUids" to participants,
                    "lastMessageId" to messageRef.id,
                    "lastMessageText" to text,
                    "lastSenderUid" to senderUid,
                    "lastMessageAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                    "deleteAt" to deleteAt,
                    readField to FieldValue.serverTimestamp()
                ),
                SetOptions.merge()
            )
            batch.set(
                messageRef,
                mapOf(
                    "senderUid" to senderUid,
                    "senderName" to senderName.take(120),
                    "text" to text,
                    "time" to nowMs,
                    "deleteAt" to deleteAt
                )
            )
            batch.commit().awaitTask()
            messageRef.id
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "sendDirectMessage failed", e)
            ""
        }
    }

    // ------------------------------------------------------------------ live location

    /**
     * One participant's current exact position for one accepted
     * request. This is a single overwritten document per person,
     * never a history: walkRequests/{id}/liveLocations/{uid}.
     * It expires 35 minutes after the last publish (deleteAt is the
     * TTL field) and the client deletes it on stop/end/block.
     */
    data class LiveLocation(
        val uid: String = "",
        val latitude: Double = 0.0,
        val longitude: Double = 0.0,
        val accuracyM: Double = 0.0,
        val updatedAtMs: Long = 0L,
        val expiresAtMs: Long = 0L
    )

    private fun DocumentSnapshot.toLiveLocation(): LiveLocation? {
        val lat = safeDouble("latitude") ?: return null
        val lng = safeDouble("longitude") ?: return null
        val accuracy = safeDouble("accuracyM") ?: return null
        val updatedAt = safeTimestamp("updatedAt")?.toDate()?.time
            ?: return null
        val expiresAt = safeTimestamp("expiresAt")?.toDate()?.time
            ?: return null
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0 ||
            accuracy !in 0.0..LiveLocationPolicy.MAX_PUBLISH_ACCURACY_M
        ) return null
        return LiveLocation(
            uid = id,
            latitude = lat,
            longitude = lng,
            accuracyM = accuracy,
            updatedAtMs = updatedAt,
            expiresAtMs = expiresAt
        )
    }

    /**
     * Partner's live location only: a single-document listener on
     * liveLocations/{partnerUid}. A collection query was the wrong
     * shape — it also matched our own doc, and a not-yet-created
     * partner doc must read as an empty snapshot (rules allow
     * resource == null for participants), then fire when the
     * partner starts sharing. Emits null when the partner is not
     * sharing / has stopped. Freshness is still re-checked
     * client-side (LiveLocationPolicy.isFresh) as the doc ages.
     */
    fun observePartnerLiveLocation(
        requestId: String,
        partnerUid: String
    ): Flow<Result<LiveLocation?>> = callbackFlow {
        if (requestId.isBlank() || partnerUid.isBlank()) {
            trySend(Result.success(null))
            awaitClose { }
            return@callbackFlow
        }
        val registration = db.collection(COLLECTION_REQUESTS)
            .document(requestId)
            .collection(COLLECTION_LIVE_LOCATIONS)
            .document(partnerUid)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    // A snapshot-listener error is terminal for
                    // that registration: emit the failure AND
                    // close the flow so the collector can restart
                    // a fresh listener instead of waiting forever
                    // on a dead one.
                    trySend(Result.failure(error))
                    close(error)
                    return@addSnapshotListener
                }
                trySend(
                    Result.success(
                        snapshot
                            ?.takeIf { it.exists() }
                            ?.toLiveLocation()
                    )
                )
            }
        awaitClose { registration.remove() }
    }

    suspend fun publishLiveLocation(
        requestId: String,
        uid: String,
        latitude: Double,
        longitude: Double,
        accuracyM: Double
    ): Boolean {
        if (requestId.isBlank() || uid.isBlank() ||
            latitude !in -90.0..90.0 ||
            longitude !in -180.0..180.0 ||
            accuracyM !in 0.0..LiveLocationPolicy.MAX_PUBLISH_ACCURACY_M
        ) return false
        return try {
            val expiresAt = Timestamp(
                Date(
                    System.currentTimeMillis() +
                        LiveLocationPolicy.SESSION_TTL_MS
                )
            )
            db.collection(COLLECTION_REQUESTS).document(requestId)
                .collection(COLLECTION_LIVE_LOCATIONS).document(uid)
                .set(
                    mapOf(
                        "latitude" to latitude,
                        "longitude" to longitude,
                        "accuracyM" to accuracyM,
                        "updatedAt" to FieldValue.serverTimestamp(),
                        "expiresAt" to expiresAt,
                        "deleteAt" to expiresAt
                    )
                ).awaitTask()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "publishLiveLocation failed", e)
            false
        }
    }

    suspend fun stopLiveLocation(
        requestId: String,
        uid: String
    ): Boolean {
        if (requestId.isBlank() || uid.isBlank()) return false
        return try {
            db.collection(COLLECTION_REQUESTS).document(requestId)
                .collection(COLLECTION_LIVE_LOCATIONS).document(uid)
                .delete().awaitTask()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "stopLiveLocation failed", e)
            false
        }
    }

    // ------------------------------------------------------------------ account deletion (FX)

    /** Outcome of [cancelLiveRequestsForAccountDeletion]. */
    data class RequestCancellationOutcome(
        /** False when the enumeration query failed or a live
         * request could not be cancelled — the caller must abort
         * the deletion instead of orphaning a live request. */
        val success: Boolean,
        val cancelled: Int = 0,
        /** Request documents that remain because the rules forbid
         * client deletion (history + the cancelled ones). */
        val retained: Int = 0
    )

    /**
     * FX account deletion, step 1: cancel every still-live walk
     * request of [uid] (OPEN as creator, ACCEPTED as either
     * participant — the only transitions the rules allow), so no
     * open/accepted request survives under a deleted account.
     * The request documents themselves CANNOT be deleted by a
     * client (`allow delete: if false`), and neither can their
     * messages or private/match docs; they are counted in
     * [RequestCancellationOutcome.retained], never claimed erased.
     * Enumeration is two one-shot queries (creatorUid == uid,
     * accepterUid == uid, no orderBy so no composite index is
     * needed); both are readable under the participant read rule.
     * Idempotent: a retry finds the requests already CANCELLED
     * and simply counts them retained.
     */
    suspend fun cancelLiveRequestsForAccountDeletion(
        uid: String
    ): RequestCancellationOutcome {
        if (uid.isBlank()) return RequestCancellationOutcome(success = false)
        val requests = try {
            val byCreator = db.collection(COLLECTION_REQUESTS)
                .whereEqualTo("creatorUid", uid).get().awaitTask().documents
            val byAccepter = db.collection(COLLECTION_REQUESTS)
                .whereEqualTo("accepterUid", uid).get().awaitTask().documents
            (byCreator + byAccepter).distinctBy { it.id }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "cancelLiveRequestsForAccountDeletion query failed", e)
            return RequestCancellationOutcome(success = false)
        }
        var cancelled = 0
        var failed = 0
        for (doc in requests) {
            // Exact live location must not survive account deletion.
            // Deleting an absent own doc succeeds under the rules;
            // a failure aborts deletion rather than orphaning it.
            if (!stopLiveLocation(doc.id, uid)) failed++
        }
        for (doc in requests) {
            val disposition = AccountDeletionPolicy.requestDisposition(
                status = doc.safeString("status").orEmpty(),
                isCreator = doc.safeString("creatorUid") == uid,
                isAccepter = doc.safeString("accepterUid") == uid
            )
            if (disposition ==
                AccountDeletionPolicy.RequestDisposition.CANCEL
            ) {
                // Existing transactional cancel: re-reads the
                // status, so a request completed/cancelled by the
                // other participant in the meantime is untouched
                // and reports false — the retry then recounts it
                // as retained history instead of failing forever.
                if (cancelRequest(doc.id, uid)) cancelled++ else failed++
            }
        }
        return RequestCancellationOutcome(
            success = failed == 0,
            cancelled = cancelled,
            retained = requests.size
        )
    }

    /** Outcome of [deleteOwnProfileData]. */
    data class ProfileDeletionOutcome(
        val success: Boolean,
        val deletedBlockedDocs: Int = 0,
        val deletedPrivateDocs: Int = 0,
        val deletedFriendDocs: Int = 0,
        val deletedRatingDocs: Int = 0,
        val profileDeleted: Boolean = false
    )

    /**
     * FX account deletion, step 2: delete everything under
     * `profiles/{uid}` that the rules let the owner delete —
     * every `blocked/…` doc, every `private/…` doc (the FCM
     * token), every `friends/…` doc, every rating received on
     * this profile AND every rating this account gave on other
     * profiles (collection-group enumeration, rater delete is
     * rules-allowed), then the profile itself. Subcollections first:
     * deleting a Firestore document does NOT cascade, so deleting
     * the profile first would orphan the token/block docs under a
     * uid nobody can sign in as again. Enumeration is by listing
     * the subcollections (owner read is allowed), not by assuming
     * doc ids, so a future private doc is deleted too. Batches
     * are chunked under Firestore's 500-write limit and each
     * chunk is atomic. Idempotent: deleting an already-gone doc
     * succeeds, so a retry after a partial failure is safe.
     * What this deliberately does NOT touch (rules forbid it):
     * walkRequests, their messages/private-match/direct-chat docs, and
     * other users' `blocked/{uid}` docs — see AccountDeletion.kt.
     */
    suspend fun deleteOwnProfileData(uid: String): ProfileDeletionOutcome {
        if (uid.isBlank()) return ProfileDeletionOutcome(success = false)
        val profileRef = db.collection(COLLECTION_PROFILES).document(uid)
        var deletedBlocked = 0
        var deletedPrivate = 0
        var deletedFriends = 0
        var deletedRatings = 0
        try {
            val blocked = profileRef.collection(COLLECTION_BLOCKED)
                .get().awaitTask().documents
            deleteInBatches(blocked.map { it.reference })
            deletedBlocked = blocked.size
            val privateDocs = profileRef.collection(COLLECTION_PRIVATE)
                .get().awaitTask().documents
            deleteInBatches(privateDocs.map { it.reference })
            deletedPrivate = privateDocs.size
            val friendDocs = profileRef.collection(COLLECTION_FRIENDS)
                .get().awaitTask().documents
            deleteInBatches(friendDocs.map { it.reference })
            deletedFriends = friendDocs.size
            // Ratings received: list is rules-capped at limit 50,
            // so page until empty. Ratings given: collection-group
            // query on raterUid (same cap), also paged. Deleting
            // while paging is safe because each page re-queries.
            while (true) {
                val page = profileRef.collection("ratings")
                    .limit(50).get().awaitTask().documents
                if (page.isEmpty()) break
                deleteInBatches(page.map { it.reference })
                deletedRatings += page.size
            }
            while (true) {
                val page = db.collectionGroup("ratings")
                    .whereEqualTo("raterUid", uid)
                    .limit(50).get().awaitTask().documents
                if (page.isEmpty()) break
                deleteInBatches(page.map { it.reference })
                deletedRatings += page.size
            }
            db.collection(COLLECTION_LEADERBOARD).document(uid)
                .delete().awaitTask()
            profileRef.delete().awaitTask()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "deleteOwnProfileData failed", e)
            return ProfileDeletionOutcome(
                success = false,
                deletedBlockedDocs = deletedBlocked,
                deletedPrivateDocs = deletedPrivate,
                deletedFriendDocs = deletedFriends,
                deletedRatingDocs = deletedRatings,
                profileDeleted = false
            )
        }
        return ProfileDeletionOutcome(
            success = true,
            deletedBlockedDocs = deletedBlocked,
            deletedPrivateDocs = deletedPrivate,
            deletedFriendDocs = deletedFriends,
            deletedRatingDocs = deletedRatings,
            profileDeleted = true
        )
    }

    /** Delete [refs] in atomic batches under the 500-write cap. */
    private suspend fun deleteInBatches(
        refs: List<com.google.firebase.firestore.DocumentReference>
    ) {
        for (chunk in refs.chunked(400)) {
            val batch = db.batch()
            for (ref in chunk) batch.delete(ref)
            batch.commit().awaitTask()
        }
    }

    /**
     * FX account deletion, local prefs: forget the stored FCM
     * token copy and this uid's queued block intents on this
     * phone. (The cloud token doc is deleted by
     * [deleteOwnProfileData]; the device FCM token itself is not
     * invalidated here, and the nearby-push topic unsubscribe is
     * handled by the auth-state listener when the session ends.)
     * Best-effort: a prefs failure never blocks the deletion.
     */
    fun clearLocalAccountPrefs(uid: String) {
        try {
            val prefs = blockOutboxPrefs()
            // Blank uid = local-only erase: the whole outbox goes.
            val entries = if (uid.isBlank()) {
                emptySet()
            } else {
                (prefs.getStringSet(KEY_BLOCK_OUTBOX, emptySet())
                    ?: emptySet()).filterNot { it.startsWith("$uid|") }.toSet()
            }
            prefs.edit()
                .remove("fcm_token")
                .putStringSet(KEY_BLOCK_OUTBOX, entries)
                .apply()
        } catch (e: Exception) {
            Log.w(TAG, "clearLocalAccountPrefs failed", e)
        }
    }

    /**
     * Report the other participant of a walk request with a
     * reason (spam / harassment / unsafe / other). Write-only
     * `reports` collection: rules allow create only when the
     * reporter is a participant of [requestId] and [reportedUid]
     * is the other participant, and no client read/update/delete.
     * The doc id is deterministic — `reporterUid_requestId` —
     * and the rules enforce that exact id, so there is at most
     * one report per reporter per request: a repeat report is
     * an update to the existing doc, which the rules deny, and
     * this returns false (the client cannot read the doc back to
     * prove it was the earlier report, so it must not claim
     * success). Returns false on any failure — the UI must not
     * claim the report was sent when it was not (e.g. rules not
     * yet published in the console).
     */
    suspend fun submitReport(
        reporterUid: String,
        reportedUid: String,
        requestId: String,
        reason: String
    ): Boolean {
        if (reporterUid.isBlank() || reporterUid.length > 128 ||
            reportedUid.isBlank() || reportedUid.length > 128 ||
            reporterUid == reportedUid ||
            requestId.isBlank() || requestId.length > 200 ||
            '/' in requestId ||
            reason !in REPORT_REASONS
        ) return false
        return try {
            db.collection(COLLECTION_REPORTS)
                .document("${reporterUid}_$requestId")
                .set(
                    mapOf(
                        "reporterUid" to reporterUid,
                        "reportedUid" to reportedUid,
                        "requestId" to requestId,
                        "reason" to reason,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).awaitTask()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "submitReport failed", e)
            false
        }
    }

    /**
     * Report the other participant of a direct chat. Same
     * write-only collection and fixed reasons as request reports;
     * contextType="direct" and requestId carries the direct chat id.
     * Rules verify both participants against directChats/{chatId}
     * and enforce the deterministic reporter_direct_chatId doc id.
     */
    suspend fun submitDirectReport(
        reporterUid: String,
        reportedUid: String,
        reason: String
    ): Boolean {
        if (reporterUid.isBlank() || reporterUid.length > 128 ||
            reportedUid.isBlank() || reportedUid.length > 128 ||
            reporterUid == reportedUid ||
            reason !in REPORT_REASONS
        ) return false
        val chatId = directChatId(reporterUid, reportedUid)
        return try {
            db.collection(COLLECTION_REPORTS)
                .document("${reporterUid}_direct_$chatId")
                .set(
                    mapOf(
                        "reporterUid" to reporterUid,
                        "reportedUid" to reportedUid,
                        "requestId" to chatId,
                        "contextType" to "direct",
                        "reason" to reason,
                        "createdAt" to FieldValue.serverTimestamp()
                    )
                ).awaitTask()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "submitDirectReport failed", e)
            false
        }
    }

    companion object {
        val REPORT_REASONS = setOf(
            "spam", "harassment", "unsafe", "other"
        )
        private const val TAG = "FirestoreRepository"
        private const val COLLECTION_PROFILES = "profiles"
        private const val COLLECTION_LEADERBOARD = "leaderboard"
        private const val COLLECTION_REQUESTS = "walkRequests"
        private const val COLLECTION_REPORTS = "reports"
        private const val COLLECTION_MESSAGES = "messages"
        /** Owner-only subcollection under `profiles/{uid}` (FCM token). */
        private const val COLLECTION_PRIVATE = "private"
        /** Owner-only BZ server-block mirror under `profiles/{uid}`. */
        private const val COLLECTION_BLOCKED = "blocked"
        private const val COLLECTION_FRIENDS = "friends"
        private const val COLLECTION_DIRECT_CHATS = "directChats"
        private const val COLLECTION_LIVE_LOCATIONS = "liveLocations"
        private const val KEY_BLOCK_OUTBOX = "bz_block_outbox"
        /** Doc id holding the FCM token inside [COLLECTION_PRIVATE]. */
        private const val DOC_TOKEN = "token"
        /** BZ2 doc id of the private match info under a request. */
        private const val DOC_MATCH = "match"
    }
}

/**
 * Await a Play Services [Task] without kotlinx-coroutines-play-services
 * (not in the dependencies — see the class KDoc). Shared by
 * [FirestoreRepository] and [AuthRepository] (same package, internal).
 * Cancellation of the awaiting coroutine does not cancel the Task
 * itself (Tasks are not cancellable this way); the result is simply
 * ignored.
 */
internal suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
    addOnCompleteListener { task ->
        if (task.isSuccessful) {
            cont.resume(task.result)
        } else {
            cont.resumeWithException(task.exception ?: IllegalStateException("Task failed with no exception"))
        }
    }
}

/**
 * BZ2.1/M2: accept outcome mapping. TAKEN is only ever the
 * result of a transaction that read a status other than OPEN
 * ([resultForRead]). With read narrowing (OPEN or participant
 * only), a request someone else accepted — or the creator
 * cancelled — is no longer readable by this caller, so the
 * transaction fails PERMISSION_DENIED instead of returning a
 * non-OPEN status; a creator who blocked this caller and
 * stale rules produce the same code. None of those is a
 * proven lost race, so PERMISSION_DENIED is UNAVAILABLE
 * ("الطلب ده مبقاش متاح") and a block stays indistinguishable,
 * which is deliberate (a block is never revealed). Every
 * other failure (offline, aborted, unknown) is FAILED:
 * nothing is known about the request.
 */
internal object AcceptErrorMapping {
    fun resultFor(error: Throwable): FirestoreRepository.AcceptRequestResult =
        resultForCode(
            (error as? FirebaseFirestoreException)?.code?.name
        )

    /**
     * Same mapping by Firestore error-code name, so unit
     * tests can cover it without constructing (and thereby
     * initializing) Firebase classes on the JVM.
     */
    fun resultForCode(
        codeName: String?
    ): FirestoreRepository.AcceptRequestResult =
        // Literal, not Code.PERMISSION_DENIED.name: touching
        // the enum would initialize Firebase classes, which
        // is exactly what this seam exists to avoid in tests.
        if (codeName == "PERMISSION_DENIED") {
            FirestoreRepository.AcceptRequestResult.UNAVAILABLE
        } else {
            FirestoreRepository.AcceptRequestResult.FAILED
        }

    /**
     * Outcome for the status the accept transaction actually
     * read, or null when the request is still OPEN and the
     * accept may proceed. A missing doc, a missing status or
     * an unknown status is UNAVAILABLE (no known status was
     * read, so no lost race is proven); EXPIRED stays
     * EXPIRED; only a known accepted/cancelled/completed
     * status is TAKEN.
     */
    fun resultForRead(
        exists: Boolean,
        status: String?
    ): FirestoreRepository.AcceptRequestResult? = when {
        !exists ->
            FirestoreRepository.AcceptRequestResult.UNAVAILABLE
        status == RequestStatus.EXPIRED.name ->
            FirestoreRepository.AcceptRequestResult.EXPIRED
        status == RequestStatus.ACCEPTED.name ||
            status == RequestStatus.CANCELLED.name ||
            status == RequestStatus.COMPLETED.name ->
            FirestoreRepository.AcceptRequestResult.TAKEN
        status == RequestStatus.OPEN.name -> null
        else ->
            FirestoreRepository.AcceptRequestResult.UNAVAILABLE
    }
}
