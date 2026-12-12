package com.mashy.walkers.ui.screens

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mashy.walkers.R
import com.mashy.walkers.data.ChallengeEntity
import com.mashy.walkers.data.Levels
import com.mashy.walkers.data.MonthlyGoal
import com.mashy.walkers.ui.design.BannerTone
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.InlineBanner
import com.mashy.walkers.ui.design.LabelChip
import com.mashy.walkers.ui.design.ListRow
import com.mashy.walkers.ui.design.PrimaryButton
import com.mashy.walkers.ui.design.ProgressRing
import com.mashy.walkers.ui.design.SecondaryButton
import com.mashy.walkers.ui.design.StateKind
import com.mashy.walkers.ui.design.StateView
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashySpacing

/**
 * R5 "تقدّمي" (design section 8): level card (tap opens
 * Levels, XP explanation beside the bar), streak card + metal
 * rank, monthly-goal ring (editable 10..31, default 20), my
 * challenges, badges grid (earned in colour, the rest grey,
 * counter against the REAL fixed badge count from
 * [Levels.allFixedBadges] — 40, not the 29 in the old design
 * text), then history/reports entries and the walk-history
 * section the wrapper passes in. Stateless.
 */
data class ProgressState(
    val arabic: Boolean = false,
    val loaded: Boolean = false,
    val loadError: Boolean = false,
    val offline: Boolean = false,
    val signedOut: Boolean = false,
    val xp: Long = 0,
    val levelIndex: Int = 0,
    val levelFraction: Float = 0f,
    val xpToNext: Long = 0,
    val streakNow: Int = 0,
    val streakLongest: Int = 0,
    /** Null = still loading; only joined challenges are shown. */
    val challenges: List<ChallengeEntity>? = null,
    val earnedBadgeIds: Set<String> = emptySet(),
    val monthlyGoalDays: Int = MonthlyGoal.DEFAULT_DAYS,
    /** Goal days already hit this month (real daily rows). */
    val monthlyGoalDone: Int = 0,
    val isSample: Boolean = false
)

data class ProgressCallbacks(
    val onBack: () -> Unit = {},
    val onOpenLevels: () -> Unit = {},
    val onOpenChallenges: () -> Unit = {},
    val onOpenHistory: () -> Unit = {},
    val onOpenReports: () -> Unit = {},
    val onEditMonthlyGoal: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onSignIn: () -> Unit = {}
)

@Composable
fun ProgressContent(
    state: ProgressState,
    callbacks: ProgressCallbacks = ProgressCallbacks(),
    historyContent: @Composable () -> Unit = {}
) {
    val colors = LocalMashyColors.current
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
                text = stringResource(R.string.r5_progress_title),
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
                LevelCardContent(
                    arabic = state.arabic,
                    xp = state.xp,
                    levelIndex = state.levelIndex,
                    levelFraction = state.levelFraction,
                    xpToNext = state.xpToNext,
                    onClick = callbacks.onOpenLevels
                )
                StreakCardContent(
                    arabic = state.arabic,
                    streakNow = state.streakNow,
                    streakLongest = state.streakLongest
                )
                MonthlyGoalCardContent(
                    arabic = state.arabic,
                    goalDays = state.monthlyGoalDays,
                    doneDays = state.monthlyGoalDone,
                    onEdit = callbacks.onEditMonthlyGoal
                )
                ChallengesCardContent(state, callbacks)
                BadgesSectionContent(
                    arabic = state.arabic,
                    earnedBadgeIds = state.earnedBadgeIds
                )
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
                DesignCard {
                    ListRow(
                        title = stringResource(R.string.r5_history_entry),
                        onClick = callbacks.onOpenHistory,
                        trailing = {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                tint = colors.onSurfaceVariant
                            )
                        }
                    )
                    ListRow(
                        title = stringResource(R.string.r5_reports_entry),
                        onClick = callbacks.onOpenReports,
                        trailing = {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                tint = colors.onSurfaceVariant
                            )
                        }
                    )
                }
                historyContent()
            }
        }
    }
}

/**
 * Monthly goal ring: goal days hit this month against the
 * editable goal (10..31, default 20). The ring and the copy
 * both read [goalDays] — the old hard-coded 20 is gone.
 */
@Composable
internal fun MonthlyGoalCardContent(
    arabic: Boolean,
    goalDays: Int,
    doneDays: Int,
    onEdit: () -> Unit
) {
    val colors = LocalMashyColors.current
    val goal = MonthlyGoal.clamp(goalDays)
    val done = doneDays.coerceAtLeast(0)
    DesignCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProgressRing(
                progress = if (goal > 0) {
                    (done.toFloat() / goal.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                },
                size = 96.dp,
                strokeWidth = 10.dp,
                contentDescription = stringResource(
                    R.string.r5_monthly_done_fmt,
                    formatNum(done, arabic),
                    formatNum(goal, arabic)
                )
            ) {
                FitText(
                    text = stringResource(
                        R.string.r5_monthly_done_fmt,
                        formatNum(done, arabic),
                        formatNum(goal, arabic)
                    ),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = colors.onSurface,
                    minScale = 0.5f,
                    modifier = Modifier.padding(horizontal = MashySpacing.s)
                )
            }
            Spacer(Modifier.width(MashySpacing.l))
            Column(Modifier.weight(1f)) {
                FitText(
                    text = stringResource(R.string.r5_monthly_goal_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface
                )
                Text(
                    text = stringResource(R.string.r5_monthly_goal_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
                FitText(
                    text = pluralStringResource(
                        R.plurals.r5_monthly_goal_days_fmt,
                        goal,
                        formatNum(goal, arabic)
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    minScale = 0.55f
                )
            }
        }
        Spacer(Modifier.height(MashySpacing.m))
        SecondaryButton(
            text = stringResource(R.string.r5_monthly_goal_edit),
            onClick = onEdit
        )
    }
}

@Composable
private fun ChallengesCardContent(
    state: ProgressState,
    callbacks: ProgressCallbacks
) {
    val colors = LocalMashyColors.current
    DesignCard {
        FitText(
            text = stringResource(R.string.r5_challenges_title),
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface
        )
        Spacer(Modifier.height(MashySpacing.s))
        val challenges = state.challenges
        when {
            challenges == null -> Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = colors.primary
                )
                Spacer(Modifier.width(MashySpacing.s))
                FitText(
                    text = stringResource(R.string.common_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
            }
            challenges.isEmpty() -> Text(
                text = stringResource(R.string.r5_challenges_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
            else -> {
                // D19: only challenges actually joined ever show.
                for (challenge in challenges) {
                    ListRow(
                        title = challengeDisplayTitle(
                            challenge, state.arabic
                        ),
                        onClick = callbacks.onOpenChallenges,
                        trailing = {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                tint = colors.onSurfaceVariant
                            )
                        }
                    )
                }
            }
        }
        Spacer(Modifier.height(MashySpacing.m))
        SecondaryButton(
            text = stringResource(R.string.r5_challenges_open),
            onClick = callbacks.onOpenChallenges
        )
    }
}

/**
 * Badges grid: earned in colour, the rest grey, counter
 * "X من 40" against the real fixed list (11 title + 10 streak
 * + 12 km + 7 walks). Endless generated tiers beyond the fixed
 * list never inflate the counter.
 */
@Composable
internal fun BadgesSectionContent(
    arabic: Boolean,
    earnedBadgeIds: Set<String>
) {
    val colors = LocalMashyColors.current
    val allBadges = Levels.allFixedBadges(arabic)
    val earnedFixedCount = allBadges.count { it.id in earnedBadgeIds }
    Column {
        FitText(
            text = stringResource(R.string.prof_badges),
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface
        )
        FitText(
            text = pluralStringResource(
                R.plurals.r5_badges_counter_fmt,
                earnedFixedCount,
                formatNum(earnedFixedCount, arabic),
                formatNum(allBadges.size, arabic)
            ),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            minScale = 0.55f
        )
        Spacer(Modifier.height(MashySpacing.s))
        for (row in allBadges.chunked(3)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(
                    MashySpacing.s
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                for (badge in row) {
                    val earned = badge.id in earnedBadgeIds
                    Box(Modifier.weight(1f)) {
                        DesignCard(
                            containerColor = if (earned) {
                                colors.primaryContainer
                            } else {
                                colors.surfaceContainer
                            }
                        ) {
                            Icon(
                                if (earned) {
                                    Icons.Outlined.EmojiEvents
                                } else {
                                    Icons.Outlined.Lock
                                },
                                contentDescription = null,
                                tint = if (earned) {
                                    colors.primary
                                } else {
                                    Color.Gray
                                },
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.height(MashySpacing.xs))
                            FitText(
                                text = badgeName(badge),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (earned) {
                                    colors.onPrimaryContainer
                                } else {
                                    Color.Gray
                                },
                                minScale = 0.5f
                            )
                            Text(
                                text = if (earned) {
                                    badgeDescription(badge)
                                } else {
                                    stringResource(R.string.prof_locked)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (earned) {
                                    colors.onPrimaryContainer
                                } else {
                                    Color.Gray
                                }
                            )
                            if (badge.id.startsWith("streak-")) {
                                val rankResId =
                                    Levels.streakMetalRankResId(badge.qty)
                                if (rankResId != 0) {
                                    FitText(
                                        text = stringResource(rankResId),
                                        style = MaterialTheme
                                            .typography.labelSmall,
                                        color = if (earned) {
                                            colors.onPrimaryContainer
                                        } else {
                                            Color.Gray
                                        },
                                        minScale = 0.55f
                                    )
                                }
                            }
                        }
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(MashySpacing.s))
        }
    }
}

/** Badge name via the resId + qty contract (see Levels.Badge). */
@Composable
private fun badgeName(badge: Levels.Badge): String =
    if (badge.nameResId != 0) {
        if (badge.qty != 0) {
            pluralStringResource(badge.nameResId, badge.qty, badge.arg)
        } else {
            stringResource(badge.nameResId, badge.arg)
        }
    } else {
        badge.name
    }

@Composable
private fun badgeDescription(badge: Levels.Badge): String =
    if (badge.descResId != 0) {
        if (badge.qty != 0) {
            pluralStringResource(badge.descResId, badge.qty, badge.arg)
        } else {
            stringResource(badge.descResId, badge.arg)
        }
    } else {
        badge.description
    }

/** Screenshot sample state, clearly labelled مثال/Example. */
internal fun progressSampleState(arabic: Boolean): ProgressState =
    ProgressState(
        arabic = arabic,
        loaded = true,
        xp = 820,
        levelIndex = 2,
        levelFraction = 0.2f,
        xpToNext = 680,
        streakNow = 5,
        streakLongest = 12,
        challenges = listOf(
            ChallengeEntity(
                id = 1,
                title = if (arabic) "تحدي الأسبوع" else "Weekly challenge",
                startDate = "2026-12-07",
                endDate = "2026-12-13",
                joined = true
            )
        ),
        earnedBadgeIds = setOf(
            "title-1", "streak-3", "km-1", "km-5", "walks-1"
        ),
        monthlyGoalDays = 20,
        monthlyGoalDone = 9,
        isSample = true
    )
