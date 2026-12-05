package com.mashy.walkers.data

import kotlinx.serialization.json.Json
import kotlin.math.pow

/** WHO BMI categories. */
enum class BmiCategory { UNDERWEIGHT, NORMAL, OVERWEIGHT, OBESE }

/**
 * Phase 1 health math — pure functions, no Android dependencies.
 * Every function is null-safe and never throws: bad input yields
 * null (or 0.0 where a total is defined), never a crash.
 * An object (not top-level functions) so UI code calls
 * HealthMath.paceMinPerKm(...) / HealthMath.elevationGainM(...).
 */
object HealthMath {

    /**
     * Body mass index = weight / height². Null when the height is unset
     * (null), not positive, or the weight is not positive — a missing
     * height must never invent a BMI. Null too for a non-finite weight
     * (NaN / infinite): it has no BMI, and must never surface as a
     * number downstream.
     */
    fun bmi(weightKg: Double, heightCm: Int?): Double? {
        if (heightCm == null || heightCm <= 0 || weightKg <= 0.0 || !weightKg.isFinite()) return null
        val heightM = heightCm / 100.0
        return weightKg / heightM.pow(2)
    }

    /**
     * WHO cutoffs: < 18.5 underweight, < 25 normal, < 30 overweight, else obese.
     * Null for a non-finite BMI (NaN / infinite): NaN compares false
     * against every cutoff and would otherwise fall through to OBESE.
     */
    fun bmiCategory(bmi: Double): BmiCategory? {
        if (!bmi.isFinite()) return null
        return when {
            bmi < 18.5 -> BmiCategory.UNDERWEIGHT
            bmi < 25.0 -> BmiCategory.NORMAL
            bmi < 30.0 -> BmiCategory.OVERWEIGHT
            else -> BmiCategory.OBESE
        }
    }

    /**
     * Pace in minutes per km. Null when there is no usable distance
     * (null / <= 0) or no duration (<= 0).
     */
    fun paceMinPerKm(distanceKm: Double?, durationSec: Int): Double? {
        if (distanceKm == null || distanceKm <= 0.0 || durationSec <= 0) return null
        return durationSec / 60.0 / distanceKm
    }

    /**
     * Total elevation gain in metres from a route JSON array of
     * [lat, lng] or [lat, lng, alt] points. Only points carrying a
     * 3rd element (altitude) count; null when fewer than 2 altitude
     * points exist (no climb can be measured). Positive deltas are
     * summed only when >= 2.0 m — a GPS-noise gate: altitude jitter
     * of a metre or two must not invent climbs. Returns 0.0 when
     * altitude exists but there was no gain (a flat walk). Never
     * throws: malformed JSON yields null.
     */
    fun elevationGainM(routeJson: String?): Double? {
        if (routeJson.isNullOrBlank() || routeJson == "[]") return null
        val altitudes = try {
            Json.decodeFromString<List<List<Double>>>(routeJson).mapNotNull {
                if (it.size >= 3) it[2] else null
            }
        } catch (_: Exception) {
            return null
        }
        if (altitudes.size < 2) return null
        var gain = 0.0
        for (i in 1 until altitudes.size) {
            val delta = altitudes[i] - altitudes[i - 1]
            if (delta >= 2.0) gain += delta
        }
        return gain
    }
}
