package com.mashy.walkers.data

/**
 * FX account deletion: pure policy + result types (no Android, no
 * Firebase), so the safety gates are unit-testable on the JVM.
 * The destructive work itself lives in
 * [AuthRepository.deleteAccount] (orchestration) and
 * [FirestoreRepository] (cloud documents); this file decides
 * WHETHER a deletion may start and enumerates exactly what it
 * can and cannot erase under the current firestore.rules.
 *
 * Exact cloud scope for a uid (rules checked 2026-12-13):
 * DELETED (owner delete allowed by the rules):
 *  - profiles/{uid}                       (name/city/goal/avatar/stats)
 *  - profiles/{uid}/private/…             (the FCM token doc)
 *  - profiles/{uid}/blocked/…             (server block mirror)
 *  - profiles/{uid}/friends/…             (friends list)
 *  - profiles/{uid}/ratings/…             (ratings received;
 *    profile-owner delete is rules-allowed)
 *  - profiles/{otherUid}/ratings/{uid}_…  (ratings this account
 *    gave; rater delete is rules-allowed, enumerated by
 *    collection-group query on raterUid)
 *  - walkRequests/{id}/liveLocations/{uid} (own live-location doc,
 *    for every enumerated request; deleted before cancelling)
 *  - the Firebase Auth user itself        (after recent-login check)
 * CANCELLED, THEN RETAINED (client delete is `allow delete: if
 * false` for walkRequests, so the document cannot be erased by
 * the app; cancelling stops it being live/discoverable):
 *  - walkRequests where creatorUid == uid and status == OPEN
 *  - walkRequests where uid is a participant and status == ACCEPTED
 * RETAINED (no client delete in the rules — needs a rules change
 * or a server-side/admin cleanup, see [scopeFor]):
 *  - every walkRequests document itself (creator/accepter name,
 *    city, district, coarse geohash cell, times), including
 *    COMPLETED / CANCELLED / EXPIRED history
 *  - walkRequests/{id}/messages/… sent by uid (sender name + text);
 *    the other participant keeps reading them
 *  - walkRequests/{id}/private/match (accepter district + rounded
 *    distance) when uid accepted
 *  - profiles/{otherUid}/blocked/{uid} — a doc in ANOTHER user's
 *    owner-only subcollection; this account can neither read nor
 *    delete it. It carries only the uid (as doc id) + createdAt.
 *  - directChats/{pair} + messages (inbox metadata + direct
 *    messages; no client delete — other participant keeps them
 *    until the 29-day deleteAt, TTL permitting)
 *  - profiles/{otherUid}/friends/{uid} — another user's doc
 *  - reports where reporterUid == uid or reportedUid == uid
 *    (FIX-M51 7): the write-only `reports` collection allows
 *    create by the reporter and denies client read/update/delete,
 *    so a filed report cannot be erased by the app — it is
 *    retained for safety review even after the account is gone.
 * LOCAL (wiped on this phone only):
 *  - every Room table via the existing clear-all path (profile,
 *    steps, walks + GPS routes, health logs, trusted contacts,
 *    blocks, notifications, …), avatar files and the on-device
 *    auto-backup file. A backup the user exported/shared earlier
 *    is their file and is NOT touched; data on another phone is
 *    not touched either.
 *  - local settings/preferences (SOS channel + queued SOS
 *    hand-offs, auto-route opt-in, monthly goal, bedtime/water
 *    reminders + their scheduled work, theme, step-notification
 *    toggle, push opt-in/cells, stored FCM token copy, block
 *    outbox, live-request link, last-backup stamp, one-time
 *    offer/explainer flags) — see
 *    [AuthRepository.deleteAccount]. The UI language and the
 *    permission-prompt resolution record are kept: the language
 *    is not personal data (the fresh profile keeps it too) and
 *    the OS permission state they describe does not change when
 *    an account is deleted.
 *  - Health Connect permissions are revoked and the device FCM
 *    token is deleted, best-effort: a failure there (provider
 *    unreachable, offline) never turns a completed account
 *    deletion into a reported failure.
 */
object AccountDeletionPolicy {

    /** What the user must type, exactly, to arm a deletion. The UI
     * shows this token; the backend re-checks it so no caller can
     * delete by accident (a stray tap / default argument cannot
     * pass, because there is deliberately no default value). */
    const val CONFIRMATION_TOKEN = "DELETE"

    /** Arabic equivalent accepted from the Arabic UI. */
    const val CONFIRMATION_TOKEN_AR = "احذف"

    /**
     * True only for the exact typed token (surrounding whitespace
     * and Latin case are forgiven; anything else — blank, partial,
     * "delete account", a different word — is not a confirmation).
     */
    fun isConfirmed(typedConfirmation: String): Boolean {
        val typed = typedConfirmation.trim()
        return typed.equals(CONFIRMATION_TOKEN, ignoreCase = true) ||
            typed == CONFIRMATION_TOKEN_AR
    }

    /**
     * Firebase Auth refuses sensitive operations (including user
     * deletion) unless the user signed in recently — in practice
     * about five minutes. Checking BEFORE anything destructive
     * means a stale session is sent to re-authenticate first,
     * instead of discovering it after the cloud profile is gone.
     */
    const val REAUTH_WINDOW_MS = 5L * 60L * 1000L

    /**
     * True when neither the last sign-in nor an in-process
     * re-authentication is inside [REAUTH_WINDOW_MS]. A missing
     * timestamp does not block: the delete call itself is then the
     * judge and its recent-login error is handled by the caller.
     * A timestamp in the future (phone clock behind the server) is
     * treated as fresh rather than trapping the user in a
     * re-authenticate loop.
     */
    fun needsReauth(
        lastSignInMs: Long?,
        lastReauthenticatedMs: Long?,
        nowMs: Long
    ): Boolean {
        val freshest = listOfNotNull(lastSignInMs, lastReauthenticatedMs)
            .filter { it > 0L }
            .maxOrNull() ?: return false
        return nowMs - freshest > REAUTH_WINDOW_MS
    }

    /** One way the delete dialog can re-authenticate inline. */
    enum class ReauthMethod {
        EMAIL_PASSWORD,
        GOOGLE,
        PHONE_SMS
    }

    /**
     * Which inline re-auth methods the delete dialog may offer
     * for an account with these Firebase [providerIds]
     * ("password" / "google.com" / "phone") — FIX-M51 1. Only
     * methods the account actually has: a Google-only account
     * has an email address but no password, so offering a
     * password field would be a dead end. When no provider is
     * recognised at all (empty/unknown providerData), fall back
     * to whatever identifier the account carries — a wrong
     * credential simply fails re-authentication, while offering
     * nothing would dead-end deletion entirely. An empty result
     * means the dialog must say re-auth is unavailable here.
     */
    fun reauthMethods(
        providerIds: Collection<String>,
        hasEmail: Boolean,
        hasPhone: Boolean
    ): List<ReauthMethod> {
        val methods = mutableListOf<ReauthMethod>()
        if ("password" in providerIds && hasEmail) {
            methods += ReauthMethod.EMAIL_PASSWORD
        }
        if ("google.com" in providerIds) {
            methods += ReauthMethod.GOOGLE
        }
        if ("phone" in providerIds && hasPhone) {
            methods += ReauthMethod.PHONE_SMS
        }
        if (methods.isEmpty()) {
            val recognised = providerIds.any {
                it == "password" || it == "google.com" || it == "phone"
            }
            if (!recognised) {
                if (hasEmail) methods += ReauthMethod.EMAIL_PASSWORD
                if (hasPhone) methods += ReauthMethod.PHONE_SMS
            }
        }
        return methods
    }

    enum class LocalDataDecision {
        /** Local data belongs to (or was never linked away from)
         * the account being deleted: wiping it is in scope. */
        WIPE_ALLOWED,

        /** Local data was last linked to a DIFFERENT account (the
         * account-switch choice is pending or was never resolved):
         * deleting this account must not wipe that data. */
        BLOCKED_OTHER_ACCOUNT
    }

    /**
     * May deleting [currentUid] wipe the local data? Mirrors
     * [AccountSwitchPolicy]: data last linked to another account
     * is protected. Data never linked, linked to this account, or
     * no local data at all may be wiped. Note the retry shape:
     * after a first attempt unlinked the profile locally,
     * firebaseUid is blank but lastLinkedUid still equals the
     * account being deleted, so a retry stays allowed.
     */
    fun localDataDecision(
        profileFirebaseUid: String,
        lastLinkedUid: String,
        currentUid: String,
        hasLocalData: Boolean
    ): LocalDataDecision = when {
        !hasLocalData -> LocalDataDecision.WIPE_ALLOWED
        profileFirebaseUid == currentUid -> LocalDataDecision.WIPE_ALLOWED
        lastLinkedUid.isBlank() -> LocalDataDecision.WIPE_ALLOWED
        lastLinkedUid == currentUid -> LocalDataDecision.WIPE_ALLOWED
        else -> LocalDataDecision.BLOCKED_OTHER_ACCOUNT
    }

    enum class RequestDisposition {
        /** Live request: cancel it so nothing stays open/accepted
         * under a deleted account. */
        CANCEL,

        /** Already finished history: the rules forbid deleting
         * the document, so it is retained as-is. */
        RETAIN
    }

    /**
     * What deletion does with one walk request. Only the two
     * transitions the rules allow are used: OPEN -> CANCELLED by
     * the creator, ACCEPTED -> CANCELLED by either participant.
     * An OPEN request where uid is somehow the accepter (the
     * rules never create that shape) is retained, never guessed.
     */
    fun requestDisposition(
        status: String,
        isCreator: Boolean,
        isAccepter: Boolean
    ): RequestDisposition = when {
        status == RequestStatus.OPEN.name && isCreator ->
            RequestDisposition.CANCEL
        status == RequestStatus.ACCEPTED.name && (isCreator || isAccepter) ->
            RequestDisposition.CANCEL
        else -> RequestDisposition.RETAIN
    }

    enum class ScopeDisposition {
        DELETED,
        CANCELLED_THEN_RETAINED,
        RETAINED_RULES_FORBID_DELETE,
        RETAINED_OTHER_USERS_DOC,
        LOCAL_WIPED,
        NONE_EXISTS
    }

    data class ScopeItem(
        val path: String,
        val disposition: ScopeDisposition,
        val note: String
    )

    /** The exact deletion scope for [uid]; see the file KDoc. */
    fun scopeFor(uid: String): List<ScopeItem> = listOf(
        ScopeItem(
            "profiles/$uid",
            ScopeDisposition.DELETED,
            "Public profile: name, city, goal, avatar index, stats."
        ),
        ScopeItem(
            "profiles/$uid/private/*",
            ScopeDisposition.DELETED,
            "Owner-only docs, currently the FCM token."
        ),
        ScopeItem(
            "profiles/$uid/blocked/*",
            ScopeDisposition.DELETED,
            "Server block mirror (who this account blocked)."
        ),
        ScopeItem(
            "profiles/$uid/friends/*",
            ScopeDisposition.DELETED,
            "Friends list (account ids this account added)."
        ),
                ScopeItem(
            "leaderboard/$uid",
            ScopeDisposition.DELETED,
            "Opt-in ranking row (name/city/level/step totals)."
        ),
        ScopeItem(
            "profiles/$uid/ratings/*",
            ScopeDisposition.DELETED,
            "Ratings/comments received on this profile (public " +
                "stars, comment, rater name); owner delete is " +
                "rules-allowed, paged at the 50-read cap."
        ),
        ScopeItem(
            "profiles/{otherUid}/ratings/$uid" + "_*",
            ScopeDisposition.DELETED,
            "Ratings/comments this account gave on other " +
                "profiles; rater delete is rules-allowed, found " +
                "by collection-group query on raterUid."
        ),
        ScopeItem(
            "walkRequests/{id}/liveLocations/$uid",
            ScopeDisposition.DELETED,
            "Own consented live-location document for every " +
                "enumerated request; exact coordinates, deleted " +
                "before cancelling live requests."
        ),
        ScopeItem(
            "Firebase Auth user $uid",
            ScopeDisposition.DELETED,
            "Sign-in identity (Google/email/phone). Needs a recent sign-in."
        ),
        ScopeItem(
            "walkRequests (creatorUid=$uid, OPEN) and " +
                "walkRequests (participant, ACCEPTED)",
            ScopeDisposition.CANCELLED_THEN_RETAINED,
            "Cancelled so nothing stays live; the document itself " +
                "cannot be deleted by a client (rules: delete if false)."
        ),
        ScopeItem(
            "walkRequests (all other statuses / history)",
            ScopeDisposition.RETAINED_RULES_FORBID_DELETE,
            "Name, city, district, coarse cell and times remain; " +
                "deleteAt is only a field until a TTL policy is " +
                "enabled in the Firebase console."
        ),
        ScopeItem(
            "walkRequests/{id}/messages/* (senderUid=$uid)",
            ScopeDisposition.RETAINED_RULES_FORBID_DELETE,
            "No delete rule for messages; the other participant " +
                "keeps the chat until the message deleteAt (the " +
                "parent request's, sent by the client) — actual " +
                "removal needs a collection-group TTL policy on " +
                "messages.deleteAt, as parent TTL does not cascade."
        ),
        ScopeItem(
            "walkRequests/{id}/private/match (uid accepted)",
            ScopeDisposition.RETAINED_RULES_FORBID_DELETE,
            "Accepter district + rounded distance; update/delete " +
                "are denied by the rules."
        ),
        ScopeItem(
            "directChats/{pair} + directChats/{pair}/messages/*",
            ScopeDisposition.RETAINED_RULES_FORBID_DELETE,
            "Direct-chat inbox metadata (last message preview, " +
                "read state) and messages; no client delete, the " +
                "other participant keeps them until the 29-day " +
                "deleteAt (TTL permitting)."
        ),
        ScopeItem(
            "profiles/{otherUid}/friends/$uid",
            ScopeDisposition.RETAINED_OTHER_USERS_DOC,
            "Another user's friends list entry; only the uid."
        ),
        ScopeItem(
            "profiles/{otherUid}/blocked/$uid",
            ScopeDisposition.RETAINED_OTHER_USERS_DOC,
            "Another user's owner-only doc; only the uid and a " +
                "timestamp, not readable or deletable by this account."
        ),
        ScopeItem(
            "reports (reporterUid=$uid or reportedUid=$uid)",
            ScopeDisposition.RETAINED_RULES_FORBID_DELETE,
            "Write-only safety reports: rules allow create by the " +
                "reporter and deny client read/update/delete, so " +
                "reports filed by or about this account are " +
                "retained for safety review."
        ),
        ScopeItem(
            "Local Room database + avatar files + auto-backup file",
            ScopeDisposition.LOCAL_WIPED,
            "This phone only. Exported backups and other phones " +
                "are not touched."
        ),
        ScopeItem(
            "Local settings/preferences + Health Connect " +
                "permissions + device FCM token",
            ScopeDisposition.LOCAL_WIPED,
            "SOS channel/queues, auto-route, monthly goal, " +
                "reminders, theme and push state are cleared; " +
                "Health Connect permissions are revoked and the " +
                "FCM token deleted best-effort (a failure there " +
                "does not undo or fail the account deletion). " +
                "UI language and permission-prompt records stay."
        )
    )
}

/** Terminal state of one deletion attempt. Every non-SUCCESS
 * state says exactly how far it got via [AccountDeletionResult],
 * so the UI never claims more was deleted than really was. */
enum class AccountDeletionStatus {
    /** Auth user, cloud profile docs and local data all gone.
     * Retained request/message history is reported in the counts,
     * never hidden behind this word. */
    SUCCESS,

    /** Typed confirmation did not match; nothing was touched. */
    NOT_CONFIRMED,

    /** Nobody is signed in; nothing was touched. */
    NOT_SIGNED_IN,

    /** Local data belongs to a different account; nothing touched. */
    ACCOUNT_MISMATCH,

    /** Sign in again first. Either nothing was touched yet
     * (pre-check) or the cloud profile is already deleted and a
     * retry after re-authenticating finishes the job — the
     * result counts say which. */
    REAUTH_REQUIRED,

    /** A live request could not be cancelled; aborted before
     * deleting the profile so no live request is orphaned. */
    REQUEST_CANCEL_FAILED,

    /** Cloud profile docs could not be deleted; the Auth user
     * and local data are still intact and a retry is safe. */
    CLOUD_DELETE_FAILED,

    /** Firebase Auth refused/failed the user deletion after the
     * cloud docs were deleted; retry after re-authenticating. */
    AUTH_DELETE_FAILED,

    /** Account is deleted but the local wipe failed; the UI must
     * offer the local-only wipe / clearing app data. */
    LOCAL_WIPE_FAILED
}

/**
 * Outcome of [AuthRepository.deleteAccount]. Counts are what was
 * actually done in THIS attempt (a retry after a partial attempt
 * reports only its own work). [retainedRequests] is the number of
 * request documents known to remain because the rules forbid
 * client deletion — the UI/privacy text must not promise they
 * were erased.
 */
data class AccountDeletionResult(
    val status: AccountDeletionStatus,
    val uid: String = "",
    val cancelledRequests: Int = 0,
    val retainedRequests: Int = 0,
    val deletedBlockedDocs: Int = 0,
    val deletedPrivateDocs: Int = 0,
    val profileDeleted: Boolean = false,
    val authUserDeleted: Boolean = false,
    val localDataWiped: Boolean = false
) {
    val isSuccess: Boolean get() = status == AccountDeletionStatus.SUCCESS
}
