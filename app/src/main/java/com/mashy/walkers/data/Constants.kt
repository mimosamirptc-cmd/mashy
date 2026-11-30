package com.mashy.walkers.data

/** Single source of truth for all derived numbers — matches the web app. */
object Constants {
    /** km per step */
    const val KM_PER_STEP = 0.00078
    /** Flat kcal per step (spec: 0.044 cal/step for everyone, not weight-scaled). */
    const val KCAL_PER_STEP = 0.044
    /** Kept for callers that still reference the old name; same flat value. */
    @Deprecated("Flat 0.044 kcal/step for everyone — use KCAL_PER_STEP")
    const val KCAL_PER_STEP_AT_70KG = KCAL_PER_STEP
    /** Live-walk timer pace used only as a fallback display (web parity) */
    const val STEPS_PER_MINUTE = 120
    /** Auto-pause a live walk after this long with no steps (ms) */
    const val AUTO_PAUSE_NO_STEP_MS = 60_000L
    /** Walk Now ranges (km) */
    val WALK_NOW_RANGES = listOf(1, 3, 5)
    const val DEFAULT_WALK_NOW_RANGE_KM = 3
    /** Goal presets */
    val GOAL_PRESETS = listOf(5_000, 8_000, 10_000, 15_000, 20_000)
    const val DEFAULT_GOAL = 8_000
    const val DEFAULT_WEIGHT_KG = 75
    const val DEFAULT_CITY = "Giza"
    const val MAX_STREAK_FREEZES = 3

    fun kmForSteps(steps: Int): Double = steps * KM_PER_STEP
    /**
     * Flat 0.044 kcal per step, for everyone. [weightKg] is kept in the
     * signature so existing callers do not change, but it is ignored:
     * the spec is a flat rate, not a weight-scaled one.
     */
    fun kcalForSteps(steps: Int, weightKg: Int): Double = steps * KCAL_PER_STEP

    fun stepsLeft(steps: Int, goal: Int): Int = (goal - steps).coerceAtLeast(0)
}

enum class StepSource { BUILTIN, HEALTH, MANUAL }
enum class AuthMethod { NONE }
enum class RequestKind { NOW, PLANNED }
enum class RequestStatus { OPEN, ACCEPTED, CANCELLED, COMPLETED, EXPIRED }
enum class WalkKind { SOLO, BUDDY }
enum class WalkStatus { RUNNING, FINISHED }
enum class ChallengeType { WEEKLY, MONTHLY, CUSTOM }
