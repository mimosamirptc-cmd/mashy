package com.mashy.walkers.data

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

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
 * - Composite indexes: [observeOpenRequests] (status + createdAt) and
 *   [observeMyRequests] (creatorUid/accepterUid + createdAt) need
 *   Firestore composite indexes. Until they are created in the console,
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
class FirestoreRepository(context: Context) {
    private val appContext = context.applicationContext
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance()

    // ------------------------------------------------------------------ profiles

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
        val updatedAt: Long? = null
    )

    private fun DocumentSnapshot.toCloudProfile(): CloudProfile = CloudProfile(
        uid = id,
        name = getString("name").orEmpty(),
        city = getString("city").orEmpty(),
        goal = getLong("goal")?.toInt() ?: Constants.DEFAULT_GOAL,
        avatarIndex = getLong("avatarIndex")?.toInt() ?: -1,
        fcmToken = getString("fcmToken").orEmpty(),
        updatedAt = getTimestamp("updatedAt")?.toDate()?.time
    )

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
    suspend fun upsertMyProfile(profile: ProfileEntity) {
        val uid = profile.firebaseUid
        if (uid.isBlank()) return
        try {
            val fields = mapOf(
                "name" to profile.name,
                "city" to profile.city,
                "goal" to profile.goal,
                "avatarIndex" to profile.avatarIndex,
                "fcmToken" to FieldValue.delete(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            db.collection(COLLECTION_PROFILES).document(uid)
                .set(fields, SetOptions.merge()).awaitTask()
            val token = storedFcmToken()
            if (token.isNotBlank()) {
                db.collection(COLLECTION_PROFILES).document(uid)
                    .collection(COLLECTION_PRIVATE).document(DOC_TOKEN)
                    .set(
                        mapOf(
                            "fcmToken" to token,
                            "updatedAt" to FieldValue.serverTimestamp()
                        ),
                        SetOptions.merge()
                    ).awaitTask()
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
                    mapOf(
                        "fcmToken" to token,
                        "updatedAt" to FieldValue.serverTimestamp()
                    ),
                    SetOptions.merge()
                ).awaitTask()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "updateMyFcmToken failed (uid=$uid)", e)
        }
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
        val createdAt: Long = 0L
    )

    private fun DocumentSnapshot.toCloudWalkRequest(): CloudWalkRequest = CloudWalkRequest(
        id = id,
        creatorUid = getString("creatorUid").orEmpty(),
        creatorName = getString("creatorName").orEmpty(),
        creatorCity = getString("creatorCity").orEmpty(),
        kind = getString("kind") ?: RequestKind.NOW.name,
        date = getString("date").orEmpty(),
        time = getString("time").orEmpty(),
        area = getString("area").orEmpty(),
        durationMin = getLong("durationMin")?.toInt() ?: 45,
        rangeKm = getLong("rangeKm")?.toInt() ?: Constants.DEFAULT_WALK_NOW_RANGE_KM,
        status = getString("status") ?: RequestStatus.OPEN.name,
        accepterUid = getString("accepterUid").orEmpty(),
        accepterName = getString("accepterName").orEmpty(),
        createdAt = getLong("createdAt") ?: 0L
    )

    /**
     * Create a walk request. The doc id is auto-generated and returned;
     * "" means the write failed (logged). The stored status is always
     * OPEN, whatever the caller passed — a request starts open.
     */
    suspend fun createRequest(req: CloudWalkRequest): String {
        return try {
            val fields = mapOf(
                "creatorUid" to req.creatorUid,
                "creatorName" to req.creatorName,
                "creatorCity" to req.creatorCity,
                "kind" to req.kind,
                "date" to req.date,
                "time" to req.time,
                "area" to req.area,
                "durationMin" to req.durationMin,
                "rangeKm" to req.rangeKm,
                "status" to RequestStatus.OPEN.name,
                "accepterUid" to "",
                "accepterName" to "",
                "createdAt" to if (req.createdAt != 0L) req.createdAt else System.currentTimeMillis()
            )
            db.collection(COLLECTION_REQUESTS).add(fields).awaitTask().id
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "createRequest failed", e)
            ""
        }
    }

    /**
     * Open walk requests, newest first, capped at 50. Needs a composite
     * index (status + createdAt desc) — see the class KDoc; without it
     * this emits [Result.failure] (FAILED_PRECONDITION), never a silent
     * empty list.
     */
    fun observeOpenRequests(): Flow<Result<List<CloudWalkRequest>>> = callbackFlow {
        val registration = db.collection(COLLECTION_REQUESTS)
            .whereEqualTo("status", RequestStatus.OPEN.name)
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(50)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w(TAG, "observeOpenRequests failed", error)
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

    /**
     * Accept a request. Transactional: only a request still OPEN is
     * accepted — if someone else took it first (or it was cancelled),
     * returns false and changes nothing. Returns true only when this
     * call flipped it to ACCEPTED.
     */
    suspend fun acceptRequest(requestId: String, accepterUid: String, accepterName: String): Boolean {
        if (requestId.isBlank() || accepterUid.isBlank()) return false
        return try {
            db.runTransaction { transaction ->
                val ref = db.collection(COLLECTION_REQUESTS).document(requestId)
                val snapshot = transaction.get(ref)
                if (!snapshot.exists()) false
                else if (snapshot.getString("status") != RequestStatus.OPEN.name) false
                else {
                    transaction.update(
                        ref,
                        mapOf(
                            "status" to RequestStatus.ACCEPTED.name,
                            "accepterUid" to accepterUid,
                            "accepterName" to accepterName
                        )
                    )
                    true
                }
            }.awaitTask()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "acceptRequest failed (requestId=$requestId)", e)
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
        return try {
            db.runTransaction { transaction ->
                val ref = db.collection(COLLECTION_REQUESTS).document(requestId)
                val snapshot = transaction.get(ref)
                if (!snapshot.exists()) false
                else {
                    val status = snapshot.getString("status")
                    val isCreator = snapshot.getString("creatorUid") == uid
                    val isAccepter = snapshot.getString("accepterUid") == uid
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
        return try {
            db.runTransaction { transaction ->
                val ref = db.collection(COLLECTION_REQUESTS).document(requestId)
                val snapshot = transaction.get(ref)
                if (!snapshot.exists()) false
                else {
                    val status = snapshot.getString("status")
                    val isCreator = snapshot.getString("creatorUid") == uid
                    val isAccepter = snapshot.getString("accepterUid") == uid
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
            if (!snapshot.exists()) null else snapshot.getString("status")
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
        val time: Long = 0L
    )

    private fun DocumentSnapshot.toCloudMessage(): CloudMessage = CloudMessage(
        id = id,
        senderUid = getString("senderUid").orEmpty(),
        senderName = getString("senderName").orEmpty(),
        text = getString("text").orEmpty(),
        time = getLong("time") ?: 0L
    )

    /**
     * Messages of one walk-request chat, oldest first, capped at 100.
     * Only rows the server actually stored are emitted — nothing is
     * ever invented or auto-replied here. A listener error emits
     * [Result.failure] (same pattern as the other observers), never a
     * silent empty list.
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
            .orderBy("time", Query.Direction.ASCENDING)
            .limit(100)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.w(TAG, "observeMessages failed (requestId=$requestId)", error)
                    trySend(Result.failure(error))
                    return@addSnapshotListener
                }
                trySend(Result.success(snapshot?.documents?.map { it.toCloudMessage() } ?: emptyList()))
            }
        awaitClose { registration.remove() }
    }

    /**
     * Send a chat message. Blank text returns false and is never
     * stored. Returns true only when the server write succeeded.
     */
    suspend fun sendMessage(requestId: String, senderUid: String, senderName: String, text: String): Boolean {
        if (requestId.isBlank() || text.isBlank()) return false
        return try {
            val fields = mapOf(
                "senderUid" to senderUid,
                "senderName" to senderName,
                "text" to text,
                "time" to System.currentTimeMillis()
            )
            db.collection(COLLECTION_REQUESTS)
                .document(requestId)
                .collection(COLLECTION_MESSAGES)
                .add(fields).awaitTask()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "sendMessage failed (requestId=$requestId)", e)
            false
        }
    }

    companion object {
        private const val TAG = "FirestoreRepository"
        private const val COLLECTION_PROFILES = "profiles"
        private const val COLLECTION_REQUESTS = "walkRequests"
        private const val COLLECTION_MESSAGES = "messages"
        /** Owner-only subcollection under `profiles/{uid}` (FCM token). */
        private const val COLLECTION_PRIVATE = "private"
        /** Doc id holding the FCM token inside [COLLECTION_PRIVATE]. */
        private const val DOC_TOKEN = "token"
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
