package com.mashy.walkers.data

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure decisions for direct-chat inbox state and consented live
 * location sharing. No Android/Firebase types, so the privacy and
 * anti-spam rules are JVM-tested.
 */
object DirectChatPolicy {
    fun isUnread(
        myUid: String,
        lastSenderUid: String?,
        lastMessageAtMs: Long?,
        myReadAtMs: Long?
    ): Boolean =
        !lastSenderUid.isNullOrBlank() &&
            lastSenderUid != myUid &&
            lastMessageAtMs != null &&
            lastMessageAtMs > (myReadAtMs ?: 0L)
}

object LiveLocationPolicy {
    const val SESSION_TTL_MS = 35L * 60L * 1000L
    const val FRESH_MS = 60_000L
    const val PROMPT_FRESH_MS = 30_000L
    const val PROMPT_DISTANCE_M = 150.0
    const val REARM_DISTANCE_M = 150.0
    const val MAX_PUBLISH_ACCURACY_M = 100.0
    const val MAX_PROMPT_ACCURACY_M = 150.0
    const val MAX_PROMPT_COMBINED_ACCURACY_M = 200.0
    const val PROMPT_COOLDOWN_MS = 5L * 60L * 1000L
    const val PROMPT_SNOOZE_MS = 2L * 60L * 1000L
    const val MIN_PROMPT_SAMPLE_GAP_MS = 4_000L
    const val REQUIRED_NEAR_SAMPLES = 2

    fun distanceMeters(
        lat1: Double,
        lng1: Double,
        lat2: Double,
        lng2: Double
    ): Double {
        val earthRadiusM = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLng / 2) * sin(dLng / 2)
        return earthRadiusM * 2 * atan2(sqrt(a), sqrt(1 - a))
    }

    fun isFresh(updatedAtMs: Long, expiresAtMs: Long, nowMs: Long): Boolean =
        updatedAtMs > 0L &&
            expiresAtMs > nowMs &&
            nowMs - updatedAtMs in 0..FRESH_MS

    fun canPublish(accuracyM: Double, fixAgeMs: Long): Boolean =
        accuracyM.isFinite() &&
            accuracyM in 0.0..MAX_PUBLISH_ACCURACY_M &&
            fixAgeMs in 0..PROMPT_FRESH_MS

    /**
     * Sharing is tied to an accepted request. Walk Now may continue
     * past the request's discovery expiry while the walk itself is
     * live; planned walks only open 30 minutes before the slot and
     * close two hours after the planned duration, so accepting a
     * future walk never starts sharing days early.
     */
    fun isSharingWindowOpen(
        status: String,
        kind: String,
        plannedAtMs: Long?,
        durationMin: Int,
        nowMs: Long
    ): Boolean {
        if (status != RequestStatus.ACCEPTED.name) return false
        if (kind == RequestKind.NOW.name) return true
        val plannedAt = plannedAtMs ?: return false
        val opensAt = plannedAt - 30L * 60L * 1000L
        val closesAt = plannedAt +
            (durationMin.coerceAtLeast(0) + 120L) * 60L * 1000L
        return nowMs in opensAt..closesAt
    }

    data class ProximityState(
        val nearSamples: Int = 0,
        val lastNearSampleAtMs: Long = 0L,
        val suppressedUntilMs: Long = 0L,
        val needsRearm: Boolean = false,
        val answered: Boolean = false
    )

    data class ProximityResult(
        val state: ProximityState,
        val showPrompt: Boolean
    )

    /**
     * “Did you find them?” needs two qualifying samples at least
     * four seconds apart. A single GPS jump inside 100 m, a stale
     * fix, or poor accuracy never prompts. Showing the prompt starts
     * a cooldown immediately; “No” additionally requires moving
     * beyond 150 m before it can re-arm, so standing near the same
     * person cannot produce repeated dialogs.
     */
    fun evaluateProximity(
        state: ProximityState,
        distanceM: Double?,
        ownAccuracyM: Double?,
        partnerAccuracyM: Double?,
        ownAgeMs: Long?,
        partnerAgeMs: Long?,
        nowMs: Long
    ): ProximityResult {
        if (state.answered || distanceM == null || !distanceM.isFinite()) {
            return ProximityResult(state, false)
        }
        if (distanceM > REARM_DISTANCE_M) {
            return ProximityResult(
                state.copy(nearSamples = 0, needsRearm = false),
                false
            )
        }
        val qualifies = distanceM <= PROMPT_DISTANCE_M &&
            ownAccuracyM != null && partnerAccuracyM != null &&
            ownAccuracyM.isFinite() && partnerAccuracyM.isFinite() &&
            ownAccuracyM in 0.0..MAX_PROMPT_ACCURACY_M &&
            partnerAccuracyM in 0.0..MAX_PROMPT_ACCURACY_M &&
            ownAccuracyM + partnerAccuracyM <=
                MAX_PROMPT_COMBINED_ACCURACY_M &&
            ownAgeMs != null && partnerAgeMs != null &&
            ownAgeMs in 0..PROMPT_FRESH_MS &&
            partnerAgeMs in 0..PROMPT_FRESH_MS
        if (!qualifies) {
            return ProximityResult(
                if (distanceM > 110.0) {
                    state.copy(nearSamples = 0)
                } else {
                    state
                },
                false
            )
        }
        if (state.needsRearm || nowMs < state.suppressedUntilMs) {
            return ProximityResult(state.copy(nearSamples = 0), false)
        }
        if (state.lastNearSampleAtMs > 0L &&
            nowMs - state.lastNearSampleAtMs < MIN_PROMPT_SAMPLE_GAP_MS
        ) {
            return ProximityResult(state, false)
        }
        val samples = state.nearSamples + 1
        return if (samples >= REQUIRED_NEAR_SAMPLES) {
            ProximityResult(
                state.copy(
                    nearSamples = 0,
                    lastNearSampleAtMs = nowMs,
                    suppressedUntilMs = nowMs + PROMPT_COOLDOWN_MS
                ),
                true
            )
        } else {
            ProximityResult(
                state.copy(
                    nearSamples = samples,
                    lastNearSampleAtMs = nowMs
                ),
                false
            )
        }
    }

    fun onPromptNo(state: ProximityState, nowMs: Long): ProximityState =
        state.copy(
            nearSamples = 0,
            suppressedUntilMs = nowMs + PROMPT_COOLDOWN_MS,
            needsRearm = true
        )

    fun onPromptDismissed(
        state: ProximityState,
        nowMs: Long
    ): ProximityState = state.copy(
        nearSamples = 0,
        suppressedUntilMs = nowMs + PROMPT_SNOOZE_MS
    )

    fun onPromptYes(state: ProximityState): ProximityState =
        state.copy(nearSamples = 0, answered = true)
}
