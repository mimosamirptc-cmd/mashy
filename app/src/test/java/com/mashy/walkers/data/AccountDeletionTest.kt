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
        assertEquals(
            AccountDeletionPolicy.ScopeDisposition.NONE_EXISTS,
            byPath.getValue("reports").disposition
        )
    }
}
