package com.mashy.walkers.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Manual-pause route breaks (Claude d89ea53): resuming from a
 * manual pause must start a new route segment so movement made
 * while paused is not credited as walked distance and the route
 * line does not join across the pause. An auto pause deliberately
 * gets no break — its movement stays credited.
 */
class RouteSegmentsTest {

    // 0.001 degrees of latitude is ~111 m — the paused-movement
    // jump from the defect report.
    private val jumpKm = RouteSegments.haversineKm(30.0, 31.0, 30.001, 31.0)

    @Test
    fun `decodeSegments splits on break markers`() {
        val json = "[[30.0,31.0],[30.0005,31.0],[],[30.001,31.0],[30.0015,31.0]]"
        assertEquals(
            listOf(
                listOf(30.0 to 31.0, 30.0005 to 31.0),
                listOf(30.001 to 31.0, 30.0015 to 31.0)
            ),
            RouteSegments.decodeSegments(json)
        )
    }

    @Test
    fun `decodeSegments reads an old route without breaks as one segment`() {
        val json = "[[30.0,31.0,20.0],[30.0005,31.0],[30.001,31.0,25.0]]"
        assertEquals(
            listOf(listOf(30.0 to 31.0, 30.0005 to 31.0, 30.001 to 31.0)),
            RouteSegments.decodeSegments(json)
        )
        assertEquals(3, RouteSegments.decodePoints(json).size)
    }

    @Test
    fun `decodeSegments drops empty segments and bad input`() {
        assertEquals(emptyList<List<Pair<Double, Double>>>(), RouteSegments.decodeSegments(null))
        assertEquals(emptyList<List<Pair<Double, Double>>>(), RouteSegments.decodeSegments("[]"))
        assertEquals(emptyList<List<Pair<Double, Double>>>(), RouteSegments.decodeSegments("[[]]"))
        assertEquals(emptyList<List<Pair<Double, Double>>>(), RouteSegments.decodeSegments("not json"))
        // Leading/trailing/repeated breaks make no empty segments.
        assertEquals(
            listOf(listOf(30.0 to 31.0), listOf(30.001 to 31.0)),
            RouteSegments.decodeSegments("[[],[30.0,31.0],[],[],[30.001,31.0],[]]")
        )
    }

    @Test
    fun `appendBreak only breaks a route with points and no trailing break`() {
        assertEquals("[]", RouteSegments.appendBreak("[]"))
        assertEquals("[[]]", RouteSegments.appendBreak("[[]]"))
        assertEquals(
            "[[30.0,31.0],[]]",
            RouteSegments.appendBreak("[[30.0,31.0]]")
        )
        // Pause/resume twice with no GPS point between: one break.
        assertEquals(
            "[[30.0,31.0],[]]",
            RouteSegments.appendBreak("[[30.0,31.0],[]]")
        )
        // Malformed stored route is left untouched.
        assertEquals("not json", RouteSegments.appendBreak("not json"))
    }

    @Test
    fun `appendPoint adds no distance after a break`() {
        val before = RouteSegments.appendPoint("[[30.0,31.0]]", 30.0005, 31.0)
        assertTrue(before.addedKm > 0.0)
        val broken = RouteSegments.appendBreak(before.routeJson)
        // First point after the manual-pause break, ~55 m from the
        // pre-pause point: opens a new segment, credits nothing.
        val resumed = RouteSegments.appendPoint(broken, 30.001, 31.0)
        assertEquals(0.0, resumed.addedKm, 0.0)
        // The next point measures from the resume point as usual.
        val next = RouteSegments.appendPoint(resumed.routeJson, 30.0015, 31.0)
        assertEquals(jumpKm / 2, next.addedKm, 0.001)
        assertEquals(2, RouteSegments.decodeSegments(next.routeJson).size)
    }

    @Test
    fun `appendPoint without a break credits the segment as before`() {
        // The auto-pause shape (no break written): the jump across
        // the pause is credited — the explicit decision.
        val appended = RouteSegments.appendPoint("[[30.0,31.0]]", 30.001, 31.0)
        assertEquals(jumpKm, appended.addedKm, 0.001)
    }

    @Test
    fun `appendPoint preserves altitudes and breaks verbatim`() {
        val appended = RouteSegments.appendPoint(
            "[[30.0,31.0,20.0],[]]", 30.001, 31.0, alt = 55.0
        )
        assertEquals(0.0, appended.addedKm, 0.0)
        assertEquals(
            "[[30.0,31.0,20.0],[],[30.001,31.0,55.0]]",
            appended.routeJson
        )
    }

    @Test
    fun `backup round-trip preserves route breaks`() {
        // routeJson is an opaque string in Backup.WalkJson, and
        // export/import copy it verbatim — the break must survive.
        val route = "[[30.0,31.0,20.0],[30.0005,31.0,22.0],[],[30.001,31.0,55.0]]"
        val data = Backup.BackupData(
            walks = listOf(
                Backup.WalkJson(
                    startedAt = 1000L, endedAt = 2000L, durationSec = 600,
                    steps = 800, gpsKm = 0.12, routeJson = route,
                    kind = "SOLO", buddyId = null, date = "2026-12-16",
                    status = "FINISHED"
                )
            )
        )
        val restored = Backup.fromJson(Backup.toJson(data))
        assertEquals(route, restored.walks.single().routeJson)
        assertEquals(2, RouteSegments.decodeSegments(route).size)
    }
}

/**
 * The same contract at the repository level, where the manual/auto
 * decision lives: setLivePaused resume appends the break only when
 * the pause was manual (pausedByAuto = false).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ManualPauseRouteTest {

    private fun withRepo(block: suspend (MashyRepository) -> Unit) = runBlocking {
        val context = ApplicationProvider
            .getApplicationContext<android.content.Context>()
        val db = Room.inMemoryDatabaseBuilder(
            context, MashyDatabase::class.java
        ).allowMainThreadQueries().build()
        try {
            block(MashyRepository(db, context))
        } finally {
            db.close()
        }
    }

    @Test
    fun manualResumeBreaksRouteAndCreditsNoPausedMovement() = withRepo { repo ->
        repo.startLiveWalk(WalkKind.SOLO, null, null)
        repo.addGpsPoint(30.0, 31.0)
        repo.addGpsPoint(30.0005, 31.0)
        val kmBeforePause = repo.getLiveSession()!!.gpsKm
        assertTrue(kmBeforePause > 0.0)

        repo.setLivePaused(true)
        // A GPS fix landing while paused is never recorded.
        repo.addGpsPoint(30.0008, 31.0)
        assertEquals(kmBeforePause, repo.getLiveSession()!!.gpsKm, 0.0)

        repo.setLivePaused(false)
        val resumed = repo.getLiveSession()!!
        assertTrue(
            "manual resume must append a break: ${resumed.routeJson}",
            resumed.routeJson.endsWith(",[]]")
        )
        // First fix after resume, ~111 m from the pre-pause point:
        // movement made during the pause credits no distance.
        repo.addGpsPoint(30.0015, 31.0)
        assertEquals(kmBeforePause, repo.getLiveSession()!!.gpsKm, 0.0)
        assertEquals(2, repo.decodeSegments(repo.getLiveSession()!!.routeJson).size)
        // Walking on from there measures normally again.
        repo.addGpsPoint(30.002, 31.0)
        assertTrue(repo.getLiveSession()!!.gpsKm > kmBeforePause)
    }

    @Test
    fun autoResumeWritesNoBreakAndKeepsCreditingMovement() = withRepo { repo ->
        repo.startLiveWalk(WalkKind.SOLO, null, null)
        repo.addGpsPoint(30.0, 31.0)
        repo.addGpsPoint(30.0005, 31.0)
        val kmBeforePause = repo.getLiveSession()!!.gpsKm

        repo.setLivePaused(true, auto = true)
        repo.setLivePaused(false)
        val resumed = repo.getLiveSession()!!
        assertFalse(
            "auto resume must not append a break: ${resumed.routeJson}",
            resumed.routeJson.contains("[]")
        )
        // Explicit decision: auto-pause movement stays credited.
        repo.addGpsPoint(30.0015, 31.0)
        assertTrue(repo.getLiveSession()!!.gpsKm > kmBeforePause + 0.1)
        assertEquals(1, repo.decodeSegments(repo.getLiveSession()!!.routeJson).size)
    }

    @Test
    fun manualPauseBeforeAnyPointWritesNoBreak() = withRepo { repo ->
        repo.startLiveWalk(WalkKind.SOLO, null, null)
        repo.setLivePaused(true)
        repo.setLivePaused(false)
        assertEquals("[]", repo.getLiveSession()!!.routeJson)
        repo.addGpsPoint(30.0, 31.0)
        assertEquals(0.0, repo.getLiveSession()!!.gpsKm, 0.0)
    }

    @Test
    fun repeatedManualPauseResumeStacksNoBreaks() = withRepo { repo ->
        repo.startLiveWalk(WalkKind.SOLO, null, null)
        repo.addGpsPoint(30.0, 31.0)
        repo.setLivePaused(true)
        repo.setLivePaused(false)
        repo.setLivePaused(true)
        repo.setLivePaused(false)
        assertEquals("[[30.0,31.0],[]]", repo.getLiveSession()!!.routeJson)
    }

    @Test
    fun autoCheckerCannotFlipManualPauseToAuto() = withRepo { repo ->
        repo.startLiveWalk(WalkKind.SOLO, null, null)
        repo.addGpsPoint(30.0, 31.0)
        repo.setLivePaused(true)
        // Stale auto-pause checker firing during the manual pause.
        repo.setLivePaused(true, auto = true)
        assertFalse(repo.getLiveSession()!!.pausedByAuto)
        repo.setLivePaused(false)
        assertTrue(repo.getLiveSession()!!.routeJson.endsWith(",[]]"))
    }
}
