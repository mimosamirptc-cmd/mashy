package com.mashy.walkers.data

import kotlin.math.roundToInt

/**
 * Active minutes from real activity, without double-counting.
 *
 * Finished walks contribute their recorded active duration and
 * cover their own steps. Remaining non-manual steps (background
 * sensor or Health Connect) happened outside a saved walk, so
 * they contribute an approximate duration at a normal walking
 * cadence. Manual steps never invent active time.
 */
object ActiveMinutesMath {
    const val ESTIMATED_CADENCE_SPM = 100

    data class WalkPart(val steps: Int, val durationSec: Int)
    data class Result(val minutes: Int, val estimated: Boolean)

    fun forDay(
        totalSteps: Int,
        manualSteps: Int,
        walks: List<WalkPart>
    ): Result {
        val walkSec = walks.sumOf { it.durationSec.coerceAtLeast(0).toLong() }
        val coveredSteps = walks.sumOf { it.steps.coerceAtLeast(0) }
        val uncoveredSteps = (
            totalSteps.coerceAtLeast(0) -
                manualSteps.coerceAtLeast(0) -
                coveredSteps
            ).coerceAtLeast(0)
        val estimatedSec = uncoveredSteps * 60.0 / ESTIMATED_CADENCE_SPM
        return Result(
            minutes = ((walkSec + estimatedSec) / 60.0).roundToInt(),
            estimated = uncoveredSteps > 0
        )
    }
}
