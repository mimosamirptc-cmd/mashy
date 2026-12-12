package com.mashy.walkers.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.mashy.walkers.R
import com.mashy.walkers.service.SosChannel
import com.mashy.walkers.ui.design.AppBottomSheet
import com.mashy.walkers.ui.design.BannerTone
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.InlineBanner
import com.mashy.walkers.ui.design.LabelChip
import com.mashy.walkers.ui.design.ListRow
import com.mashy.walkers.ui.design.PrimaryButton
import com.mashy.walkers.ui.design.SecondaryButton
import com.mashy.walkers.ui.design.TextButton
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashySpacing

/**
 * R6 Part B stateless contents: splash, the permission-in-time
 * explainer sheet, Settings → Permissions, the Health Connect
 * status card, SOS trusted contacts, Backup and the import
 * confirm. Wrappers own every read, launcher and write; these
 * render state and report taps. Labels are FitText one line
 * (D12); sentences wrap; no ellipsis in this file.
 */

// ---- Splash ---------------------------------------------------------------

/** Logo splash shown while the start destination is decided once. */
@Composable
fun SplashContent(isSample: Boolean = false) {
    val colors = LocalMashyColors.current
    Box(
        modifier = Modifier.fillMaxSize().background(colors.background),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // R6.1: transparent stride foreground only — the
            // launcher PNG bakes in a black square, so it must
            // never sit on the splash background.
            Icon(
                painter = painterResource(R.drawable.ic_notification),
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(128.dp)
            )
            Spacer(Modifier.height(MashySpacing.l))
            FitText(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontWeight = FontWeight.Bold
                ),
                color = colors.onSurface,
                modifier = Modifier.padding(horizontal = MashySpacing.xl)
            )
            Spacer(Modifier.height(MashySpacing.s))
            FitText(
                text = stringResource(R.string.r6_splash_loading),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
            if (isSample) {
                Spacer(Modifier.height(MashySpacing.m))
                LabelChip(stringResource(R.string.design_catalog_example))
            }
        }
    }
}

// ---- Permission explainer ---------------------------------------------------

private fun permissionTitleRes(permission: MashyPermission): Int =
    when (permission) {
        MashyPermission.ACTIVITY -> R.string.r6_perm_activity
        MashyPermission.LOCATION -> R.string.r6_perm_location
        MashyPermission.NOTIFICATIONS -> R.string.r6_perm_notifications
        MashyPermission.SMS -> R.string.r6_perm_sms
        MashyPermission.HEALTH_CONNECT -> R.string.r6_perm_health_connect
    }

private fun permissionExplainRes(permission: MashyPermission): Int =
    when (permission) {
        MashyPermission.ACTIVITY -> R.string.r6_perm_explain_activity
        MashyPermission.LOCATION -> R.string.r6_perm_explain_location
        MashyPermission.NOTIFICATIONS -> R.string.r6_perm_explain_notifications
        MashyPermission.SMS -> R.string.r6_perm_explain_sms
        MashyPermission.HEALTH_CONNECT ->
            R.string.r6_perm_explain_health_connect
    }

/**
 * Denied reason per permission. Health Connect has no denied
 * reason by design (D11): its branch falls back to the plain
 * explainer and callers must never show a denied sheet for it.
 */
private fun permissionDeniedRes(permission: MashyPermission): Int =
    when (permission) {
        MashyPermission.ACTIVITY -> R.string.r6_perm_denied_activity
        MashyPermission.LOCATION -> R.string.r6_perm_denied_location
        MashyPermission.NOTIFICATIONS -> R.string.r6_perm_denied_notifications
        MashyPermission.SMS -> R.string.r6_perm_denied_sms
        MashyPermission.HEALTH_CONNECT ->
            R.string.r6_perm_explain_health_connect
    }

private fun permissionIcon(permission: MashyPermission): ImageVector =
    when (permission) {
        MashyPermission.ACTIVITY -> Icons.Outlined.DirectionsWalk
        MashyPermission.LOCATION -> Icons.Outlined.Place
        MashyPermission.NOTIFICATIONS -> Icons.Outlined.Notifications
        MashyPermission.SMS -> Icons.Outlined.ChatBubbleOutline
        MashyPermission.HEALTH_CONNECT -> Icons.Outlined.HealthAndSafety
    }

/**
 * One-line explainer shown before the system prompt for
 * [permission]. When [denied], the sheet instead states the
 * reason the feature is off and offers Open settings — it
 * never re-launches the system prompt in a loop.
 */
@Composable
fun PermissionExplainerContent(
    permission: MashyPermission,
    denied: Boolean = false,
    isSample: Boolean = false,
    onAllow: () -> Unit = {},
    onLater: () -> Unit = {},
    onOpenSettings: () -> Unit = {}
) {
    val colors = LocalMashyColors.current
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = permissionIcon(permission),
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(28.dp)
            )
            Spacer(Modifier.size(MashySpacing.m))
            FitText(
                text = stringResource(permissionTitleRes(permission)),
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontWeight = FontWeight.Bold
                ),
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (isSample) {
                LabelChip(stringResource(R.string.design_catalog_example))
            }
        }
        Spacer(Modifier.height(MashySpacing.s))
        Text(
            text = stringResource(
                if (denied) permissionDeniedRes(permission)
                else permissionExplainRes(permission)
            ),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(MashySpacing.xl))
        if (denied) {
            PrimaryButton(
                text = stringResource(R.string.r6_perm_open_settings),
                onClick = onOpenSettings
            )
            Spacer(Modifier.height(MashySpacing.s))
            SecondaryButton(
                text = stringResource(R.string.common_cancel),
                onClick = onLater
            )
        } else {
            PrimaryButton(
                text = stringResource(R.string.r6_perm_allow),
                onClick = onAllow
            )
            Spacer(Modifier.height(MashySpacing.s))
            SecondaryButton(
                text = stringResource(R.string.later),
                onClick = onLater
            )
        }
    }
}

/** [PermissionExplainerContent] in the shared bottom sheet. */
@Composable
fun PermissionExplainerSheet(
    permission: MashyPermission,
    denied: Boolean = false,
    onAllow: () -> Unit,
    onLater: () -> Unit,
    onOpenSettings: () -> Unit = {}
) {
    AppBottomSheet(onDismiss = onLater) {
        PermissionExplainerContent(
            permission = permission,
            denied = denied,
            onAllow = onAllow,
            onLater = onLater,
            onOpenSettings = onOpenSettings
        )
    }
}

// ---- Settings → Permissions -------------------------------------------------

data class PermissionsState(
    val activityGranted: Boolean = false,
    val locationGranted: Boolean = false,
    val notificationsGranted: Boolean = false,
    val smsGranted: Boolean = false,
    /** Health Connect link: connected / not connected only (D11). */
    val healthConnected: Boolean = false,
    val isSample: Boolean = false
)

data class PermissionsCallbacks(
    val onRowTap: (MashyPermission) -> Unit = {},
    val onOpenSettings: () -> Unit = {}
)

/**
 * Real status of every permission Mashy uses, with one Open
 * settings action. Tapping a not-allowed row opens the denied
 * sheet (reason + settings); the Health Connect row reports
 * connected / not connected and never a denied state.
 */
@Composable
fun PermissionsContent(
    state: PermissionsState,
    callbacks: PermissionsCallbacks = PermissionsCallbacks()
) {
    val colors = LocalMashyColors.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(MashySpacing.l)
    ) {
        if (state.isSample) {
            LabelChip(stringResource(R.string.design_catalog_example))
        }
        Text(
            text = stringResource(R.string.r6_permissions_sub),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant
        )
        DesignCard {
            PermissionStatusRow(
                permission = MashyPermission.ACTIVITY,
                granted = state.activityGranted,
                onTap = callbacks.onRowTap
            )
            PermissionStatusRow(
                permission = MashyPermission.LOCATION,
                granted = state.locationGranted,
                onTap = callbacks.onRowTap
            )
            PermissionStatusRow(
                permission = MashyPermission.NOTIFICATIONS,
                granted = state.notificationsGranted,
                onTap = callbacks.onRowTap
            )
            PermissionStatusRow(
                permission = MashyPermission.SMS,
                granted = state.smsGranted,
                onTap = callbacks.onRowTap
            )
            ListRow(
                title = stringResource(R.string.r6_perm_health_connect),
                subtitle = stringResource(
                    if (state.healthConnected) {
                        R.string.r6_hc_status_connected
                    } else {
                        R.string.r6_hc_status_not_connected
                    }
                ),
                icon = Icons.Outlined.HealthAndSafety,
                onClick = {
                    callbacks.onRowTap(MashyPermission.HEALTH_CONNECT)
                }
            )
        }
        PrimaryButton(
            text = stringResource(R.string.r6_perm_open_settings),
            onClick = callbacks.onOpenSettings
        )
    }
}

@Composable
private fun PermissionStatusRow(
    permission: MashyPermission,
    granted: Boolean,
    onTap: (MashyPermission) -> Unit
) {
    ListRow(
        title = stringResource(permissionTitleRes(permission)),
        subtitle = stringResource(
            if (granted) R.string.r6_perm_granted
            else R.string.r6_perm_not_granted
        ),
        icon = permissionIcon(permission),
        onClick = { onTap(permission) }
    )
}

internal fun permissionsSampleState(): PermissionsState = PermissionsState(
    activityGranted = true,
    locationGranted = false,
    notificationsGranted = true,
    smsGranted = false,
    healthConnected = true,
    isSample = true
)

/** Detail-screen top bar: back, title, sample chip (R6.1). */
@Composable
private fun DetailTopBar(
    titleRes: Int,
    isSample: Boolean,
    onBack: () -> Unit
) {
    val colors = LocalMashyColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(R.string.back),
                tint = colors.onSurface
            )
        }
        FitText(
            text = stringResource(titleRes),
            style = MaterialTheme.typography.headlineMedium.copy(
                fontWeight = FontWeight.Bold
            ),
            color = colors.onSurface,
            modifier = Modifier.weight(1f)
        )
        if (isSample) {
            LabelChip(stringResource(R.string.design_catalog_example))
        }
    }
}

/**
 * Full-screen Permissions (R6.1 screenshots): top bar, the
 * real [PermissionsContent] card and its Open settings action,
 * on the Surface background the caller provides.
 */
@Composable
fun PermissionsScreenContent(
    state: PermissionsState,
    callbacks: PermissionsCallbacks = PermissionsCallbacks(),
    onBack: () -> Unit = {}
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MashySpacing.screenMargin)
            .padding(vertical = MashySpacing.l),
        verticalArrangement = Arrangement.spacedBy(MashySpacing.l)
    ) {
        DetailTopBar(
            titleRes = R.string.r6_permissions_title,
            isSample = state.isSample,
            onBack = onBack
        )
        // Top bar carries the sample chip; the card must not
        // repeat it.
        PermissionsContent(
            state = state.copy(isSample = false),
            callbacks = callbacks
        )
    }
}

// ---- Health Connect status card ---------------------------------------------

data class HcStatusState(
    val status: HcLinkStatus = HcLinkStatus.NOT_CONNECTED,
    /** Formatted last-sync date/time, null when never synced. */
    val lastSyncText: String? = null,
    val sleepOn: Boolean = false,
    val sleepRevokeNoteVisible: Boolean = false,
    val isSample: Boolean = false
)

/**
 * Status (connected / not connected / needs update / not on
 * this phone), last sync, the larger-of-the-two line and the
 * sleep switch. Connect / Sync now / Disconnect stay in the
 * existing section card below this one. Returning from Health
 * Connect without granting changes nothing here (D11).
 */
@Composable
fun HcStatusContent(
    state: HcStatusState,
    onSleepToggle: (Boolean) -> Unit = {}
) {
    val colors = LocalMashyColors.current
    DesignCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Outlined.HealthAndSafety,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(28.dp)
            )
            Spacer(Modifier.size(MashySpacing.m))
            FitText(
                text = stringResource(
                    when (state.status) {
                        HcLinkStatus.CONNECTED ->
                            R.string.r6_hc_status_connected
                        HcLinkStatus.NOT_CONNECTED ->
                            R.string.r6_hc_status_not_connected
                        HcLinkStatus.NEEDS_UPDATE ->
                            R.string.r6_hc_status_needs_update
                        HcLinkStatus.UNAVAILABLE ->
                            R.string.r6_hc_status_unavailable
                    }
                ),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.Bold
                ),
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (state.isSample) {
                LabelChip(stringResource(R.string.design_catalog_example))
            }
        }
        Spacer(Modifier.height(MashySpacing.s))
        Text(
            text = state.lastSyncText?.let {
                stringResource(R.string.r6_hc_last_sync_fmt, it)
            } ?: stringResource(R.string.r6_hc_never_synced),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(MashySpacing.s))
        Text(
            text = stringResource(R.string.r6_hc_max_line),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(MashySpacing.m))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.Bedtime,
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(24.dp)
            )
            Spacer(Modifier.size(MashySpacing.m))
            Column(modifier = Modifier.weight(1f)) {
                FitText(
                    text = stringResource(R.string.r6_hc_sleep_title),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurface
                )
                FitText(
                    text = stringResource(R.string.r6_hc_sleep_sub),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    minScale = 0.6f
                )
            }
            Switch(
                checked = state.sleepOn,
                onCheckedChange = onSleepToggle,
                // R6.1: missing / needs-update Health Connect
                // cannot read sleep — disabled, with the reason
                // line below, never a tap that only fails.
                enabled = hcSleepSwitchEnabled(state.status)
            )
        }
        if (!hcSleepSwitchEnabled(state.status)) {
            Spacer(Modifier.height(MashySpacing.s))
            Text(
                text = stringResource(
                    if (state.status == HcLinkStatus.NEEDS_UPDATE) {
                        R.string.r6_hc_sleep_unavailable_update
                    } else {
                        R.string.r6_hc_sleep_unavailable_missing
                    }
                ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
        }
        if (state.sleepRevokeNoteVisible) {
            Spacer(Modifier.height(MashySpacing.s))
            Text(
                text = stringResource(R.string.r6_hc_sleep_revoke_note),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
        }
    }
}

internal fun hcStatusSampleState(
    status: HcLinkStatus,
    arabic: Boolean
): HcStatusState = HcStatusState(
    status = status,
    lastSyncText = if (status == HcLinkStatus.CONNECTED) {
        if (arabic) "١٢ ديسمبر، ٦:٣٠ م" else "12 Dec, 6:30 PM"
    } else {
        null
    },
    sleepOn = status == HcLinkStatus.CONNECTED,
    isSample = true
)

data class HcScreenCallbacks(
    val onBack: () -> Unit = {},
    val onSleepToggle: (Boolean) -> Unit = {},
    val onConnect: () -> Unit = {},
    val onSyncNow: () -> Unit = {},
    val onDisconnect: () -> Unit = {},
    val onOpenSamsungHealth: () -> Unit = {},
    val onUpdateHealthConnect: () -> Unit = {},
    val onInstallHealthConnect: () -> Unit = {}
)

/**
 * Full-screen Health Connect (R6.1 screenshots): top bar, the
 * real [HcStatusContent] card, then the actions that match
 * the status — Sync now / Disconnect / Open Samsung Health
 * when connected, Connect when not, Update / Install Health
 * Connect when the provider needs it. D11: no denied state.
 */
@Composable
fun HcScreenContent(
    state: HcStatusState,
    callbacks: HcScreenCallbacks = HcScreenCallbacks()
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MashySpacing.screenMargin)
            .padding(vertical = MashySpacing.l),
        verticalArrangement = Arrangement.spacedBy(MashySpacing.l)
    ) {
        DetailTopBar(
            titleRes = R.string.prof_health_app,
            isSample = state.isSample,
            onBack = callbacks.onBack
        )
        HcStatusContent(
            state = state.copy(isSample = false),
            onSleepToggle = callbacks.onSleepToggle
        )
        when (state.status) {
            HcLinkStatus.CONNECTED -> {
                PrimaryButton(
                    text = stringResource(R.string.prof_sync_now),
                    onClick = callbacks.onSyncNow
                )
                SecondaryButton(
                    text = stringResource(R.string.prof_disconnect),
                    onClick = callbacks.onDisconnect
                )
                SecondaryButton(
                    text = stringResource(R.string.prof_samsung_open),
                    onClick = callbacks.onOpenSamsungHealth
                )
            }
            HcLinkStatus.NOT_CONNECTED -> {
                PrimaryButton(
                    text = stringResource(R.string.prof_connect_short),
                    onClick = callbacks.onConnect
                )
                SecondaryButton(
                    text = stringResource(R.string.prof_samsung_open),
                    onClick = callbacks.onOpenSamsungHealth
                )
            }
            HcLinkStatus.NEEDS_UPDATE -> {
                PrimaryButton(
                    text = stringResource(R.string.prof_hc_update),
                    onClick = callbacks.onUpdateHealthConnect
                )
                SecondaryButton(
                    text = stringResource(R.string.prof_connect_short),
                    onClick = callbacks.onConnect
                )
            }
            HcLinkStatus.UNAVAILABLE -> {
                PrimaryButton(
                    text = stringResource(R.string.prof_hc_install),
                    onClick = callbacks.onInstallHealthConnect
                )
                SecondaryButton(
                    text = stringResource(R.string.prof_connect_short),
                    onClick = callbacks.onConnect
                )
            }
        }
    }
}

/**
 * R6.1 live SOS card banner: shown only for the SMS channel
 * with SEND_SMS missing ([sosSmsBannerVisible] at the call
 * site). Allow requests the permission (entry only — never
 * inside the long-press, never a send); Open settings is the
 * fallback when the system prompt no longer appears. No
 * dialog: the S1 card flow is unchanged.
 */
@Composable
fun SosSmsBannerContent(
    allowBusy: Boolean = false,
    onAllow: () -> Unit = {},
    onOpenSettings: () -> Unit = {}
) {
    Column(verticalArrangement = Arrangement.spacedBy(MashySpacing.s)) {
        InlineBanner(
            text = stringResource(R.string.r6_sos_sms_banner),
            tone = BannerTone.WARNING
        )
        PrimaryButton(
            text = stringResource(R.string.r6_perm_allow),
            onClick = onAllow,
            enabled = !allowBusy,
            loading = allowBusy
        )
        SecondaryButton(
            text = stringResource(R.string.r6_perm_open_settings),
            onClick = onOpenSettings
        )
    }
}

// ---- SOS trusted contacts -----------------------------------------------------

data class SosContactRow(val name: String, val phone: String)

data class SosContactsState(
    val arabic: Boolean = false,
    val contacts: List<SosContactRow> = emptyList(),
    val channel: SosChannel? = null,
    val draftName: String = "",
    val draftPhone: String = "",
    val addBusy: Boolean = false,
    val addError: Boolean = false,
    val added: Boolean = false,
    val pickError: Boolean = false,
    val deleteError: Boolean = false,
    val drill: SosDrillPreview? = null,
    val drillBusy: Boolean = false,
    val drillError: Boolean = false,
    val isSample: Boolean = false
)

data class SosContactsCallbacks(
    val onPickChannel: (SosChannel) -> Unit = {},
    val onPickFromPhone: () -> Unit = {},
    val onDraftNameChange: (String) -> Unit = {},
    val onDraftPhoneChange: (String) -> Unit = {},
    val onAdd: () -> Unit = {},
    val onDelete: (SosContactRow) -> Unit = {},
    val onDrill: () -> Unit = {}
)

/**
 * Trusted contacts: channel choice (SMS automatic / WhatsApp
 * ready message), the real list, add by system picker or by
 * hand (nobody is ever invented), and the drill with the exact
 * message preview. The drill sends nothing.
 */
@Composable
fun SosContactsContent(
    state: SosContactsState,
    callbacks: SosContactsCallbacks = SosContactsCallbacks()
) {
    val colors = LocalMashyColors.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(MashySpacing.m)
    ) {
        if (state.isSample) {
            LabelChip(stringResource(R.string.design_catalog_example))
        }
        FitText(
            text = stringResource(R.string.sos_channel_title),
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Bold
            ),
            color = colors.onSurface
        )
        if (state.channel == null) {
            Text(
                text = stringResource(R.string.sos_channel_unset),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
        }
        FilterChip(
            selected = state.channel == SosChannel.SMS,
            onClick = { callbacks.onPickChannel(SosChannel.SMS) },
            label = {
                // D12: shrink to one line, never clip the label.
                FitText(
                    text = stringResource(R.string.sos_channel_sms),
                    style = MaterialTheme.typography.labelLarge,
                    minScale = 0.6f
                )
            },
            modifier = Modifier.fillMaxWidth()
        )
        FilterChip(
            selected = state.channel == SosChannel.WHATSAPP,
            onClick = { callbacks.onPickChannel(SosChannel.WHATSAPP) },
            label = {
                FitText(
                    text = stringResource(R.string.sos_channel_whatsapp),
                    style = MaterialTheme.typography.labelLarge,
                    minScale = 0.6f
                )
            },
            modifier = Modifier.fillMaxWidth()
        )

        if (state.contacts.isEmpty()) {
            DesignCard {
                FitText(
                    text = stringResource(R.string.r6_contacts_empty_title),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = colors.onSurface
                )
                Spacer(Modifier.height(MashySpacing.s))
                Text(
                    text = stringResource(R.string.r6_contacts_empty_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
            }
        } else {
            DesignCard {
                state.contacts.forEachIndexed { index, contact ->
                    if (index > 0) Spacer(Modifier.height(MashySpacing.s))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Contacts,
                            contentDescription = null,
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(Modifier.size(MashySpacing.m))
                        Column(modifier = Modifier.weight(1f)) {
                            FitText(
                                text = contact.name,
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.onSurface
                            )
                            FitText(
                                text = contact.phone,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant
                            )
                        }
                        TextButton(
                            text = stringResource(R.string.common_delete),
                            onClick = { callbacks.onDelete(contact) }
                        )
                    }
                }
            }
        }
        if (state.deleteError) {
            Text(
                text = stringResource(R.string.dt2_prof_delete_error),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.error
            )
        }

        FitText(
            text = stringResource(R.string.r6_contacts_add),
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Bold
            ),
            color = colors.onSurface
        )
        SecondaryButton(
            text = stringResource(R.string.r6_contacts_pick),
            onClick = callbacks.onPickFromPhone
        )
        if (state.pickError) {
            Text(
                text = stringResource(R.string.r6_contacts_pick_error),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.error
            )
        }
        FitText(
            text = stringResource(R.string.r6_contacts_manual_title),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant
        )
        OutlinedTextField(
            value = state.draftName,
            onValueChange = callbacks.onDraftNameChange,
            label = { Text(stringResource(R.string.prof_contact_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = state.draftPhone,
            onValueChange = callbacks.onDraftPhoneChange,
            label = { Text(stringResource(R.string.prof_contact_phone)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Phone
            ),
            modifier = Modifier.fillMaxWidth()
        )
        PrimaryButton(
            text = stringResource(
                if (state.addBusy) R.string.prof_adding
                else R.string.prof_add
            ),
            onClick = callbacks.onAdd,
            enabled = !state.addBusy,
            loading = state.addBusy
        )
        if (state.addError) {
            Text(
                text = stringResource(R.string.prof_contact_error),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.error
            )
        }
        if (state.added) {
            Text(
                text = stringResource(R.string.prof_contact_added),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurface
            )
        }

        DesignCard {
            FitText(
                text = stringResource(R.string.r6_sos_preview_title),
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold
                ),
                color = colors.onSurface
            )
            Spacer(Modifier.height(MashySpacing.s))
            Text(
                text = stringResource(R.string.r6_sos_preview_note),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
            val drill = state.drill
            if (drill != null && drill.hasContacts) {
                Spacer(Modifier.height(MashySpacing.m))
                Text(
                    text = stringResource(
                        R.string.r6_sos_drill_would_alert_fmt,
                        drill.names.joinToString(
                            if (state.arabic) "، " else ", "
                        )
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurface
                )
                drill.channel?.let { channel ->
                    Spacer(Modifier.height(MashySpacing.xs))
                    Text(
                        text = stringResource(
                            R.string.sos_channel_current_fmt,
                            stringResource(
                                if (channel == SosChannel.SMS) {
                                    R.string.sos_channel_sms
                                } else {
                                    R.string.sos_channel_whatsapp
                                }
                            )
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant
                    )
                }
                if (drill.messagePreview.isNotBlank()) {
                    Spacer(Modifier.height(MashySpacing.m))
                    Text(
                        text = drill.messagePreview,
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.onSurface
                    )
                }
            }
            if (state.drillError) {
                Spacer(Modifier.height(MashySpacing.s))
                Text(
                    text = stringResource(R.string.live_sos_drill_failed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.error
                )
            }
            Spacer(Modifier.height(MashySpacing.m))
            SecondaryButton(
                text = stringResource(R.string.r6_sos_drill_button),
                onClick = callbacks.onDrill,
                enabled = state.contacts.isNotEmpty() && !state.drillBusy,
                loading = state.drillBusy
            )
        }
    }
}

internal fun sosContactsSampleState(
    arabic: Boolean,
    withContacts: Boolean,
    withDrill: Boolean = false
): SosContactsState {
    val names = if (arabic) listOf("سارة", "أحمد") else listOf("Sara", "Ahmed")
    val contacts = if (withContacts) {
        listOf(
            SosContactRow(names[0], "01001234567"),
            SosContactRow(names[1], "01112345678")
        )
    } else {
        emptyList()
    }
    return SosContactsState(
        arabic = arabic,
        contacts = contacts,
        channel = if (withContacts) SosChannel.SMS else null,
        drill = if (withDrill && withContacts) {
            sosDrillPreview(
                names = names,
                channel = SosChannel.SMS,
                messagePreview = if (arabic) {
                    "أنا محتاج مساعدة. الوقت ٦:٣٠ م. " +
                        "موقعي التقريبي: https://maps.google.com/?q=30.04,31.23"
                } else {
                    "I need help. Time 6:30 PM. " +
                        "My approximate location: https://maps.google.com/?q=30.04,31.23"
                }
            )
        } else {
            null
        },
        isSample = true
    )
}

// ---- Backup -------------------------------------------------------------------

data class BackupState(
    val arabic: Boolean = false,
    /** Formatted last-export date/time, null when never exported. */
    val lastBackupText: String? = null,
    val exportBusy: Boolean = false,
    val importBusy: Boolean = false,
    val undoBusy: Boolean = false,
    val undoDone: Boolean = false,
    /** Already-localised status line, null when there is none. */
    val statusText: String? = null,
    val statusIsError: Boolean = false,
    val summary: ImportSummaryCounts? = null,
    val corrupt: Boolean = false,
    val isSample: Boolean = false
)

data class BackupCallbacks(
    val onExport: () -> Unit = {},
    val onImport: () -> Unit = {},
    val onUndo: () -> Unit = {}
)

/**
 * Last backup date (or that none was made yet), Export / Import,
 * the post-import summary with real counts, the corrupt-file
 * reason and Undo. Import itself is gated by
 * [ImportConfirmContent]'s typed word before anything replaces.
 */
@Composable
fun BackupContent(
    state: BackupState,
    callbacks: BackupCallbacks = BackupCallbacks()
) {
    val colors = LocalMashyColors.current
    val anyBusy = state.exportBusy || state.importBusy || state.undoBusy
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(MashySpacing.m)
    ) {
        if (state.isSample) {
            LabelChip(stringResource(R.string.design_catalog_example))
        }
        DesignCard {
            FitText(
                text = state.lastBackupText?.let {
                    stringResource(R.string.r6_backup_last_fmt, it)
                } ?: stringResource(R.string.r6_backup_never),
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.Bold
                ),
                color = colors.onSurface
            )
            Spacer(Modifier.height(MashySpacing.s))
            Text(
                text = stringResource(R.string.r6_backup_note),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MashySpacing.m)
        ) {
            Box(modifier = Modifier.weight(1f)) {
                PrimaryButton(
                    text = stringResource(R.string.r6_backup_export),
                    onClick = callbacks.onExport,
                    enabled = !anyBusy,
                    loading = state.exportBusy
                )
            }
            Box(modifier = Modifier.weight(1f)) {
                SecondaryButton(
                    text = stringResource(R.string.r6_backup_import),
                    onClick = callbacks.onImport,
                    enabled = !anyBusy,
                    loading = state.importBusy
                )
            }
        }
        if (state.corrupt) {
            Text(
                text = stringResource(R.string.r6_import_corrupt),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.error
            )
        }
        state.statusText?.let { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (state.statusIsError) colors.error
                else colors.onSurface
            )
        }
        state.summary?.let { summary ->
            DesignCard {
                FitText(
                    text = stringResource(R.string.r6_import_summary_title),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = colors.onSurface
                )
                Spacer(Modifier.height(MashySpacing.s))
                Text(
                    text = stringResource(
                        R.string.r6_import_summary_walks_fmt,
                        formatNum(summary.walks, state.arabic)
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurface
                )
                Text(
                    text = stringResource(
                        R.string.r6_import_summary_days_fmt,
                        formatNum(summary.stepDays, state.arabic)
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurface
                )
                Text(
                    text = stringResource(
                        R.string.r6_import_summary_weights_fmt,
                        formatNum(summary.weights, state.arabic)
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurface
                )
                Text(
                    text = stringResource(
                        R.string.r6_import_summary_contacts_fmt,
                        formatNum(summary.contacts, state.arabic)
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurface
                )
            }
        }
        SecondaryButton(
            text = stringResource(R.string.prof_undo_import),
            onClick = callbacks.onUndo,
            enabled = !anyBusy && !state.undoDone,
            loading = state.undoBusy
        )
    }
}

internal fun backupSampleState(
    arabic: Boolean,
    withLast: Boolean,
    withSummary: Boolean = false,
    corrupt: Boolean = false
): BackupState = BackupState(
    arabic = arabic,
    lastBackupText = if (withLast) {
        if (arabic) "١٠ ديسمبر ٢٠٢٦" else "10 Dec 2026"
    } else {
        null
    },
    summary = if (withSummary) {
        ImportSummaryCounts(walks = 42, stepDays = 120, weights = 9, contacts = 2)
    } else {
        null
    },
    corrupt = corrupt,
    isSample = true
)

// ---- Import confirm -----------------------------------------------------------

/**
 * Import warning + typed confirm word. The confirm button stays
 * disabled until the exact word for the current language is
 * typed ([backupConfirmMatches]); dismissing imports nothing.
 */
@Composable
fun ImportConfirmContent(
    arabic: Boolean,
    typed: String,
    isSample: Boolean = false,
    onTypedChange: (String) -> Unit = {},
    onConfirm: () -> Unit = {},
    onDismiss: () -> Unit = {}
) {
    val colors = LocalMashyColors.current
    // One-shot: a rapid double-tap must not run the import twice
    // (same guard the shared ConfirmSheet carries).
    var confirmed by remember { mutableStateOf(false) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FitText(
                text = stringResource(R.string.prof_import_confirm_title),
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontWeight = FontWeight.Bold
                ),
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (isSample) {
                LabelChip(stringResource(R.string.design_catalog_example))
            }
        }
        Spacer(Modifier.height(MashySpacing.s))
        // R6.1: one line only — the duplicated warning above
        // this message is gone; this line carries both the
        // replacement and the undo copy.
        Text(
            text = stringResource(R.string.prof_import_confirm_msg),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(MashySpacing.m))
        Text(
            text = stringResource(
                R.string.r6_import_type_word_fmt,
                // The displayed word IS the gate word (same source),
                // so the two can never diverge by locale.
                backupConfirmWord(arabic)
            ),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurface
        )
        Spacer(Modifier.height(MashySpacing.s))
        OutlinedTextField(
            value = typed,
            onValueChange = onTypedChange,
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(MashySpacing.xl))
        PrimaryButton(
            text = stringResource(R.string.common_confirm),
            onClick = {
                if (!confirmed) {
                    confirmed = true
                    onConfirm()
                }
            },
            enabled = !confirmed && backupConfirmMatches(typed, arabic)
        )
        Spacer(Modifier.height(MashySpacing.s))
        SecondaryButton(
            text = stringResource(R.string.common_cancel),
            onClick = onDismiss
        )
    }
}
