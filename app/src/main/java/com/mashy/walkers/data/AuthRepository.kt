package com.mashy.walkers.data

import android.app.Activity
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.PhoneAuthCredential
import com.google.firebase.auth.PhoneAuthOptions
import com.google.firebase.auth.PhoneAuthProvider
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

    private val authStateListener = FirebaseAuth.AuthStateListener { firebaseAuth ->
        _currentUser.value = firebaseAuth.currentUser
    }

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
                    val linked = profile?.takeIf { it.firebaseUid.isNotBlank() }
                        ?: return@collect
                    try {
                        firestoreRepository.upsertMyProfile(linked)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Cloud profile sync failed (uid=${linked.firebaseUid})", e)
                    }
                }
        }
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
            linkProfile(user, AuthMethod.GOOGLE)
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
            linkProfile(user, AuthMethod.EMAIL)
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
            linkProfile(user, AuthMethod.EMAIL)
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
            linkProfile(user, AuthMethod.PHONE)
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
            linkProfile(user, AuthMethod.PHONE)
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
     * back to "", authMethod back to NONE, authId cleared too). Suspends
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
     * Link the local profile to [user]: store the UID + [method], then
     * upsert the Firestore profile doc. The legacy [ProfileEntity.authId]
     * column is set to the UID as well — Profile displays authId as the
     * account identifier, and it was always blank before Firebase, so
     * mirroring the UID there is what makes the signed-in line show an
     * id. A Firestore failure is logged and does NOT fail the sign-in
     * (see the class KDoc); a local-DB failure is logged the same way —
     * the Firebase session is the authority, and the link is
     * re-attempted on the next sign-in.
     */
    private suspend fun linkProfile(user: FirebaseUser, method: AuthMethod) {
        try {
            // The read-modify-write runs INSIDE updateProfileAtomically:
            // a pre-read snapshot upserted here could clobber a
            // concurrent profile edit (name/city Save racing sign-in).
            var updated: ProfileEntity? = null
            repository.updateProfileAtomically { profile ->
                profile.copy(firebaseUid = user.uid, authMethod = method.name, authId = user.uid)
                    .also { updated = it }
            }
            val linked = updated ?: return
            try {
                firestoreRepository.upsertMyProfile(linked)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Firestore profile upsert failed after sign-in (uid=${user.uid})", e)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Local profile link failed after sign-in (uid=${user.uid})", e)
        }
    }

    companion object {
        private const val TAG = "AuthRepository"
    }
}
