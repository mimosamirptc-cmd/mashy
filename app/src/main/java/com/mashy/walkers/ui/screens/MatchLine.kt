package com.mashy.walkers.ui.screens

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.FirestoreRepository
import com.mashy.walkers.ui.design.FitText
import kotlinx.coroutines.CancellationException

/**
 * BZ2: live private match info for an accepted request.
 * Null while loading, when the doc does not exist (old
 * request), or on listener error — in every null case the
 * card shows the name only, never invented district/distance.
 */
@Composable
internal fun rememberMatchInfo(
    requestId: String,
    enabled: Boolean = true
): FirestoreRepository.MatchInfo? {
    var match by remember(requestId) {
        mutableStateOf<FirestoreRepository.MatchInfo?>(null)
    }
    LaunchedEffect(requestId, enabled) {
        if (!enabled || requestId.isBlank()) {
            match = null
            return@LaunchedEffect
        }
        try {
            AppContainer.firestoreRepository
                .observeMatchInfo(requestId)
                .collect { result ->
                    match = result.getOrNull()
                }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            match = null
        }
    }
    return match
}

/**
 * BZ2 accepted match line: "المعادي · حوالي ١٫٥ كم" — other
 * party's district (when known) + rounded distance. Renders
 * nothing when [line] is null (missing doc = name only).
 */
@Composable
internal fun AcceptedMatchLineText(
    line: BuddyViewModel.Companion.AcceptedMatchLine?,
    arabic: Boolean
) {
    if (line == null) return
    val distance = stringResource(
        R.string.bz2_approx_distance_fmt,
        formatApproxDistanceKm(line.approxDistanceKm, arabic)
    )
    FitText(
        text = if (line.district != null) {
            stringResource(
                R.string.bz2_match_line_fmt, line.district, distance
            )
        } else {
            distance
        },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        minScale = 0.55f
    )
}
