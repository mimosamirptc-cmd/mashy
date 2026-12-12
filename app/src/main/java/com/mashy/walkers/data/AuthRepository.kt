package com.mashy.walkers.data

import android.app.Activity
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.PhoneAuthCredential
import com.google.firebase.auth.PhoneAuthOptions
import com.google.firebase.auth.PhoneAuthProvider
import com.mashy.walkers.AppContainer
import com.mashy.walkers.service.PushTopics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Firebase Auth wrapper: Google / phone / email sign-in for the local
 * profile. The local profile stays the source of truth for name, city,
 * goal and steps; Auth only proves who the user is, and a successful
 * sign-in links the profile ([ProfileEntity.firebaseUid] +
 * [ProfileEntity.authMethod]) and upserts the Firestore profile doc.
 *
 * B1 / QA #12: when a DIFFERENT account signs in while local data
 * from the previous account exists, linking and upserting wait for
 * the user's explicit choice ([pendingAccountSwitch],
 * [AccountSwitchPolicy]): export-then-clear-fresh, or keep the data
 * for the new account. No choice = no upsert, no deletion.
 *
 * Honest limits:
 * - Session persistence is FirebaseAuth's own (automatic across
 *   restarts). There is no second session store here — do not build one.
 * - Google sign-in NEEDS a google-services.json whose oauth_client is
 *   populated (debug keystore SHA-1 added in the Firebase console).
 *   The file currently in the repo HAS oauth_client populated (one
 *   type-3 web client, swapped in ~17:35), so Google sign-in is
 *   configured. A failure still surfaces as [Result.failure] — never
 *   a fake success, never a swallowed exception.
 * - If the Firestore profile upsert fails (e.g. the Firestore database
 *   is not enabled in the console yet), the sign-in still succeeds:
 *   the Firebase session is authoritative, the failure is logged, and
 *   the upsert is retried on the next sign-in or the next profile
 *   change (see the cloud-sync observer in init). The UI must not
 *   report a failed sign-in for a user who is actually signed in.
 * - No method here ever throws into the UI (except
 *   [CancellationException], which is always rethrown): failures come
 *   back as [Result.failure] / false.
 *
 * Awaiting Tasks: `kotlinx.coroutines.tasks.await` is NOT used —
 * kotlinx-coroutines-play-services is not in the dependencies and no
 * new dependency is added here. Tasks are awaited with the shared
 * internal [awaitTask] helper (defined in FirestoreRepository.kt),
 * which wraps addOnCompleteListener in [suspendCancellableCoroutine].
 */
class AuthRepository(
    private val repository: MashyRepository,
    private val firestoreRepository: FirestoreRepository
) {
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()

    /** Current Firebase user, null = signed out. Kept in sync by an
     * AuthStateListener, so a sign-in/out from anywhere (including a
     * token refresh expiring the session) is observed here. */
    private val _currentUser = MutableStateFlow<FirebaseUser?>(auth.currentUser)
    val currentUser: StateFlow<FirebaseUser?> = _currentUser.asStateFlow()

    // BP: nearby-push opt-in consent belongs to an account. Any
    // transition away from a signed-in uid (sign-out, session
    // expiry, direct switch to a different account) clears the
    // opt-in and unsubscribes the topic, so the next account on
    // this phone never inherits the previous one's consent or
    // cell subscription.
    private var lastSeenUid: String? = auth.currentUser?.uid

    private val authStateListener = FirebaseAuth.AuthStateListener { firebaseAuth ->
        val newUid = firebaseAuth.currentUser?.uid
        val previousUid = lastSeenUid
        lastSeenUid = newUid
        if (previousUid != null && previousUid != newUid) {
            try {
                PushTopics.clearForAccountChange(AppContainer.appContext)
            } catch (e: Exception) {
                Log.w(TAG, "Could not clear push opt-in on account change", e)
            }
        }
        _currentUser.value = firebaseAuth.currentUser
    }

    /** A sign-in that must wait for the user's account-switch choice. */
    data class PendingAccountSwitch(val newUid: String, val method: AuthMethod)

    private val _pendingAccountSwitch = MutableStateFlow<PendingAccountSwitch?>(null)

    /**
     * Non-null while a different account is signed in over existing
     * local data and the user has not chosen yet. The UI shows the
     * choice dialog; until then nothing is linked or upserted.
     */
    val pendingAccountSwitch: StateFlow<PendingAccountSwitch?> =
        _pendingAccountSwitch.asStateFlow()

    /** App-lifetime scope for the cloud-sync observer below. The
     * repository is a singleton held by AppContainer, so this scope
     * lives as long as the app process; it never touches the UI. */
    private val cloudSyncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        auth.addAuthStateListener(authStateListener)
        // M7: keep the Firestore discovery doc in sync with local
        // profile edits. linkProfile() upserts only at sign-in, so a
        // name/city/goal/avatar edit — or onboarding finishing AFTER
        // sign-in, which first publishes a blank name/city — would
        // otherwise leave discovery cards stale until the next
        // sign-in. This observes profileFlow and re-upserts whenever
        // a discovery-visible field changes while the profile is
        // linked (firebaseUid non-blank). Failure-tolerant: a failed
        // upsert only logs (upsertMyProfile itself also swallows
        // Firestore failures) and never fails the local save. No
        // feedback loop: upsertMyProfile writes Firestore only, never
        // the local Room profile, so it cannot re-trigger this flow.
        // distinctUntilChangedBy keeps weight/language/mute edits from
        // causing a write; the first emission also repairs a missed
        // upsert (e.g. an edit made while offline) on the next launch.
        cloudSyncScope.launch {
            repository.profileFlow()
                .distinctUntilChangedBy { profile ->
                    profile?.let {
                        listOf(
                            it.firebaseUid,
                            it.name,
                            it.city,
                            it.goal.toString(),
                            it.avatarIndex.toString(),
                            it.avatarUri
                        )
                    }
                }
                .collect { profile ->
                    // B1 / QA #12: only ever upsert under the account
                    // actually signed in. While an account switch
                    // awaits the user's choice the profile is unlinked
                    // or still carries the previous UID — either way
                    // the previous account's name must not be written
                    // under the new UID.
                    val linked = profile?.takeIf {
                        AccountSwitchPolicy.canUpsert(it.firebaseUid, auth.currentUser?.uid)
                    } ?: return@collect
                    try {
                        firestoreRepository.upsertMyProfile(linked, computeStatsOrNull())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Cloud profile sync failed (uid=${linked.firebaseUid})", e)
                    }
                }
        }
        // B1 / QA #12: a session restored at launch (app killed
        // before the choice, or account switched elsewhere) goes
        // through the same gate as a fresh sign-in, so the choice
        // reappears instead of the link silently following the new
        // account. A normally linked returning user re-links as a
        // no-op (and backfills lastLinkedUid if it was blank).
        auth.currentUser?.let { user ->
            cloudSyncScope.launch {
                linkProfile(user.uid, methodFromProvider(user))
            }
        }
    }

    /** Best-effort sign-in method for a restored session. */
    private fun methodFromProvider(user: FirebaseUser): AuthMethod =
        when {
            user.providerData.any { it.providerId == "google.com" } -> AuthMethod.GOOGLE
            user.providerData.any { it.providerId == "phone" } -> AuthMethod.PHONE
            else -> AuthMethod.EMAIL
        }

    /** Firebase UID of the signed-in user, null when signed out. */
    fun currentUid(): String? = auth.currentUser?.uid

    /**
     * Sign in with a Google ID token (obtained by the UI layer from
     * Google Sign-In). Fails honestly when the token is invalid or the
     * Google provider is not configured. On success links the local profile as GOOGLE.
     */
    suspend fun signInWithGoogle(idToken: String): Result<FirebaseUser> {
        return try {
            val credential = GoogleAuthProvider.getCredential(idToken, null)
            val result = auth.signInWithCredential(credential).awaitTask()
            val user = result.user
                ?: return Result.failure(IllegalStateException("Google sign-in returned no user"))
            linkProfile(user.uid, AuthMethod.GOOGLE)
            Result.success(user)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Google sign-in failed", e)
            Result.failure(e)
        }
    }

    /** Sign in with email + password. On success links the local profile as EMAIL. */
    suspend fun signInWithEmail(email: String, password: String): Result<FirebaseUser> {
        return try {
            val result = auth.signInWithEmailAndPassword(email, password).awaitTask()
            val user = result.user
                ?: return Result.failure(IllegalStateException("Email sign-in returned no user"))
            linkProfile(user.uid, AuthMethod.EMAIL)
            Result.success(user)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Email sign-in failed", e)
            Result.failure(e)
        }
    }

    /** Create an account with email + password. On success links the local profile as EMAIL. */
    suspend fun createWithEmail(email: String, password: String): Result<FirebaseUser> {
        return try {
            val result = auth.createUserWithEmailAndPassword(email, password).awaitTask()
            val user = result.user
                ?: return Result.failure(IllegalStateException("Account creation returned no user"))
            linkProfile(user.uid, AuthMethod.EMAIL)
            Result.success(user)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Email account creation failed", e)
            Result.failure(e)
        }
    }

    /**
     * Start phone-number verification. The SMS code (or auto-retrieval)
     * arrives through [callbacks], which the UI layer supplies — this
     * function only starts the flow. The caller keeps the verification
     * id from onCodeSent and passes it to [signInWithPhoneCode].
     */
    fun startPhoneVerification(
        phone: String,
        activity: Activity,
        callbacks: PhoneAuthProvider.OnVerificationStateChangedCallbacks
    ) {
        val options = PhoneAuthOptions.newBuilder(auth)
            .setPhoneNumber(phone)
            .setTimeout(60L, TimeUnit.SECONDS)
            .setActivity(activity)
            .setCallbacks(callbacks)
            .build()
        PhoneAuthProvider.verifyPhoneNumber(options)
    }

    /**
     * Complete phone sign-in with the verification id (from onCodeSent)
     * and the SMS code the user typed. On success links the local
     * profile as PHONE.
     */
    suspend fun signInWithPhoneCode(verificationId: String, code: String): Result<FirebaseUser> {
        return try {
            val credential = PhoneAuthProvider.getCredential(verificationId, code)
            val result = auth.signInWithCredential(credential).awaitTask()
            val user = result.user
                ?: return Result.failure(IllegalStateException("Phone sign-in returned no user"))
            linkProfile(user.uid, AuthMethod.PHONE)
            Result.success(user)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Phone sign-in failed", e)
            Result.failure(e)
        }
    }

    /**
     * Complete phone sign-in with an already-verified credential
     * (instant verification: onVerificationCompleted fired with a
     * credential whose smsCode is null — the device proved the number
     * without an SMS). Same link behaviour as [signInWithPhoneCode].
     * Added at consolidation: without it the LoginScreen's instant-
     * verification branch could only show an error and ask for a
     * re-send, even though Firebase had already verified the number.
     */
    suspend fun signInWithPhoneCredential(credential: PhoneAuthCredential): Result<FirebaseUser> {
        return try {
            val result = auth.signInWithCredential(credential).awaitTask()
            val user = result.user
                ?: return Result.failure(IllegalStateException("Phone sign-in returned no user"))
            linkProfile(user.uid, AuthMethod.PHONE)
            Result.success(user)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Phone credential sign-in failed", e)
            Result.failure(e)
        }
    }

    /**
     * Sign out of Firebase AND unlink the local profile (firebaseUid
     * back to "", authMethod back to NONE, authId cleared too).
     * [ProfileEntity.lastLinkedUid] is deliberately KEPT (B1 / QA
     * #12): it is how a later sign-in as a different account is
     * detected. Suspends
     * until the local unlink has been written, so Profile never briefly
     * shows a linked state after the user signed out. The local
     * profile's name, city, goal, steps and walks are untouched — only
     * the link is cleared. The Firestore profile doc is left as-is (it
     * is keyed by the old UID and no longer reachable without a
     * session).
     *
     * m3: returns false (instead of silently swallowing the failure)
     * when the local unlink write fails — the Firebase session is
     * already signed out at that point, but the local profile still
     * shows linked, so the caller must show the error instead of a
     * fake signed-out state. Returns true when the unlink was written.
     */
    suspend fun signOut(): Boolean {
        auth.signOut()
        _pendingAccountSwitch.value = null
        return try {
            repository.updateProfileAtomically {
                it.copy(firebaseUid = "", authMethod = AuthMethod.NONE.name, authId = "")
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Sign-out unlink failed", e)
            false
        }
    }

    /**
     * Choice (c) "Not now" (B1.1 / B1-1): sign the new account OUT
     * and clear the pending switch, so the app continues local-only
     * and signed out. The local profile is already unlinked
     * (linkProfile did that when the choice arose) and
     * lastLinkedUid is kept, so signing in as the new account again
     * re-asks the choice; signing in as the previous account links
     * straight back. No local data is touched. Without this, "Not
     * now" left Firebase signed in as the new account while the
     * profile carried the previous account's name, and Buddy/Chat
     * published under the new UID with the old name.
     */
    fun resolvePendingNotNow() {
        val pending = _pendingAccountSwitch.value ?: return
        // Only sign out the pending account itself, never a
        // different session that somehow replaced it.
        if (auth.currentUser?.uid == pending.newUid) {
            auth.signOut()
        }
        _pendingAccountSwitch.value = null
    }

    /**
     * Choice (b): keep the local data for the new account. Links the
     * profile to the pending UID and upserts it — now with the
     * user's explicit consent to publish this data under the new
     * account. Returns false when there is no pending switch, the
     * session no longer matches it, or the local link write failed
     * (pending stays, so the user can retry; nothing was upserted).
     */
    suspend fun resolvePendingKeepData(): Boolean {
        val pending = _pendingAccountSwitch.value ?: return false
        if (auth.currentUser?.uid != pending.newUid) return false
        return try {
            var updated: ProfileEntity? = null
            repository.updateProfileAtomically { profile ->
                profile.copy(
                    firebaseUid = pending.newUid,
                    lastLinkedUid = pending.newUid,
                    authMethod = pending.method.name,
                    authId = pending.newUid
                ).also { updated = it }
            }
            val linked = updated ?: return false
            _pendingAccountSwitch.value = null
            upsertIfAllowed(linked)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Keep-data account switch failed (uid=${pending.newUid})", e)
            false
        }
    }

    /**
     * Choice (a): clear all local data and start fresh for the new
     * account. The UI must have produced a backup export for the
     * user BEFORE calling this and the user must have confirmed the
     * clear after that export — this function is the deletion step
     * only, never called on sign-in or by default. Returns false
     * when there is no pending switch, the session no longer
     * matches it, or the clear failed (pending stays; the dialog
     * reports the error instead of claiming a fresh start).
     */
    suspend fun resolvePendingClearFresh(): Boolean {
        val pending = _pendingAccountSwitch.value ?: return false
        if (auth.currentUser?.uid != pending.newUid) return false
        return try {
            repository.clearAllLocalDataForNewAccount(pending.newUid, pending.method)
            _pendingAccountSwitch.value = null
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Clear-fresh account switch failed (uid=${pending.newUid})", e)
            false
        }
    }

    /**
     * BZ stats for the profile upsert, or null when they cannot be
     * computed — the profile itself still upserts, and stale stats
     * are never replaced with invented zeros.
     */
    private suspend fun computeStatsOrNull(): FirestoreRepository.ProfileStats? = try {
        repository.cloudProfileStats()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Cloud profile stats computation failed", e)
        null
    }

    /** Upsert only when the profile is linked to the signed-in account. */
    private suspend fun upsertIfAllowed(profile: ProfileEntity) {
        if (!AccountSwitchPolicy.canUpsert(profile.firebaseUid, auth.currentUser?.uid)) {
            return
        }
        try {
            firestoreRepository.upsertMyProfile(profile, computeStatsOrNull())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Firestore profile upsert failed (uid=${profile.firebaseUid})", e)
        }
    }

    /**
     * Link the local profile to [uid] via [method], gated by
     * [AccountSwitchPolicy] (B1 / QA #12):
     * - Same account / never linked / no local data: link (store UID
     *   + lastLinkedUid + method, mirror UID into the legacy authId
     *   Profile displays) and upsert the Firestore profile doc.
     * - Different account + local data: do NOT link, do NOT upsert,
     *   do NOT delete anything. Unlink the local profile (keeping
     *   lastLinkedUid and all data) and publish
     *   [pendingAccountSwitch] for the UI choice dialog.
     * A Firestore failure is logged and does NOT fail the sign-in
     * (see the class KDoc); a local-DB failure is logged the same
     * way — the Firebase session is the authority, and the link is
     * re-attempted on the next sign-in / launch.
     */
    private suspend fun linkProfile(uid: String, method: AuthMethod) {
        try {
            val hasLocalData = repository.hasLocalUserData()
            // The decision and the write run INSIDE
            // updateProfileAtomically, on the current row: deciding
            // from a pre-read snapshot could link over a profile
            // whose lastLinkedUid changed between the read and the
            // write (e.g. a backup import preserving the old link),
            // and a pre-read snapshot upserted here could clobber a
            // concurrent profile edit (name/city Save racing sign-in).
            var decision = AccountSwitchPolicy.Decision.LINK
            var updated: ProfileEntity? = null
            repository.updateProfileAtomically { current ->
                decision = AccountSwitchPolicy.decide(
                    lastLinkedUid = current.lastLinkedUid,
                    newUid = uid,
                    hasLocalData = hasLocalData
                )
                if (decision == AccountSwitchPolicy.Decision.NEEDS_CHOICE) {
                    current.copy(
                        firebaseUid = "",
                        authMethod = AuthMethod.NONE.name,
                        authId = ""
                        // lastLinkedUid and all local data untouched.
                    )
                } else {
                    current.copy(
                        firebaseUid = uid,
                        lastLinkedUid = uid,
                        authMethod = method.name,
                        authId = uid
                    ).also { updated = it }
                }
            }
            if (decision == AccountSwitchPolicy.Decision.NEEDS_CHOICE) {
                _pendingAccountSwitch.value = PendingAccountSwitch(uid, method)
                return
            }
            if (_pendingAccountSwitch.value?.newUid == uid) {
                _pendingAccountSwitch.value = null
            }
            val linked = updated ?: return
            upsertIfAllowed(linked)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Local profile link failed after sign-in (uid=$uid)", e)
        }
    }

    companion object {
        private const val TAG = "AuthRepository"
    }
}
