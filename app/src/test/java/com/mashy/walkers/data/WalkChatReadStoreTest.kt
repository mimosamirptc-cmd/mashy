package com.mashy.walkers.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WalkChatReadStoreTest {

    @Test
    fun partnerMessageAfterLastReadIsUnread() {
        assertTrue(
            WalkChatReadStore.isUnread("me", "other", 200L, 100L)
        )
        assertTrue(
            WalkChatReadStore.isUnread("me", "other", 200L, 0L)
        )
    }

    @Test
    fun ownOrReadMessageIsNotUnread() {
        assertFalse(
            WalkChatReadStore.isUnread("me", "me", 200L, 0L)
        )
        assertFalse(
            WalkChatReadStore.isUnread("me", "other", 100L, 100L)
        )
        assertFalse(
            WalkChatReadStore.isUnread("me", null, 200L, 0L)
        )
        assertFalse(
            WalkChatReadStore.isUnread("me", "other", null, 0L)
        )
    }
}
