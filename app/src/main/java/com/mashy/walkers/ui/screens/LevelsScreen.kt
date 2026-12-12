package com.mashy.walkers.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.Levels
import com.mashy.walkers.ui.MashyCard
import com.mashy.walkers.ui.MashyScreenSidePadding
import com.mashy.walkers.ui.MashySectionGap
import com.mashy.walkers.ui.SectionTitle
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.LabelChip
import com.mashy.walkers.ui.design.StateKind
import com.mashy.walkers.ui.design.StateView
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.parseStrictIsoDate
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashySpacing
import kotlinx.coroutines.CancellationException

/**
 * Levels screen (L1, R5 stateless split): the 50-level XP
 * ladder, reached from the Me / Progress level card tap.
 *
 * XP comes only from the user's REAL stored totals — lifetime
 * km, total finished walks, longest streak — computed live
 * with [Levels.xpFor]. At 8.2 km / 0 walks / 0 streak the
 * screen reads 820 XP, level 3 "هاوي ٣" / "Amateur 3".
 *
 * All 50 levels are listed, grouped by the 11 milestone
 * titles (levels 1 / 5 / 10 / … / 50 each head their range),
 * the current level highlighted, thresholds in localised
 * digits. Past 50, Legend +N keeps going — the note under the
 * last group says so; the ladder never claims to end at 50.
 */
data class LevelsState(
    val arabic: Boolean = false,
    val loaded: Boolean = false,
    val loadError: Boolean = false,
    val xp: Long = 0,
    val currentLevelIndex: Int = 0,
    /** First visible LazyColumn item (screenshot current area). */
    val initialItemIndex: Int = 0,
    val isSample: Boolean = false
)

data class LevelsCallbacks(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {}
)

@Composable
fun LevelsScreen(navController: NavController) {
    val repository = AppContainer.repository
    val profile by repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"

    // ---- lifetime stats (same load as ProfileScreen) ----------------
    var lifetimeKm by remember { mutableStateOf(0.0) }
    var totalWalks by remember { mutableIntStateOf(0) }
    var streakLongest by remember { mutableIntStateOf(0) }
    var statsLoaded by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf(false) }
    var reloadToken by remember { mutableIntStateOf(0) }

    LaunchedEffect(reloadToken) {
        try {
            val rows = repository.lifetimeDailySteps()
                .filter { parseStrictIsoDate(it.date) != null }
            lifetimeKm = rows.sumOf { it.steps } * Constants.KM_PER_STEP
            totalWalks = repository.totalWalks()
            streakLongest = repository.computeStreak(rows).longestStreak
            statsLoaded = true
            loadError = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Honest error with retry (R5) instead of empty stats
            // that would read as level 1 with 0 XP.
            loadError = true
            statsLoaded = true
        }
    }

    // XP from the real stored totals only (best streak, so XP never drops).
    val xp = Levels.xpFor(lifetimeKm, totalWalks, streakLongest)
    val currentLevel = Levels.levelForXp(xp)

    LevelsContent(
        state = LevelsState(
            arabic = arabic,
            loaded = statsLoaded,
            loadError = loadError,
            xp = xp,
            currentLevelIndex = currentLevel.index
        ),
        callbacks = LevelsCallbacks(
            onBack = { navController.popBackStack() },
            onRetry = {
                loadError = false
                statsLoaded = false
                reloadToken++
            }
        )
    )
}

@Composable
fun LevelsContent(
    state: LevelsState,
    callbacks: LevelsCallbacks = LevelsCallbacks()
) {
    val colors = LocalMashyColors.current
    val arabic = state.arabic
    val currentIndex = state.currentLevelIndex
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = state.initialItemIndex
    )
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(
            horizontal = MashyScreenSidePadding,
            vertical = MashySpacing.l
        ),
        verticalArrangement = Arrangement.spacedBy(MashySectionGap)
    ) {
        item(key = "header") {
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
                    text = stringResource(R.string.lvl_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f)
                )
                if (state.isSample) {
                    LabelChip(
                        stringResource(R.string.design_catalog_example)
                    )
                }
            }
        }
        when {
            state.loadError -> item(key = "error") {
                StateView(
                    kind = StateKind.ERROR,
                    title = stringResource(R.string.r5_load_error_title),
                    body = stringResource(R.string.r5_load_error_body),
                    actionLabel = stringResource(R.string.common_retry),
                    onAction = callbacks.onRetry
                )
            }
            !state.loaded -> item(key = "loading") {
                StateView(
                    kind = StateKind.LOADING,
                    title = stringResource(R.string.common_loading)
                )
            }
            else -> {
                item(key = "how_xp") {
                    MashyCard(modifier = Modifier.fillMaxWidth()) {
                        FitText(
                            text = stringResource(R.string.lvl_how_xp_works),
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.onSurface
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.lvl_rule_distance),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurface
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.lvl_rule_walk),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurface
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.lvl_rule_streak),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurface
                        )
                        Spacer(Modifier.height(12.dp))
                        FitText(
                            text = stringResource(
                                R.string.prof_level_fmt,
                                formatNum(currentIndex + 1, arabic),
                                Levels.levelName(currentIndex, arabic)
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface,
                            minScale = 0.55f
                        )
                        FitText(
                            text = stringResource(
                                R.string.lvl_xp_fmt,
                                formatNum(state.xp, arabic)
                            ),
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.primary,
                            minScale = 0.55f
                        )
                    }
                }
                // All 50 levels, grouped by the 11 milestone titles:
                // each title level heads its range up to the next title.
                val titleLevels = Levels.TITLE_LEVELS
                for ((groupPos, firstDisplayed) in
                    titleLevels.withIndex()) {
                    val lastDisplayed = if (groupPos + 1 <
                        titleLevels.size
                    ) {
                        titleLevels[groupPos + 1] - 1
                    } else {
                        Levels.THRESHOLDS_XP.size
                    }
                    item(key = "title_$firstDisplayed") {
                        SectionTitle(
                            text = stringResource(
                                R.string.lvl_group_section_fmt,
                                stringResource(
                                    Levels.titleNameResId(firstDisplayed)
                                ),
                                formatNum(firstDisplayed, arabic),
                                formatNum(lastDisplayed, arabic)
                            )
                        )
                    }
                    item(key = "levels_$firstDisplayed") {
                        MashyCard(modifier = Modifier.fillMaxWidth()) {
                            for (index in (firstDisplayed - 1)..
                                (lastDisplayed - 1)) {
                                LevelRow(
                                    index = index,
                                    currentIndex = currentIndex,
                                    arabic = arabic
                                )
                                if (index < lastDisplayed - 1) {
                                    Spacer(Modifier.height(12.dp))
                                }
                            }
                            if (lastDisplayed ==
                                Levels.THRESHOLDS_XP.size
                            ) {
                                Spacer(Modifier.height(12.dp))
                                // Past level 50 the current level has
                                // no row; highlight the endless note.
                                val pastFifty = currentIndex >=
                                    Levels.THRESHOLDS_XP.size
                                Text(
                                    text = stringResource(
                                        R.string.lvl_endless_note
                                    ),
                                    style = MaterialTheme
                                        .typography.bodyMedium,
                                    fontWeight = if (pastFifty) {
                                        FontWeight.Bold
                                    } else {
                                        FontWeight.Normal
                                    },
                                    color = if (pastFifty) {
                                        colors.primary
                                    } else {
                                        colors.onSurface
                                    },
                                    modifier = if (pastFifty) {
                                        Modifier
                                            .background(
                                                colors.primaryContainer,
                                                RoundedCornerShape(12.dp)
                                            )
                                            .padding(
                                                horizontal = 12.dp,
                                                vertical = 8.dp
                                            )
                                    } else {
                                        Modifier
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Screenshot sample states, clearly labelled مثال/Example. */
internal fun levelsSampleState(
    arabic: Boolean,
    currentArea: Boolean = false
): LevelsState = LevelsState(
    arabic = arabic,
    loaded = true,
    xp = if (currentArea) 31_500 else 820,
    currentLevelIndex = if (currentArea) 13 else 2,
    // Items: header, how_xp, then 2 per title group. Level 14
    // sits in the title-10 group (group position 2), whose card
    // item index is 2 + 2*2 + 1 = 7.
    initialItemIndex = if (currentArea) 7 else 0,
    isSample = true
)

/**
 * One level of the ladder: displayed number badge, name + km threshold,
 * XP threshold in its own fixed-width right-aligned column, and a
 * fixed-width check slot so the XP column lines up in every row
 * whether the level is reached or not.
 *
 * - Current level: filled primaryContainer treatment (and a check:
 *   the current threshold is met, so it counts as reached).
 * - Reached (index < current): check icon (Icons.Filled.Check, already
 *   used in StepsScreen).
 * - Unreached: greyed (alpha 0.6), no lock icon — no lock icon exists
 *   in the codebase, so greyed text only, no new icon dependency.
 */
@Composable
private fun LevelRow(index: Int, currentIndex: Int, arabic: Boolean) {
    val isCurrent = index == currentIndex
    val isReached = index <= currentIndex
    val contentColor = if (isCurrent) MaterialTheme.colorScheme.onPrimaryContainer
    else if (isReached) MaterialTheme.colorScheme.onSurface
    else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (isReached) 1f else 0.6f)
            .then(
                if (isCurrent) {
                    Modifier
                        .background(
                            MaterialTheme.colorScheme.primaryContainer,
                            RoundedCornerShape(12.dp)
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                } else {
                    // Same horizontal padding as the current row, so
                    // the badge/XP columns line up in every row.
                    Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                }
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Displayed level number (index + 1).
        Box(
            modifier = Modifier
                .size(28.dp)
                .background(
                    if (isCurrent) MaterialTheme.colorScheme.primary
                    else if (isReached) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant,
                    CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = formatNum(index + 1, arabic),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
                color = if (isCurrent) MaterialTheme.colorScheme.onPrimary
                else if (isReached) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            // D12: the level name shrinks to fit, never truncates.
            FitText(
                text = Levels.levelName(index, arabic),
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (isCurrent) FontWeight.Bold
                    else FontWeight.Normal
                ),
                color = contentColor,
                minScale = 0.5f
            )
            val titleResId = Levels.titleNameResId(index + 1)
            FitText(
                // Milestone title where one exists, else km equivalent.
                text = if (titleResId != 0) stringResource(titleResId)
                else formatKm(Levels.thresholdKm(index), arabic) +
                    " " + stringResource(R.string.common_km),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                minScale = 0.5f
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        // XP threshold column: fixed width, right-aligned, bold — the
        // growing gaps stay visibly aligned.
        FitText(
            text = stringResource(
                R.string.lvl_xp_fmt,
                formatNum(Levels.thresholdXp(index), arabic)
            ),
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.Bold
            ),
            color = contentColor,
            textAlign = TextAlign.End,
            minScale = 0.5f,
            modifier = Modifier.width(96.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        // Fixed-width check slot: always reserved, so the XP column
        // ends at the same x in every row, reached or not.
        Box(
            modifier = Modifier.size(24.dp),
            contentAlignment = Alignment.Center
        ) {
            if (isReached) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
