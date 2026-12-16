package com.mashy.walkers.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mashy.walkers.R
import com.mashy.walkers.ui.ErrorText
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.LabelChip
import com.mashy.walkers.ui.design.MapOverlayCard
import com.mashy.walkers.ui.design.PrimaryButton
import com.mashy.walkers.ui.design.SecondaryButton
import com.mashy.walkers.ui.design.StateKind
import com.mashy.walkers.ui.design.StateView
import com.mashy.walkers.ui.formatDuration
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashySpacing

/** Which Walk Now screen state the wrapper resolved. */
enum class WalkNowPhase {
    SIGN_IN, LOAD_ERROR, OFFLINE, LOADING, GONE,
    SEARCHING, NO_ONE_YET, ACCEPTED, EXPIRED,
    CANCELLED, COMPLETED, LOCATION_UNAVAILABLE
}

/**
 * R3a Walk Now (design 5.4): full-bleed map + MapOverlayCard
 * with searching (timer) / accepted / expired / cancelled
 * states and إلغاء. Accepted expands with the real name +
 * district + approximate distance from the geohash cell
 * (labelled تقريبًا) — never exact coordinates, never fake
 * walkers or fake acceptance. Stateless: the wrapper owns
 * Firestore observation, location, auto-cancel on leave and
 * the cancel transaction; [mapContent] is the real tile map
 * (attribution at its top, never covered by the card).
 */
data class WalkNowState(
    val arabic: Boolean = false,
    val phase: WalkNowPhase = WalkNowPhase.LOADING,
    val rangeKm: Int = 3,
    val searchingElapsedSec: Long = 0L,
    val accepterName: String = "",
    val district: String = "",
    val approxDistanceKm: Double? = null,
    val pushOptedIn: Boolean = false,
    val pushConfigured: Boolean = false,
    // False by default (fail-safe): without the notification
    // permission nothing can alert while Mashy is closed, so
    // the push note must not claim it can (same gate as
    // BuddyScreen). The wrapper passes the real permission.
    val notificationsGranted: Boolean = false,
    val cancelling: Boolean = false,
    val offline: Boolean = false,
    val cancelError: Boolean = false,
    // BZ2.1 re-test: false when the viewer is the accepter
    // (title "إنت قبلت الطلب ده", never "اتقبل طلبك").
    val viewerIsCreator: Boolean = true,
    val isSample: Boolean = false
)

data class WalkNowCallbacks(
    val onBack: () -> Unit = {},
    val onOpenChat: () -> Unit = {},
    val onCancelRequest: () -> Unit = {},
    val onTryAgain: () -> Unit = {},
    val onRetryLoad: () -> Unit = {},
    val onRetryLocation: () -> Unit = {},
    val onOpenLocationSettings: () -> Unit = {},
    val onSignIn: () -> Unit = {}
)

@Composable
fun WalkNowContent(
    state: WalkNowState,
    callbacks: WalkNowCallbacks = WalkNowCallbacks(),
    mapContent: @Composable () -> Unit
) {
    val colors = LocalMashyColors.current
    val arabic = state.arabic

    Column(
        Modifier
            .fillMaxSize()
            .background(colors.background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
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
                text = stringResource(
                    when (state.phase) {
                        WalkNowPhase.ACCEPTED ->
                            R.string.walknow_title_accepted
                        WalkNowPhase.EXPIRED, WalkNowPhase.CANCELLED,
                        WalkNowPhase.COMPLETED, WalkNowPhase.GONE ->
                            R.string.walknow_title_done
                        WalkNowPhase.LOCATION_UNAVAILABLE ->
                            R.string.walknow_title_location
                        WalkNowPhase.OFFLINE ->
                            R.string.walknow_title_offline
                        WalkNowPhase.SIGN_IN ->
                            R.string.walknow_title_signin
                        WalkNowPhase.LOAD_ERROR ->
                            R.string.walknow_title_error
                        WalkNowPhase.LOADING ->
                            R.string.walknow_title_loading
                        else -> R.string.walknow_title_searching
                    }
                ),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (state.isSample) {
                LabelChip(stringResource(R.string.design_catalog_example))
            }
        }

        when (state.phase) {
            WalkNowPhase.SIGN_IN -> SignInGate(
                onSignIn = callbacks.onSignIn
            )
            WalkNowPhase.OFFLINE -> Column(
                Modifier.padding(MashySpacing.screenMargin)
            ) {
                StateView(
                    kind = StateKind.OFFLINE,
                    title = stringResource(R.string.walknow_offline_title),
                    body = stringResource(R.string.walknow_offline_body),
                    actionLabel = stringResource(R.string.common_retry),
                    onAction = callbacks.onRetryLoad
                )
            }
            WalkNowPhase.LOAD_ERROR -> Column(
                Modifier.padding(MashySpacing.screenMargin),
                verticalArrangement = Arrangement.spacedBy(
                    MashySpacing.cardGap
                )
            ) {
                StateView(
                    kind = StateKind.ERROR,
                    title = stringResource(
                        R.string.buddy_search_load_error
                    ),
                    actionLabel = stringResource(R.string.common_retry),
                    onAction = callbacks.onRetryLoad
                )
                SecondaryButton(
                    text = stringResource(R.string.back),
                    onClick = callbacks.onBack
                )
            }
            WalkNowPhase.LOADING -> Row(
                modifier = Modifier.padding(MashySpacing.screenMargin),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(
                    MashySpacing.s
                )
            ) {
                CircularProgressIndicator(Modifier.size(20.dp))
                FitText(
                    text = stringResource(R.string.loading),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurface
                )
            }
            WalkNowPhase.GONE -> Column(
                Modifier.padding(MashySpacing.screenMargin),
                verticalArrangement = Arrangement.spacedBy(
                    MashySpacing.cardGap
                )
            ) {
                StateView(
                    kind = StateKind.EMPTY,
                    title = stringResource(R.string.buddy_search_gone)
                )
                SecondaryButton(
                    text = stringResource(R.string.back),
                    onClick = callbacks.onBack
                )
            }
            else -> {
                // Full-bleed map + floating overlay card. The
                // card is capped at 75% so the map attribution
                // at the top can never be covered.
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    Box(Modifier.fillMaxSize()) { mapContent() }
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .heightIn(max = 560.dp)
                            .padding(MashySpacing.m)
                            .verticalScroll(rememberScrollState())
                    ) {
                        MapOverlayCard(attribution = "") {
                            WalkNowCardBody(state, callbacks)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WalkNowCardBody(
    state: WalkNowState,
    callbacks: WalkNowCallbacks
) {
    val colors = LocalMashyColors.current
    val arabic = state.arabic
    Column(
        verticalArrangement = Arrangement.spacedBy(MashySpacing.cardGap)
    ) {
        // Real BZ range: geohash filter, district + approx
        // distance only — no fake values, no exact location.
        // Searching states only (not accepted/expired/etc).
        if (state.phase == WalkNowPhase.SEARCHING ||
            state.phase == WalkNowPhase.NO_ONE_YET
        ) Text(
            text = stringResource(
                R.string.walknow_range_real_fmt,
                formatNum(state.rangeKm, arabic)
            ),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant
        )

        when (state.phase) {
            WalkNowPhase.SEARCHING, WalkNowPhase.NO_ONE_YET -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(
                        MashySpacing.s
                    )
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp))
                    Text(
                        text = stringResource(
                            R.string.buddy_search_searching
                        ),
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                }
                FitText(
                    text = stringResource(
                        R.string.walknow_searching_for_fmt,
                        formatDuration(state.searchingElapsedSec, arabic)
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
                if (state.offline) {
                    Text(
                        text = stringResource(
                            R.string.walknow_offline_searching
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.error
                    )
                }
                Text(
                    text = stringResource(
                        R.string.buddy_search_leave_cancels
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
                // Push note gated on the notification
                // permission, exactly like BuddyScreen: the
                // closed-app claim is only made when alerts
                // can actually arrive.
                Text(
                    text = stringResource(
                        if (state.notificationsGranted) {
                            R.string.buddy_push_note
                        } else {
                            R.string.buddy_push_note_no_permission
                        }
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
                if (state.phase == WalkNowPhase.NO_ONE_YET) {
                    FitText(
                        text = stringResource(
                            R.string.buddy_search_no_one_yet
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.onSurface
                    )
                    PrimaryButton(
                        text = stringResource(R.string.walknow_try_again),
                        onClick = callbacks.onTryAgain
                    )
                }
                SecondaryButton(
                    text = stringResource(R.string.common_cancel),
                    onClick = callbacks.onCancelRequest,
                    enabled = !state.cancelling,
                    loading = state.cancelling
                )
            }
            WalkNowPhase.ACCEPTED -> {
                // BZ2.1: "اتقبل طلبك" + the accepter line —
                // no gendered verb.
                FitText(
                    text = stringResource(
                        if (state.viewerIsCreator) {
                            R.string.buddy_accepted_title
                        } else {
                            R.string.buddy_accepted_title_by_me
                        }
                    ),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface,
                    minScale = 0.6f
                )
                // BZ2.1: "سارة · المعادي · حوالي ١٫٥ كم منك"
                // from the private match doc; missing doc =
                // name only.
                val approx = state.approxDistanceKm
                if (approx != null) {
                    AcceptedMatchLineText(
                        line = BuddyViewModel.Companion
                            .AcceptedMatchLine(
                                district = state.district
                                    .takeIf { it.isNotBlank() },
                                approxDistanceKm = approx,
                                name = state.accepterName
                                    .takeIf { it.isNotBlank() },
                                viewerIsCreator =
                                    state.viewerIsCreator
                            ),
                        arabic = arabic
                    )
                } else if (state.accepterName.isNotBlank()) {
                    FitText(
                        text = state.accepterName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        minScale = 0.55f
                    )
                }
                PrimaryButton(
                    text = stringResource(
                        R.string.buddy_search_open_chat
                    ),
                    onClick = callbacks.onOpenChat
                )
                SecondaryButton(
                    text = stringResource(R.string.back),
                    onClick = callbacks.onBack
                )
            }
            WalkNowPhase.EXPIRED -> {
                FitText(
                    text = stringResource(R.string.buddy_search_no_one_yet),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface
                )
                Text(
                    text = stringResource(R.string.buddy_search_expired),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
                PrimaryButton(
                    text = stringResource(R.string.walknow_try_again),
                    onClick = callbacks.onTryAgain
                )
                SecondaryButton(
                    text = stringResource(R.string.common_cancel),
                    onClick = callbacks.onBack
                )
            }
            WalkNowPhase.CANCELLED -> {
                FitText(
                    text = stringResource(R.string.buddy_search_cancelled),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface
                )
                SecondaryButton(
                    text = stringResource(R.string.back),
                    onClick = callbacks.onBack
                )
            }
            WalkNowPhase.COMPLETED -> {
                FitText(
                    text = stringResource(R.string.buddy_search_completed),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface
                )
                SecondaryButton(
                    text = stringResource(R.string.back),
                    onClick = callbacks.onBack
                )
            }
            WalkNowPhase.LOCATION_UNAVAILABLE -> {
                FitText(
                    text = stringResource(
                        R.string.buddy_search_location_unavailable
                    ),
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface,
                    minScale = 0.6f
                )
                PrimaryButton(
                    text = stringResource(
                        R.string.walknow_location_settings
                    ),
                    onClick = callbacks.onOpenLocationSettings
                )
                SecondaryButton(
                    text = stringResource(R.string.common_retry),
                    onClick = callbacks.onRetryLocation
                )
                SecondaryButton(
                    text = stringResource(R.string.common_cancel),
                    onClick = callbacks.onCancelRequest,
                    enabled = !state.cancelling,
                    loading = state.cancelling
                )
            }
            else -> Unit
        }

        if (state.cancelError) {
            ErrorText(stringResource(R.string.dt2_buddy_cancel_error))
        }
    }
}

/** Screenshot sample states, clearly labelled مثال/Example. */
internal fun walkNowSampleState(
    arabic: Boolean,
    phase: WalkNowPhase
): WalkNowState = WalkNowState(
    arabic = arabic,
    phase = phase,
    rangeKm = 3,
    searchingElapsedSec = 95L,
    accepterName = if (arabic) "سارة" else "Sara",
    // BZ2 sample match line, labelled مثال/Example above.
    district = if (arabic) "المعادي" else "Maadi",
    approxDistanceKm = 1.5,
    pushOptedIn = false,
    pushConfigured = false,
    // Labelled example: shows the granted-permission note.
    notificationsGranted = true,
    isSample = true
)
