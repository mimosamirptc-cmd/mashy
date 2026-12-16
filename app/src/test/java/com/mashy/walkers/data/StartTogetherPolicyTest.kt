package com.mashy.walkers.data

import org.junit.Assert.assertEquals
import org.junit.Test

class StartTogetherPolicyTest {

    private val plannedAt = 1_800_000_000_000L
    private val min = 60_000L

    @Test
    fun plannedTomorrowCannotStartToday() {
        assertEquals(
            StartTogetherPolicy.Gate.TOO_EARLY,
            StartTogetherPolicy.gate(
                RequestKind.PLANNED.name, plannedAt, 45,
                plannedAt - 24 * 60 * min
            )
        )
    }

    @Test
    fun plannedWindowOpensThirtyMinutesBefore() {
        assertEquals(
            StartTogetherPolicy.Gate.TOO_EARLY,
            StartTogetherPolicy.gate(
                RequestKind.PLANNED.name, plannedAt, 45,
                plannedAt - 31 * min
            )
        )
        assertEquals(
            StartTogetherPolicy.Gate.OK,
            StartTogetherPolicy.gate(
                RequestKind.PLANNED.name, plannedAt, 45,
                plannedAt - 30 * min
            )
        )
        assertEquals(
            StartTogetherPolicy.Gate.OK,
            StartTogetherPolicy.gate(
                RequestKind.PLANNED.name, plannedAt, 45, plannedAt
            )
        )
    }

    @Test
    fun plannedWindowClosesAfterDurationPlusGrace() {
        assertEquals(
            StartTogetherPolicy.Gate.OK,
            StartTogetherPolicy.gate(
                RequestKind.PLANNED.name, plannedAt, 45,
                plannedAt + 75 * min
            )
        )
        assertEquals(
            StartTogetherPolicy.Gate.TOO_LATE,
            StartTogetherPolicy.gate(
                RequestKind.PLANNED.name, plannedAt, 45,
                plannedAt + 76 * min
            )
        )
    }

    @Test
    fun meetupKilometresApartCannotStartTogether() {
        assertEquals(
            StartTogetherPolicy.Gate.TOO_FAR,
            StartTogetherPolicy.gate(
                RequestKind.NOW.name, null, 45, plannedAt,
                knownDistanceM = 2_000.0
            )
        )
        assertEquals(
            StartTogetherPolicy.Gate.OK,
            StartTogetherPolicy.gate(
                RequestKind.NOW.name, null, 45, plannedAt,
                knownDistanceM = 120.0
            )
        )
        // Unknown distance (not sharing) never blocks.
        assertEquals(
            StartTogetherPolicy.Gate.OK,
            StartTogetherPolicy.gate(
                RequestKind.NOW.name, null, 45, plannedAt,
                knownDistanceM = null
            )
        )
    }
}
