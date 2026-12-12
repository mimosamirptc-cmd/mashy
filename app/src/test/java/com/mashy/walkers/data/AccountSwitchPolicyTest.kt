package com.mashy.walkers.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B1 / QA #12 regression tests: switching accounts on one phone
 * must never publish the previous account's local profile under the
 * new account's UID without the user's explicit choice.
 */
class AccountSwitchPolicyTest {

    @Test
    fun `different account with local data needs a choice`() {
        assertEquals(
            AccountSwitchPolicy.Decision.NEEDS_CHOICE,
            AccountSwitchPolicy.decide(
                lastLinkedUid = "uid-a", newUid = "uid-b", hasLocalData = true
            )
        )
    }

    @Test
    fun `same account, never linked, or no local data links directly`() {
        assertEquals(
            AccountSwitchPolicy.Decision.LINK,
            AccountSwitchPolicy.decide("uid-a", "uid-a", hasLocalData = true)
        )
        assertEquals(
            AccountSwitchPolicy.Decision.LINK,
            AccountSwitchPolicy.decide("", "uid-b", hasLocalData = true)
        )
        assertEquals(
            AccountSwitchPolicy.Decision.LINK,
            AccountSwitchPolicy.decide("uid-a", "uid-b", hasLocalData = false)
        )
    }

    @Test
    fun `old name is never upserted under new uid without choice`() {
        // A's local profile, still carrying A's name, after B signed
        // in and before any choice: the profile is unlinked (or still
        // carries A's UID) while the session is B's.
        val upserts = mutableListOf<Pair<String, String>>() // uid to name
        fun attemptUpsert(profileFirebaseUid: String, currentUid: String?, name: String) {
            if (AccountSwitchPolicy.canUpsert(profileFirebaseUid, currentUid)) {
                upserts += profileFirebaseUid to name
            }
        }

        // Sign-in as B, no choice yet: linkProfile does not link, and
        // the cloud-sync observer must not upsert either.
        assertEquals(
            AccountSwitchPolicy.Decision.NEEDS_CHOICE,
            AccountSwitchPolicy.decide("uid-a", "uid-b", hasLocalData = true)
        )
        attemptUpsert(profileFirebaseUid = "", currentUid = "uid-b", name = "Account A Name")
        attemptUpsert(profileFirebaseUid = "uid-a", currentUid = "uid-b", name = "Account A Name")
        attemptUpsert(profileFirebaseUid = "uid-a", currentUid = null, name = "Account A Name")
        assertTrue(
            "nothing may be upserted before the user chooses, got $upserts",
            upserts.isEmpty()
        )

        // Choice (b) keep data: profile re-links to B, then upserting
        // under B is the user's explicit decision and allowed.
        attemptUpsert(profileFirebaseUid = "uid-b", currentUid = "uid-b", name = "Account A Name")
        assertEquals(listOf("uid-b" to "Account A Name"), upserts)
    }

    @Test
    fun `buddy and chat are closed while switch awaits choice`() {
        // B1.1 / B1-1: B signed in over A's local data, no choice
        // yet — the profile is unlinked (blank firebaseUid) while
        // Firebase is signed in as B. Buddy/Chat must stay closed,
        // or requests/messages publish under B's UID with A's name.
        assertFalse(AccountSwitchPolicy.canUseCloud("", "uid-b"))
        // Profile still carrying A's UID with B signed in: closed.
        assertFalse(AccountSwitchPolicy.canUseCloud("uid-a", "uid-b"))
        // Signed out ("Not now" signs B out): closed.
        assertFalse(AccountSwitchPolicy.canUseCloud("", null))
        assertFalse(AccountSwitchPolicy.canUseCloud("uid-a", null))
        // Linked to the signed-in account: open.
        assertTrue(AccountSwitchPolicy.canUseCloud("uid-b", "uid-b"))
        assertTrue(AccountSwitchPolicy.canUseCloud("uid-a", "uid-a"))
    }
}
