package com.mashy.walkers.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * B1 / QA #1 regression tests: Health Connect steps and built-in
 * steps are the same steps — the day total is
 * max(builtIn + manual, hcTotal), never the sum.
 */
class DayStepMathTest {

    @Test
    fun `sync 9000 after 5000 built-in then sensor catch-up 4000 stays 9000`() {
        // Service was killed at 5,000; HC reports the real 9,000.
        val synced = DayStepMath.sync(
            DayStepMath.Buckets(background = 5_000),
            hcTotal = 9_000
        )
        assertEquals(4_000, synced.health)
        assertEquals(9_000, synced.total)

        // The service restarts and the sensor delivers the same
        // 4,000 steps it counted while the service was dead.
        val caughtUp = DayStepMath.addDelta(
            synced, 4_000, DayStepMath.DeltaBucket.BACKGROUND
        )
        assertEquals(9_000, caughtUp.background)
        assertEquals(0, caughtUp.health)
        assertEquals("total must stay 9,000, not double to 13,000", 9_000, caughtUp.total)
    }

    @Test
    fun `built-in ahead of HC sync changes nothing`() {
        val current = DayStepMath.Buckets(live = 3_000, background = 7_000)
        val synced = DayStepMath.sync(current, hcTotal = 9_000)
        assertEquals(0, synced.health)
        assertEquals(10_000, synced.total)
        assertEquals(current, synced)
    }

    @Test
    fun `large background excess is repaired to the HC total`() {
        // Mahmoud 2026-12-18: Mashy showed over 4,000 steps while
        // Samsung Health showed about 1,400 real steps, after an
        // overnight catch-up delta had been credited to Friday.
        // The next HC sync must pull the inflated background
        // bucket back instead of hiding behind max().
        val repaired = DayStepMath.sync(
            DayStepMath.Buckets(background = 4_000),
            hcTotal = 1_400
        )
        assertEquals(1_400, repaired.background)
        assertEquals(0, repaired.health)
        assertEquals(1_400, repaired.total)

        // Real steps after the repair count normally, and a later
        // HC total tops the day up again if HC had merely lagged.
        val walked = DayStepMath.addDelta(
            repaired, 100, DayStepMath.DeltaBucket.BACKGROUND
        )
        assertEquals(1_500, walked.total)
        val caughtUp = DayStepMath.sync(walked, hcTotal = 4_100)
        assertEquals(2_600, caughtUp.health)
        assertEquals(4_100, caughtUp.total)
    }

    @Test
    fun `repair never removes live or manual steps`() {
        val repaired = DayStepMath.sync(
            DayStepMath.Buckets(
                live = 3_000,
                background = 4_000,
                manual = 500
            ),
            hcTotal = 1_400
        )
        assertEquals(3_000, repaired.live)
        assertEquals(0, repaired.background)
        assertEquals(500, repaired.manual)
        assertEquals(3_500, repaired.total)
    }

    @Test
    fun `small background excess is HC lag and is left alone`() {
        val current = DayStepMath.Buckets(background = 2_400)
        val synced = DayStepMath.sync(current, hcTotal = 1_400)
        assertEquals(current, synced)
        assertEquals(2_400, synced.total)
    }

    @Test
    fun `zero HC total never repairs background steps away`() {
        val current = DayStepMath.Buckets(background = 4_000)
        val synced = DayStepMath.sync(current, hcTotal = 0)
        assertEquals(current, synced)
    }

    @Test
    fun `manual steps are counted once, not once plus HC`() {
        // 4,000 built-in + 1,000 manual already counted; HC says 9,000.
        val synced = DayStepMath.sync(
            DayStepMath.Buckets(background = 4_000, manual = 1_000),
            hcTotal = 9_000
        )
        assertEquals(4_000, synced.health)
        assertEquals(9_000, synced.total)

        // Sensor catch-up of the HC-only part absorbs into health;
        // the manual 1,000 is still in the total exactly once.
        val caughtUp = DayStepMath.addDelta(
            synced, 4_000, DayStepMath.DeltaBucket.BACKGROUND
        )
        assertEquals(1_000, caughtUp.manual)
        assertEquals(0, caughtUp.health)
        assertEquals(9_000, caughtUp.total)
    }

    @Test
    fun `live-walk delta absorbs into health first`() {
        val synced = DayStepMath.sync(
            DayStepMath.Buckets(background = 5_000),
            hcTotal = 9_000
        )
        // A live walk banks 6,000: 4,000 were already in the total
        // via HC, only 2,000 are new.
        val afterWalk = DayStepMath.addDelta(
            synced, 6_000, DayStepMath.DeltaBucket.LIVE
        )
        assertEquals(6_000, afterWalk.live)
        assertEquals(0, afterWalk.health)
        assertEquals(11_000, afterWalk.total)
    }

    @Test
    fun `re-sync recomputes health and may shrink it`() {
        val synced = DayStepMath.sync(
            DayStepMath.Buckets(background = 5_000),
            hcTotal = 9_000
        )
        // HC later reports a lower total (e.g. a source app removed
        // records): health shrinks, built-in steps are untouched.
        val resynced = DayStepMath.sync(synced, hcTotal = 7_000)
        assertEquals(2_000, resynced.health)
        assertEquals(7_000, resynced.total)
        // Syncing the same total again is a no-op (idempotent).
        assertEquals(resynced, DayStepMath.sync(resynced, hcTotal = 7_000))
    }

    @Test
    fun `manual delta after sync does not double count`() {
        val synced = DayStepMath.sync(
            DayStepMath.Buckets(background = 5_000),
            hcTotal = 9_000
        )
        val afterManual = DayStepMath.addDelta(
            synced, 1_000, DayStepMath.DeltaBucket.MANUAL
        )
        assertEquals(1_000, afterManual.manual)
        assertEquals(3_000, afterManual.health)
        assertEquals(9_000, afterManual.total)
    }

    @Test
    fun `HC sync during live walk does not bank walk twice on finish`() {
        // Mahmoud's case: 1,526 steps before the walk, a 3,967-step
        // live walk, Samsung/HC total 5,493. A sync landing while
        // the walk is still unbanked must import no health steps.
        val synced = DayStepMath.sync(
            DayStepMath.Buckets(background = 1_526),
            hcTotal = 5_493,
            unbankedLiveSteps = 3_967
        )
        assertEquals(0, synced.health)
        assertEquals(1_526, synced.total)

        val finished = DayStepMath.addDelta(
            synced, 3_967, DayStepMath.DeltaBucket.LIVE
        )
        assertEquals(5_493, finished.total)
    }

    @Test
    fun `HC sync before walk then finish stays at HC total`() {
        val synced = DayStepMath.sync(
            DayStepMath.Buckets(background = 1_526),
            hcTotal = 1_526
        )
        val finished = DayStepMath.addDelta(
            synced, 3_967, DayStepMath.DeltaBucket.LIVE
        )
        assertEquals(5_493, finished.total)
    }
}
