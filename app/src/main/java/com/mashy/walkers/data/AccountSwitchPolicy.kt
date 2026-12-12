package com.mashy.walkers.data

/**
 * B1 / QA #12: account-switching gate — pure Kotlin, no Android or
 * Firebase dependencies, so the no-upsert-without-choice rule is
 * unit-testable on the JVM.
 *
 * The bug: A signs out (local data stays), B signs in on the same
 * phone, and the app linked A's local profile to B's UID and
 * upserted A's name/city into B's public cloud profile.
 *
 * The rule: the local data remembers the last account it was linked
 * to ([ProfileEntity.lastLinkedUid], kept across sign-out). When a
 * DIFFERENT account signs in while local data exists, nothing is
 * linked and nothing is upserted until the user explicitly chooses:
 * (a) export a backup, then clear and start fresh for the new
 * account, or (b) keep the local data for the new account. No
 * choice = no upsert, no deletion.
 */
object AccountSwitchPolicy {

    enum class Decision {
        /** Safe to link the local profile to the new UID and upsert. */
        LINK,

        /** Different account + existing local data: ask first. */
        NEEDS_CHOICE
    }

    /**
     * Decide what a sign-in as [newUid] may do with the local data.
     * Linking without asking is safe only when the data was never
     * linked, was last linked to this same account, or there is no
     * local data to protect.
     */
    fun decide(lastLinkedUid: String, newUid: String, hasLocalData: Boolean): Decision =
        if (lastLinkedUid.isBlank() || lastLinkedUid == newUid || !hasLocalData) {
            Decision.LINK
        } else {
            Decision.NEEDS_CHOICE
        }

    /**
     * May the local profile be upserted to the cloud right now? Only
     * when it is linked to the account that is actually signed in.
     * This gates the cloud-sync observer as well as sign-in linking:
     * while an account switch awaits the user's choice, the profile
     * is either unlinked or still carries the previous UID, and in
     * both cases the previous account's name must never be written
     * under the new account's UID. After choice (b) the profile is
     * re-linked to the new UID, so this opens; after choice (a) the
     * cleared fresh profile is linked to the new UID, so this opens
     * for the fresh (blank) profile only.
     */
    fun canUpsert(profileFirebaseUid: String, currentUid: String?): Boolean =
        profileFirebaseUid.isNotBlank() && profileFirebaseUid == currentUid

    /**
     * B1.1 / B1-1: may Buddy / Chat / Walk Now use the cloud right
     * now? Same rule as [canUpsert]: only when the local profile is
     * linked to the account actually signed in. While an account
     * switch awaits the user's choice the profile is unlinked
     * (firebaseUid blank) but Firebase is signed in as the new
     * account — without this gate, Buddy requests and chat messages
     * were written under the new UID carrying the previous
     * account's local name, the exact silent publish B1 exists to
     * prevent. Signed out (currentUid null) is also closed.
     */
    fun canUseCloud(profileFirebaseUid: String, currentUid: String?): Boolean =
        canUpsert(profileFirebaseUid, currentUid)
}
