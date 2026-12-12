package com.mashy.walkers.data

import com.mashy.walkers.BuildConfig
import kotlin.math.abs

/**
 * BP: pure push decisions (no Android types beyond the generated
 * [BuildConfig] constant), JVM-tested in PushPolicyTest.
 *
 * - The Worker URL ships EMPTY: push sending is disabled until
 *   Mahmoud deploys the Cloudflare Worker and fills
 *   `PUSH_WORKER_URL` in app/build.gradle.kts. Empty = no notify
 *   calls, no topic subscription, and the honest "requests appear
 *   while the app is open" Buddy copy stays.
 * - Nearby Walk Now alerts are opt-in (default OFF). Opting in
 *   subscribes this phone to one FCM topic per geohash5 cell
 *   (`wn_<gh5>`, ~4-5 km) — Google learns that coarse cell, which
 *   is exactly why it needs explicit consent. The cell is kept in
 *   local SharedPreferences only: never in Firestore, never on
 *   the profile.
 * - A received Walk Now push is shown only when the approximate
 *   centre-to-centre distance from my last known cell to the
 *   request cell is within the request's rangeKm (the Worker's
 *   topic fan-out is deliberately over-inclusive). Unknown cell =
 *   drop silently, never guess.
 */
object PushPolicy {

    /**
     * True once Mahmoud has deployed the Worker and set the URL.
     * HTTPS only: every notify call carries a Firebase ID token,
     * which must never ride a plaintext http:// URL if the
     * constant is ever filled in wrong.
     */
    fun isPushConfigured(workerUrl: String = BuildConfig.PUSH_WORKER_URL): Boolean =
        workerUrl.trim().startsWith("https://")

    /** FCM topic for one geohash5 cell. */
    fun topicForCell(geohash5: String): String = "wn_$geohash5"

    /**
     * Show a received Walk Now push? [myGeohash6] is my last known
     * cell (local only, may be null), [requestGeohash6] and
     * [rangeKm] ride the data payload (the cell is already on the
     * public request doc). Anything unparsable drops the push.
     */
    fun shouldShowWalkNow(
        myGeohash6: String?,
        requestGeohash6: String?,
        rangeKm: Int?,
        creatorUid: String? = null,
        myUid: String? = null,
        expiresAtMs: Long? = null,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (myGeohash6.isNullOrBlank() || requestGeohash6.isNullOrBlank()) return false
        // Cells are geohash6 exactly; a longer/shorter cell in a
        // payload is not something the Worker sends — drop it.
        if (myGeohash6.length != 6 || requestGeohash6.length != 6) return false
        // The app only offers 1/3/5 km (Constants.WALK_NOW_RANGES);
        // an out-of-band range must not widen the alert radius.
        if (rangeKm == null || rangeKm !in 1..5) return false
        if (!GeoHash.isValid(myGeohash6) || !GeoHash.isValid(requestGeohash6)) return false
        // My own request comes back to me through my own topic
        // subscription — never alert me about myself.
        if (!creatorUid.isNullOrBlank() && creatorUid == myUid) return false
        // FCM can hold a push for an offline phone; a request that
        // already expired must not alert late.
        if (expiresAtMs != null && expiresAtMs <= nowMs) return false
        return GeoHash.approxDistanceKm(myGeohash6, requestGeohash6) <= rangeKm
    }

    /**
     * Accept/message pushes name their recipient: show only when
     * that is the account signed in on THIS phone right now. A
     * stale token (sign-out / account switch) can deliver the
     * previous account's alert to this device — drop it instead
     * of showing another account's notification.
     */
    fun isForCurrentUser(recipientUid: String?, myUid: String?): Boolean =
        !recipientUid.isNullOrBlank() && recipientUid == myUid

    /**
     * Which Buddy note to show: the push wording only when the
     * Worker is configured AND the user opted in; otherwise the
     * honest open-app wording (B2 copy) stays.
     */
    fun usePushBuddyCopy(workerUrl: String, optedIn: Boolean): Boolean =
        isPushConfigured(workerUrl) && optedIn

    /** Clock-skew threshold for the create-denied message (BZ review). */
    const val CLOCK_SKEW_THRESHOLD_MS = 5 * 60 * 1000L

    /**
     * True when the phone clock differs from server time by more
     * than 5 minutes — the point where the Firestore rules (which
     * compare expiresAt/plannedAt against server time) start
     * refusing creates. [serverMs] is measured, never assumed.
     */
    fun isClockSkewed(localMs: Long, serverMs: Long): Boolean =
        abs(localMs - serverMs) > CLOCK_SKEW_THRESHOLD_MS

    /** A blank profile name can never create a request (rules: size > 0). */
    fun canCreateWithName(profileName: String?): Boolean =
        !profileName.isNullOrBlank()
}
