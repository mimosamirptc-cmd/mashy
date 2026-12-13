package com.mashy.walkers.data

/**
 * F4: blocking a partner must not leave an accepted walk live
 * with both actions disabled. Blocking cancels the walk when it
 * is still OPEN or ACCEPTED (Firestore rules already allow a
 * participant ACCEPTED/creator OPEN -> CANCELLED, status only);
 * COMPLETED/CANCELLED/EXPIRED walks are history and untouched.
 * The pinned card's cancel action likewise stays enabled in a
 * blocked chat for OPEN/ACCEPTED, while start-together does not.
 */
object BlockCancelPolicy {
    fun cancelOnBlock(status: String?): Boolean =
        status == RequestStatus.ACCEPTED.name ||
            status == RequestStatus.OPEN.name

    fun cancelActionEnabled(status: String?, blockedChat: Boolean): Boolean =
        cancelOnBlock(status)

    fun startActionEnabled(status: String?, blockedChat: Boolean): Boolean =
        status == RequestStatus.ACCEPTED.name && !blockedChat
}
