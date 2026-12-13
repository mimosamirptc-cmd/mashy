package com.mashy.walkers.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** BZ / QA #10: expiry arithmetic must match firestore.rules. */
class WalkRequestTimingTest {

    @Test
    fun nowExpiresThirtyMinutesAfterCreation() {
        val created = 1_800_000_000_000L
        assertEquals(
            created + 30 * 60_000L,
            WalkRequestTiming.expiresAtMs("NOW", created, null, 45)
        )
    }

    @Test
    fun plannedExpiresAtSlotPlusDurationPlusGrace() {
        val planned = WalkRequestTiming.plannedAtMs("2026-12-13", "18:00")!!
        assertEquals(
            planned + (45 + 30) * 60_000L,
            WalkRequestTiming.expiresAtMs("PLANNED", 0L, planned, 45)
        )
        // Cairo slot: 18:00 Africa/Cairo is 16:00 UTC in December (UTC+2).
        val utcHour = java.time.Instant.ofEpochMilli(planned)
            .atZone(java.time.ZoneId.of("UTC")).hour
        assertEquals(16, utcHour)
    }

    @Test
    fun deleteAtIsExpiresPlusSevenDays() {
        val expires = 1_800_000_000_000L
        assertEquals(
            expires + 7L * 24 * 60 * 60 * 1000,
            WalkRequestTiming.deleteAtMs(expires)
        )
    }

    @Test
    fun messageDeleteAtCopiesParentExactly() {
        val now = 1_800_000_000_000L
        val parent = now + 7L * 24 * 60 * 60 * 1000
        assertEquals(
            parent,
            WalkRequestTiming.messageDeleteAtMs(parent, now)
        )
        // Already-past parent deleteAt is copied as-is: the rules
        // allow the parent value even when past, so TTL cleans
        // the message with its (old) request.
        val pastParent = now - 24L * 60 * 60 * 1000
        assertEquals(
            pastParent,
            WalkRequestTiming.messageDeleteAtMs(pastParent, now)
        )
    }

    @Test
    fun messageDeleteAtFallbackStaysInsideRulesThirtyDayBound() {
        val now = 1_800_000_000_000L
        val fallback = WalkRequestTiming.messageDeleteAtMs(null, now)
        // firestore.rules: (request.time, request.time + 30d].
        assertTrue(fallback > now)
        assertTrue(fallback <= now + 30L * 24 * 60 * 60 * 1000)
        assertEquals(now + 29L * 24 * 60 * 60 * 1000, fallback)
    }

    @Test
    fun junkSlotParsesToNull() {
        assertNull(WalkRequestTiming.plannedAtMs("not-a-date", "18:00"))
        assertNull(WalkRequestTiming.plannedAtMs("2026-12-13", "99:99"))
    }

    @Test
    fun expiredIncludesMissingExpiry() {
        val now = 1_800_000_000_000L
        assertTrue(WalkRequestTiming.isExpired(null, now)) // pre-BZ doc
        assertTrue(WalkRequestTiming.isExpired(now, now))
        assertTrue(WalkRequestTiming.isExpired(now - 1, now))
        assertFalse(WalkRequestTiming.isExpired(now + 1, now))
    }
}
