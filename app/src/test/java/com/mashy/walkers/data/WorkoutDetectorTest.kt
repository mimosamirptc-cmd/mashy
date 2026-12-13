package com.mashy.walkers.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * B1 / QA #7 + #8: exactly one suggestion at bout end, whole bout,
 * >= 10 min and >= 60 spm average cadence, RUN at >= 140 spm, and a
 * persisted bout survives a restart.
 */
class WorkoutDetectorTest {

    /** Feed [minutes] of stepping at [stepsPer10s] every 10 s from [t0]; returns end time. */
    private fun feed(d: WorkoutDetector, t0: Long, minutes: Int, stepsPer10s: Int): Long {
        var t = t0
        repeat(minutes * 6) {
            assertNull("no emission while bout is in progress", d.onSteps(t, stepsPer10s))
            t += 10_000L
        }
        return t
    }

    @Test
    fun `run cadence at bout end suggests RUN`() {
        val d = WorkoutDetector()
        // 25 steps / 10 s = 150 spm for 12 minutes.
        val end = feed(d, 1_000_000L, minutes = 12, stepsPer10s = 25)
        val bout = d.onIdle(end + 61_000L)
        assertNotNull(bout)
        assertEquals("RUN", bout!!.kind)
        assertEquals(12 * 6 * 25, bout.steps)
    }

    @Test
    fun `gap on next step event ends previous bout and starts fresh`() {
        val d = WorkoutDetector()
        val end = feed(d, 1_000_000L, minutes = 15, stepsPer10s = 18)
        // Next step arrives after a >60 s gap: previous bout emits.
        val emitted = d.onSteps(end + 120_000L, 18)
        assertNotNull(emitted)
        assertEquals(15 * 6 * 18, emitted!!.steps)
        // The fresh bout is open and short: ending it emits nothing.
        assertNull(d.onIdle(end + 300_000L))
    }

    @Test
    fun `persisted bout survives restart and emits once at end`() {
        val before = WorkoutDetector()
        val end = feed(before, 1_000_000L, minutes = 20, stepsPer10s = 18)
        val snapshot = before.snapshot()
        assertNotNull(snapshot)

        // Service restart: restore, then idle past the gap.
        val after = WorkoutDetector()
        after.restore(snapshot)
        val bout = after.onIdle(end + 120_000L)
        assertNotNull("restored bout must emit at end, not be discarded", bout)
        assertEquals(20 * 6 * 18, bout!!.steps)
        assertEquals("WALK", bout.kind)
        assertNull(after.onIdle(end + 240_000L))
    }

    @Test
    fun `restored bout within gap continues instead of emitting`() {
        val before = WorkoutDetector()
        val end = feed(before, 1_000_000L, minutes = 12, stepsPer10s = 18)
        val after = WorkoutDetector()
        after.restore(before.snapshot())
        // Steps resume within 60 s of the last pre-restart step.
        assertNull(after.onSteps(end - 10_000L + 30_000L, 18))
        val bout = after.onIdle(end + 180_000L)
        assertNotNull(bout)
        assertEquals(12 * 6 * 18 + 18, bout!!.steps)
    }

    @Test
    fun `over 500 continuous steps qualifies, 500 does not`() {
        val d = WorkoutDetector()
        assertNull(d.onSteps(1_000_000L, 250))
        assertNull(d.onSteps(1_060_000L, 250))
        assertNull(d.onIdle(1_121_000L))
        val d2 = WorkoutDetector()
        assertNull(d2.onSteps(1_000_000L, 251))
        assertNull(d2.onSteps(1_060_000L, 250))
        val bout = d2.onIdle(1_121_000L)
        assertNotNull(bout)
        assertEquals(501, bout!!.steps)
    }

    @Test
    fun `exactly 60 second gap does not end bout`() {
        val d = WorkoutDetector()
        val end = feed(d, 1_000_000L, minutes = 12, stepsPer10s = 18)
        val lastStep = end - 10_000L
        assertNull(d.onIdle(lastStep + 60_000L))
        assertNotNull(d.onIdle(lastStep + 60_001L))
    }
}
