package com.mashy.walkers.service

/**
 * B0 (QA #2 + #13): the pure decision logic behind the tracking
 * foreground service and the contextual permission prompts.
 *
 * This file deliberately has no Android imports: every input is a
 * plain value the caller reads from the platform (SDK level, granted
 * permissions, location-services state), so the rules are unit
 * testable on the JVM (ForegroundServicePolicyTest) without an
 * emulator. The type constants below are the platform values of
 * `android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_*`,
 * duplicated as literals for the same reason; TrackingService
 * asserts nothing about them beyond passing them to
 * `startForeground(id, notification, type)` on API 29+.
 *
 * Platform rules encoded here (Android 14 / API 34, targetSdk 34):
 * - The manifest declares `health|location`. Promoting with the
 *   manifest types (the two-argument startForeground) claims BOTH
 *   types, and the system then requires both runtime prerequisites:
 *   ACTIVITY_RECOGNITION for `health`, and a location permission
 *   plus location services switched on for `location`. Claiming a
 *   type whose prerequisite is missing throws SecurityException —
 *   the likely first-open crash on Android 14+ (QA #2).
 * - So promotion claims only the types whose prerequisites are
 *   actually met right now, and the service is not started at all
 *   when no type can lawfully be claimed.
 * - `location` is claimed only while a live walk is running: GPS is
 *   a live-walk feature, background step counting is `health` only,
 *   even when the location permission happens to be granted.
 * - Mashy's GPS needs ACCESS_FINE_LOCATION (GpsTracker checks FINE
 *   only), so a coarse-only grant does not make `location`
 *   claimable here even though the platform prerequisite would
 *   accept coarse: the service must not claim a type it cannot use.
 */
object ForegroundServicePolicy {

    /** ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE (API 29+). On
     * targetSdk 34 promoting with this throws
     * InvalidForegroundServiceTypeException, so it is only ever a
     * "no explicit type" sentinel for pre-34 devices (see
     * [foregroundTypes]), never a value passed on API 34+. */
    const val TYPE_NONE = 0

    /** ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION (API 29+). */
    const val TYPE_LOCATION = 8 // 1 shl 3

    /** ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH (API 34+ only —
     * the constant does not exist on older platforms, which is why
     * [foregroundTypes] never returns it below API 34). */
    const val TYPE_HEALTH = 256 // 1 shl 8

    /**
     * L1: ACTIVITY_RECOGNITION is a runtime permission only from
     * API 29. Below that it does not exist — checkSelfPermission
     * reports it denied even though the step sensor needs no
     * permission — so it is treated as granted. This is the one
     * helper every caller (MainActivity, TrackingService, the live
     * walk screen) uses instead of the raw platform check, and the
     * policy functions below apply it too, so a raw `false` from an
     * API 26–28 device can never block counting or trigger a prompt
     * for a permission that cannot be granted.
     */
    fun isActivityRecognitionGranted(
        sdkInt: Int,
        permissionGranted: Boolean
    ): Boolean = sdkInt < 29 || permissionGranted

    /**
     * The foreground-service types that may lawfully be claimed
     * right now, as a bitmask for
     * `startForeground(id, notification, type)`.
     *
     * Returns [TYPE_NONE] when no explicit type applies. That means
     * two different things depending on the platform, and the caller
     * must tell them apart with [canStart]:
     * - API 34+: no type is claimable — the service must not be
     *   started (or must stop itself if it already was).
     * - API 29–33 with ACTIVITY_RECOGNITION granted and no live-walk
     *   location claim: `health` cannot be expressed (the type was
     *   added in API 34), so the caller promotes with the legacy
     *   two-argument startForeground (manifest types), exactly as
     *   Build 36 did on those devices. The Android 14 prerequisite
     *   enforcement does not exist there.
     * - Below API 29 there is no typed startForeground at all; the
     *   caller always uses the two-argument form.
     */
    fun foregroundTypes(
        sdkInt: Int,
        activityRecognitionGranted: Boolean,
        fineLocationGranted: Boolean,
        locationServicesEnabled: Boolean,
        liveWalk: Boolean
    ): Int {
        var types = TYPE_NONE
        if (sdkInt >= 34 &&
            isActivityRecognitionGranted(sdkInt, activityRecognitionGranted)
        ) {
            types = types or TYPE_HEALTH
        }
        if (sdkInt >= 29 && liveWalk && fineLocationGranted && locationServicesEnabled) {
            types = types or TYPE_LOCATION
        }
        return types
    }

    /**
     * Whether the tracking service may be started at all. Starting a
     * foreground service that then cannot promote itself is itself
     * a crash risk (ForegroundServiceDidNotStartInTimeException),
     * so this check runs BEFORE startForegroundService at every
     * entry point, not only inside the service.
     *
     * - API 34+: at least one claimable type is required.
     * - Below API 34: ACTIVITY_RECOGNITION alone is enough (legacy
     *   manifest promotion, see [foregroundTypes]); a live walk
     *   with fine location + location services on is also enough
     *   (explicit `location` type on API 29–33, legacy below 29),
     *   so a GPS-only walk still runs when step permission was
     *   denied. Below API 29 the activity permission does not exist
     *   and counts as granted ([isActivityRecognitionGranted]), so
     *   counting may always start there.
     */
    fun canStart(
        sdkInt: Int,
        activityRecognitionGranted: Boolean,
        fineLocationGranted: Boolean,
        locationServicesEnabled: Boolean,
        liveWalk: Boolean
    ): Boolean {
        if (sdkInt >= 34) {
            return foregroundTypes(
                sdkInt, activityRecognitionGranted, fineLocationGranted,
                locationServicesEnabled, liveWalk
            ) != TYPE_NONE
        }
        return isActivityRecognitionGranted(sdkInt, activityRecognitionGranted) ||
            (liveWalk && fineLocationGranted && locationServicesEnabled)
    }

    /**
     * B0.1 (review B0-1): the types to retry promotion with, once,
     * after `startForeground` refused a claim that included
     * [TYPE_LOCATION] — or null when there is no lawful retry and
     * the caller must fail promotion as before.
     *
     * The refusal this exists for is Android 14's while-in-use
     * restriction: a background (re)start claiming `location` throws
     * SecurityException even with the permission granted, when the
     * app is not in the foreground. Dropping `location` and
     * retrying with what remains keeps step counting (`health`)
     * alive instead of stopping the whole service until the user
     * next opens the app; GPS stays paused until the app returns
     * to the foreground and `location` can be claimed again.
     *
     * - No `location` in [types]: the refusal was not about
     *   location (health-only / legacy counting) — no retry.
     * - API 34+, `health|location`: retry with `health` only.
     * - API 34+, `location` only (GPS-only walk, no activity
     *   permission): nothing lawful remains — null, promotion
     *   fails and the caller stops honestly as before.
     * - API 29–33 with `location`: `health` cannot be expressed
     *   there, so the retry is the legacy two-argument promotion,
     *   reported as the [TYPE_NONE] sentinel exactly as in
     *   [foregroundTypes] (the caller tells "legacy retry" apart
     *   from "no retry" by null vs [TYPE_NONE]).
     * - Below API 29 there is no typed promotion and
     *   [foregroundTypes] never returns `location`, so a refusal
     *   there already came from the legacy form — no retry.
     */
    fun retryTypesAfterLocationRefusal(sdkInt: Int, types: Int): Int? {
        if (types and TYPE_LOCATION == 0) return null
        if (sdkInt < 29) return null
        if (sdkInt < 34) return TYPE_NONE
        val remaining = types and TYPE_LOCATION.inv()
        return if (remaining != TYPE_NONE) remaining else null
    }

    /**
     * B0.1 (review B0-2): whether the one-time Health Connect
     * offer may be shown. Counting is the app's core, so after
     * onboarding the activity-recognition explanation comes FIRST
     * and the Health Connect offer only after that prompt is
     * settled — granted, or resolved by Allow/Later/denial
     * ([activityPromptResolved], the shared ContextualPromptPrefs
     * record). The old order deferred the activity card/banner
     * for the whole session behind the Health Connect offer, so a
     * new user could finish onboarding with counting off and no
     * card or banner saying so until a cold start.
     *
     * Nothing shows before onboarding is done. Below API 29 the
     * activity permission does not exist and counts as granted
     * ([isActivityRecognitionGranted]), so it never blocks the
     * offer there.
     */
    fun canShowHealthConnectOffer(
        sdkInt: Int,
        onboardingDone: Boolean,
        activityRecognitionGranted: Boolean,
        activityPromptResolved: Boolean
    ): Boolean {
        if (!onboardingDone) return false
        return isActivityRecognitionGranted(sdkInt, activityRecognitionGranted) ||
            activityPromptResolved
    }

    /** Which contextual permission explanation may be shown next. */
    enum class ContextualPermission { ACTIVITY_RECOGNITION, POST_NOTIFICATIONS, NONE }

    /**
     * QA #13: permissions are asked one at a time, in context, never
     * as a first-open barrage and never again on every cold start,
     * rotation or language change.
     *
     * - Nothing is asked before onboarding is done (the sign-in /
     *   sign-up choice and onboarding come first).
     * - ACTIVITY_RECOGNITION is first: it is what step counting
     *   needs. Its explanation card shows until the user resolves
     *   it (Allow, Later, or a system denial — all recorded by the
     *   caller in [activityPromptResolved]).
     * - POST_NOTIFICATIONS (API 33+ only; below that notifications
     *   need no runtime permission) is explained only after the
     *   activity prompt is resolved, and only in a LATER app
     *   session than the one that resolved the activity prompt
     *   ([resolvedPromptThisSession]) — one explanation per session
     *   at most, so the two never stack into a barrage.
     * - A granted permission is never asked for again; a resolved
     *   prompt is never re-shown. The honest "this is off" state
     *   after a denial lives in the Home banner (activity) and the
     *   Profile notifications section, not in repeated dialogs.
     */
    fun nextContextualPermission(
        sdkInt: Int,
        onboardingDone: Boolean,
        activityRecognitionGranted: Boolean,
        activityPromptResolved: Boolean,
        postNotificationsGranted: Boolean,
        notificationsPromptResolved: Boolean,
        resolvedPromptThisSession: Boolean
    ): ContextualPermission {
        if (!onboardingDone) return ContextualPermission.NONE
        // L1: below API 29 there is no activity runtime permission
        // to explain or ask for — it counts as granted.
        val activityGranted =
            isActivityRecognitionGranted(sdkInt, activityRecognitionGranted)
        if (!activityGranted && !activityPromptResolved) {
            return ContextualPermission.ACTIVITY_RECOGNITION
        }
        val activitySettled = activityGranted || activityPromptResolved
        if (activitySettled && !resolvedPromptThisSession &&
            sdkInt >= 33 && !postNotificationsGranted && !notificationsPromptResolved
        ) {
            return ContextualPermission.POST_NOTIFICATIONS
        }
        return ContextualPermission.NONE
    }
}
