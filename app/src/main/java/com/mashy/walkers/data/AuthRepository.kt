package com.mashy.walkers.data

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.PhoneAuthCredential
import com.google.firebase.auth.PhoneAuthOptions
import com.google.firebase.auth.PhoneAuthProvider
import com.google.firebase.messaging.FirebaseMessaging
import com.mashy.walkers.AppContainer
import com.mashy.walkers.service.HealthReminderScheduler
import com.mashy.walkers.service.PushTopics
import com.mashy.walkers.service.StepCountingOptIn
import com.mashy.walkers.service.TrackingService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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

    // FX account deletion: when this process last re-authenticated
    // (uid + epoch ms). FirebaseUser metadata may not refresh its
    // lastSignInTimestamp after a re-authentication, so the
    // deletion pre-check consults this stamp too — otherwise a
    // user who just re-authenticated could be told to do it again
    // forever. In-memory only; a process restart simply re-checks
    // against the sign-in metadata.
    private var lastReauthenticatedUid: String? = null
    private var lastReauthenticatedAtMs: Long = 0L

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
                        val stats = computeStatsOrNull()
                        firestoreRepository.upsertMyProfile(linked, stats)
                        syncLeaderboardIfOptedIn(linked, stats?.level ?: 1)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Cloud profile sync failed (uid=${linked.firebaseUid})", e)
                    }
                }
        }
        // Ranking totals refresh as steps grow, bucketed every 500
        // steps so Firestore writes stay rare. No-op unless the
        // signed-in account opted in.
        cloudSyncScope.launch {
            repository.todayFlow()
                .distinctUntilChangedBy { row ->
                    listOf(row?.date ?: "", ((row?.steps ?: 0) / 500).toString())
                }
                .collect {
                    val linked = repository.getProfile().takeIf {
                        AccountSwitchPolicy.canUpsert(it.firebaseUid, auth.currentUser?.uid)
                    } ?: return@collect
                    syncLeaderboardIfOptedIn(linked, computeStatsOrNull()?.level ?: 1)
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

    /** Ranking is opt-in per account; sync only with consent. */
    private suspend fun syncLeaderboardIfOptedIn(profile: ProfileEntity, level: Int) {
        if (!AppPrefs.leaderboardOptIn(AppContainer.appContext, profile.firebaseUid)) return
        try {
            firestoreRepository.syncLeaderboard(
                profile, repository.leaderboardTotals(), level
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Leaderboard sync failed", e)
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
     * Send a Firebase password-reset email. The UI shows the
     * same generic "if an account exists" message either way,
     * so this never reveals whether an email is registered.
     */
    suspend fun sendPasswordResetEmail(email: String): Result<Unit> {
        return try {
            auth.sendPasswordResetEmail(email.trim()).awaitTask()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Password reset email failed", e)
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
            val stats = computeStatsOrNull()
            firestoreRepository.upsertMyProfile(profile, stats)
            syncLeaderboardIfOptedIn(profile, stats?.level ?: 1)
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

    // ------------------------------------------------------------------ account deletion (FX)

    /**
     * FIX-M51 1: what the delete dialog can offer inline when
     * [deleteAccount] answers REAUTH_REQUIRED — the re-auth
     * methods this account actually has (see
     * [AccountDeletionPolicy.reauthMethods]) plus the identifiers
     * the UI needs (email for display, phone number to send the
     * SMS code to). Empty methods = signed out, or no method the
     * app can drive; the dialog must say so instead of showing a
     * dead-end "sign in again" line.
     */
    data class DeleteReauthOptions(
        val methods: List<AccountDeletionPolicy.ReauthMethod>,
        val email: String?,
        val phoneNumber: String?
    )

    fun deleteReauthOptions(): DeleteReauthOptions {
        val user = auth.currentUser
            ?: return DeleteReauthOptions(emptyList(), null, null)
        val email = user.email?.takeIf { it.isNotBlank() }
        val phone = user.phoneNumber?.takeIf { it.isNotBlank() }
        return DeleteReauthOptions(
            methods = AccountDeletionPolicy.reauthMethods(
                providerIds = user.providerData.map { it.providerId },
                hasEmail = email != null,
                hasPhone = phone != null
            ),
            email = email,
            phoneNumber = phone
        )
    }

    /**
     * FX: re-authenticate the signed-in email account with its
     * password, ahead of account deletion (Firebase requires a
     * recent sign-in for deletion). Deliberately does NOT link or
     * upsert the profile — re-authenticating must never resurrect
     * a profile doc that deletion is about to remove. Returns
     * false when signed out, the account has no email, the uid
     * changed underneath, or Firebase refused the password.
     */
    suspend fun reauthenticateWithEmail(password: String): Boolean {
        val user = auth.currentUser ?: return false
        val email = user.email?.takeIf { it.isNotBlank() } ?: return false
        if (password.isEmpty()) return false
        return reauthenticate(user, EmailAuthProvider.getCredential(email, password))
    }

    /**
     * FX: re-authenticate the signed-in Google account with a
     * fresh Google ID token (obtained by the UI exactly as for
     * [signInWithGoogle]). Same no-link/no-upsert rule as
     * [reauthenticateWithEmail].
     */
    suspend fun reauthenticateWithGoogle(idToken: String): Boolean {
        val user = auth.currentUser ?: return false
        if (idToken.isBlank()) return false
        return reauthenticate(user, GoogleAuthProvider.getCredential(idToken, null))
    }

    /**
     * FX: re-authenticate the signed-in phone account with the
     * SMS code from a fresh [startPhoneVerification] round. Same
     * no-link/no-upsert rule as [reauthenticateWithEmail].
     */
    suspend fun reauthenticateWithPhoneCode(
        verificationId: String,
        code: String
    ): Boolean {
        val user = auth.currentUser ?: return false
        if (verificationId.isBlank() || code.isBlank()) return false
        return reauthenticate(
            user, PhoneAuthProvider.getCredential(verificationId, code)
        )
    }

    /**
     * FX: re-authenticate with an already-verified phone
     * credential (instant verification during the delete
     * dialog's SMS round: onVerificationCompleted fired without
     * a code to type). Same no-link/no-upsert rule as
     * [reauthenticateWithEmail].
     */
    suspend fun reauthenticateWithPhoneCredential(
        credential: PhoneAuthCredential
    ): Boolean {
        val user = auth.currentUser ?: return false
        return reauthenticate(user, credential)
    }

    private suspend fun reauthenticate(
        user: FirebaseUser,
        credential: com.google.firebase.auth.AuthCredential
    ): Boolean {
        return try {
            user.reauthenticate(credential).awaitTask()
            // The credential must prove the SAME account: if the
            // session somehow became a different uid, this is not
            // a re-authentication of the account being deleted.
            if (auth.currentUser?.uid != user.uid) return false
            lastReauthenticatedUid = user.uid
            lastReauthenticatedAtMs = System.currentTimeMillis()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Re-authentication failed", e)
            false
        }
    }

    /**
     * FX: delete the signed-in account end to end. NO UI wiring
     * here — the caller must first show the warning (including
     * what is retained, see [AccountDeletionPolicy.scopeFor]) and
     * collect the typed confirmation; this function re-checks it
     * and there is deliberately no default value, so deletion can
     * never happen from a stray call.
     *
     * Order, chosen so every failure leaves a safe, retryable
     * state and nothing live is orphaned:
     *  1. Typed confirmation, signed-in check, local-data
     *     ownership check ([AccountDeletionPolicy.localDataDecision]
     *     — another account's local data is never wiped), and the
     *     recent-sign-in pre-check. Any refusal here touches
     *     nothing; [AccountDeletionStatus.REAUTH_REQUIRED] means
     *     "re-authenticate, then call again".
     *  2. Cancel live walk requests (the documents cannot be
     *     deleted under the current rules — see AccountDeletion.kt
     *     for the exact retained scope). A failure aborts before
     *     anything else is deleted.
     *  3. Unlink the local profile (keeping lastLinkedUid) so the
     *     cloud-sync observer cannot re-upsert the profile doc
     *     while it is being deleted.
     *  4. Delete blocked/…, private/… (FCM token), then the
     *     profile doc. A failure keeps the Auth user and local
     *     data; the link is restored so the app keeps working.
     *  5. Delete the Firebase Auth user. A recent-login refusal
     *     here (metadata said fresh, Firebase disagreed) reports
     *     REAUTH_REQUIRED with the cloud counts filled in; after
     *     re-authenticating, calling again finishes idempotently.
     *  6. Wipe ALL local data on this phone via the existing
     *     clear-all path (every Room table, avatar files,
     *     auto-backup file; language kept, onboarding re-runs),
     *     forget the stored FCM token / block outbox, and clear
     *     the deletion residue ([clearDeletionResidue]: local
     *     settings/preferences, Health Connect permission revoke,
     *     device FCM token deletion — each best-effort, so a
     *     residue failure never reports a completed deletion as
     *     failed). The auth-state listener clears the nearby-push
     *     opt-in and topic when the session ends. If the wipe
     *     itself fails, [wipeLocalDataOnly] is the recovery path
     *     (residue is still cleared: the account is already gone).
     *
     * Never throws into the UI except [CancellationException].
     */
    suspend fun deleteAccount(
        typedConfirmation: String
    ): AccountDeletionResult {
        if (!AccountDeletionPolicy.isConfirmed(typedConfirmation)) {
            return AccountDeletionResult(AccountDeletionStatus.NOT_CONFIRMED)
        }
        val user = auth.currentUser
            ?: return AccountDeletionResult(AccountDeletionStatus.NOT_SIGNED_IN)
        val uid = user.uid
        // Local-data ownership + reauth gates touch nothing.
        val profile = try {
            repository.getProfile()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Account deletion: profile read failed", e)
            return AccountDeletionResult(
                AccountDeletionStatus.ACCOUNT_MISMATCH, uid = uid
            )
        }
        val decision = AccountDeletionPolicy.localDataDecision(
            profileFirebaseUid = profile.firebaseUid,
            lastLinkedUid = profile.lastLinkedUid,
            currentUid = uid,
            hasLocalData = try {
                repository.hasLocalUserData()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Unknown ownership is treated as "not yours":
                // never wipe data whose owner cannot be proven.
                Log.w(TAG, "Account deletion: local-data check failed", e)
                true
            }
        )
        if (decision ==
            AccountDeletionPolicy.LocalDataDecision.BLOCKED_OTHER_ACCOUNT
        ) {
            return AccountDeletionResult(
                AccountDeletionStatus.ACCOUNT_MISMATCH, uid = uid
            )
        }
        if (AccountDeletionPolicy.needsReauth(
                lastSignInMs = user.metadata?.lastSignInTimestamp,
                lastReauthenticatedMs = lastReauthenticatedAtMs
                    .takeIf { lastReauthenticatedUid == uid },
                nowMs = System.currentTimeMillis()
            )
        ) {
            return AccountDeletionResult(
                AccountDeletionStatus.REAUTH_REQUIRED, uid = uid
            )
        }
        // Step 2: cancel live requests; abort before deleting
        // anything if one cannot be cancelled.
        val requests =
            firestoreRepository.cancelLiveRequestsForAccountDeletion(uid)
        if (!requests.success) {
            return AccountDeletionResult(
                status = AccountDeletionStatus.REQUEST_CANCEL_FAILED,
                uid = uid,
                cancelledRequests = requests.cancelled,
                retainedRequests = requests.retained
            )
        }
        // Step 3: unlink locally (lastLinkedUid kept) so the
        // cloud-sync observer cannot resurrect the profile doc.
        try {
            repository.updateProfileAtomically {
                if (it.firebaseUid == uid) {
                    it.copy(
                        firebaseUid = "",
                        authMethod = AuthMethod.NONE.name,
                        authId = ""
                    )
                } else {
                    it
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Account deletion: local unlink failed", e)
            return AccountDeletionResult(
                status = AccountDeletionStatus.CLOUD_DELETE_FAILED,
                uid = uid,
                cancelledRequests = requests.cancelled,
                retainedRequests = requests.retained
            )
        }
        // Step 4: cloud profile docs.
        val cloud = firestoreRepository.deleteOwnProfileData(uid)
        if (!cloud.success) {
            restoreLocalLink(
                uid,
                profile.authMethod.takeIf { it != AuthMethod.NONE.name }
                    ?: methodFromProvider(user).name
            )
            return AccountDeletionResult(
                status = AccountDeletionStatus.CLOUD_DELETE_FAILED,
                uid = uid,
                cancelledRequests = requests.cancelled,
                retainedRequests = requests.retained,
                deletedBlockedDocs = cloud.deletedBlockedDocs,
                deletedPrivateDocs = cloud.deletedPrivateDocs,
                profileDeleted = cloud.profileDeleted
            )
        }
        _pendingAccountSwitch.value = null
        // Step 5: the Auth user itself.
        try {
            user.delete().awaitTask()
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseAuthRecentLoginRequiredException) {
            Log.w(TAG, "Account deletion needs a recent sign-in", e)
            return AccountDeletionResult(
                status = AccountDeletionStatus.REAUTH_REQUIRED,
                uid = uid,
                cancelledRequests = requests.cancelled,
                retainedRequests = requests.retained,
                deletedBlockedDocs = cloud.deletedBlockedDocs,
                deletedPrivateDocs = cloud.deletedPrivateDocs,
                profileDeleted = true
            )
        } catch (e: Exception) {
            Log.w(TAG, "Account deletion: Auth user delete failed", e)
            return AccountDeletionResult(
                status = AccountDeletionStatus.AUTH_DELETE_FAILED,
                uid = uid,
                cancelledRequests = requests.cancelled,
                retainedRequests = requests.retained,
                deletedBlockedDocs = cloud.deletedBlockedDocs,
                deletedPrivateDocs = cloud.deletedPrivateDocs,
                profileDeleted = true
            )
        }
        lastReauthenticatedUid = null
        lastReauthenticatedAtMs = 0L
        // Step 6: wipe this phone. The account is already gone,
        // so a wipe failure is its own status with a recovery
        // path, never reported as success. Residue cleanup runs
        // either way and is best-effort (see clearDeletionResidue).
        try { TrackingService.stopForAccountDeletion(AppContainer.appContext) } catch (_: Exception) {}
        val wiped = try {
            repository.clearAllLocalDataForNewAccount("", AuthMethod.NONE)
            firestoreRepository.clearLocalAccountPrefs(uid)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Account deletion: local wipe failed", e)
            false
        }
        clearDeletionResidue()
        return AccountDeletionResult(
            status = if (wiped) {
                AccountDeletionStatus.SUCCESS
            } else {
                AccountDeletionStatus.LOCAL_WIPE_FAILED
            },
            uid = uid,
            cancelledRequests = requests.cancelled,
            retainedRequests = requests.retained,
            deletedBlockedDocs = cloud.deletedBlockedDocs,
            deletedPrivateDocs = cloud.deletedPrivateDocs,
            profileDeleted = true,
            authUserDeleted = true,
            localDataWiped = wiped
        )
    }

    /**
     * FX recovery path: wipe local data only, after the account
     * is already deleted ([AccountDeletionStatus.LOCAL_WIPE_FAILED])
     * or for a local-only erase the UI explicitly offers. Same
     * typed-confirmation guard as [deleteAccount], and refused
     * while anyone is signed in — wiping under a live session
     * could erase a different account's data and the cloud-sync
     * observer could re-publish a blank profile under it.
     */
    suspend fun wipeLocalDataOnly(
        typedConfirmation: String
    ): AccountDeletionResult {
        if (!AccountDeletionPolicy.isConfirmed(typedConfirmation)) {
            return AccountDeletionResult(AccountDeletionStatus.NOT_CONFIRMED)
        }
        if (auth.currentUser != null) {
            return AccountDeletionResult(
                AccountDeletionStatus.ACCOUNT_MISMATCH,
                uid = auth.currentUser?.uid.orEmpty()
            )
        }
        try { TrackingService.stopForAccountDeletion(AppContainer.appContext) } catch (_: Exception) {}
        val wiped = try {
            repository.clearAllLocalDataForNewAccount("", AuthMethod.NONE)
            firestoreRepository.clearLocalAccountPrefs("")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Local-only wipe failed", e)
            false
        }
        // Same residue as a full deletion: settings, Health
        // Connect permissions and the device FCM token must not
        // survive a local erase either. Best-effort.
        clearDeletionResidue()
        return AccountDeletionResult(
            status = if (wiped) {
                AccountDeletionStatus.SUCCESS
            } else {
                AccountDeletionStatus.LOCAL_WIPE_FAILED
            },
            localDataWiped = wiped
        )
    }

    /**
     * Deletion residue (final-3): what the Room clear-all does
     * not reach. Every step is independent and best-effort — the
     * account deletion has already completed by the time this
     * runs, so nothing here may fail it or hang it (the two
     * network/provider calls are time-boxed). Failures are
     * logged, never swallowed silently into a success claim
     * about the residue itself: the UI success text only claims
     * the account and this phone's data were deleted.
     *
     * Cleared: SOS channel + persisted SOS hand-off queues
     * (contact names/URLs/message), auto-route opt-in, monthly
     * goal, bedtime/water reminders and their scheduled work,
     * theme (back to SYSTEM, in-memory state included),
     * step-notification toggle, permanent-counting opt-in (set
     * explicitly OFF — merely removing it would let the
     * existing-install preserve-migration turn it back on from
     * the kept prompt/baseline evidence), nearby-push opt-in/cells,
     * live-request link, last-backup stamp, one-time
     * offer/explainer/quick-setup flags, Health Connect
     * permissions (revoked), and the device FCM token (deleted;
     * a fresh token Firebase later issues is not linked to the
     * deleted account — no session exists to upload it under).
     * Kept deliberately: the UI language cache (the fresh
     * profile keeps the language), the permission-prompt
     * resolution record (the OS permission state it describes
     * is unchanged), the push topic cell5 retry record (the
     * auth-state listener's unsubscribe owns it; deleting it
     * early could orphan a topic subscription if deleteToken
     * fails), and the step-sensor baseline in "mashy_tracking"
     * (clearing it would corrupt step counting).
     */
    private suspend fun clearDeletionResidue() {
        val context = try {
            AppContainer.appContext
        } catch (e: Exception) {
            Log.w(TAG, "Deletion residue: no app context", e)
            return
        }
        try { TrackingService.stopForAccountDeletion(context) } catch (_: Exception) {}
        clearLocalSettingsPrefs(context)
        // Health Connect: revoke every permission Mashy holds.
        // Only when the provider is actually available; an
        // unavailable provider has nothing granted to revoke.
        try {
            if (HealthConnectClient.getSdkStatus(context) ==
                HealthConnectClient.SDK_AVAILABLE
            ) {
                val revoked = withTimeoutOrNull(RESIDUE_TIMEOUT_MS) {
                    HealthConnectClient.getOrCreate(context)
                        .permissionController
                        .revokeAllPermissions()
                    true
                }
                if (revoked == null) {
                    Log.w(TAG, "Deletion residue: Health Connect " +
                        "revoke timed out")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Deletion residue: Health Connect revoke failed", e)
        }
        // Device FCM token: delete it so pushes addressed to the
        // deleted account's token stop reaching this phone.
        try {
            val deleted = withTimeoutOrNull(RESIDUE_TIMEOUT_MS) {
                FirebaseMessaging.getInstance().deleteToken().awaitTask()
                true
            }
            if (deleted == null) {
                Log.w(TAG, "Deletion residue: FCM deleteToken timed out")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Deletion residue: FCM deleteToken failed", e)
        }
    }

    /**
     * Local settings/preferences half of [clearDeletionResidue].
     * Uses the owning objects' setters where they exist (so
     * in-memory state and scheduled work stay consistent) and
     * removes the remaining keys directly — the key names mirror
     * the private constants in SosHelper / Notifications /
     * BuddyScreen / LiveWalkScreen / TodayScreen, which expose
     * no clear API. Each file is independent best-effort.
     */
    private fun clearLocalSettingsPrefs(context: Context) {
        // Reminders off first, then re-sync the scheduler so the
        // periodic work is cancelled, not just muted.
        try {
            AppPrefs.setBedtimeReminderEnabled(context, false)
            AppPrefs.setWaterReminderEnabled(context, false)
            HealthReminderScheduler.sync(context)
        } catch (e: Exception) {
            Log.w(TAG, "Deletion residue: reminders clear failed", e)
        }
        try {
            AutoRoutePolicy.setEnabled(context, false)
        } catch (e: Exception) {
            Log.w(TAG, "Deletion residue: auto-route clear failed", e)
        }
        try {
            // Setter, not a key removal: AppPrefs.themeModeState
            // is live Compose state and must follow the pref.
            AppPrefs.setThemeMode(context, AppPrefs.ThemeMode.SYSTEM)
        } catch (e: Exception) {
            Log.w(TAG, "Deletion residue: theme clear failed", e)
        }
        try {
            // Nearby-push consent/cells (also unsubscribes the
            // topic; cell5 stays as its retry record).
            PushTopics.clearForAccountChange(context)
        } catch (e: Exception) {
            Log.w(TAG, "Deletion residue: push clear failed", e)
        }
        try {
            StepCountingOptIn.setOptedIn(context, false)
        } catch (e: Exception) {
            Log.w(TAG, "Deletion residue: counting opt-in clear failed", e)
        }
        try {
            context.getSharedPreferences("mashy_prefs", Context.MODE_PRIVATE)
                .edit()
                .remove("sos_channel")
                .remove("show_step_notification")
                .remove("live_cloud_request_id")
                .remove("live_cloud_request_started_at")
                .apply()
        } catch (e: Exception) {
            Log.w(TAG, "Deletion residue: mashy_prefs clear failed", e)
        }
        try {
            val home = context.getSharedPreferences(
                MonthlyGoal.PREFS_NAME, Context.MODE_PRIVATE
            )
            val editor = home.edit()
                .remove(MonthlyGoal.KEY)
                .remove("hc_offer_shown")
                .remove("quick_setup_dismissed")
                .remove("live_location_explainer_shown")
                .remove("live_sos_started_at")
                .remove("live_sos_sent")
                .remove("live_sos_confirmed_names")
            // Persisted SOS hand-off queues ("sos_sms_*" /
            // "sos_wa_*": contact names, URLs, message with the
            // location snapshot) — remove by prefix so a future
            // queue key cannot survive by being unlisted here.
            for (key in home.all.keys) {
                if (key.startsWith("sos_sms_") ||
                    key.startsWith("sos_wa_")
                ) {
                    editor.remove(key)
                }
            }
            editor.apply()
        } catch (e: Exception) {
            Log.w(TAG, "Deletion residue: mashy_home clear failed", e)
        }
        try {
            context.getSharedPreferences(
                "mashy_backup_ui", Context.MODE_PRIVATE
            ).edit().clear().apply()
        } catch (e: Exception) {
            Log.w(TAG, "Deletion residue: backup prefs clear failed", e)
        }
    }

    /** Undo the deletion unlink after a cloud-delete failure, so
     * the still-existing account keeps working (and its profile
     * re-upserts on the next sync). Only restores the exact link
     * this attempt removed. Best-effort. */
    private suspend fun restoreLocalLink(uid: String, authMethod: String) {
        try {
            repository.updateProfileAtomically {
                if (it.firebaseUid.isBlank() && it.lastLinkedUid == uid) {
                    it.copy(
                        firebaseUid = uid,
                        authMethod = authMethod
                            .takeIf { m -> m != AuthMethod.NONE.name }
                            ?: AuthMethod.NONE.name,
                        authId = uid
                    )
                } else {
                    it
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Account deletion: link restore failed", e)
        }
    }

    companion object {
        private const val TAG = "AuthRepository"

        /** Time-box for each best-effort residue call (Health
         * Connect revoke, FCM deleteToken) so a hung provider or
         * network cannot hang a completed deletion's result. */
        private const val RESIDUE_TIMEOUT_MS = 10_000L
    }
}
