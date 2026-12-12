package com.mashy.walkers.ui

import com.mashy.walkers.service.HealthConnectManager
import com.mashy.walkers.service.SosChannel
import com.mashy.walkers.ui.screens.HcLinkStatus
import com.mashy.walkers.ui.screens.MashyPermission
import com.mashy.walkers.ui.screens.PermissionMoment
import com.mashy.walkers.ui.screens.backupConfirmMatches
import com.mashy.walkers.ui.screens.backupConfirmWord
import com.mashy.walkers.ui.screens.hcLinkStatus
import com.mashy.walkers.ui.screens.hcSleepSwitchEnabled
import com.mashy.walkers.ui.screens.permissionForMoment
import com.mashy.walkers.ui.screens.sosButtonEnabled
import com.mashy.walkers.ui.screens.sosSmsBannerVisible
import com.mashy.walkers.ui.screens.sosDrillPreview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R6 Part B pure policy: permission-in-time routing, Health
 * Connect status mapping (D11: no denied state), the backup
 * import confirm gate, the SOS drill preview (sends nothing)
 * and the empty-contacts SOS gate.
 */
class R6PolicyTest {

    @Test
    fun permissionRoutingAsksOnlyAtItsMoment() {
        assertEquals(
            MashyPermission.ACTIVITY,
            permissionForMoment(PermissionMoment.ONBOARDING_COUNTING)
        )
        assertEquals(
            MashyPermission.LOCATION,
            permissionForMoment(PermissionMoment.FIRST_LIVE_WALK)
        )
        assertEquals(
            MashyPermission.LOCATION,
            permissionForMoment(PermissionMoment.WALK_NOW)
        )
        assertEquals(
            MashyPermission.NOTIFICATIONS,
            permissionForMoment(PermissionMoment.REMINDER_ENABLED)
        )
        assertEquals(
            MashyPermission.NOTIFICATIONS,
            permissionForMoment(PermissionMoment.AFTER_FIRST_WALK)
        )
        assertEquals(
            MashyPermission.SMS,
            permissionForMoment(PermissionMoment.FIRST_TRUSTED_CONTACT)
        )
        assertEquals(
            MashyPermission.HEALTH_CONNECT,
            permissionForMoment(PermissionMoment.HEALTH_CONNECT_SCREEN)
        )
        // Any other moment never prompts.
        assertNull(permissionForMoment(PermissionMoment.OTHER))
    }

    @Test
    fun hcStatusMappingHasNoDeniedState() {
        val available = HealthConnectManager.ProviderState.AVAILABLE
        assertEquals(
            HcLinkStatus.CONNECTED,
            hcLinkStatus(available, healthConnected = true)
        )
        // Returning without granting is plain not-connected (D11).
        assertEquals(
            HcLinkStatus.NOT_CONNECTED,
            hcLinkStatus(available, healthConnected = false)
        )
        assertEquals(
            HcLinkStatus.NEEDS_UPDATE,
            hcLinkStatus(
                HealthConnectManager.ProviderState.UPDATE_REQUIRED,
                healthConnected = true
            )
        )
        assertEquals(
            HcLinkStatus.UNAVAILABLE,
            hcLinkStatus(
                HealthConnectManager.ProviderState.NOT_INSTALLED,
                healthConnected = true
            )
        )
        assertEquals(
            HcLinkStatus.UNAVAILABLE,
            hcLinkStatus(
                HealthConnectManager.ProviderState.UNSUPPORTED,
                healthConnected = false
            )
        )
        assertTrue(
            HcLinkStatus.entries.none {
                it.name.contains("DENIED") || it.name.contains("REFUSED")
            }
        )
    }

    @Test
    fun backupConfirmGateNeedsTheExactWord() {
        assertEquals("استبدال", backupConfirmWord(arabic = true))
        assertEquals("REPLACE", backupConfirmWord(arabic = false))
        assertTrue(backupConfirmMatches("استبدال", arabic = true))
        assertTrue(backupConfirmMatches("  استبدال  ", arabic = true))
        assertFalse(backupConfirmMatches("استبدا", arabic = true))
        assertFalse(backupConfirmMatches("REPLACE", arabic = true))
        assertFalse(backupConfirmMatches("", arabic = true))
        assertTrue(backupConfirmMatches("REPLACE", arabic = false))
        assertTrue(backupConfirmMatches("replace", arabic = false))
        assertTrue(backupConfirmMatches(" Replace ", arabic = false))
        assertFalse(backupConfirmMatches("REPLAC", arabic = false))
        assertFalse(backupConfirmMatches("استبدال", arabic = false))
        assertFalse(backupConfirmMatches("", arabic = false))
    }

    @Test
    fun sosDrillPreviewSendsNothingAndListsWhoAndChannel() {
        // The preview is a pure value with no send callback: the
        // drill path built from it cannot reach the send path.
        val preview = sosDrillPreview(
            names = listOf("سارة", "أحمد"),
            channel = SosChannel.SMS,
            messagePreview = "أنا محتاج مساعدة"
        )
        assertTrue(preview.hasContacts)
        assertEquals(listOf("سارة", "أحمد"), preview.names)
        assertEquals(SosChannel.SMS, preview.channel)
        assertEquals("أنا محتاج مساعدة", preview.messagePreview)

        val empty = sosDrillPreview(
            names = emptyList(),
            channel = null,
            messagePreview = "must not be previewed"
        )
        assertFalse(empty.hasContacts)
        assertEquals("", empty.messagePreview)
        assertNull(empty.channel)
    }

    @Test
    fun emptyContactsDisableLiveSos() {
        assertFalse(sosButtonEnabled(0))
        assertTrue(sosButtonEnabled(1))
        assertTrue(sosButtonEnabled(3))
    }

    @Test
    fun hcSleepSwitchDisabledWhenMissingOrNeedsUpdate() {
        assertTrue(hcSleepSwitchEnabled(HcLinkStatus.CONNECTED))
        assertTrue(hcSleepSwitchEnabled(HcLinkStatus.NOT_CONNECTED))
        assertFalse(hcSleepSwitchEnabled(HcLinkStatus.NEEDS_UPDATE))
        assertFalse(hcSleepSwitchEnabled(HcLinkStatus.UNAVAILABLE))
    }

    @Test
    fun sosSmsBannerOnlyForSmsChannelWithoutPermission() {
        assertTrue(sosSmsBannerVisible(SosChannel.SMS, smsGranted = false))
        assertFalse(sosSmsBannerVisible(SosChannel.SMS, smsGranted = true))
        assertFalse(
            sosSmsBannerVisible(SosChannel.WHATSAPP, smsGranted = false)
        )
        assertFalse(sosSmsBannerVisible(null, smsGranted = false))
    }
}
