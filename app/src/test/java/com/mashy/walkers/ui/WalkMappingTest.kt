package com.mashy.walkers.ui

import com.mashy.walkers.data.GeoHash
import com.mashy.walkers.data.RequestStatus
import com.mashy.walkers.ui.screens.SosLongPress
import com.mashy.walkers.ui.screens.WalkNowCardState
import com.mashy.walkers.ui.screens.approxDistanceKmOrNull
import com.mashy.walkers.ui.screens.formatApproxDistanceKm
import com.mashy.walkers.ui.screens.formatPaceLabel
import com.mashy.walkers.ui.screens.paceMinPerKm
import com.mashy.walkers.ui.screens.walkNowCardState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R3a mapping tests: walk-request status -> card state
 * (incl. expiresAt in the past -> expired even while OPEN),
 * approximate distance from the geohash cell, pace
 * formatting, SOS long-press threshold.
 */
class WalkMappingTest {

    private val now = 1_700_000_000_000L

    @Test
    fun openNotExpiredIsSearching() {
        assertEquals(
            WalkNowCardState.SEARCHING,
            walkNowCardState(
                RequestStatus.OPEN.name, now + 60_000, now, false
            )
        )
    }

    @Test
    fun openPastExpiryIsExpiredEvenThoughOpen() {
        assertEquals(
            WalkNowCardState.EXPIRED,
            walkNowCardState(
                RequestStatus.OPEN.name, now - 1, now, false
            )
        )
        assertEquals(
            WalkNowCardState.EXPIRED,
            walkNowCardState(
                RequestStatus.OPEN.name, now, now, false
            )
        )
    }

    @Test
    fun openTimedOutIsNoOneYet() {
        assertEquals(
            WalkNowCardState.NO_ONE_YET,
            walkNowCardState(
                RequestStatus.OPEN.name, now + 60_000, now, true
            )
        )
    }

    @Test
    fun terminalStatusesMap() {
        assertEquals(
            WalkNowCardState.ACCEPTED,
            walkNowCardState(
                RequestStatus.ACCEPTED.name, now - 1, now, false
            )
        )
        assertEquals(
            WalkNowCardState.CANCELLED,
            walkNowCardState(
                RequestStatus.CANCELLED.name, now + 1, now, false
            )
        )
        assertEquals(
            WalkNowCardState.COMPLETED,
            walkNowCardState(
                RequestStatus.COMPLETED.name, now + 1, now, false
            )
        )
        assertEquals(
            WalkNowCardState.EXPIRED,
            walkNowCardState(
                RequestStatus.EXPIRED.name, now + 1, now, false
            )
        )
    }

    @Test
    fun legacyNoExpiryIsExpired() {
        // Pre-BZ policy (WalkRequestTiming): null/0 expiry
        // reads expired, never searching forever.
        assertEquals(
            WalkNowCardState.EXPIRED,
            walkNowCardState(RequestStatus.OPEN.name, 0L, now, false)
        )
        assertEquals(
            WalkNowCardState.EXPIRED,
            walkNowCardState(RequestStatus.OPEN.name, null, now, false)
        )
    }

    @Test
    fun approxDistanceSameCellIsZero() {
        val cell = GeoHash.encode(30.0131, 31.2089, 6)
        assertEquals(
            0.0, approxDistanceKmOrNull(cell, cell)!!, 0.001
        )
    }

    @Test
    fun approxDistanceNeighbourCellPositive() {
        val a = GeoHash.encode(30.0131, 31.2089, 6)
        val b = GeoHash.encode(30.0500, 31.2500, 6)
        val km = approxDistanceKmOrNull(a, b)!!
        assertTrue(km > 0.0)
        assertTrue(km < 20.0)
    }

    @Test
    fun approxDistanceInvalidIsNull() {
        assertNull(approxDistanceKmOrNull("", "u4pruy"))
        assertNull(approxDistanceKmOrNull("u4pruy", ""))
        assertNull(approxDistanceKmOrNull("u4pr", "u4pruy"))
        assertNull(approxDistanceKmOrNull("!!!!!!", "u4pruy"))
    }

    @Test
    fun approxDistanceLabelLocalized() {
        assertEquals("١٫٤", formatApproxDistanceKm(1.44, true))
        assertEquals("1.4", formatApproxDistanceKm(1.44, false))
        assertEquals("٠٫٠", formatApproxDistanceKm(0.0, true))
        // BZ2 0.5 multiples render one decimal, never 0.50.
        assertEquals("١٫٥", formatApproxDistanceKm(1.5, true))
        assertEquals("0.5", formatApproxDistanceKm(0.5, false))
    }

    @Test
    fun paceFormatting() {
        // 30 min over 2.5 km = 12:00 /km.
        assertEquals(12.0, paceMinPerKm(1800, 2.5)!!, 0.001)
        // Value only; the د/كم unit renders separately in UI.
        assertEquals("١٢:٠٠", formatPaceLabel(1800, 2.5, true))
        assertEquals("12:00", formatPaceLabel(1800, 2.5, false))
        // 10:30 pace keeps seconds (630 s over 1 km).
        assertEquals("10:30", formatPaceLabel(630, 1.0, false))
    }

    @Test
    fun paceNullWhenTooShort() {
        assertNull(paceMinPerKm(0, 2.5))
        assertNull(paceMinPerKm(600, 0.0))
        assertNull(paceMinPerKm(600, 0.04))
        assertNull(formatPaceLabel(600, 0.04, true))
    }

    @Test
    fun sosLongPressThreshold() {
        assertEquals(2000L, SosLongPress.THRESHOLD_MS)
        assertFalse(SosLongPress.shouldTrigger(0, false))
        assertFalse(SosLongPress.shouldTrigger(1999, false))
        assertTrue(SosLongPress.shouldTrigger(2000, false))
        assertTrue(SosLongPress.shouldTrigger(5000, false))
        assertFalse(SosLongPress.shouldTrigger(5000, true))
    }

    @Test
    fun sosLongPressHeldMsIsClockBased() {
        // FINAL-3 (FIX-M51 #5): held time comes from uptime
        // readings, so a janky device where few delay-loop
        // iterations ran still triggers at a real 2 s.
        assertEquals(0L, SosLongPress.heldMs(1_000L, 1_000L))
        assertEquals(1_999L, SosLongPress.heldMs(1_000L, 2_999L))
        assertEquals(2_000L, SosLongPress.heldMs(1_000L, 3_000L))
        assertTrue(
            SosLongPress.shouldTrigger(
                SosLongPress.heldMs(1_000L, 3_000L), false
            )
        )
        // A reading before the start clamps to 0, never negative.
        assertEquals(0L, SosLongPress.heldMs(3_000L, 1_000L))
    }

    @Test
    fun sosLongPressProgressClamps() {
        assertEquals(0f, SosLongPress.progress(0), 0.001f)
        assertEquals(0.5f, SosLongPress.progress(1000), 0.001f)
        assertEquals(1f, SosLongPress.progress(2000), 0.001f)
        assertEquals(1f, SosLongPress.progress(9999), 0.001f)
        assertEquals(0f, SosLongPress.progress(-5), 0.001f)
    }
}
