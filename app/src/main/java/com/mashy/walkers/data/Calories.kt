package com.mashy.walkers.data

import java.time.Instant
import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * One day's calories in / out (P3). [kcalOut] is null exactly
 * when [missingAgeSex] is true: without a birth year and sex
 * the UI shows the "محتاجين سنك ونوعك" card instead of numbers
 * and never guesses. [missingHeightWeight] also hides
 * [kcalOut]/difference: incomplete body data must not produce
 * a partial-looking total.
 */
data class CaloriesDaySummary(
    val kcalIn: Int,
    val kcalOut: Int?,
    val missingAgeSex: Boolean,
    val missingHeightWeight: Boolean
) {
    /** داخل − خارج; null while age/sex are missing. */
    val difference: Int? get() = kcalOut?.let { kcalIn - it }
}

/**
 * P3 calories-out math — pure functions, no Android
 * dependencies, hand-computed unit tests in CaloriesTest.
 *
 * Calories out (always labelled «تقديري» / estimated) =
 * BMR × elapsed fraction of the Cairo day + steps kcal via the
 * EXISTING [Constants.kcalForSteps] flat 0.044/step rate.
 * There is deliberately no second steps-kcal formula here.
 * BMR is Mifflin-St Jeor:
 * male 10·kg + 6.25·cm − 5·age + 5,
 * female 10·kg + 6.25·cm − 5·age − 161.
 * Age comes from the birth YEAR only (currentYear − birthYear);
 * a full birth date is never stored or asked for.
 */
object Calories {

    /**
     * Plausible age window for a birth year (13..120 years).
     * MIN_AGE 13: Mifflin-St Jeor is an adult formula, so a
     * younger birth year is treated as missing, not guessed.
     */
    const val MIN_AGE = 13
    const val MAX_AGE = 120

    fun isValidBirthYear(birthYear: Int?, currentYear: Int): Boolean {
        val age = age(birthYear, currentYear) ?: return false
        return age in MIN_AGE..MAX_AGE
    }

    /** m5: a plausible year that is simply under the 13+ rule,
     * so the UI can say that instead of "invalid birth year". */
    fun isUnderMinAge(birthYear: Int?, currentYear: Int): Boolean {
        val age = age(birthYear, currentYear) ?: return false
        return age in 0 until MIN_AGE
    }

    /** Age in whole years from the birth year, null when unset. */
    fun age(birthYear: Int?, currentYear: Int): Int? =
        birthYear?.let { currentYear - it }

    fun isValidSex(sex: String?): Boolean =
        sex == ProfileSex.MALE.name || sex == ProfileSex.FEMALE.name

    /** True when calories cannot be computed at all yet. */
    fun missingAgeSex(
        birthYear: Int?,
        sex: String?,
        currentYear: Int
    ): Boolean = !isValidBirthYear(birthYear, currentYear) ||
        !isValidSex(sex)

    /**
     * Mifflin-St Jeor BMR in kcal/day, or null when anything it
     * needs is missing or implausible (sex unknown, age outside
     * [MIN_AGE]..[MAX_AGE], weight unset/0, height unset).
     * Never invents a height, weight, age or sex.
     */
    fun bmr(
        sex: String?,
        weightKg: Int,
        heightCm: Int?,
        ageYears: Int?
    ): Double? {
        if (!isValidSex(sex)) return null
        if (ageYears == null || ageYears !in MIN_AGE..MAX_AGE) return null
        if (weightKg !in 30..300) return null
        if (heightCm == null || heightCm !in 50..250) return null
        val base = 10.0 * weightKg + 6.25 * heightCm - 5.0 * ageYears
        return if (sex == ProfileSex.MALE.name) base + 5.0 else base - 161.0
    }

    /**
     * Fraction of the Cairo calendar day containing [nowMs]
     * that has elapsed, 0.0 at local midnight to just under 1.0.
     * DST-aware: the denominator is that day's real length.
     */
    fun elapsedFractionOfDay(nowMs: Long): Double {
        val zoned = Instant.ofEpochMilli(nowMs).atZone(Dates.CAIRO)
        val start = zoned.toLocalDate().atStartOfDay(Dates.CAIRO)
        val end = zoned.toLocalDate().plusDays(1).atStartOfDay(Dates.CAIRO)
        val dayMs = end.toInstant().toEpochMilli() -
            start.toInstant().toEpochMilli()
        if (dayMs <= 0L) return 0.0
        val elapsedMs = nowMs - start.toInstant().toEpochMilli()
        return (elapsedMs.toDouble() / dayMs.toDouble()).coerceIn(0.0, 1.0)
    }

    /**
     * The day summary the tiles render. [fullDay] is for a past
     * day in أكلي: the whole day's BMR counts, not the elapsed
     * fraction. Today uses the elapsed fraction at [nowMs].
     * Steps kcal always comes from [Constants.kcalForSteps].
     */
    fun summary(
        kcalIn: Int,
        steps: Int,
        weightKg: Int,
        heightCm: Int?,
        birthYear: Int?,
        sex: String?,
        nowMs: Long,
        fullDay: Boolean = false,
        /** Age reference year; defaults to the Cairo year of
         * [nowMs]. أكلي passes the viewed day's year. */
        referenceYear: Int? = null
    ): CaloriesDaySummary {
        val nowYear = Instant.ofEpochMilli(nowMs)
            .atZone(Dates.CAIRO).year
        val currentYear = referenceYear ?: nowYear
        // Validity is judged against TODAY, not the viewed day:
        // navigating أكلي back to a year when the user was under
        // MIN_AGE must not resurrect the missing-age/sex card for
        // someone who already gave both (saving again could
        // never fix it). The BMR age below clamps instead.
        if (missingAgeSex(birthYear, sex, nowYear)) {
            return CaloriesDaySummary(
                kcalIn = kcalIn.coerceAtLeast(0),
                kcalOut = null,
                missingAgeSex = true,
                missingHeightWeight = false
            )
        }
        val stepsKcal = Constants.kcalForSteps(
            steps.coerceAtLeast(0), weightKg
        )
        val bmr = bmr(
            sex, weightKg, heightCm,
            age(birthYear, currentYear)?.coerceIn(MIN_AGE, MAX_AGE)
        )
        if (bmr == null) {
            // Height or weight missing: hide out/difference until
            // required profile data is complete.
            return CaloriesDaySummary(
                kcalIn = kcalIn.coerceAtLeast(0),
                kcalOut = null,
                missingAgeSex = false,
                missingHeightWeight = true
            )
        }
        val fraction = if (fullDay) 1.0 else elapsedFractionOfDay(nowMs)
        return CaloriesDaySummary(
            kcalIn = kcalIn.coerceAtLeast(0),
            kcalOut = (bmr * fraction + stepsKcal).roundToInt(),
            missingAgeSex = false,
            missingHeightWeight = false
        )
    }

    /** Cairo year of [date] — the age reference for a past day. */
    fun yearOf(date: LocalDate): Int = date.year
}
