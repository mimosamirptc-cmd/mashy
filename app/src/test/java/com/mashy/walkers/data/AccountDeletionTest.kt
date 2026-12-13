package com.mashy.walkers.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * FX account deletion gates: nothing destructive may start
 * without the exact typed confirmation, a recent sign-in, and
 * local data that actually belongs to the account being deleted.
 */
class AccountDeletionTest {

    @Test
    fun `only the exact typed token confirms`() {
        assertTrue(AccountDeletionPolicy.isConfirmed("DELETE"))
        assertTrue(AccountDeletionPolicy.isConfirmed(" delete "))
        assertTrue(AccountDeletionPolicy.isConfirmed("احذف"))
        assertFalse(AccountDeletionPolicy.isConfirmed(""))
        assertFalse(AccountDeletionPolicy.isConfirmed("   "))
        assertFalse(AccountDeletionPolicy.isConfirmed("DEL"))
        assertFalse(AccountDeletionPolicy.isConfirmed("delete account"))
        assertFalse(AccountDeletionPolicy.isConfirmed("yes"))
        assertFalse(AccountDeletionPolicy.isConfirmed("احذف حسابي"))
    }

    @Test
    fun `stale sign-in needs reauth, fresh or unknown does not`() {
        val now = 1_000_000_000L
        val window = AccountDeletionPolicy.REAUTH_WINDOW_MS
        // Signed in long ago, never re-authenticated.
        assertTrue(
            AccountDeletionPolicy.needsReauth(now - window - 1, null, now)
        )
        // Just inside the window.
        assertFalse(
            AccountDeletionPolicy.needsReauth(now - window, null, now)
        )
        // Old sign-in but a fresh re-authentication in this process
        // (the retry-after-reauth path must not loop).
        assertFalse(
            AccountDeletionPolicy.needsReauth(now - window * 10, now - 1_000, now)
        )
        // No metadata: the delete call itself judges.
        assertFalse(AccountDeletionPolicy.needsReauth(null, null, now))
        assertFalse(AccountDeletionPolicy.needsReauth(0L, 0L, now))
        // Phone clock behind the server: future stamp is fresh.
        assertFalse(
            AccountDeletionPolicy.needsReauth(now + window, null, now)
        )
    }

    @Test
    fun `local data of another account is never wiped`() {
        val allowed = AccountDeletionPolicy.LocalDataDecision.WIPE_ALLOWED
        val blocked =
            AccountDeletionPolicy.LocalDataDecision.BLOCKED_OTHER_ACCOUNT
        // Linked to the account being deleted.
        assertEquals(
            allowed,
            AccountDeletionPolicy.localDataDecision("uid-a", "uid-a", "uid-a", true)
        )
        // Retry shape: unlinked by the first attempt, lastLinked kept.
        assertEquals(
            allowed,
            AccountDeletionPolicy.localDataDecision("", "uid-a", "uid-a", true)
        )
        // Never linked local data.
        assertEquals(
            allowed,
            AccountDeletionPolicy.localDataDecision("", "", "uid-a", true)
        )
        // No local data to protect.
        assertEquals(
            allowed,
            AccountDeletionPolicy.localDataDecision("", "uid-b", "uid-a", false)
        )
        // Account-switch pending: B signed in over A's data.
        assertEquals(
            blocked,
            AccountDeletionPolicy.localDataDecision("", "uid-a", "uid-b", true)
        )
        assertEquals(
            blocked,
            AccountDeletionPolicy.localDataDecision("uid-a", "uid-a", "uid-b", true)
        )
    }

    @Test
    fun `only live requests are cancelled, history is retained`() {
        val cancel = AccountDeletionPolicy.RequestDisposition.CANCEL
        val retain = AccountDeletionPolicy.RequestDisposition.RETAIN
        assertEquals(
            cancel,
            AccountDeletionPolicy.requestDisposition("OPEN", isCreator = true, isAccepter = false)
        )
        assertEquals(
            cancel,
            AccountDeletionPolicy.requestDisposition("ACCEPTED", isCreator = true, isAccepter = false)
        )
        assertEquals(
            cancel,
            AccountDeletionPolicy.requestDisposition("ACCEPTED", isCreator = false, isAccepter = true)
        )
        // Shapes the rules never create / already-finished history.
        assertEquals(
            retain,
            AccountDeletionPolicy.requestDisposition("OPEN", isCreator = false, isAccepter = true)
        )
        for (status in listOf("COMPLETED", "CANCELLED", "EXPIRED")) {
            assertEquals(
                retain,
                AccountDeletionPolicy.requestDisposition(status, isCreator = true, isAccepter = false)
            )
        }
        assertEquals(
            retain,
            AccountDeletionPolicy.requestDisposition("WHATEVER", isCreator = true, isAccepter = true)
        )
    }

    @Test
    fun `scope enumerates deleted and retained documents honestly`() {
        val scope = AccountDeletionPolicy.scopeFor("uid-a")
        val byPath = scope.associateBy { it.path }
        assertEquals(
            AccountDeletionPolicy.ScopeDisposition.DELETED,
            byPath.getValue("profiles/uid-a").disposition
        )
        assertEquals(
            AccountDeletionPolicy.ScopeDisposition.DELETED,
            byPath.getValue("profiles/uid-a/private/*").disposition
        )
        assertEquals(
            AccountDeletionPolicy.ScopeDisposition.DELETED,
            byPath.getValue("profiles/uid-a/blocked/*").disposition
        )
        // The retained set must stay explicit: requests, messages,
        // match doc and other users' block docs are NOT deleted.
        assertTrue(
            scope.any {
                it.path.contains("messages") &&
                    it.disposition ==
                    AccountDeletionPolicy.ScopeDisposition.RETAINED_RULES_FORBID_DELETE
            }
        )
        assertTrue(
            scope.any {
                it.path.contains("private/match") &&
                    it.disposition ==
                    AccountDeletionPolicy.ScopeDisposition.RETAINED_RULES_FORBID_DELETE
            }
        )
        assertTrue(
            scope.any {
                it.path == "profiles/{otherUid}/blocked/uid-a" &&
                    it.disposition ==
                    AccountDeletionPolicy.ScopeDisposition.RETAINED_OTHER_USERS_DOC
            }
        )
        // FIX-M51 7: reports exist (write-only collection) and
        // are retained — filed by or about the deleted account.
        assertEquals(
            AccountDeletionPolicy.ScopeDisposition
                .RETAINED_RULES_FORBID_DELETE,
            byPath.getValue(
                "reports (reporterUid=uid-a or reportedUid=uid-a)"
            ).disposition
        )
        // Local residue (settings, Health Connect, FCM token) is
        // in scope as wiped, never silently unlisted.
        assertTrue(
            scope.any {
                it.path.contains("Health Connect") &&
                    it.disposition ==
                    AccountDeletionPolicy.ScopeDisposition.LOCAL_WIPED
            }
        )
    }

    @Test
    fun `reauth offers only methods the account actually has`() {
        val email = AccountDeletionPolicy.ReauthMethod.EMAIL_PASSWORD
        val google = AccountDeletionPolicy.ReauthMethod.GOOGLE
        val phone = AccountDeletionPolicy.ReauthMethod.PHONE_SMS
        // Email/password account.
        assertEquals(
            listOf(email),
            AccountDeletionPolicy.reauthMethods(
                listOf("password"), hasEmail = true, hasPhone = false
            )
        )
        // Google account: it has an email address but NO
        // password — a password field would be a dead end.
        assertEquals(
            listOf(google),
            AccountDeletionPolicy.reauthMethods(
                listOf("google.com"), hasEmail = true, hasPhone = false
            )
        )
        // Phone account.
        assertEquals(
            listOf(phone),
            AccountDeletionPolicy.reauthMethods(
                listOf("phone"), hasEmail = false, hasPhone = true
            )
        )
        // Linked providers: every real method is offered.
        assertEquals(
            listOf(email, google, phone),
            AccountDeletionPolicy.reauthMethods(
                listOf("password", "google.com", "phone"),
                hasEmail = true,
                hasPhone = true
            )
        )
        // Provider without its identifier cannot be driven.
        assertEquals(
            emptyList<AccountDeletionPolicy.ReauthMethod>(),
            AccountDeletionPolicy.reauthMethods(
                listOf("password"), hasEmail = false, hasPhone = false
            )
        )
        assertEquals(
            emptyList<AccountDeletionPolicy.ReauthMethod>(),
            AccountDeletionPolicy.reauthMethods(
                listOf("phone"), hasEmail = false, hasPhone = false
            )
        )
    }

    @Test
    fun `reauth falls back to identifiers only when no provider is recognised`() {
        val email = AccountDeletionPolicy.ReauthMethod.EMAIL_PASSWORD
        val phone = AccountDeletionPolicy.ReauthMethod.PHONE_SMS
        // Empty/unknown providerData: offer what the account
        // carries rather than dead-ending deletion.
        assertEquals(
            listOf(email),
            AccountDeletionPolicy.reauthMethods(
                emptyList(), hasEmail = true, hasPhone = false
            )
        )
        assertEquals(
            listOf(phone),
            AccountDeletionPolicy.reauthMethods(
                listOf("firebase"), hasEmail = false, hasPhone = true
            )
        )
        // Nothing to offer: the dialog must say unavailable.
        assertEquals(
            emptyList<AccountDeletionPolicy.ReauthMethod>(),
            AccountDeletionPolicy.reauthMethods(
                emptyList(), hasEmail = false, hasPhone = false
            )
        )
    }
}
