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
