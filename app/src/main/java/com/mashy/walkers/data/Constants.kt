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
    /**
     * D6 (round 51): 0 = no weight set. Weight is optional (onboarding
     * and Profile both accept a blank weight) and kcal is a flat
     * 0.044/step regardless of weight, so the stored value is only
     * ever displayed back to its owner. The old default 75 was
     * Mahmoud's own weight baked into every fresh install — a
     * stranger's fresh install must not carry it. Callers treat 0 as
     * "unset": Onboarding only seeds the weight field when the stored
     * weight differs from this, and Profile shows a blank field.
     */
    const val DEFAULT_WEIGHT_KG = 0
    /**
     * Seed-directory city for the fictional walkers in [Seed] — never
     * the user's city. The fresh-install profile defaults its city to
     * "" (ProfileEntity) so onboarding starts blank; do not reuse
     * this as a profile default.
     */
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

    /**
     * F5: a walk's real distance. GPS km counts when the step
     * counter missed steps (phone in a bag, sensor off): the walk
     * is worth whichever is larger, never the sum (the steps and
     * the GPS track measure the same walk).
     */
    fun effectiveWalkKm(steps: Int, gpsKm: Double?): Double =
        maxOf(kmForSteps(steps.coerceAtLeast(0)), (gpsKm ?: 0.0).coerceAtLeast(0.0))

    /**
     * True only when the displayed distance actually came from
     * GPS: gpsKm present AND at least the step estimate (the
     * effective km is the max of the two, so a smaller gpsKm
     * means the number shown is the step estimate and must be
     * labelled estimated, not GPS).
     */
    fun distanceIsGps(steps: Int, gpsKm: Double?): Boolean =
        gpsKm != null && gpsKm > 0.0 &&
            gpsKm >= kmForSteps(steps.coerceAtLeast(0))

    /**
     * F5: the part of a walk's GPS distance the daily step total
     * does not already cover. Lifetime km = daily-steps km + the
     * sum of this excess over finished walks, so a 0.12 km GPS
     * walk with 0 steps still counts 0.12 km and a normal walk
     * is never double-counted.
     */
    fun gpsExcessKm(steps: Int, gpsKm: Double?): Double =
        (effectiveWalkKm(steps, gpsKm) - kmForSteps(steps.coerceAtLeast(0)))
            .coerceAtLeast(0.0)

    /** F5: kcal for the GPS excess, at the same flat rate per km
     * the step rate implies (0.044 / 0.00078 ≈ 56.4 kcal/km). */
    fun kcalForGpsExcessKm(excessKm: Double): Double =
        excessKm.coerceAtLeast(0.0) * (KCAL_PER_STEP / KM_PER_STEP)

    /** F5: a walk's kcal — step kcal plus GPS-excess kcal. */
    fun kcalForWalk(steps: Int, gpsKm: Double?, weightKg: Int = DEFAULT_WEIGHT_KG): Double =
        kcalForSteps(steps.coerceAtLeast(0), weightKg) +
            kcalForGpsExcessKm(gpsExcessKm(steps, gpsKm))

    /**
     * F5: lifetime km from the daily step rows plus every finished
     * walk's GPS excess. [walks] is (steps, gpsKm) per finished
     * walk. Pure so the totals/XP rule is unit-testable.
     */
    fun lifetimeKm(dailySteps: Int, walks: List<Pair<Int, Double?>>): Double =
        kmForSteps(dailySteps.coerceAtLeast(0)) +
            walks.sumOf { (steps, gpsKm) -> gpsExcessKm(steps, gpsKm) }
}

/**
 * Bucket labels for the per-source step breakdown on a day row
 * (DailyStepEntity: liveWalkSteps / healthSteps / manualSteps /
 * backgroundSteps). Used when crediting steps — addSteps (BUILTIN
 * live-walk steps), healthSync (HEALTH reconciled bucket), addManualSteps
 * (MANUAL added steps) — never as a mode switch: D17 makes Built-in
 * always on, Health Connect an additional import reconciled by
 * max(builtIn + manual, HC total) (B1), and Manual an add-on. ProfileEntity.stepSource keeps
 * the same names as a stored column for backup compat only; it no
 * longer selects a counting source.
 */
enum class StepSource { BUILTIN, HEALTH, MANUAL }
/**
 * How the local profile is signed in to Firebase Auth (v9).
 * NONE = local-only, no Firebase session. The values are stored as
 * [ProfileEntity.authMethod]; [ProfileEntity.firebaseUid] holds the
 * matching Firebase UID ("" when NONE). Google sign-in needs a
 * google-services.json whose oauth_client is populated (SHA-1 in the
 * console) — until then it fails honestly, it never fakes a link.
 */
enum class AuthMethod { NONE, GOOGLE, PHONE, EMAIL }
enum class RequestKind { NOW, PLANNED }
enum class RequestStatus { OPEN, ACCEPTED, CANCELLED, COMPLETED, EXPIRED }
enum class WalkKind { SOLO, BUDDY }
enum class WalkStatus { RUNNING, FINISHED }
enum class ChallengeType { WEEKLY, MONTHLY, CUSTOM }

/** P3: which meal a food entry belongs to (stored as the name). */
enum class FoodMeal { BREAKFAST, LUNCH, DINNER, SNACK }

/** P3: where a food entry came from — the bundled list or typed
 * in by hand (stored as the name). */
enum class FoodSource { LIST, MANUAL }

/** P3: profile sex for the BMR estimate only (stored as the
 * name on [ProfileEntity.sex]; null = not given, never guessed). */
enum class ProfileSex { MALE, FEMALE }
