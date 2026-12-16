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
 * Claude final-QA batch: F1 onboarding weight first entry,
 * F4 block-cancels-walk policy, F5 GPS km totals/XP/calories,
 * F14 auto-route GPS gate.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class FinalQaTest {

    @Test
    fun f1_onboardingWeightBecomesFirstEntryOnly() = runBlocking {
        val context = ApplicationProvider
            .getApplicationContext<android.content.Context>()
        val db = Room.inMemoryDatabaseBuilder(
            context, MashyDatabase::class.java
        ).allowMainThreadQueries().build()
        try {
            val repo = MashyRepository(db, context)
            repo.ensureSeeded()
            assertTrue(repo.logWeightIfFirst(85.0))
            assertEquals(85.0, repo.latestWeight()!!.weightKg, 0.001)
            assertEquals(1, repo.weightHistory().size)
            // Re-onboarding over real history fabricates nothing.
            assertFalse(repo.logWeightIfFirst(90.0))
            assertEquals(85.0, repo.latestWeight()!!.weightKg, 0.001)
            // Out of range never writes.
            assertFalse(repo.logWeightIfFirst(500.0))
        } finally {
            db.close()
        }
    }

    @Test
    fun f4_blockCancelsOpenAndAcceptedOnly() {
        assertTrue(BlockCancelPolicy.cancelOnBlock("ACCEPTED"))
        assertTrue(BlockCancelPolicy.cancelOnBlock("OPEN"))
        assertFalse(BlockCancelPolicy.cancelOnBlock("COMPLETED"))
        assertFalse(BlockCancelPolicy.cancelOnBlock("CANCELLED"))
        assertFalse(BlockCancelPolicy.cancelOnBlock("EXPIRED"))
        assertFalse(BlockCancelPolicy.cancelOnBlock(null))
        // Cancel stays enabled in a blocked chat; start does not.
        assertTrue(
            BlockCancelPolicy.cancelActionEnabled("ACCEPTED", true)
        )
        assertFalse(
            BlockCancelPolicy.startActionEnabled("ACCEPTED", true)
        )
        assertTrue(
            BlockCancelPolicy.startActionEnabled("ACCEPTED", false)
        )
    }

    @Test
    fun f5_gpsWalkWithNoStepsCountsKmXpAndKcal() {
        // Claude's case: 0.12 km GPS walk, 0 steps.
        assertEquals(0.12, Constants.effectiveWalkKm(0, 0.12), 1e-9)
        assertEquals(
            0.12,
            Constants.lifetimeKm(0, listOf(0 to 0.12)),
            1e-9
        )
        // XP distance part: floor(100 * 0.12) = 12.
        assertEquals(
            12L + 50L,
            Levels.xpFor(
                Constants.lifetimeKm(0, listOf(0 to 0.12)),
                totalWalks = 1, bestStreakDays = 0
            )
        )
        // Calories: 0.12 km at the flat implied rate ≈ 6.77.
        assertEquals(6.77, Constants.kcalForWalk(0, 0.12), 0.01)
        // Normal walk never double-counts: 1000 steps = 0.78 km,
        // GPS 0.80 km adds only the 0.02 excess.
        assertEquals(
            0.80,
            Constants.lifetimeKm(1000, listOf(1000 to 0.80)),
            1e-9
        )
        // GPS lower than steps: steps win.
        assertEquals(0.78, Constants.effectiveWalkKm(1000, 0.5), 1e-9)
        assertEquals(
            44.0, Constants.kcalForWalk(1000, 0.5), 1e-9
        )
        // Distance-source label matches the number shown.
        org.junit.Assert.assertTrue(Constants.distanceIsGps(0, 0.12))
        org.junit.Assert.assertTrue(
            Constants.distanceIsGps(1000, 0.80)
        )
        org.junit.Assert.assertFalse(
            Constants.distanceIsGps(1000, 0.5)
        )
        org.junit.Assert.assertFalse(
            Constants.distanceIsGps(1000, null)
        )
        org.junit.Assert.assertFalse(Constants.distanceIsGps(0, 0.0))
    }

    @Test
    fun autoRouteDefaultOnExplicitOffRespected() {
        val context = ApplicationProvider
            .getApplicationContext<android.content.Context>()
        context.getSharedPreferences(
            "mashy_auto_route", android.content.Context.MODE_PRIVATE
        ).edit().clear().commit()
        // Mahmoud: on by default, no hunting for the switch.
        assertTrue(AutoRoutePolicy.isEnabled(context))
        AutoRoutePolicy.setEnabled(context, false)
        assertFalse(AutoRoutePolicy.isEnabled(context))
        AutoRoutePolicy.setEnabled(context, true)
        assertTrue(AutoRoutePolicy.isEnabled(context))
    }

    @Test
    fun f14_autoRouteGpsNeedsOptInAndRealBout() {
        // Switched off: never GPS, however long the bout.
        assertFalse(AutoRoutePolicy.shouldStartGps(false, 5000, 3_600_000))
        // Opted in but pottering around the house: no GPS.
        assertFalse(AutoRoutePolicy.shouldStartGps(true, 10, 30_000))
        assertFalse(AutoRoutePolicy.shouldStartGps(true, 299, 179_999))
        // 300 steps or 3 minutes of continuous stepping: GPS.
        assertTrue(AutoRoutePolicy.shouldStartGps(true, 300, 60_000))
        assertTrue(AutoRoutePolicy.shouldStartGps(true, 200, 180_000))
    }
}
