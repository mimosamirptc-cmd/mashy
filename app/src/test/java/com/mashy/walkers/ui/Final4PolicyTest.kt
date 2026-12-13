package com.mashy.walkers.ui

import com.mashy.walkers.service.Notifications
import com.mashy.walkers.service.TrackingService
import com.mashy.walkers.ui.screens.ChatContentState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Final4PolicyTest {
    @Test
    fun deletionClearsWalkAndStillWalkingNotifications() {
        assertEquals(
            listOf(
                Notifications.NOTIF_WALK_ID,
                Notifications.NOTIF_STILL_WALKING_ID
            ),
            Notifications.accountDeletionNotificationIds
        )
        assertEquals("ACCOUNT_DELETED", TrackingService.ACTION_ACCOUNT_DELETED)
    }

    @Test
    fun membersButtonIsGroupOnly() {
        assertFalse(ChatContentState().showMembersButton)
        assertTrue(ChatContentState(showMembersButton = true).showMembersButton)
    }
}
