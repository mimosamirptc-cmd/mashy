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
 * challenges, badges preview (R5.1: earned first, up to 6,
 * then "كل الشارات (٥ من ٤٠)" opens the Badges screen with all
 * 40 in sections), then history/reports entries and the
 * walk-history section the wrapper passes in. Stateless.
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
    val onOpenBadges: () -> Unit = {},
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
                BadgesPreviewSectionContent(
                    arabic = state.arabic,
                    earnedBadgeIds = state.earnedBadgeIds,
                    onOpenBadges = callbacks.onOpenBadges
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
 * Badges preview on Progress (R5.1): earned badges first, up
 * to 6, counter against the real fixed list (11 title + 10
 * streak + 12 km + 7 walks = 40; endless generated tiers never
 * inflate it), then "كل الشارات (٥ من ٤٠)" / "All badges (5 of
 * 40)" opens the Badges screen. Earned in colour, locked grey.
 */
@Composable
internal fun BadgesPreviewSectionContent(
    arabic: Boolean,
    earnedBadgeIds: Set<String>,
    onOpenBadges: () -> Unit = {}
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
        BadgeGrid(
            badges = Levels.badgePreview(allBadges, earnedBadgeIds),
            earnedBadgeIds = earnedBadgeIds
        )
        Spacer(Modifier.height(MashySpacing.s))
        SecondaryButton(
            text = stringResource(
                R.string.r5_all_badges_fmt,
                formatNum(earnedFixedCount, arabic),
                formatNum(allBadges.size, arabic)
            ),
            onClick = onOpenBadges
        )
    }
}

/** Badges screen state (R5.1), stateless like Progress. */
data class BadgesState(
    val arabic: Boolean = false,
    val loaded: Boolean = false,
    val loadError: Boolean = false,
    val earnedBadgeIds: Set<String> = emptySet(),
    val isSample: Boolean = false
)

data class BadgesCallbacks(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {}
)

/**
 * Badges screen (R5.1): all 40 fixed badges in sections —
 * الألقاب / السلسلة / المسافة / المشيات (Titles / Streak /
 * Distance / Walks) — earned first within each section.
 * Reached from Progress's "كل الشارات" button; Back returns
 * to Progress. Honest loading / error states, never fake data.
 */
@Composable
fun BadgesContent(
    state: BadgesState,
    callbacks: BadgesCallbacks = BadgesCallbacks()
) {
    val colors = LocalMashyColors.current
    val allBadges = Levels.allFixedBadges(state.arabic)
    val earnedFixedCount = allBadges.count {
        it.id in state.earnedBadgeIds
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
                text = stringResource(R.string.prof_badges),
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
                FitText(
                    text = pluralStringResource(
                        R.plurals.r5_badges_counter_fmt,
                        earnedFixedCount,
                        formatNum(earnedFixedCount, state.arabic),
                        formatNum(allBadges.size, state.arabic)
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    minScale = 0.55f
                )
                for ((category, badges) in Levels.badgesByCategory(
                    allBadges, state.earnedBadgeIds
                )) {
                    Column {
                        FitText(
                            text = stringResource(
                                badgeCategoryTitleRes(category)
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface
                        )
                        Spacer(Modifier.height(MashySpacing.s))
                        BadgeGrid(
                            badges = badges,
                            earnedBadgeIds = state.earnedBadgeIds
                        )
                    }
                }
            }
        }
    }
}

private fun badgeCategoryTitleRes(
    category: Levels.BadgeCategory
): Int = when (category) {
    Levels.BadgeCategory.TITLES -> R.string.r5_badges_section_titles
    Levels.BadgeCategory.STREAK -> R.string.r5_badges_section_streak
    Levels.BadgeCategory.DISTANCE -> R.string.r5_badges_section_distance
    Levels.BadgeCategory.WALKS -> R.string.r5_badges_section_walks
}

/** 3-column badge grid shared by the preview and the Badges screen. */
@Composable
private fun BadgeGrid(
    badges: List<Levels.Badge>,
    earnedBadgeIds: Set<String>
) {
    Column {
        for ((rowIndex, row) in badges.chunked(3).withIndex()) {
            if (rowIndex > 0) {
                Spacer(Modifier.height(MashySpacing.s))
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(
                    MashySpacing.s
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                for (badge in row) {
                    Box(Modifier.weight(1f)) {
                        BadgeCard(
                            badge = badge,
                            earned = badge.id in earnedBadgeIds
                        )
                    }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun BadgeCard(badge: Levels.Badge, earned: Boolean) {
    val colors = LocalMashyColors.current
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
            tint = if (earned) colors.primary else Color.Gray,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.height(MashySpacing.xs))
        // D12: the badge name is a label — FitText, one line.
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
        // Description is a sentence, so it wraps: earned past
        // tense (كمّلت سلسلة ٣ أيام), locked imperative
        // (كمّل سلسلة ٣ أيام) — never the same copy (R5.1).
        Text(
            text = badgeDescription(badge, earned),
            style = MaterialTheme.typography.bodySmall,
            color = if (earned) {
                colors.onPrimaryContainer
            } else {
                Color.Gray
            }
        )
        if (badge.id.startsWith("streak-")) {
            val rankResId = Levels.streakMetalRankResId(badge.qty)
            if (rankResId != 0) {
                FitText(
                    text = stringResource(rankResId),
                    style = MaterialTheme.typography.labelSmall,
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

/**
 * Badge description via the resId + qty contract: earned
 * past-tense copy when [earned], locked imperative otherwise.
 */
@Composable
private fun badgeDescription(
    badge: Levels.Badge,
    earned: Boolean
): String {
    val resId = if (earned) badge.earnedDescResId else badge.descResId
    return if (resId != 0) {
        if (badge.qty != 0) {
            pluralStringResource(resId, badge.qty, badge.arg)
        } else {
            stringResource(resId, badge.arg)
        }
    } else if (earned) {
        badge.earnedDescription
    } else {
        badge.description
    }
}

/** Screenshot sample state, clearly labelled مثال/Example. */
internal fun progressSampleState(arabic: Boolean): ProgressState =
    ProgressState(
        arabic = arabic,
        loaded = true,
        // XP/level derived from the shared sample numbers via
        // Levels.xpFor (MeContent.kt), never hard-coded (R5.1).
        xp = sampleXp(),
        levelIndex = sampleLevelIndex(),
        levelFraction = sampleLevelFraction(),
        xpToNext = sampleXpToNext(),
        streakNow = SAMPLE_STREAK_NOW,
        streakLongest = SAMPLE_STREAK_LONGEST,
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

/** Badges-screen screenshot sample, clearly labelled مثال/Example. */
internal fun badgesSampleState(arabic: Boolean): BadgesState =
    BadgesState(
        arabic = arabic,
        loaded = true,
        earnedBadgeIds = progressSampleState(arabic).earnedBadgeIds,
        isSample = true
    )
