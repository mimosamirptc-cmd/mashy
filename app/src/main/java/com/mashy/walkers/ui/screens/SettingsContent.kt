package com.mashy.walkers.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mashy.walkers.R
import com.mashy.walkers.data.MonthlyGoal
import com.mashy.walkers.ui.design.AppBottomSheet
import com.mashy.walkers.ui.design.BannerTone
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.InlineBanner
import com.mashy.walkers.ui.design.LabelChip
import com.mashy.walkers.ui.design.ListRow
import com.mashy.walkers.ui.design.PrimaryButton
import com.mashy.walkers.ui.design.SecondaryButton
import com.mashy.walkers.ui.design.StateKind
import com.mashy.walkers.ui.design.StateView
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.navigation.Routes
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashySpacing
import com.mashy.walkers.data.AutoRoutePolicy

/** Public Firebase Hosting pages (see public/ in the repo).
 * The same URLs go in the Play listing; keep them in sync. */
internal const val PRIVACY_POLICY_URL =
    "https://mashy1.firebaseapp.com/privacy"
internal const val DELETE_ACCOUNT_URL =
    "https://mashy1.firebaseapp.com/delete-account"

/** Open [url] in the browser; no browser = honest no-op, never a crash. */
internal fun openExternalUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
}

/**
 * R5 Settings (design section 14): a grouped [ListRow] list in
 * Mahmoud's chosen order — Health Connect, step source, goals,
 * account, trusted contacts, notifications, blocked, backup,
 * version — with language/appearance before About. Large items
 * open their own screens (the wrapper navigates to
 * settings/{section}); the monthly goal edits in a stepper
 * sheet from here and from Progress. Stateless except the
 * auto-route consent dialog.
 *
 * D11: Health Connect shows connected / not connected only —
 * never a "denied" state.
 */
data class SettingsState(
    val arabic: Boolean = false,
    val loaded: Boolean = false,
    val loadError: Boolean = false,
    val offline: Boolean = false,
    val signedOut: Boolean = false,
    val healthConnected: Boolean = false,
    val monthlyGoalDays: Int = MonthlyGoal.DEFAULT_DAYS,
    /** Daily step goal (0 = unknown, subtitle omits the count). */
    val dailyGoalSteps: Int = 0,
    val contactsCount: Int = 0,
    /** "en" / "ar" — the stored profile language. */
    val language: String = "en",
    /** F14 opt-in auto-walk route recording (default off). */
    val autoRouteEnabled: Boolean = false,
    /** "SYSTEM" / "LIGHT" / "DARK". */
    val themeMode: String = "SYSTEM",
    val bedtimeReminderEnabled: Boolean = false,
    val waterReminderEnabled: Boolean = false,
    val isSample: Boolean = false
)

data class SettingsCallbacks(
    val onBack: () -> Unit = {},
    val onOpenSection: (String) -> Unit = {},
    val onEditMonthlyGoal: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onSignIn: () -> Unit = {},
    val onAutoRouteChange: (Boolean) -> Unit = {},
    val onThemeModeChange: (String) -> Unit = {},
    val onBedtimeReminderChange: (Boolean) -> Unit = {},
    val onWaterReminderChange: (Boolean) -> Unit = {},
    val onOpenPrivacy: () -> Unit = {},
    val onDeleteAccount: () -> Unit = {}
)

@Composable
fun SettingsContent(
    state: SettingsState,
    callbacks: SettingsCallbacks = SettingsCallbacks()
) {
    val colors = LocalMashyColors.current
    val context = LocalContext.current
    // Play prominent-disclosure gate: auto-route (background GPS
    // via the foreground service) is only switched on after the
    // user reads the disclosure and taps Allow. Switching off
    // needs no dialog.
    var showAutoRouteConsent by remember { mutableStateOf(false) }
    if (showAutoRouteConsent) {
        AlertDialog(
            onDismissRequest = { showAutoRouteConsent = false },
            title = {
                Text(stringResource(R.string.fx_auto_route_consent_title))
            },
            text = {
                Text(stringResource(R.string.fx_auto_route_consent_body))
            },
            confirmButton = {
                TextButton(onClick = {
                    showAutoRouteConsent = false
                    callbacks.onAutoRouteChange(true)
                }) {
                    Text(stringResource(R.string.fx_auto_route_consent_allow))
                }
            },
            dismissButton = {
                TextButton(onClick = { showAutoRouteConsent = false }) {
                    Text(stringResource(R.string.fx_auto_route_consent_cancel))
                }
            }
        )
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MashySpacing.screenMargin)
            .padding(vertical = MashySpacing.l),
        verticalArrangement = Arrangement.spacedBy(MashySpacing.l)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = callbacks.onBack) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                    tint = colors.onSurface
                )
            }
            FitText(
                text = stringResource(R.string.prof_settings),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (state.isSample) {
                LabelChip(stringResource(R.string.design_catalog_example))
            }
        }

        when {
            state.loadError -> StateView(
                kind = StateKind.ERROR,
                title = stringResource(R.string.r5_load_error_title),
                body = stringResource(R.string.r5_load_error_body),
                actionLabel = stringResource(R.string.common_retry),
                onAction = callbacks.onRetry
            )
            !state.loaded -> StateView(
                kind = StateKind.LOADING,
                title = stringResource(R.string.common_loading)
            )
            else -> {
                if (state.offline) {
                    InlineBanner(
                        text = stringResource(R.string.r5_offline_title) +
                            " — " +
                            stringResource(R.string.r5_offline_body),
                        tone = BannerTone.WARNING
                    )
                }
                if (state.signedOut) {
                    DesignCard {
                        FitText(
                            text = stringResource(
                                R.string.r5_signed_out_title
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface
                        )
                        Spacer(Modifier.height(MashySpacing.s))
                        Text(
                            text = stringResource(
                                R.string.r5_signed_out_body
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant
                        )
                        Spacer(Modifier.height(MashySpacing.m))
                        PrimaryButton(
                            text = stringResource(R.string.login_sign_in),
                            onClick = callbacks.onSignIn
                        )
                    }
                }

                SettingsGroup(stringResource(R.string.r5_group_health)) {
                    SettingsRow(
                        icon = Icons.Outlined.HealthAndSafety,
                        title = stringResource(R.string.prof_health_app),
                        subtitle = stringResource(
                            if (state.healthConnected) {
                                R.string.r5_hc_connected
                            } else {
                                R.string.r5_hc_not_connected
                            }
                        ),
                        onClick = {
                            callbacks.onOpenSection(
                                Routes.SECTION_HEALTH_CONNECT
                            )
                        }
                    )
                    SettingsRow(
                        icon = Icons.Outlined.DirectionsWalk,
                        title = stringResource(R.string.prof_step_source),
                        subtitle = stringResource(
                            R.string.r5_step_source_sub
                        ),
                        onClick = {
                            callbacks.onOpenSection(
                                Routes.SECTION_STEP_SOURCE
                            )
                        }
                    )
                    if (AutoRoutePolicy.isAvailable) SettingsSwitchRow(
                        icon = Icons.Outlined.DirectionsWalk,
                        title = stringResource(R.string.fx_auto_route_title),
                        subtitle = stringResource(R.string.fx_auto_route_sub),
                        checked = state.autoRouteEnabled,
                        onCheckedChange = { enabled ->
                            if (enabled) showAutoRouteConsent = true
                            else callbacks.onAutoRouteChange(false)
                        }
                    )
                }

                SettingsGroup(stringResource(R.string.prof_goal_title)) {
                    SettingsRow(
                        icon = Icons.Outlined.Flag,
                        title = stringResource(R.string.prof_goal_title),
                        // Daily goal here; the monthly row below
                        // carries the monthly value (no duplicate).
                        subtitle = if (state.dailyGoalSteps > 0) {
                            stringResource(R.string.prof_goal_daily) +
                                " · " + pluralStringResource(
                                    R.plurals.common_steps_fmt,
                                    state.dailyGoalSteps,
                                    formatNum(
                                        state.dailyGoalSteps,
                                        state.arabic
                                    )
                                )
                        } else {
                            stringResource(R.string.prof_goal_daily)
                        },
                        onClick = {
                            callbacks.onOpenSection(Routes.SECTION_GOALS)
                        }
                    )
                    SettingsRow(
                        icon = Icons.Outlined.Flag,
                        title = stringResource(
                            R.string.r5_monthly_goal_title
                        ),
                        subtitle = pluralStringResource(
                            R.plurals.r5_monthly_goal_days_fmt,
                            MonthlyGoal.clamp(state.monthlyGoalDays),
                            formatNum(
                                MonthlyGoal.clamp(state.monthlyGoalDays),
                                state.arabic
                            )
                        ),
                        onClick = callbacks.onEditMonthlyGoal
                    )
                }

                SettingsGroup(stringResource(R.string.login_account_title)) {
                    SettingsRow(
                        icon = Icons.Outlined.AccountCircle,
                        title = stringResource(
                            R.string.login_account_title
                        ),
                        subtitle = stringResource(
                            R.string.r5_account_sub
                        ) + " · " + stringResource(
                            if (state.signedOut) {
                                R.string.r5_signed_out
                            } else {
                                R.string.r5_signed_in
                            }
                        ),
                        onClick = {
                            callbacks.onOpenSection(Routes.SECTION_ACCOUNT)
                        }
                    )
                    SettingsRow(
                        icon = Icons.Outlined.Contacts,
                        title = stringResource(R.string.prof_contacts),
                        subtitle = if (state.contactsCount > 0) {
                            pluralStringResource(
                                R.plurals.r5_contacts_count_fmt,
                                state.contactsCount,
                                formatNum(
                                    state.contactsCount, state.arabic
                                )
                            )
                        } else {
                            stringResource(R.string.r5_no_contacts_sub)
                        },
                        onClick = {
                            callbacks.onOpenSection(
                                Routes.SECTION_CONTACTS
                            )
                        }
                    )
                    SettingsRow(
                        icon = Icons.Outlined.Notifications,
                        title = stringResource(R.string.prof_notifications),
                        subtitle = stringResource(
                            R.string.r5_notifications_sub
                        ),
                        onClick = {
                            callbacks.onOpenSection(
                                Routes.SECTION_NOTIFICATIONS
                            )
                        }
                    )
                    SettingsSwitchRow(
                        icon = Icons.Outlined.Notifications,
                        title = stringResource(
                            R.string.fx_bedtime_reminder_title
                        ),
                        subtitle = stringResource(
                            R.string.fx_bedtime_reminder_sub
                        ),
                        checked = state.bedtimeReminderEnabled,
                        onCheckedChange =
                            callbacks.onBedtimeReminderChange
                    )
                    SettingsSwitchRow(
                        icon = Icons.Outlined.Notifications,
                        title = stringResource(
                            R.string.fx_water_reminder_title
                        ),
                        subtitle = stringResource(
                            R.string.fx_water_reminder_sub
                        ),
                        checked = state.waterReminderEnabled,
                        onCheckedChange = callbacks.onWaterReminderChange
                    )
                }

                SettingsGroup(stringResource(R.string.r5_group_privacy)) {
                    SettingsRow(
                        icon = Icons.Outlined.Lock,
                        title = stringResource(
                            R.string.r6_permissions_title
                        ),
                        subtitle = stringResource(
                            R.string.r6_permissions_sub
                        ),
                        onClick = {
                            callbacks.onOpenSection(
                                Routes.SECTION_PERMISSIONS
                            )
                        }
                    )
                    SettingsRow(
                        icon = Icons.Outlined.Block,
                        title = stringResource(
                            R.string.r5_privacy_blocked
                        ),
                        subtitle = stringResource(R.string.r5_blocked_sub),
                        onClick = {
                            callbacks.onOpenSection(
                                Routes.SECTION_PRIVACY_BLOCKED
                            )
                        }
                    )
                    SettingsRow(
                        icon = Icons.Outlined.Lock,
                        title = stringResource(
                            R.string.fx_privacy_web_title
                        ),
                        subtitle = stringResource(
                            R.string.fx_privacy_web_sub
                        ),
                        onClick = {
                            openExternalUrl(context, PRIVACY_POLICY_URL)
                        }
                    )
                    SettingsRow(
                        icon = Icons.Outlined.Block,
                        title = stringResource(
                            R.string.fx_delete_web_title
                        ),
                        subtitle = stringResource(
                            R.string.fx_delete_web_sub
                        ),
                        onClick = {
                            openExternalUrl(context, DELETE_ACCOUNT_URL)
                        }
                    )
                }

                SettingsGroup(stringResource(R.string.r5_group_app)) {
                    SettingsRow(
                        icon = Icons.Outlined.Backup,
                        title = stringResource(R.string.prof_backup),
                        subtitle = stringResource(R.string.r5_backup_sub),
                        onClick = {
                            callbacks.onOpenSection(Routes.SECTION_BACKUP)
                        }
                    )
                    SettingsRow(
                        icon = Icons.Outlined.Language,
                        title = stringResource(
                            R.string.r5_language_theme
                        ),
                        subtitle = stringResource(
                            if (state.language == "ar") {
                                R.string.ob_lang_ar
                            } else {
                                R.string.ob_lang_en
                            }
                        ),
                        onClick = {
                            callbacks.onOpenSection(
                                Routes.SECTION_LANGUAGE_THEME
                            )
                        }
                    )
                    SettingsRow(
                        icon = Icons.Outlined.Info,
                        title = stringResource(R.string.r5_about),
                        subtitle = stringResource(R.string.r5_about_sub),
                        onClick = {
                            callbacks.onOpenSection(Routes.SECTION_ABOUT)
                        }
                    )
                    // Appearance: system / light / dark chips.
                    Column(
                        modifier = Modifier.padding(
                            horizontal = MashySpacing.l,
                            vertical = MashySpacing.m
                        )
                    ) {
                        FitText(
                            text = stringResource(R.string.fx_theme_title),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.onSurface
                        )
                        Spacer(Modifier.height(MashySpacing.s))
                        Row(
                            horizontalArrangement =
                                Arrangement.spacedBy(MashySpacing.s)
                        ) {
                            listOf(
                                "SYSTEM" to R.string.fx_theme_system,
                                "LIGHT" to R.string.fx_theme_light,
                                "DARK" to R.string.fx_theme_dark
                            ).forEach { (mode, labelRes) ->
                                FilterChip(
                                    selected = state.themeMode == mode,
                                    onClick = {
                                        callbacks.onThemeModeChange(mode)
                                    },
                                    label = {
                                        FitText(
                                            text = stringResource(labelRes),
                                            style = MaterialTheme
                                                .typography.labelMedium
                                        )
                                    }
                                )
                            }
                        }
                    }
                    SettingsRow(
                        icon = Icons.Outlined.Lock,
                        title = stringResource(R.string.fx_privacy_title),
                        subtitle = stringResource(R.string.fx_privacy_sub),
                        onClick = callbacks.onOpenPrivacy
                    )
                    SettingsRow(
                        icon = Icons.Outlined.Block,
                        title = stringResource(
                            R.string.fx_delete_account_title
                        ),
                        subtitle = stringResource(
                            R.string.fx_delete_account_sub
                        ),
                        onClick = callbacks.onDeleteAccount
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsGroup(
    title: String,
    content: @Composable () -> Unit
) {
    val colors = LocalMashyColors.current
    Column {
        FitText(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(MashySpacing.s))
        DesignCard { content() }
    }
}

@Composable
private fun SettingsSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    ListRow(
        title = title,
        subtitle = subtitle,
        icon = icon,
        onClick = { onCheckedChange(!checked) },
        trailing = {
            Switch(checked = checked, onCheckedChange = onCheckedChange)
        }
    )
}

@Composable
private fun SettingsRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    val colors = LocalMashyColors.current
    ListRow(
        title = title,
        subtitle = subtitle,
        icon = icon,
        onClick = onClick,
        trailing = {
            Icon(
                Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                tint = colors.onSurfaceVariant
            )
        }
    )
}

/**
 * Monthly-goal stepper sheet (R5): 10..31 days enforced by
 * [MonthlyGoal.stepped] at both ends; Save persists through
 * the wrapper. Stateless body so screenshots render the real
 * content without a modal window.
 */
@Composable
fun MonthlyGoalSheet(
    arabic: Boolean,
    currentDays: Int,
    onDismiss: () -> Unit,
    onSave: (Int) -> Unit
) {
    AppBottomSheet(onDismiss = onDismiss) {
        MonthlyGoalSheetContent(
            arabic = arabic,
            currentDays = currentDays,
            onDismiss = onDismiss,
            onSave = onSave
        )
    }
}

@Composable
internal fun MonthlyGoalSheetContent(
    arabic: Boolean,
    currentDays: Int,
    onDismiss: () -> Unit = {},
    onSave: (Int) -> Unit = {}
) {
    val colors = LocalMashyColors.current
    // Plain remember, NOT rememberSaveable: cancelling must
    // discard the stepped draft — a saveable draft was restored
    // on the next open with the same currentDays.
    var draft by remember(currentDays) {
        mutableIntStateOf(MonthlyGoal.clamp(currentDays))
    }
    Column {
        FitText(
            text = stringResource(R.string.r5_monthly_goal_sheet_title),
            style = MaterialTheme.typography.headlineMedium,
            color = colors.onSurface
        )
        Spacer(Modifier.height(MashySpacing.s))
        Text(
            text = stringResource(
                R.string.r5_monthly_goal_range_fmt,
                formatNum(MonthlyGoal.MIN_DAYS, arabic),
                formatNum(MonthlyGoal.MAX_DAYS, arabic)
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(MashySpacing.xl))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            IconButton(
                onClick = { draft = MonthlyGoal.stepped(draft, -1) },
                enabled = draft > MonthlyGoal.MIN_DAYS,
                modifier = Modifier.size(56.dp)
            ) {
                Icon(
                    Icons.Filled.Remove,
                    contentDescription = stringResource(
                        R.string.r5_monthly_goal_decrease
                    ),
                    tint = colors.primary,
                    modifier = Modifier.size(32.dp)
                )
            }
            Spacer(Modifier.width(MashySpacing.l))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                FitText(
                    text = formatNum(draft, arabic),
                    style = MaterialTheme.typography.displayMedium.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = colors.onSurface,
                    minScale = 0.55f
                )
                FitText(
                    text = pluralStringResource(
                        R.plurals.r5_monthly_goal_days_fmt,
                        draft,
                        formatNum(draft, arabic)
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    minScale = 0.55f
                )
            }
            Spacer(Modifier.width(MashySpacing.l))
            IconButton(
                onClick = { draft = MonthlyGoal.stepped(draft, 1) },
                enabled = draft < MonthlyGoal.MAX_DAYS,
                modifier = Modifier.size(56.dp)
            ) {
                Icon(
                    Icons.Filled.Add,
                    contentDescription = stringResource(
                        R.string.r5_monthly_goal_increase
                    ),
                    tint = colors.primary,
                    modifier = Modifier.size(32.dp)
                )
            }
        }
        Spacer(Modifier.height(MashySpacing.xl))
        PrimaryButton(
            text = stringResource(R.string.common_save),
            onClick = { onSave(MonthlyGoal.clamp(draft)) }
        )
        Spacer(Modifier.height(MashySpacing.s))
        SecondaryButton(
            text = stringResource(R.string.common_cancel),
            onClick = onDismiss
        )
    }
}

/** Screenshot sample state, clearly labelled مثال/Example. */
internal fun settingsSampleState(arabic: Boolean): SettingsState =
    SettingsState(
        arabic = arabic,
        loaded = true,
        healthConnected = true,
        monthlyGoalDays = 20,
        dailyGoalSteps = 8000,
        contactsCount = 2,
        language = if (arabic) "ar" else "en",
        isSample = true
    )
