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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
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
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.parseStrictIsoDate
import kotlinx.coroutines.CancellationException

/**
 * Levels screen (L1): the 50-level XP ladder, reached ONLY from the
 * Profile level header tap.
 *
 * XP comes only from the user's REAL stored totals — lifetime km,
 * total finished walks, longest streak — computed live with
 * [Levels.xpFor]. At 8.2 km / 0 walks / 0 streak the screen reads
 * 820 XP, level 3 "هاوي ٣" / "Amateur 3".
 *
 * All 50 levels are listed, sectioned by the 5 groups (Amateur
 * 1–10 … Legend 41–50), current level highlighted, XP threshold in
 * its own column; milestone title (levels 1/5/…/50) as the row
 * subtitle where one exists. Past 50, Legend +N keeps going — the
 * note under the Legend card says so; the ladder never claims to
 * end at 50.
 */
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

    LaunchedEffect(Unit) {
        try {
            val rows = repository.lifetimeDailySteps()
                .filter { parseStrictIsoDate(it.date) != null }
            lifetimeKm = rows.sumOf { it.steps } * Constants.KM_PER_STEP
            totalWalks = repository.totalWalks()
            streakLongest = repository.computeStreak(rows).longestStreak
            statsLoaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Same safety net as Profile: fall back to empty stats
            // instead of crashing on a corrupt restored backup.
            lifetimeKm = 0.0
            totalWalks = 0
            streakLongest = 0
            statsLoaded = true
        }
    }

    // XP from the real stored totals only (best streak, so XP never drops).
    val xp = Levels.xpFor(lifetimeKm, totalWalks, streakLongest)
    val currentLevel = Levels.levelForXp(xp)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MashyScreenSidePadding),
        // Defect 8: the shared 20dp section rhythm.
        verticalArrangement = Arrangement.spacedBy(MashySectionGap)
    ) {
        // Header with back — same pattern as HistoryScreen / StepsScreen.
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.back)
                )
            }
            Text(
                text = stringResource(R.string.lvl_title),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }

        if (!statsLoaded) {
            Spacer(modifier = Modifier.height(48.dp))
            CircularProgressIndicator()
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.common_loading),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        } else {
            // ---- How XP works + where he stands ----
            MashyCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.lvl_how_xp_works),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.lvl_rule_distance),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.lvl_rule_walk),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.lvl_rule_streak),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(12.dp))
                val currentLevelName = Levels.levelName(currentLevel.index, arabic)
                Text(
                    text = stringResource(
                        R.string.prof_level_fmt,
                        formatNum(currentLevel.index + 1, arabic),
                        currentLevelName
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(
                        R.string.lvl_xp_fmt,
                        formatNum(xp, arabic)
                    ),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // ---- All 50 levels, sectioned by the 5 groups ----
            for (group in 0..4) {
                val firstDisplayed = group * 10 + 1
                val lastDisplayed = group * 10 + 10
                SectionTitle(
                    text = stringResource(
                        R.string.lvl_group_section_fmt,
                        stringResource(Levels.groupNameResId(firstDisplayed)),
                        formatNum(firstDisplayed, arabic),
                        formatNum(lastDisplayed, arabic)
                    )
                )
                MashyCard(modifier = Modifier.fillMaxWidth()) {
                    for (index in (firstDisplayed - 1)..(lastDisplayed - 1)) {
                        LevelRow(index = index, currentIndex = currentLevel.index, arabic = arabic)
                        if (index < lastDisplayed - 1) Spacer(modifier = Modifier.height(12.dp))
                    }
                    if (group == 4) {
                        Spacer(modifier = Modifier.height(12.dp))
                        // Past level 50 the current level has no row;
                        // highlight the endless note instead.
                        val pastFifty = currentLevel.index >= 50
                        Text(
                            text = stringResource(R.string.lvl_endless_note),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (pastFifty) FontWeight.Bold else FontWeight.Normal,
                            color = if (pastFifty) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface,
                            modifier = if (pastFifty) {
                                Modifier
                                    .background(
                                        MaterialTheme.colorScheme.primaryContainer,
                                        RoundedCornerShape(12.dp)
                                    )
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            } else Modifier
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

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
            Text(
                text = Levels.levelName(index, arabic),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                color = contentColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            val titleResId = Levels.titleNameResId(index + 1)
            Text(
                // Milestone title where one exists, else km equivalent.
                text = if (titleResId != 0) stringResource(titleResId)
                else formatKm(Levels.thresholdKm(index), arabic) +
                    " " + stringResource(R.string.common_km),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        // XP threshold column: fixed width, right-aligned, bold — the
        // growing gaps stay visibly aligned.
        Text(
            text = stringResource(
                R.string.lvl_xp_fmt,
                formatNum(Levels.thresholdXp(index), arabic)
            ),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = contentColor,
            textAlign = TextAlign.End,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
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
