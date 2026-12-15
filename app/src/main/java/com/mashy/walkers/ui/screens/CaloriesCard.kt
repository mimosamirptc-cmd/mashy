package com.mashy.walkers.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.mashy.walkers.R
import com.mashy.walkers.data.CaloriesDaySummary
import com.mashy.walkers.data.ProfileSex
import com.mashy.walkers.ui.design.BannerTone
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.InlineBanner
import com.mashy.walkers.ui.design.LabelChip
import com.mashy.walkers.ui.design.MashyChip
import com.mashy.walkers.ui.design.PrimaryButton
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashySpacing
import kotlin.math.abs

/**
 * P3 calories tile state, shared by Today, the Health hub and
 * أكلي. [kcalOut] is null exactly when [missingAgeSex]: the
 * tile then shows the «محتاجين سنك ونوعك» card instead of
 * numbers — never a guessed age or sex.
 */
data class CaloriesUiState(
    val loaded: Boolean = false,
    val kcalIn: Int = 0,
    val kcalOut: Int? = null,
    val missingAgeSex: Boolean = true,
    val missingHeightWeight: Boolean = false,
    val isSample: Boolean = false
) {
    val difference: Int? get() = kcalOut?.let { kcalIn - it }
}

fun caloriesUiState(
    summary: CaloriesDaySummary,
    isSample: Boolean = false
): CaloriesUiState = CaloriesUiState(
    loaded = true,
    kcalIn = summary.kcalIn,
    kcalOut = summary.kcalOut,
    missingAgeSex = summary.missingAgeSex,
    missingHeightWeight = summary.missingHeightWeight,
    isSample = isSample
)

/** Screenshot sample numbers, labelled مثال/Example on the tile. */
internal fun caloriesSampleState(missingAgeSex: Boolean = false) =
    if (missingAgeSex) {
        CaloriesUiState(loaded = true, isSample = true)
    } else {
        CaloriesUiState(
            loaded = true,
            kcalIn = 1450,
            kcalOut = 1980,
            missingAgeSex = false,
            isSample = true
        )
    }

/**
 * داخل / خارج (تقديري) / الفرق tile. Labels shrink to one
 * line (D12); the difference is also said in words
 * («الخارج أكتر من الداخل بـ…») because a signed number flips
 * under Arabic bidi. Tapping opens أكلي when [onOpenFood] is
 * given; inside أكلي itself it is display-only.
 */
@Composable
fun CaloriesTileContent(
    state: CaloriesUiState,
    arabic: Boolean,
    onOpenFood: (() -> Unit)? = null
) {
    val colors = LocalMashyColors.current
    DesignCard(onClick = onOpenFood) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FitText(
                text = stringResource(R.string.p3_calories_title),
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            if (state.isSample) {
                LabelChip(stringResource(R.string.design_catalog_example))
            }
        }
        Spacer(Modifier.height(MashySpacing.m))
        when {
            !state.loaded -> FitText(
                text = stringResource(R.string.common_loading),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurfaceVariant
            )
            state.missingAgeSex || state.missingHeightWeight -> {
                // Sentence: wraps (D12 label exception).
                Text(
                    text = stringResource(
                        if (state.missingAgeSex) {
                            R.string.p3_missing_age_sex
                        } else {
                            R.string.p3_missing_height_weight
                        }
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurface
                )
                if (onOpenFood != null) {
                    Spacer(Modifier.height(MashySpacing.m))
                    PrimaryButton(
                        text = stringResource(
                            if (state.missingAgeSex) {
                                R.string.p3_add_age_sex
                            } else {
                                R.string.p3_add_height_weight
                            }
                        ),
                        onClick = onOpenFood
                    )
                }
            }
            else -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(
                        MashySpacing.m
                    )
                ) {
                    CaloriesColumn(
                        label = stringResource(R.string.p3_calories_in),
                        value = formatNum(state.kcalIn, arabic),
                        modifier = Modifier.weight(1f)
                    )
                    CaloriesColumn(
                        label = stringResource(R.string.p3_calories_out),
                        value = state.kcalOut?.let {
                            formatNum(it, arabic)
                        } ?: "—",
                        modifier = Modifier.weight(1f)
                    )
                    CaloriesColumn(
                        label = stringResource(R.string.p3_calories_diff),
                        value = state.difference?.let {
                            formatNum(abs(it), arabic)
                        } ?: "—",
                        modifier = Modifier.weight(1f)
                    )
                }
                val diff = state.difference
                if (diff != null) {
                    Spacer(Modifier.height(MashySpacing.s))
                    FitText(
                        text = when {
                            diff > 0 -> stringResource(
                                R.string.p3_diff_in_more_fmt,
                                formatNum(diff, arabic)
                            )
                            diff < 0 -> stringResource(
                                R.string.p3_diff_out_more_fmt,
                                formatNum(abs(diff), arabic)
                            )
                            else -> stringResource(R.string.p3_diff_equal)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        minScale = 0.55f
                    )
                }
                Spacer(Modifier.height(MashySpacing.s))
                Text(
                    text = stringResource(R.string.p3_calories_out_explanation),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun CaloriesColumn(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalMashyColors.current
    Column(modifier = modifier) {
        FitText(
            text = value,
            style = MaterialTheme.typography.titleLarge.copy(
                fontWeight = FontWeight.Bold
            ),
            color = colors.onSurface,
            minScale = 0.55f
        )
        FitText(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            minScale = 0.55f
        )
    }
}

/**
 * Birth year + sex form, shared by onboarding step 2, the
 * أكلي missing-age/sex card and the Me editor. Birth YEAR
 * only — there is deliberately no day/month field anywhere.
 * [onSave] null = the host's own primary button saves
 * (onboarding); otherwise a Save button renders here.
 */
@Composable
fun AgeSexFormContent(
    birthYearText: String,
    sex: String?,
    onBirthYearChange: (String) -> Unit,
    onSexChange: (String) -> Unit,
    errorRes: Int? = null,
    onSave: (() -> Unit)? = null,
    saving: Boolean = false,
    // B04: hosts that validate (onboarding step 2) mark the
    // exact field(s) at fault; the message renders right under
    // the form via errorRes, not at the bottom of the screen.
    birthYearError: Boolean = false,
    sexError: Boolean = false
) {
    val colors = LocalMashyColors.current
    val focusManager = LocalFocusManager.current
    Column {
        OutlinedTextField(
            value = birthYearText,
            onValueChange = {
                onBirthYearChange(
                    it.filter { c -> isFoodDigit(c) }.take(4)
                )
            },
            label = {
                FitText(
                    text = stringResource(R.string.p3_birth_year_label),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            placeholder = {
                FitText(
                    text = stringResource(R.string.p3_birth_year_hint),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            singleLine = true,
            isError = birthYearError,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number,
                imeAction = ImeAction.Next
            ),
            keyboardActions = KeyboardActions(
                onNext = { focusManager.moveFocus(FocusDirection.Down) }
            ),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(MashySpacing.m))
        FitText(
            text = stringResource(R.string.p3_sex_label),
            style = MaterialTheme.typography.bodyMedium,
            color = if (sexError) colors.error else colors.onSurfaceVariant
        )
        Spacer(Modifier.height(MashySpacing.s))
        Row(horizontalArrangement = Arrangement.spacedBy(MashySpacing.s)) {
            Box(
                Modifier.weight(1f).then(
                    if (sexError) Modifier.border(
                        1.dp, colors.error, RoundedCornerShape(50)
                    ) else Modifier
                )
            ) {
                MashyChip(
                    label = stringResource(R.string.p3_sex_male),
                    selected = sex == ProfileSex.MALE.name,
                    onClick = { onSexChange(ProfileSex.MALE.name) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Box(
                Modifier.weight(1f).then(
                    if (sexError) Modifier.border(
                        1.dp, colors.error, RoundedCornerShape(50)
                    ) else Modifier
                )
            ) {
                MashyChip(
                    label = stringResource(R.string.p3_sex_female),
                    selected = sex == ProfileSex.FEMALE.name,
                    onClick = { onSexChange(ProfileSex.FEMALE.name) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        if (errorRes != null) {
            Spacer(Modifier.height(MashySpacing.s))
            InlineBanner(
                text = stringResource(errorRes),
                tone = BannerTone.ERROR
            )
        }
        if (onSave != null) {
            Spacer(Modifier.height(MashySpacing.m))
            PrimaryButton(
                text = stringResource(R.string.common_save),
                onClick = onSave,
                loading = saving
            )
        }
    }
}

/** Digits [normaliseFoodDigits] converts: ASCII, Arabic-Indic
 * and Extended Arabic-Indic (same rule as onboarding/Profile). */
internal fun isFoodDigit(c: Char): Boolean =
    c in '0'..'9' || c in '٠'..'٩' || c in '۰'..'۹'

/** Arabic-Indic / Extended Arabic-Indic digits to Latin. */
internal fun normaliseFoodDigits(text: String): String {
    val sb = StringBuilder()
    for (c in text) {
        when (c) {
            in '٠'..'٩' -> sb.append('0' + (c - '٠'))
            in '۰'..'۹' -> sb.append('0' + (c - '۰'))
            else -> sb.append(c)
        }
    }
    return sb.toString()
}
