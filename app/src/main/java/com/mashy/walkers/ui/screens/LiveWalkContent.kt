package com.mashy.walkers.ui.screens

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mashy.walkers.R
import com.mashy.walkers.ui.ErrorText
import com.mashy.walkers.ui.design.BannerTone
import com.mashy.walkers.ui.design.AppBottomSheet
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.InlineBanner
import com.mashy.walkers.ui.design.LabelChip
import com.mashy.walkers.ui.design.MetricTile
import com.mashy.walkers.ui.design.PrimaryButton
import com.mashy.walkers.ui.design.SecondaryButton
import com.mashy.walkers.ui.design.TextButton
import com.mashy.walkers.ui.formatDuration
import com.mashy.walkers.ui.formatKcal
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashySpacing
import com.mashy.walkers.ui.theme.displayNumberStyle
import kotlinx.coroutines.delay

/** GPS banner states, mirrored from TrackingService by the wrapper. */
enum class LiveGpsState {
    OK, OFF, NO_PERMISSION, ERROR, PAUSED_BACKGROUND
}

/**
 * R3a Live walk (design 5.3): map on top, scrolling panel
 * below with time as the hero number and distance / steps /
 * pace / calories tiles, pause/resume + End pinned below the
 * panel (B16, always visible; End behind a confirm sheet),
 * and a red SOS button pinned in the map corner with a 2 s
 * long-press + progress ring.
 * Stateless: the wrapper owns TrackingService/session/SOS
 * logic and passes [mapContent] / [sosContent] slots (the
 * real map and the existing two-channel SOS card).
 */
data class LiveWalkState(
    val arabic: Boolean = false,
    val elapsedSec: Long = 0L,
    val distanceKm: Double = 0.0,
    val distanceIsGps: Boolean = false,
    val steps: Int = 0,
    val kcal: Double = 0.0,
    val paused: Boolean = false,
    val autoPaused: Boolean = false,
    val autoResumeFailed: Boolean = false,
    val gpsState: LiveGpsState = LiveGpsState.OK,
    val stepSensorAvailable: Boolean? = true,
    val activityGranted: Boolean = true,
    val buddyName: String? = null,
    val canOpenChat: Boolean = false,
    val pauseBusy: Boolean = false,
    val pauseError: String = "",
    val finishing: Boolean = false,
    val finishError: String = "",
    val discardError: String = "",
    val shareBusy: Boolean = false,
    val shareError: Boolean = false,
    val gpsRetryBusy: Boolean = false,
    val activityPermissionBusy: Boolean = false,
    val locationPermissionBusy: Boolean = false,
    val contactsCount: Int = 0,
    val sosOpen: Boolean = false,
    // FINAL-3 (FIX-M51 #4): "Still walking?" prompt, rendered as
    // a non-modal banner under the map (never a dialog over the
    // SOS button). Wrapper decides visibility (shouldShowStillWalking).
    val stillWalkingPrompt: Boolean = false,
    val isSample: Boolean = false
)

data class LiveWalkCallbacks(
    val onTogglePause: () -> Unit = {},
    val onFinish: () -> Unit = {},
    val onDiscardRequest: () -> Unit = {},
    val onShare: () -> Unit = {},
    val onOpenChat: () -> Unit = {},
    val onAllowSteps: () -> Unit = {},
    val onOpenAppSettings: () -> Unit = {},
    val onGpsRetry: () -> Unit = {},
    val onAllowLocation: () -> Unit = {},
    val onOpenLocationSettings: () -> Unit = {},
    val onSosTrigger: () -> Unit = {},
    val onStillWalkingYes: () -> Unit = {},
    val onStillWalkingNo: () -> Unit = {},
    // B17: lets the wrapper keep the still-walking dialog
    // from stacking over the End sheet too.
    val onFinishConfirmChange: (Boolean) -> Unit = {}
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LiveWalkContent(
    state: LiveWalkState,
    callbacks: LiveWalkCallbacks = LiveWalkCallbacks(),
    mapContent: @Composable () -> Unit,
    sosContent: @Composable () -> Unit = {},
    // Consented Buddy live-location controls (cloud walks only);
    // top of the scrolling panel so Pause/End and SOS stay visible.
    liveLocationContent: @Composable () -> Unit = {}
) {
    val colors = LocalMashyColors.current
    val arabic = state.arabic
    var showFinishConfirm by remember { mutableStateOf(false) }
    fun setFinishConfirm(open: Boolean) {
        showFinishConfirm = open
        callbacks.onFinishConfirmChange(open)
    }
    // Never leave the wrapper believing the sheet is open
    // after this content leaves composition (finish/discard).
    DisposableEffect(Unit) {
        onDispose { callbacks.onFinishConfirmChange(false) }
    }
    // H4: the SOS card renders below the fold; bring its
    // slot into view when the long-press opens it (not
    // scroll-to-bottom: the share card follows it).
    val panelScroll = rememberScrollState()
    val sosBringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(state.sosOpen) {
        if (state.sosOpen) {
            // Let the card compose/measure first.
            delay(50L)
            sosBringIntoView.bringIntoView()
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(colors.background)
    ) {
        // B16: map capped (~27%, max 248dp) and pause/end
        // pinned below the scroll area, so both controls are
        // always visible at 411x914 even with the no-sensor
        // and no-GPS warnings showing. SOS stays pinned on
        // the map; the SOS card and share card stay reachable
        // by scrolling the panel.
        // m9: landscape gets a shorter map and a compact SOS
        // button so the add-contact chip is never clipped and
        // the timer panel keeps the room.
        val landscape = maxWidth > maxHeight
        val mapHeight = if (landscape) {
            minOf(maxHeight * 0.30f, 140.dp)
        } else {
            minOf(maxHeight * 0.27f, 248.dp)
        }
        Column(Modifier.fillMaxSize()) {
            // Map on top (~45%) with the SOS button pinned in
            // its corner. The map slot carries its own
            // attribution (MapLibre/OpenFreeMap).
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(mapHeight)
            ) {
                mapContent()
                SosLongPressButton(
                    contactsCount = state.contactsCount,
                    compact = landscape,
                    onTrigger = callbacks.onSosTrigger,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(MashySpacing.m)
                )
                if (state.isSample) {
                    LabelChip(
                        stringResource(R.string.design_catalog_example),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(MashySpacing.m)
                    )
                }
            }

            // FINAL-3 (FIX-M51 #4): non-modal "Still walking?"
            // banner pinned between the map and the panel. The
            // SOS button stays visible and usable on the map
            // above it — steps stopping is exactly the emergency
            // case, so this prompt must never cover SOS. Yes
            // resumes (wrapper dismisses only on success); No
            // finishes (banner stays until the finish succeeds,
            // and a finish error shows in the pinned bar below).
            if (state.stillWalkingPrompt) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceContainer)
                        .padding(
                            horizontal = MashySpacing.screenMargin,
                            vertical = MashySpacing.s
                        ),
                    verticalArrangement = Arrangement.spacedBy(
                        MashySpacing.xs
                    )
                ) {
                    FitText(
                        text = stringResource(
                            R.string.live_still_walking_title
                        ),
                        style = MaterialTheme.typography.titleMedium
                            .copy(fontWeight = FontWeight.Bold),
                        color = colors.onSurface
                    )
                    Text(
                        text = stringResource(
                            R.string.live_still_walking_body
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(
                            MashySpacing.s
                        )
                    ) {
                        Box(Modifier.weight(1f)) {
                            PrimaryButton(
                                text = stringResource(
                                    R.string.live_still_walking_yes
                                ),
                                onClick = callbacks.onStillWalkingYes,
                                enabled = !state.pauseBusy
                            )
                        }
                        Box(Modifier.weight(1f)) {
                            SecondaryButton(
                                text = stringResource(
                                    R.string.live_still_walking_no
                                ),
                                onClick = callbacks.onStillWalkingNo,
                                enabled = !state.finishing
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    // M2: keyboard (SOS add-contact form) shrinks
                    // the scroll panel instead of covering the
                    // form fields / Close under the bottom bar.
                    .imePadding()
                    .verticalScroll(panelScroll)
                    .padding(
                        horizontal = MashySpacing.screenMargin,
                        vertical = MashySpacing.m
                    ),
                verticalArrangement = Arrangement.spacedBy(
                    MashySpacing.s
                ),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // m9/m10 (Claude ed04673): timer + stats first,
                // so landscape and the buddy live-location card
                // can never push the hero timer below the fold.
                val stepsCountable =
                    state.stepSensorAvailable == true &&
                        state.activityGranted
                if (state.autoPaused) {
                    LabelChip(stringResource(R.string.live_auto_paused))
                } else if (state.paused) {
                    LabelChip(stringResource(R.string.live_paused))
                }
                if (state.paused && state.autoResumeFailed) {
                    ErrorText(
                        stringResource(R.string.live_autoresume_failed)
                    )
                }

                // Time is the hero number.
                FitText(
                    text = formatDuration(state.elapsedSec, arabic),
                    style = displayNumberStyle(arabic),
                    color = colors.onSurface,
                    minScale = 0.6f
                )
                FitText(
                    text = stringResource(R.string.live_time),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(
                        MashySpacing.s
                    )
                ) {
                    Box(Modifier.weight(1f)) {
                        MetricTile(
                            icon = Icons.Outlined.Place,
                            value = formatKm(state.distanceKm, arabic) +
                                " " + stringResource(R.string.common_km),
                            label = stringResource(
                                when {
                                    state.distanceIsGps ->
                                        R.string.live_gps_distance
                                    // Not estimated from steps
                                    // when steps cannot be
                                    // counted: plain label.
                                    !stepsCountable ->
                                        R.string.home_distance
                                    else ->
                                        R.string
                                            .live_estimated_distance
                                }
                            ),
                            color = colors.metricDistance,
                        compact = true
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        MetricTile(
                            icon = Icons.AutoMirrored.Filled.DirectionsWalk,
                            value = formatNum(state.steps, arabic),
                            label = stringResource(R.string.live_steps),
                            color = colors.metricSteps,
                        compact = true
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(
                        MashySpacing.s
                    )
                ) {
                    Box(Modifier.weight(1f)) {
                        val pace = formatPaceLabel(
                            state.elapsedSec, state.distanceKm, arabic
                        )
                        MetricTile(
                            icon = Icons.Outlined.Timer,
                            value = if (pace == null) {
                                "—"
                            } else {
                                pace + " " + stringResource(
                                    R.string.live_pace_unit
                                )
                            },
                            label = stringResource(R.string.live_pace),
                            color = colors.metricActive,
                        compact = true
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        MetricTile(
                            icon = Icons.Outlined.LocalFireDepartment,
                            value = formatKcal(state.kcal, arabic) +
                                " " + stringResource(R.string.common_kcal),
                            label = stringResource(R.string.live_calories),
                            color = colors.metricCalories,
                        compact = true
                        )
                    }
                }

                liveLocationContent()
                // Add-contact hint lives only at the top, under the
                // SOS button (Mahmoud: not duplicated below the map).
                // Buddy line + chat (real name only, never an id).
                val buddyName = state.buddyName
                if (buddyName != null) {
                    // R3b.1: one compact row, so a buddy walk
                    // still fits 914dp without scrolling.
                    DesignCard {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement =
                                Arrangement.spacedBy(MashySpacing.s)
                        ) {
                            FitText(
                                text = stringResource(
                                    R.string.live_buddy_with_fmt,
                                    buddyName
                                ),
                                style = MaterialTheme.typography
                                    .titleMedium,
                                color = colors.onSurface,
                                modifier = Modifier.weight(1.2f),
                                minScale = 0.5f
                            )
                            if (state.canOpenChat) {
                                Box(Modifier.weight(1f)) {
                                    SecondaryButton(
                                        text = stringResource(
                                            R.string
                                                .live_buddy_message_fmt,
                                            buddyName
                                        ),
                                        onClick = callbacks.onOpenChat,
                                        minScale = 0.5f
                                    )
                                }
                            }
                        }
                    }
                }

                // No sensor / step permission: explain, never
                // silently show 0 steps.
                if (state.stepSensorAvailable != null &&
                    (state.stepSensorAvailable == false ||
                        !state.activityGranted)
                ) {
                    DesignCard {
                        FitText(
                            text = stringResource(
                                if (state.stepSensorAvailable == false) {
                                    R.string.live_no_sensor_title
                                } else {
                                    R.string.live_no_step_permission_title
                                }
                            ),
                            // B16: compact warning (smaller title/
                            // body, actions side by side) so the
                            // panel keeps room at 411x914.
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface
                        )
                        Spacer(Modifier.height(MashySpacing.xs))
                        Text(
                            text = stringResource(
                                if (state.stepSensorAvailable == false) {
                                    R.string.live_no_sensor_body
                                } else {
                                    R.string.live_no_step_permission_body
                                }
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                        if (state.stepSensorAvailable == true &&
                            !state.activityGranted
                        ) {
                            Spacer(Modifier.height(MashySpacing.s))
                            Row(
                                horizontalArrangement =
                                    Arrangement.spacedBy(MashySpacing.s)
                            ) {
                                Box(Modifier.weight(1f)) {
                                    PrimaryButton(
                                        text = stringResource(
                                            R.string.live_allow_steps
                                        ),
                                        onClick = callbacks.onAllowSteps,
                                        enabled =
                                            !state.activityPermissionBusy
                                    )
                                }
                                Box(Modifier.weight(1f)) {
                                    SecondaryButton(
                                        text = stringResource(
                                            R.string
                                                .live_open_settings_short
                                        ),
                                        onClick =
                                            callbacks.onOpenAppSettings
                                    )
                                }
                            }
                        }
                    }
                }

                // GPS banners/chips. Distance is estimated
                // from steps only when steps can actually be
                // counted (sensor + activity permission);
                // otherwise the banners say distance is not
                // being recorded — never a step-estimate claim
                // next to the no-sensor card (Claude d89ea53).
                when (state.gpsState) {
                    LiveGpsState.OK -> Unit
                    LiveGpsState.OFF -> {
                        InlineBanner(
                            stringResource(
                                if (stepsCountable) {
                                    R.string.live_gps_steps_only
                                } else {
                                    R.string.live_gps_off_no_steps
                                }
                            ),
                            tone = BannerTone.WARNING
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(
                                MashySpacing.s
                            )
                        ) {
                            Box(Modifier.weight(1f)) {
                                SecondaryButton(
                                    text = stringResource(
                                        R.string.live_gps_enable
                                    ),
                                    onClick =
                                        callbacks.onOpenLocationSettings
                                )
                            }
                            Box(Modifier.weight(1f)) {
                                SecondaryButton(
                                    text = stringResource(
                                        R.string.live_gps_retry
                                    ),
                                    onClick = callbacks.onGpsRetry,
                                    enabled = !state.gpsRetryBusy
                                )
                            }
                        }
                    }
                    LiveGpsState.NO_PERMISSION -> {
                        InlineBanner(
                            stringResource(
                                if (stepsCountable) {
                                    R.string
                                        .live_gps_no_permission_body
                                } else {
                                    R.string
                                        .live_gps_no_permission_body_no_steps
                                }
                            ),
                            tone = BannerTone.WARNING
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(
                                MashySpacing.s
                            )
                        ) {
                            Box(Modifier.weight(1f)) {
                                PrimaryButton(
                                    text = stringResource(
                                        R.string.live_gps_allow
                                    ),
                                    onClick = callbacks.onAllowLocation,
                                    enabled =
                                        !state.locationPermissionBusy
                                )
                            }
                            Box(Modifier.weight(1f)) {
                                SecondaryButton(
                                    text = stringResource(
                                        R.string.live_open_settings_short
                                    ),
                                    onClick = callbacks.onOpenAppSettings
                                )
                            }
                        }
                    }
                    LiveGpsState.ERROR -> {
                        InlineBanner(
                            stringResource(
                                if (stepsCountable) {
                                    R.string.live_gps_error_body
                                } else {
                                    R.string
                                        .live_gps_error_body_no_steps
                                }
                            ),
                            tone = BannerTone.WARNING
                        )
                        SecondaryButton(
                            text = stringResource(R.string.live_gps_retry),
                            onClick = callbacks.onGpsRetry,
                            enabled = !state.gpsRetryBusy
                        )
                    }
                    LiveGpsState.PAUSED_BACKGROUND -> {
                        InlineBanner(
                            stringResource(
                                if (stepsCountable) {
                                    R.string
                                        .live_gps_paused_background_body
                                } else {
                                    R.string
                                        .live_gps_paused_background_body_no_steps
                                }
                            ),
                            tone = BannerTone.INFO
                        )
                        SecondaryButton(
                            text = stringResource(R.string.live_gps_retry),
                            onClick = callbacks.onGpsRetry,
                            enabled = !state.gpsRetryBusy
                        )
                    }
                }

                // Existing two-channel SOS card (SMS + WhatsApp,
                // drill kept) renders here when opened.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .bringIntoViewRequester(sosBringIntoView)
                ) {
                    sosContent()
                }

            }

            // B16: pause/end pinned below the scroll area —
            // always visible without scrolling, whatever
            // warnings the panel is showing. Their errors
            // render here too, next to the controls.
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(colors.outlineVariant)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.background)
                    .navigationBarsPadding()
                    .padding(
                        horizontal = MashySpacing.screenMargin,
                        vertical = MashySpacing.s
                    ),
                verticalArrangement = Arrangement.spacedBy(
                    MashySpacing.xs
                )
            ) {
                if (state.pauseError == "pause") {
                    ErrorText(stringResource(R.string.live_pause_error))
                } else if (state.pauseError == "resume") {
                    ErrorText(stringResource(R.string.live_resume_error))
                }
                if (state.finishError == "failed") {
                    ErrorText(stringResource(R.string.live_finish_error))
                } else if (state.finishError == "no-session") {
                    ErrorText(stringResource(R.string.live_no_session))
                }
                if (state.discardError == "failed") {
                    ErrorText(stringResource(R.string.live_discard_error))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(
                        MashySpacing.m
                    )
                ) {
                    // Large pause/resume beside End.
                    val pauseLabel = stringResource(
                        if (state.paused) R.string.live_resume
                        else R.string.live_pause
                    )
                    Column(
                        horizontalAlignment =
                            Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(
                                    if (state.pauseBusy) {
                                        colors.surfaceContainerHigh
                                    } else {
                                        colors.primary
                                    }
                                )
                                .pointerInput(state.pauseBusy) {
                                    detectTapGestures(
                                        onTap = {
                                            if (!state.pauseBusy) {
                                                callbacks.onTogglePause()
                                            }
                                        }
                                    )
                                }
                                .semantics {
                                    role = Role.Button
                                    contentDescription = pauseLabel
                                    onClick {
                                        if (!state.pauseBusy) {
                                            callbacks.onTogglePause()
                                        }
                                        true
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (state.pauseBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(32.dp),
                                    color = colors.primary
                                )
                            } else {
                                Icon(
                                    imageVector = if (state.paused) {
                                        Icons.Filled.PlayArrow
                                    } else {
                                        Icons.Filled.Pause
                                    },
                                    contentDescription = null,
                                    tint = colors.onPrimary,
                                    modifier = Modifier.size(40.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(MashySpacing.xs))
                        FitText(
                            text = stringResource(
                                when {
                                    state.pauseBusy && state.paused ->
                                        R.string.live_resuming
                                    state.pauseBusy -> R.string.live_pausing
                                    state.paused -> R.string.live_resume
                                    else -> R.string.live_pause
                                }
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface
                        )
                    }
                    // R3a.1 hierarchy: pause is primary; End is
                    // outlined/tonal and discard lives inside
                    // the end sheet (its own confirm in the
                    // wrapper).
                    Box(Modifier.weight(1f)) {
                        SecondaryButton(
                            text = stringResource(
                                if (state.finishing) {
                                    R.string.live_finishing
                                } else {
                                    R.string.live_finish
                                }
                            ),
                            onClick = { setFinishConfirm(true) },
                            enabled = !state.finishing,
                            loading = state.finishing
                        )
                    }
                }
            }
        }
    }

    if (showFinishConfirm) {
        AppBottomSheet(onDismiss = { setFinishConfirm(false) }) {
            Text(
                text = stringResource(R.string.live_finish_confirm_title),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onSurface
            )
            Spacer(Modifier.height(MashySpacing.s))
            Text(
                text = stringResource(R.string.live_finish_confirm_body),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurfaceVariant
            )
            Spacer(Modifier.height(MashySpacing.xl))
            PrimaryButton(
                text = stringResource(R.string.live_finish_save),
                onClick = {
                    setFinishConfirm(false)
                    callbacks.onFinish()
                },
                enabled = !state.finishing,
                loading = state.finishing
            )
            Spacer(Modifier.height(MashySpacing.s))
            SecondaryButton(
                text = stringResource(R.string.live_discard_no_save),
                onClick = {
                    setFinishConfirm(false)
                    callbacks.onDiscardRequest()
                }
            )
            Spacer(Modifier.height(MashySpacing.s))
            TextButton(
                text = stringResource(R.string.common_cancel),
                onClick = { setFinishConfirm(false) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/**
 * Red SOS button: 2 s long-press with a visible progress
 * ring, then the existing SOS flow opens. TalkBack gets a
 * click action with the hold label. With no trusted contacts,
 * a tap opens the SOS setup card so the user can add one; it
 * never opens a send flow with nobody to alert.
 */
@Composable
private fun SosLongPressButton(
    contactsCount: Int,
    onTrigger: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val buttonSize = if (compact) 52.dp else 64.dp
    val colors = LocalMashyColors.current
    var pressing by remember { mutableStateOf(false) }
    var heldMs by remember { mutableLongStateOf(0L) }
    var triggered by remember { mutableStateOf(false) }
    var showHoldHint by remember { mutableStateOf(false) }
    val holdLabel = stringResource(R.string.live_sos_hold)
    val enabled = sosButtonEnabled(contactsCount)
    val addContactLabel = stringResource(R.string.r6_sos_add_contact_first)

    LaunchedEffect(pressing) {
        if (!pressing) {
            heldMs = 0L
            triggered = false
            return@LaunchedEffect
        }
        // FINAL-3 (FIX-M51 #5): measure the hold on the clock,
        // not by counting loop iterations — each delay(16) can
        // take far longer on a slow/janky device.
        val pressStartUptimeMs = SystemClock.uptimeMillis()
        while (pressing) {
            delay(16L)
            heldMs = SosLongPress.heldMs(
                pressStartUptimeMs, SystemClock.uptimeMillis()
            )
            if (SosLongPress.shouldTrigger(heldMs, triggered)) {
                triggered = true
                onTrigger()
            }
        }
    }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(buttonSize)
                .clip(CircleShape)
                .background(colors.error)
                .pointerInput(enabled) {
                    detectTapGestures(
                        onTap = {
                            if (enabled) showHoldHint = true else onTrigger()
                        },
                        onPress = {
                            if (enabled) {
                                pressing = true
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    pressing = false
                                }
                            }
                        }
                    )
                }
                .semantics {
                    role = Role.Button
                    contentDescription =
                        if (enabled) holdLabel else addContactLabel
                    onClick(label = if (enabled) holdLabel else addContactLabel) {
                        if (enabled) showHoldHint = true else onTrigger()
                        true
                    }
                    if (enabled) {
                        // TalkBack: same deliberate hold, no tap
                        // bypass (double-tap-and-hold).
                        onLongClick(label = holdLabel) {
                            onTrigger()
                            true
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(
                progress = { SosLongPress.progress(heldMs) },
                modifier = Modifier.size(buttonSize),
                color = colors.onError,
                trackColor = colors.onError.copy(alpha = 0.35f),
                strokeWidth = 5.dp
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = null,
                    tint = colors.onError,
                    modifier = Modifier.size(22.dp)
                )
                FitText(
                    text = stringResource(R.string.live_sos),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = colors.onError
                )
            }
        }
        if (!enabled || showHoldHint) {
            Spacer(Modifier.height(4.dp))
            FitText(
                text = if (enabled) holdLabel else addContactLabel,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurface,
                modifier = Modifier
                    .widthIn(max = 190.dp)
                    .background(colors.surface.copy(alpha = 0.9f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

/** Screenshot sample states, clearly labelled مثال/Example. */
internal fun liveWalkSampleState(
    arabic: Boolean,
    paused: Boolean = false,
    autoPaused: Boolean = false,
    gpsState: LiveGpsState = LiveGpsState.OK
): LiveWalkState = LiveWalkState(
    arabic = arabic,
    elapsedSec = 1_845L,
    distanceKm = 2.4,
    distanceIsGps = gpsState == LiveGpsState.OK,
    steps = 3_210,
    kcal = 141.0,
    paused = paused || autoPaused,
    autoPaused = autoPaused,
    gpsState = gpsState,
    contactsCount = 1,
    isSample = true
)
