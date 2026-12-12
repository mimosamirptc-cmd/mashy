package com.mashy.walkers.ui.screens

import com.mashy.walkers.service.HealthConnectManager
import com.mashy.walkers.service.SosChannel

/**
 * R6 Part B pure UI policy: permission-in-time routing, the
 * Health Connect status mapping (D11: there is deliberately no
 * denied state), the backup import confirm gate, the SOS drill
 * preview shape and the empty-contacts SOS gate. No Android, no
 * data logic — unit-tested in R6PolicyTest.
 */

/** The five permissions Mashy ever explains and asks for. */
enum class MashyPermission {
    ACTIVITY, LOCATION, NOTIFICATIONS, SMS, HEALTH_CONNECT
}

/** The moments a permission may be asked at (design section 18). */
enum class PermissionMoment {
    ONBOARDING_COUNTING,
    FIRST_LIVE_WALK,
    WALK_NOW,
    REMINDER_ENABLED,
    AFTER_FIRST_WALK,
    FIRST_TRUSTED_CONTACT,
    HEALTH_CONNECT_SCREEN,
    /** Any other moment: never prompt from here. */
    OTHER
}

/**
 * Which permission a moment may prompt for, after its one-line
 * explainer sheet — or null when the moment must not prompt at
 * all. Denied permissions are never re-prompted from these
 * moments in a loop: the denied sheet (reason + Open settings)
 * is the only follow-up, driven by the caller's granted check.
 */
fun permissionForMoment(moment: PermissionMoment): MashyPermission? =
    when (moment) {
        PermissionMoment.ONBOARDING_COUNTING -> MashyPermission.ACTIVITY
        PermissionMoment.FIRST_LIVE_WALK,
        PermissionMoment.WALK_NOW -> MashyPermission.LOCATION
        PermissionMoment.REMINDER_ENABLED,
        PermissionMoment.AFTER_FIRST_WALK -> MashyPermission.NOTIFICATIONS
        PermissionMoment.FIRST_TRUSTED_CONTACT -> MashyPermission.SMS
        PermissionMoment.HEALTH_CONNECT_SCREEN ->
            MashyPermission.HEALTH_CONNECT
        PermissionMoment.OTHER -> null
    }

/** Health Connect link status for its screen (design section 15). */
enum class HcLinkStatus {
    CONNECTED, NOT_CONNECTED, NEEDS_UPDATE, UNAVAILABLE
}

/**
 * Provider state + stored link -> display status. D11: a user
 * who returns from Health Connect / Samsung Health without
 * granting maps to NOT_CONNECTED, exactly like a user who never
 * tried — there is no denied state anywhere in this mapping.
 * A provider that is missing or unsupported wins over a stale
 * stored link, so the screen never claims a live link to a
 * provider that is not there.
 */
fun hcLinkStatus(
    provider: HealthConnectManager.ProviderState,
    healthConnected: Boolean
): HcLinkStatus = when (provider) {
    HealthConnectManager.ProviderState.UPDATE_REQUIRED ->
        HcLinkStatus.NEEDS_UPDATE
    HealthConnectManager.ProviderState.NOT_INSTALLED,
    HealthConnectManager.ProviderState.UNSUPPORTED ->
        HcLinkStatus.UNAVAILABLE
    HealthConnectManager.ProviderState.AVAILABLE ->
        if (healthConnected) HcLinkStatus.CONNECTED
        else HcLinkStatus.NOT_CONNECTED
}

/**
 * R6.1: the sleep switch can only be used when Health Connect
 * is present and current. Missing / needs-update disables it
 * (with a reason line in the card) instead of offering a tap
 * that can only fail. Not-connected stays enabled: tapping it
 * is how the user connects.
 */
fun hcSleepSwitchEnabled(status: HcLinkStatus): Boolean =
    status == HcLinkStatus.CONNECTED ||
        status == HcLinkStatus.NOT_CONNECTED

/**
 * R6.1: the live SOS card's SMS banner shows only when the
 * chosen channel is SMS and SEND_SMS is missing. WhatsApp and
 * unset channels never show it, and it never appears inside
 * the long-press flow — the card banner is its only home.
 */
fun sosSmsBannerVisible(
    channel: SosChannel?,
    smsGranted: Boolean
): Boolean = channel == SosChannel.SMS && !smsGranted

/** The exact word the import confirm asks the user to type. */
fun backupConfirmWord(arabic: Boolean): String =
    if (arabic) "استبدال" else "REPLACE"

/**
 * Import confirm gate: the typed text must be the confirm word
 * for the current language (surrounding spaces ignored; the
 * Latin word is case-insensitive, the Arabic word is exact).
 * Anything else keeps Import disabled — there is no bypass.
 */
fun backupConfirmMatches(input: String, arabic: Boolean): Boolean {
    val typed = input.trim()
    return if (arabic) {
        typed == backupConfirmWord(arabic = true)
    } else {
        typed.equals(backupConfirmWord(arabic = false), ignoreCase = true)
    }
}

/** Real counts read from a parsed backup file, for the summary. */
data class ImportSummaryCounts(
    val walks: Int,
    val stepDays: Int,
    val weights: Int,
    val contacts: Int
)

/**
 * SOS drill preview: who would be alerted, on which channel,
 * and the exact message. Building or showing this sends and
 * opens nothing — it carries no send callback by construction,
 * so the drill path cannot reach the SOS send path.
 */
data class SosDrillPreview(
    val names: List<String>,
    val channel: SosChannel?,
    val messagePreview: String
) {
    val hasContacts: Boolean get() = names.isNotEmpty()
}

fun sosDrillPreview(
    names: List<String>,
    channel: SosChannel?,
    messagePreview: String
): SosDrillPreview = SosDrillPreview(
    names = names,
    channel = channel,
    // No contacts means no message is previewed as if someone
    // would receive it.
    messagePreview = if (names.isEmpty()) "" else messagePreview
)

/**
 * Live-walk SOS gate (design section 16): with no trusted
 * contacts the SOS button is disabled and says to add one —
 * it never opens a send flow with nobody to alert.
 */
fun sosButtonEnabled(contactsCount: Int): Boolean = contactsCount > 0
