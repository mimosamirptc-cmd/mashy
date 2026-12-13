package com.mashy.walkers.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mashy.walkers.R
import com.mashy.walkers.data.BmiCategory
import com.mashy.walkers.data.HealthMath
import com.mashy.walkers.data.Levels
import com.mashy.walkers.ui.design.BannerTone
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.design.DesignProgressBar
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.InlineBanner
import com.mashy.walkers.ui.design.LabelChip
import com.mashy.walkers.ui.design.ListRow
import com.mashy.walkers.ui.design.PrimaryButton
import com.mashy.walkers.ui.design.SecondaryButton
import com.mashy.walkers.ui.design.StateKind
import com.mashy.walkers.ui.design.StateView
import com.mashy.walkers.ui.design.TextButton
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.formatPlainInt
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashySpacing
import com.mashy.walkers.ui.toArabicDigits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * R5 "أنا" (design section 14): header (photo / name / city),
 * level card, streak card, height / weight / BMI with
 * "سجّل وزن" inline beside the weight (the R4b sheet, opened by
 * the wrapper), then the "تقدّمي" entry. Settings sits in the
 * corner gear. Stateless: [MeState] in, [MeCallbacks] out; the
 * wrapper in ProfileScreen.kt owns every read and write.
 *
 * Honest states: loading until the profile arrives, error with
 * retry when the stats load fails, an offline banner (local
 * data still shows), and a signed-out card with a sign-in
 * action — never fake data, never a denied Health Connect
 * state (D11 lives in the Settings detail).
 */
data class MeState(
    val arabic: Boolean = false,
    val loaded: Boolean = false,
    val statsLoaded: Boolean = false,
    val loadError: Boolean = false,
    val offline: Boolean = false,
    val signedOut: Boolean = false,
    val name: String = "",
    val city: String = "",
    val avatarUri: String? = null,
    val avatarIndex: Int = -1,
    val xp: Long = 0,
    val levelIndex: Int = 0,
    val levelFraction: Float = 0f,
    val xpToNext: Long = 0,
    val streakNow: Int = 0,
    val streakLongest: Int = 0,
    val lifetimeKm: Double = 0.0,
    val totalWalks: Int = 0,
    val heightCm: Int? = null,
    /** Null = not set (never the DEFAULT_WEIGHT_KG sentinel). */
    val weightKg: Double? = null,
    val heightStatus: String? = null,
    val heightError: Boolean = false,
    /** P3: birth year + sex for calories (editable here). */
    val birthYear: Int? = null,
    val sex: String? = null,
    /** "saved" / "error" after an age/sex save. */
    val ageSexStatus: String? = null,
    /** "saved" / "error" after a preset-avatar pick on Me. */
    val avatarStatus: String? = null,
    val weightSaveStatus: String? = null,
    val isSample: Boolean = false
)

data class MeCallbacks(
    val onOpenSettings: () -> Unit = {},
    val onOpenProgress: () -> Unit = {},
    val onOpenLevels: () -> Unit = {},
    val onLogWeight: () -> Unit = {},
    val onSaveHeight: (String) -> Unit = {},
    /** Clear a stale height error/status when the editor opens/closes. */
    val onClearHeightFeedback: () -> Unit = {},
    /** P3: save birth year (raw text) + sex from the editor. */
    val onSaveAgeSex: (String, String?) -> Unit = { _, _ -> },
    val onClearAgeSexFeedback: () -> Unit = {},
    val onOpenWeight: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onSignIn: () -> Unit = {},
    /** R6.1: preset avatar grid lives on Me; picking persists. */
    val onPickIllustratedAvatar: (Int) -> Unit = {}
)

@Composable
fun MeContent(
    state: MeState,
    callbacks: MeCallbacks = MeCallbacks()
) {
    val colors = LocalMashyColors.current
    var showAvatarPicker by rememberSaveable { mutableStateOf(false) }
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
            FitText(
                text = stringResource(R.string.nav_me),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (state.isSample) {
                LabelChip(stringResource(R.string.design_catalog_example))
                Spacer(Modifier.width(MashySpacing.s))
            }
            IconButton(onClick = callbacks.onOpenSettings) {
                Icon(
                    Icons.Filled.Settings,
                    contentDescription = stringResource(
                        R.string.r5_open_settings
                    ),
                    tint = colors.onSurfaceVariant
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
            !state.loaded || !state.statsLoaded -> StateView(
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
                // Header: photo / name / city.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.clickable { showAvatarPicker = !showAvatarPicker }) {
                    AvatarView(
                        uri = state.avatarUri,
                        index = state.avatarIndex,
                        name = state.name,
                        size = 72.dp
                    )
                    }
                    Spacer(Modifier.width(MashySpacing.l))
                    Column(Modifier.weight(1f)) {
                        FitText(
                            text = state.name.takeIf { it.isNotBlank() }
                                ?: stringResource(R.string.common_you),
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.onSurface,
                            minScale = 0.55f
                        )
                        if (state.city.isNotBlank()) {
                            FitText(
                                text = state.city,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                                minScale = 0.55f
                            )
                        }
                        FitText(
                            text = stringResource(
                                R.string.prof_total_km_fmt,
                                formatKm(state.lifetimeKm, state.arabic)
                            ) + " · " + pluralStringResource(
                                R.plurals.prof_total_walks_fmt,
                                state.totalWalks,
                                formatNum(state.totalWalks, state.arabic)
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            minScale = 0.55f
                        )
                    }
                }

                TextButton(
                    text = stringResource(R.string.prof_avatar_change),
                    onClick = { showAvatarPicker = !showAvatarPicker }
                )
                if (showAvatarPicker) {
                    PresetAvatarGridContent(state, callbacks)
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

                HeightWeightCardContent(state, callbacks)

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
                        title = stringResource(R.string.r5_progress_title),
                        subtitle = stringResource(
                            R.string.r5_progress_entry_sub
                        ),
                        onClick = callbacks.onOpenProgress,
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
    }
}

/**
 * R6.1 preset avatar grid on Me: the 6 illustrated avatars,
 * selected ring on the current pick (a photo wins in display,
 * so no ring while a photo is set). Picking persists through
 * the wrapper; saved/error feedback shows under the grid.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PresetAvatarGridContent(
    state: MeState,
    callbacks: MeCallbacks
) {
    val colors = LocalMashyColors.current
    DesignCard {
        FitText(
            text = stringResource(R.string.prof_avatar_illustrated),
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(MashySpacing.m))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (i in AVATAR_DRAWABLES.indices) {
                Image(
                    painter = painterResource(AVATAR_DRAWABLES[i]),
                    contentDescription = null,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .border(
                            width = if (
                                state.avatarIndex == i &&
                                state.avatarUri.isNullOrBlank()
                            ) {
                                3.dp
                            } else {
                                0.dp
                            },
                            color = colors.primary,
                            shape = CircleShape
                        )
                        .clickable {
                            callbacks.onPickIllustratedAvatar(i)
                        }
                )
            }
        }
        if (state.avatarStatus == "saved") {
            Spacer(Modifier.height(MashySpacing.s))
            FitText(
                text = stringResource(R.string.prof_saved),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
        }
        if (state.avatarStatus == "error") {
            Spacer(Modifier.height(MashySpacing.s))
            Text(
                text = stringResource(R.string.dt2_prof_save_error),
                style = MaterialTheme.typography.bodySmall,
                color = colors.error
            )
        }
    }
}

/**
 * Level card (design section 8): number + title + group + XP
 * bar + "X XP للمستوى الجاي", XP explanation beside the bar.
 * Tap opens Levels. The level name shrinks (FitText, low
 * floor) and never truncates.
 */
@Composable
internal fun LevelCardContent(
    arabic: Boolean,
    xp: Long,
    levelIndex: Int,
    levelFraction: Float,
    xpToNext: Long,
    onClick: () -> Unit
) {
    val colors = LocalMashyColors.current
    val displayed = levelIndex + 1
    val titleResId = Levels.titleNameResId(displayed)
    DesignCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FitText(
                text = stringResource(R.string.r5_level_title),
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            LabelChip(
                stringResource(Levels.groupNameResId(displayed))
            )
        }
        Spacer(Modifier.height(MashySpacing.s))
        FitText(
            text = stringResource(
                R.string.prof_level_fmt,
                formatNum(displayed, arabic),
                Levels.levelName(levelIndex, arabic)
            ),
            style = MaterialTheme.typography.headlineSmall.copy(
                fontWeight = FontWeight.Bold
            ),
            color = colors.onSurface,
            minScale = 0.5f
        )
        if (titleResId != 0) {
            FitText(
                text = stringResource(titleResId),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.primary,
                minScale = 0.55f
            )
        }
        Spacer(Modifier.height(MashySpacing.m))
        DesignProgressBar(progress = levelFraction)
        Spacer(Modifier.height(MashySpacing.s))
        Row(verticalAlignment = Alignment.CenterVertically) {
            FitText(
                text = stringResource(
                    R.string.r5_xp_to_next_fmt,
                    formatNum(xpToNext, arabic)
                ),
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.SemiBold
                ),
                color = colors.onSurface,
                minScale = 0.55f,
                modifier = Modifier.weight(1f)
            )
            FitText(
                text = stringResource(
                    R.string.lvl_xp_fmt,
                    formatNum(xp, arabic)
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                minScale = 0.55f
            )
        }
        Spacer(Modifier.height(MashySpacing.xs))
        // XP explanation beside the bar; a sentence, so it wraps.
        Text(
            text = stringResource(R.string.lvl_xp_caption),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant
        )
    }
}

/** Streak card + metal rank (metal names are streak-only). */
@Composable
internal fun StreakCardContent(
    arabic: Boolean,
    streakNow: Int,
    streakLongest: Int
) {
    val colors = LocalMashyColors.current
    val rankResId = Levels.streakMetalRankResId(streakNow)
    DesignCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Outlined.LocalFireDepartment,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(24.dp)
            )
            Spacer(Modifier.width(MashySpacing.s))
            FitText(
                text = stringResource(R.string.r5_streak_title),
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            if (rankResId != 0) {
                LabelChip(stringResource(rankResId))
            }
        }
        Spacer(Modifier.height(MashySpacing.s))
        FitText(
            text = pluralStringResource(
                R.plurals.prof_streak_fmt,
                streakNow,
                formatNum(streakNow, arabic)
            ),
            style = MaterialTheme.typography.headlineSmall.copy(
                fontWeight = FontWeight.Bold
            ),
            color = colors.onSurface,
            minScale = 0.55f
        )
        Spacer(Modifier.height(MashySpacing.xs))
        if (rankResId == 0) {
            Text(
                text = stringResource(R.string.r5_no_rank_note),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
        }
        FitText(
            text = pluralStringResource(
                R.plurals.r5_best_streak_fmt,
                streakLongest,
                formatNum(streakLongest, arabic)
            ),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            minScale = 0.55f
        )
    }
}

/**
 * Height / weight / BMI (Mahmoud's saved decision: under the
 * header in "أنا", BMI under the rows, "سجّل وزن" inline beside
 * the weight). Height edits inline here; weight logs through
 * the R4b sheet the wrapper opens. BMI only when weight AND
 * height exist — no invented height.
 */
@Composable
private fun HeightWeightCardContent(
    state: MeState,
    callbacks: MeCallbacks
) {
    val colors = LocalMashyColors.current
    var editingHeight by rememberSaveable { mutableStateOf(false) }
    var heightDraft by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(state.heightStatus) {
        if (state.heightStatus == "saved") editingHeight = false
    }
    DesignCard {
        FitText(
            text = stringResource(R.string.prof_hw_title),
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurfaceVariant
        )
        Spacer(Modifier.height(MashySpacing.m))
        // Height row (+ inline editor).
        if (editingHeight) {
            OutlinedTextField(
                value = heightDraft,
                onValueChange = { heightDraft = it },
                label = {
                    FitText(
                        text = stringResource(R.string.prof_height),
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                placeholder = {
                    FitText(
                        text = stringResource(R.string.prof_height_hint),
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number
                ),
                modifier = Modifier.fillMaxWidth()
            )
            if (state.heightError) {
                Spacer(Modifier.height(MashySpacing.s))
                InlineBanner(
                    text = stringResource(R.string.prof_height_error),
                    tone = BannerTone.ERROR
                )
            }
            Spacer(Modifier.height(MashySpacing.s))
            Row(horizontalArrangement = Arrangement.spacedBy(MashySpacing.s)) {
                Box(Modifier.weight(1f)) {
                    PrimaryButton(
                        text = stringResource(R.string.common_save),
                        onClick = { callbacks.onSaveHeight(heightDraft) }
                    )
                }
                Box(Modifier.weight(1f)) {
                    SecondaryButton(
                        text = stringResource(R.string.common_cancel),
                        onClick = {
                            editingHeight = false
                            callbacks.onClearHeightFeedback()
                        }
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FitText(
                    text = stringResource(R.string.prof_height),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f)
                )
                FitText(
                    text = state.heightCm?.let {
                        stringResource(
                            R.string.prof_height_value_fmt,
                            formatNum(it, state.arabic)
                        )
                    } ?: stringResource(R.string.prof_not_set),
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (state.heightCm != null) {
                        colors.onSurface
                    } else {
                        colors.onSurfaceVariant
                    }
                )
                IconButton(onClick = {
                    heightDraft = state.heightCm?.toString() ?: ""
                    callbacks.onClearHeightFeedback()
                    editingHeight = true
                }) {
                    Icon(
                        Icons.Filled.Edit,
                        contentDescription = stringResource(
                            R.string.prof_edit_height
                        ),
                        tint = colors.onSurfaceVariant
                    )
                }
            }
            if (state.heightStatus == "saved") {
                FitText(
                    text = stringResource(R.string.prof_height_saved),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
            }
            if (state.heightStatus == "error") {
                Text(
                    text = stringResource(R.string.dt2_prof_save_error),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error
                )
            }
        }
        Spacer(Modifier.height(MashySpacing.m))
        // Weight row with "سجّل وزن" inline beside the weight.
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FitText(
                text = stringResource(R.string.prof_weight),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            FitText(
                text = state.weightKg?.let {
                    stringResource(
                        R.string.prof_weight_value_fmt,
                        formatOneDecimalR5(it, state.arabic)
                    )
                } ?: stringResource(R.string.prof_not_set),
                style = MaterialTheme.typography.bodyLarge,
                color = if (state.weightKg != null) {
                    colors.onSurface
                } else {
                    colors.onSurfaceVariant
                }
            )
            TextButton(
                text = stringResource(R.string.wgt_log_weight),
                onClick = callbacks.onLogWeight
            )
        }
        if (state.weightSaveStatus == "saved") {
            FitText(
                text = stringResource(R.string.prof_weight_saved),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
        }
        if (state.weightSaveStatus == "error") {
            Text(
                text = stringResource(R.string.dt2_prof_save_error),
                style = MaterialTheme.typography.bodySmall,
                color = colors.error
            )
        }
        // BMI under the height / weight rows.
        val bmi = state.weightKg?.let {
            HealthMath.bmi(it, state.heightCm)
        }
        if (bmi != null) {
            Spacer(Modifier.height(MashySpacing.m))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FitText(
                    text = stringResource(R.string.wgt_bmi),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f)
                )
                FitText(
                    text = formatOneDecimalR5(bmi, state.arabic),
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = colors.onSurface
                )
            }
            val category = HealthMath.bmiCategory(bmi)
            if (category != null) {
                FitText(
                    text = stringResource(bmiCategoryResR5(category)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    minScale = 0.55f
                )
            }
            Text(
                text = stringResource(R.string.wgt_bmi_ranges),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
        } else if (state.heightCm == null) {
            Spacer(Modifier.height(MashySpacing.s))
            Text(
                text = stringResource(R.string.wgt_bmi_need_height),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
        }
        // P3: birth year + sex row with inline editor. Both are
        // required for calories; until given أكلي/Today show
        // the age/sex card instead of numbers.
        var editingAgeSex by rememberSaveable { mutableStateOf(false) }
        var birthYearDraft by rememberSaveable { mutableStateOf("") }
        var sexDraft by rememberSaveable { mutableStateOf<String?>(null) }
        LaunchedEffect(state.ageSexStatus) {
            if (state.ageSexStatus == "saved") editingAgeSex = false
        }
        Spacer(Modifier.height(MashySpacing.m))
        if (editingAgeSex) {
            AgeSexFormContent(
                birthYearText = birthYearDraft,
                sex = sexDraft,
                onBirthYearChange = { birthYearDraft = it },
                onSexChange = { sexDraft = it },
                errorRes = if (state.ageSexStatus == "error") {
                    R.string.p3_age_sex_save_error
                } else {
                    null
                }
            )
            Spacer(Modifier.height(MashySpacing.s))
            Row(horizontalArrangement = Arrangement.spacedBy(MashySpacing.s)) {
                Box(Modifier.weight(1f)) {
                    PrimaryButton(
                        text = stringResource(R.string.common_save),
                        onClick = {
                            callbacks.onSaveAgeSex(
                                birthYearDraft, sexDraft
                            )
                        }
                    )
                }
                Box(Modifier.weight(1f)) {
                    SecondaryButton(
                        text = stringResource(R.string.common_cancel),
                        onClick = {
                            editingAgeSex = false
                            callbacks.onClearAgeSexFeedback()
                        }
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FitText(
                    text = stringResource(R.string.p3_age_sex_title),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f)
                )
                FitText(
                    text = if (state.birthYear != null &&
                        state.sex != null
                    ) {
                        stringResource(
                            R.string.p3_age_sex_value_fmt,
                            formatPlainInt(state.birthYear, state.arabic),
                            stringResource(
                                if (state.sex == "MALE") {
                                    R.string.p3_sex_male
                                } else {
                                    R.string.p3_sex_female
                                }
                            )
                        )
                    } else {
                        stringResource(R.string.prof_not_set)
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (state.birthYear != null) {
                        colors.onSurface
                    } else {
                        colors.onSurfaceVariant
                    }
                )
                IconButton(onClick = {
                    birthYearDraft = state.birthYear?.toString() ?: ""
                    sexDraft = state.sex
                    callbacks.onClearAgeSexFeedback()
                    editingAgeSex = true
                }) {
                    Icon(
                        Icons.Filled.Edit,
                        contentDescription = stringResource(
                            R.string.p3_edit_age_sex
                        ),
                        tint = colors.onSurfaceVariant
                    )
                }
            }
            if (state.ageSexStatus == "saved") {
                FitText(
                    text = stringResource(R.string.p3_age_sex_saved),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
            }
            if (state.ageSexStatus == "error") {
                Text(
                    text = stringResource(
                        R.string.p3_age_sex_save_error
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error
                )
            }
        }
        Spacer(Modifier.height(MashySpacing.m))
        SecondaryButton(
            text = stringResource(R.string.wgt_open),
            onClick = callbacks.onOpenWeight
        )
    }
}

private fun bmiCategoryResR5(category: BmiCategory): Int = when (category) {
    BmiCategory.UNDERWEIGHT -> R.string.wgt_bmi_underweight
    BmiCategory.NORMAL -> R.string.wgt_bmi_normal
    BmiCategory.OVERWEIGHT -> R.string.wgt_bmi_overweight
    BmiCategory.OBESE -> R.string.wgt_bmi_obese
}

internal fun formatOneDecimalR5(value: Double, arabic: Boolean): String {
    // R5.1: a whole value reads whole — الوزن ٧٥ كجم / 75 kg,
    // never ٧٥٫٠ — the unit itself comes from the *_value_fmt
    // string, once (no duplicated units).
    val text = "%.1f".format(Locale.US, value).removeSuffix(".0")
    return if (arabic) toArabicDigits(text.replace('.', '٫')) else text
}

/** The 6 illustrated avatars (res/drawable/avatar_1..6.xml). */
internal val AVATAR_DRAWABLES = listOf(
    R.drawable.avatar_1,
    R.drawable.avatar_2,
    R.drawable.avatar_3,
    R.drawable.avatar_4,
    R.drawable.avatar_5,
    R.drawable.avatar_6
)

/** Photo (wins when set) / illustrated avatar / first-letter fallback. */
@Composable
internal fun AvatarView(uri: String?, index: Int, name: String, size: Dp) {
    val context = LocalContext.current
    // Decoded off the main thread and downsampled: a full-resolution
    // camera photo must never be decoded on the UI thread.
    val bitmap by produceState<Bitmap?>(initialValue = null, uri) {
        value = withContext(Dispatchers.Default) {
            decodeAvatarBitmap(context, uri)
        }
    }
    val bmp = bitmap
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center
    ) {
        when {
            bmp != null -> Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            index in AVATAR_DRAWABLES.indices -> Image(
                painter = painterResource(AVATAR_DRAWABLES[index]),
                contentDescription = null,
                modifier = Modifier.fillMaxSize()
            )
            else -> Text(
                text = name.firstOrNull()?.toString() ?: "?",
                style = MaterialTheme.typography.titleLarge
            )
        }
    }
}

/** Decode an avatar bitmap downsampled to at most [maxSize] px on its
 * longest side. Accepts app-private file paths, file:// URIs and
 * content:// URIs (photos stored before the private-copy fix).
 * Moved verbatim from ProfileScreen.kt in R5 (AvatarView's pair). */
internal fun decodeAvatarBitmap(
    context: android.content.Context,
    uriString: String?,
    maxSize: Int = 512
): Bitmap? {
    if (uriString.isNullOrBlank()) return null
    return try {
        val filePath = when {
            uriString.startsWith("/") -> uriString
            uriString.startsWith("file://") ->
                android.net.Uri.parse(uriString).path
            else -> null
        }
        val bounds = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        if (filePath != null) {
            BitmapFactory.decodeFile(filePath, bounds)
        } else {
            context.contentResolver.openInputStream(
                android.net.Uri.parse(uriString)
            )?.use { BitmapFactory.decodeStream(it, null, bounds) }
        }
        var sample = 1
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        while (longest / sample > maxSize) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        if (filePath != null) {
            BitmapFactory.decodeFile(filePath, opts)
        } else {
            context.contentResolver.openInputStream(
                android.net.Uri.parse(uriString)
            )?.use { BitmapFactory.decodeStream(it, null, opts) }
        }
    } catch (_: Exception) {
        null
    }
}

/**
 * Shared screenshot sample numbers (R5.1): Me, Progress and
 * Levels samples all derive XP / level / fraction / XP-to-next
 * from these via [Levels.xpFor], so the sample always agrees
 * with the XP explanation beside it (١٠٠ XP لكل كم · +٥٠ لكل
 * مشية · +٢٥ لكل يوم سلسلة). 8.2 km, 1 walk (the earned أول
 * مشية badge), best streak 12 -> 820 + 50 + 300 = 1,170 XP,
 * level 3. Never hard-code a sample XP again.
 */
internal const val SAMPLE_LIFETIME_KM = 8.2
internal const val SAMPLE_TOTAL_WALKS = 1
internal const val SAMPLE_STREAK_NOW = 5
internal const val SAMPLE_STREAK_LONGEST = 12

internal fun sampleXp(): Long = Levels.xpFor(
    SAMPLE_LIFETIME_KM, SAMPLE_TOTAL_WALKS, SAMPLE_STREAK_LONGEST
)

internal fun sampleLevelIndex(): Int =
    Levels.levelForXp(sampleXp()).index

internal fun sampleXpToNext(): Long =
    Levels.nextLevelForXp(sampleXp()).thresholdXp - sampleXp()

internal fun sampleLevelFraction(): Float {
    val xp = sampleXp()
    val level = Levels.levelForXp(xp)
    val next = Levels.nextLevelForXp(xp)
    return if (next.thresholdXp > level.thresholdXp) {
        ((xp - level.thresholdXp).toFloat() /
            (next.thresholdXp - level.thresholdXp).toFloat())
            .coerceIn(0f, 1f)
    } else {
        0f
    }
}

/** Screenshot sample state, clearly labelled مثال/Example. */
internal fun meSampleState(arabic: Boolean): MeState = MeState(
    arabic = arabic,
    loaded = true,
    statsLoaded = true,
    name = if (arabic) "محمود" else "Mahmoud",
    city = if (arabic) "الهرم، الجيزة" else "Haram, Giza",
    avatarIndex = 0,
    xp = sampleXp(),
    levelIndex = sampleLevelIndex(),
    levelFraction = sampleLevelFraction(),
    xpToNext = sampleXpToNext(),
    streakNow = SAMPLE_STREAK_NOW,
    streakLongest = SAMPLE_STREAK_LONGEST,
    lifetimeKm = SAMPLE_LIFETIME_KM,
    totalWalks = SAMPLE_TOTAL_WALKS,
    heightCm = 175,
    weightKg = 75.0,
    birthYear = 1995,
    sex = "MALE",
    isSample = true
)
