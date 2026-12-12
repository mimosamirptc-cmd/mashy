package com.mashy.walkers.service

import com.mashy.walkers.service.ForegroundServicePolicy.ContextualPermission
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B0 (QA #2 + #13): the foreground-service type / start decision and
 * the contextual-permission sequencing. These are the extractable
 * rules behind the Android 14+ first-open crash fix; the platform
 * behaviour itself (SecurityException on an unmet prerequisite, the
 * FGS promotion deadline) still needs an API 34 emulator/device.
 */
class ForegroundServicePolicyTest {

    private val health = ForegroundServicePolicy.TYPE_HEALTH
    private val location = ForegroundServicePolicy.TYPE_LOCATION
    private val none = ForegroundServicePolicy.TYPE_NONE

    private fun types(
        sdk: Int,
        activity: Boolean = false,
        fine: Boolean = false,
        locationOn: Boolean = false,
        liveWalk: Boolean = false
    ) = ForegroundServicePolicy.foregroundTypes(sdk, activity, fine, locationOn, liveWalk)

    private fun canStart(
        sdk: Int,
        activity: Boolean = false,
        fine: Boolean = false,
        locationOn: Boolean = false,
        liveWalk: Boolean = false
    ) = ForegroundServicePolicy.canStart(sdk, activity, fine, locationOn, liveWalk)

    // ------------------------------------------------------------ API 34+ types

    @Test
    fun `api34 fresh install with no permissions claims no type and must not start`() {
        assertEquals(none, types(sdk = 34))
        assertFalse(canStart(sdk = 34))
        // Even a live walk cannot start the service with nothing granted.
        assertEquals(none, types(sdk = 34, liveWalk = true))
        assertFalse(canStart(sdk = 34, liveWalk = true))
    }

    @Test
    fun `api34 activity only is health only, background and live walk alike`() {
        assertEquals(health, types(sdk = 34, activity = true))
        // No location permission: a live walk must not claim location.
        assertEquals(health, types(sdk = 34, activity = true, liveWalk = true))
        assertTrue(canStart(sdk = 34, activity = true))
    }

    @Test
    fun `api34 location is claimed only during a live walk`() {
        // Granted + switched on, but background counting: health only.
        assertEquals(
            health,
            types(sdk = 34, activity = true, fine = true, locationOn = true, liveWalk = false)
        )
        assertEquals(
            health or location,
            types(sdk = 34, activity = true, fine = true, locationOn = true, liveWalk = true)
        )
    }

    @Test
    fun `api34 location services off means location is never claimed`() {
        // The platform prerequisite is permission AND location on.
        assertEquals(
            health,
            types(sdk = 34, activity = true, fine = true, locationOn = false, liveWalk = true)
        )
        // GPS-only walk with location off: nothing claimable, no start.
        assertEquals(none, types(sdk = 34, fine = true, locationOn = false, liveWalk = true))
        assertFalse(canStart(sdk = 34, fine = true, locationOn = false, liveWalk = true))
    }

    @Test
    fun `api34 gps-only live walk runs on location type without activity permission`() {
        assertEquals(location, types(sdk = 34, fine = true, locationOn = true, liveWalk = true))
        assertTrue(canStart(sdk = 34, fine = true, locationOn = true, liveWalk = true))
        // But location alone never starts background counting.
        assertEquals(none, types(sdk = 34, fine = true, locationOn = true, liveWalk = false))
        assertFalse(canStart(sdk = 34, fine = true, locationOn = true, liveWalk = false))
    }

    @Test
    fun `api35 follows the api34 rules`() {
        assertEquals(none, types(sdk = 35))
        assertFalse(canStart(sdk = 35))
        assertEquals(
            health or location,
            types(sdk = 35, activity = true, fine = true, locationOn = true, liveWalk = true)
        )
    }

    // ------------------------------------------------------------ pre-34 types

    @Test
    fun `api29 to 33 health is not expressible and activity alone uses legacy promotion`() {
        for (sdk in listOf(29, 31, 33)) {
            // TYPE_NONE here is the legacy-manifest sentinel, not
            // "must not start": canStart tells the two apart.
            assertEquals(none, types(sdk = sdk, activity = true))
            assertTrue(canStart(sdk = sdk, activity = true))
        }
    }

    @Test
    fun `api29 to 33 live walk with fine location claims location explicitly`() {
        for (sdk in listOf(29, 33)) {
            assertEquals(
                location,
                types(sdk = sdk, activity = true, fine = true, locationOn = true, liveWalk = true)
            )
            assertEquals(
                location,
                types(sdk = sdk, fine = true, locationOn = true, liveWalk = true)
            )
            assertTrue(canStart(sdk = sdk, fine = true, locationOn = true, liveWalk = true))
        }
    }

    @Test
    fun `pre34 with nothing granted still must not start`() {
        // API 29+ only: below 29 the activity permission does not
        // exist and counts as granted (see the L1 test below).
        for (sdk in listOf(29, 33)) {
            assertFalse(canStart(sdk = sdk))
            assertFalse(canStart(sdk = sdk, liveWalk = true))
            // Fine location granted but services off, no activity: no start.
            assertFalse(canStart(sdk = sdk, fine = true, locationOn = false, liveWalk = true))
        }
    }

    @Test
    fun `below api29 activity recognition counts as granted`() {
        // L1: the runtime permission arrived in API 29; on 26–28
        // the raw check reports denied although the sensor needs
        // no permission, so the helper — and every policy decision
        // built on it — treats it as granted.
        for (sdk in listOf(26, 28)) {
            assertTrue(
                ForegroundServicePolicy.isActivityRecognitionGranted(sdk, false)
            )
            // Counting may start with the raw check reporting denied.
            assertTrue(canStart(sdk = sdk))
            assertTrue(canStart(sdk = sdk, liveWalk = true))
            // And no explanation card is ever shown for it.
            assertEquals(ContextualPermission.NONE, next(sdk = sdk))
        }
        // From API 29 the raw grant decides.
        assertFalse(
            ForegroundServicePolicy.isActivityRecognitionGranted(29, false)
        )
        assertTrue(
            ForegroundServicePolicy.isActivityRecognitionGranted(29, true)
        )
        assertEquals(
            ContextualPermission.ACTIVITY_RECOGNITION, next(sdk = 29)
        )
    }

    @Test
    fun `below api29 there is no typed promotion at all`() {
        for (sdk in listOf(26, 28)) {
            assertEquals(
                none,
                types(sdk = sdk, activity = true, fine = true, locationOn = true, liveWalk = true)
            )
            // Legacy two-argument promotion still runs counting / GPS.
            assertTrue(canStart(sdk = sdk, activity = true))
            assertTrue(canStart(sdk = sdk, fine = true, locationOn = true, liveWalk = true))
        }
    }

    // ------------------------------------- B0.1 location-refusal retry (B0-1)

    private fun retry(sdk: Int, types: Int) =
        ForegroundServicePolicy.retryTypesAfterLocationRefusal(sdk, types)

    @Test
    fun `api34 health plus location refused retries health only`() {
        // The Android 14 background while-in-use refusal: counting
        // must survive on health alone instead of the service
        // stopping until the app is next opened.
        assertEquals(health, retry(sdk = 34, types = health or location))
        assertEquals(health, retry(sdk = 35, types = health or location))
    }

    @Test
    fun `api34 location only refused has no lawful retry`() {
        // GPS-only walk (no activity permission): dropping location
        // leaves nothing claimable on API 34+, so promotion fails
        // and the caller stops honestly, as before B0.1.
        assertEquals(null, retry(sdk = 34, types = location))
        assertEquals(null, retry(sdk = 35, types = location))
    }

    @Test
    fun `health only or no types refused is not a location refusal`() {
        // The refusal was not about location: retrying the same
        // claim would just throw again.
        assertEquals(null, retry(sdk = 34, types = health))
        assertEquals(null, retry(sdk = 34, types = none))
        assertEquals(null, retry(sdk = 33, types = none))
    }

    @Test
    fun `pre34 location refused retries with legacy promotion sentinel`() {
        // API 29-33 cannot express health: TYPE_NONE here is the
        // legacy two-argument retry sentinel (as in
        // foregroundTypes), distinct from null = no retry.
        for (sdk in listOf(29, 31, 33)) {
            assertEquals(none, retry(sdk = sdk, types = location))
        }
    }

    @Test
    fun `below api29 there is no typed claim to retry`() {
        // foregroundTypes never returns location there and the
        // first attempt already used the legacy form.
        assertEquals(null, retry(sdk = 28, types = location))
        assertEquals(null, retry(sdk = 26, types = none))
    }

    // --------------------------------- B0.1 Health Connect offer order (B0-2)

    private fun canShowHc(
        sdk: Int = 34,
        onboardingDone: Boolean = true,
        activityGranted: Boolean = false,
        activityResolved: Boolean = false
    ) = ForegroundServicePolicy.canShowHealthConnectOffer(
        sdk, onboardingDone, activityGranted, activityResolved
    )

    @Test
    fun `health connect offer waits for the activity prompt after onboarding`() {
        // Fresh user, onboarding just finished: the activity card
        // comes first, the offer must not stack over it or defer it.
        assertFalse(canShowHc())
        // Settled either way — granted, or resolved by Later/denial
        // — the offer may then appear in the same session.
        assertTrue(canShowHc(activityGranted = true))
        assertTrue(canShowHc(activityResolved = true))
    }

    @Test
    fun `health connect offer never shows before onboarding`() {
        assertFalse(canShowHc(onboardingDone = false))
        assertFalse(
            canShowHc(onboardingDone = false, activityGranted = true)
        )
        assertFalse(
            canShowHc(onboardingDone = false, activityResolved = true)
        )
    }

    @Test
    fun `health connect offer is not blocked below api29`() {
        // No activity runtime permission there: it counts as
        // granted, so the offer follows onboarding directly.
        assertTrue(canShowHc(sdk = 28))
        assertTrue(canShowHc(sdk = 26))
        assertFalse(canShowHc(sdk = 28, onboardingDone = false))
    }

    // ------------------------------------------------- contextual permissions

    private fun next(
        sdk: Int = 34,
        onboardingDone: Boolean = true,
        activityGranted: Boolean = false,
        activityResolved: Boolean = false,
        notificationsGranted: Boolean = false,
        notificationsResolved: Boolean = false,
        resolvedThisSession: Boolean = false
    ) = ForegroundServicePolicy.nextContextualPermission(
        sdk, onboardingDone, activityGranted, activityResolved,
        notificationsGranted, notificationsResolved, resolvedThisSession
    )

    @Test
    fun `nothing is asked before onboarding is done`() {
        assertEquals(ContextualPermission.NONE, next(onboardingDone = false))
        assertEquals(
            ContextualPermission.NONE,
            next(onboardingDone = false, activityGranted = true)
        )
    }

    @Test
    fun `activity recognition is explained first after onboarding`() {
        assertEquals(ContextualPermission.ACTIVITY_RECOGNITION, next())
        // Notifications never jump the queue while activity is unsettled.
        assertEquals(
            ContextualPermission.ACTIVITY_RECOGNITION,
            next(notificationsGranted = false, notificationsResolved = false)
        )
    }

    @Test
    fun `notifications are explained in a later session, not stacked after activity`() {
        // Activity granted in a previous session: notifications next.
        assertEquals(
            ContextualPermission.POST_NOTIFICATIONS,
            next(activityGranted = true)
        )
        // Activity resolved (granted / denied / Later) THIS session:
        // no second card until a later session.
        assertEquals(
            ContextualPermission.NONE,
            next(activityGranted = true, resolvedThisSession = true)
        )
        assertEquals(
            ContextualPermission.NONE,
            next(activityResolved = true, resolvedThisSession = true)
        )
        // Activity denied in an earlier session: notifications still
        // get their own explanation later.
        assertEquals(
            ContextualPermission.POST_NOTIFICATIONS,
            next(activityResolved = true)
        )
    }

    @Test
    fun `resolved or granted permissions are never asked again`() {
        assertEquals(
            ContextualPermission.NONE,
            next(activityResolved = true, notificationsResolved = true)
        )
        assertEquals(
            ContextualPermission.NONE,
            next(activityGranted = true, notificationsGranted = true)
        )
        assertEquals(
            ContextualPermission.NONE,
            next(activityGranted = true, notificationsResolved = true)
        )
    }

    @Test
    fun `notifications need no runtime permission below api33`() {
        assertEquals(
            ContextualPermission.NONE,
            next(sdk = 32, activityGranted = true)
        )
        assertEquals(
            ContextualPermission.POST_NOTIFICATIONS,
            next(sdk = 33, activityGranted = true)
        )
    }
}
