package com.mashy.walkers.ui

import com.mashy.walkers.ui.navigation.BackAction
import com.mashy.walkers.ui.navigation.BottomTabKind
import com.mashy.walkers.ui.navigation.RoutePolicy
import com.mashy.walkers.ui.navigation.Routes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R2 route map / back policy: every tab root, every deep link
 * that existed before R2, and the back rules from design
 * section 3 (tab root -> Today, Today -> exit, detail -> pop).
 */
class RoutePolicyTest {

    @Test
    fun tabRootsMapToNewNavigation() {
        assertEquals(BottomTabKind.TODAY, RoutePolicy.tabForRoute(Routes.HOME))
        assertEquals(BottomTabKind.HEALTH, RoutePolicy.tabForRoute(Routes.HEALTH))
        assertEquals(
            BottomTabKind.BUDDY, RoutePolicy.tabForRoute(Routes.BUDDY_ROUTE)
        )
        assertEquals(
            BottomTabKind.ME, RoutePolicy.tabForRoute(Routes.PROFILE_ROUTE)
        )
    }

    @Test
    fun communityAndChallengesAreNotTabsButStayRegistered() {
        assertNull(RoutePolicy.tabForRoute(Routes.COMMUNITY))
        assertNull(RoutePolicy.tabForRoute(Routes.CHALLENGES))
        assertFalse(RoutePolicy.showBottomBar(Routes.COMMUNITY))
        assertTrue(Routes.COMMUNITY in RoutePolicy.registeredRoutes)
        assertTrue(Routes.CHALLENGES in RoutePolicy.registeredRoutes)
    }

    @Test
    fun bottomBarOnlyOnTabRoots() {
        assertTrue(RoutePolicy.showBottomBar(Routes.HOME))
        assertTrue(RoutePolicy.showBottomBar(Routes.HEALTH))
        assertTrue(RoutePolicy.showBottomBar(Routes.BUDDY_ROUTE))
        assertTrue(RoutePolicy.showBottomBar(Routes.PROFILE_ROUTE))
        assertFalse(RoutePolicy.showBottomBar(Routes.LIVE_WALK))
        assertFalse(RoutePolicy.showBottomBar(Routes.STEPS))
        assertFalse(RoutePolicy.showBottomBar(Routes.CHAT))
        assertFalse(RoutePolicy.showBottomBar(null))
    }

    @Test
    fun restoreStatePolicyKeepsDefect4AndProfileSectionFixes() {
        // Today: restoreState revives the just-popped tab
        // (Defect 4). Me: a saved section=health_connect entry
        // must never be restored by a tab tap.
        assertFalse(RoutePolicy.restoreState(Routes.HOME))
        assertFalse(RoutePolicy.restoreState(Routes.PROFILE))
        assertTrue(RoutePolicy.restoreState(Routes.HEALTH))
        assertTrue(RoutePolicy.restoreState(Routes.BUDDY))
    }

    @Test
    fun backFromTabRootsGoesToToday() {
        assertEquals(
            BackAction.TO_TODAY,
            RoutePolicy.backAction(Routes.HEALTH, Routes.HOME)
        )
        assertEquals(
            BackAction.TO_TODAY,
            RoutePolicy.backAction(Routes.BUDDY_ROUTE, Routes.HOME)
        )
        assertEquals(
            BackAction.TO_TODAY,
            RoutePolicy.backAction(Routes.PROFILE_ROUTE, Routes.HOME)
        )
        // Deep-linked straight onto a tab root (no previous).
        assertEquals(
            BackAction.TO_TODAY,
            RoutePolicy.backAction(Routes.BUDDY_ROUTE, null)
        )
        // Tab-to-tab: previous is another tab root.
        assertEquals(
            BackAction.TO_TODAY,
            RoutePolicy.backAction(Routes.HEALTH, Routes.BUDDY_ROUTE)
        )
    }

    @Test
    fun backOnTodayExitsAndDetailsPop() {
        assertEquals(
            BackAction.EXIT, RoutePolicy.backAction(Routes.HOME, null)
        )
        assertEquals(
            BackAction.POP, RoutePolicy.backAction(Routes.STEPS, Routes.HEALTH)
        )
        assertEquals(
            BackAction.POP, RoutePolicy.backAction(Routes.CHAT, Routes.BUDDY_ROUTE)
        )
        assertEquals(
            BackAction.POP,
            RoutePolicy.backAction(Routes.WALK_NOW_SEARCH, Routes.BUDDY_ROUTE)
        )
        assertEquals(
            BackAction.POP, RoutePolicy.backAction(Routes.LIVE_WALK, Routes.HOME)
        )
    }

    @Test
    fun tabRootPushedFromDetailPopsInsteadOfJumpingToToday() {
        // Profile pushed from Weight (plain navigate): Back
        // returns to Weight, not Today.
        assertEquals(
            BackAction.POP,
            RoutePolicy.backAction(Routes.PROFILE_ROUTE, Routes.WEIGHT)
        )
    }

    @Test
    fun backFromTabRootPushedFromAnyDetailPops() {
        // Me pushed from Login, Health/Buddy pushed from a detail:
        // Back returns to that detail, never jumps to Today.
        assertEquals(
            BackAction.POP,
            RoutePolicy.backAction(Routes.PROFILE_ROUTE, Routes.LOGIN_ROUTE)
        )
        assertEquals(
            BackAction.POP,
            RoutePolicy.backAction(Routes.HEALTH, Routes.STEPS)
        )
        assertEquals(
            BackAction.POP,
            RoutePolicy.backAction(Routes.BUDDY_ROUTE, Routes.CHAT)
        )
        // Today always exits, whatever sits under it.
        assertEquals(
            BackAction.EXIT,
            RoutePolicy.backAction(Routes.HOME, Routes.PROFILE_ROUTE)
        )
    }

    @Test
    fun notificationDestinationsUnchanged() {
        assertEquals(Routes.BUDDY, RoutePolicy.notificationRoute("buddy"))
        assertEquals(
            Routes.LIVE_WALK, RoutePolicy.notificationRoute("livewalk")
        )
        assertNull(RoutePolicy.notificationRoute("community"))
        assertNull(RoutePolicy.notificationRoute(""))
        assertNull(RoutePolicy.notificationRoute("chat/x/false/y"))
    }

    @Test
    fun chatDeepLinkParsesAndRejectsMalformed() {
        val parsed = RoutePolicy.parseChatDestination(
            "chat/req%2F1/false/Ahmed%20S"
        )
        assertEquals("req%2F1", parsed?.chatIdEncoded)
        assertEquals(false, parsed?.isGroup)
        assertEquals("Ahmed%20S", parsed?.titleEncoded)
        assertEquals(
            true,
            RoutePolicy.parseChatDestination("chat/g1/true/Group")?.isGroup
        )
        assertNull(RoutePolicy.parseChatDestination("chat/only"))
        assertNull(RoutePolicy.parseChatDestination("chat//false/T"))
        assertNull(RoutePolicy.parseChatDestination("chat/id/maybe/T"))
        assertNull(RoutePolicy.parseChatDestination("buddy"))
    }

    @Test
    fun existingDeepLinkRouteStringsAreStable() {
        // Pre-R2 strings must not change: posted notifications,
        // FCM payloads and saved back stacks carry them.
        assertEquals("home", Routes.HOME)
        assertEquals("buddy", Routes.BUDDY)
        assertEquals("livewalk", Routes.LIVE_WALK)
        assertEquals("profile", Routes.PROFILE)
        assertEquals(
            "profile?section=health_connect",
            Routes.profile(Routes.SECTION_HEALTH_CONNECT)
        )
        assertEquals("profile", Routes.profile())
        assertEquals("buddy?tab=quick", Routes.buddyQuick())
        assertEquals("login?mode=signin", Routes.login(Routes.LOGIN_MODE_SIGNIN))
        assertEquals("report/week", Routes.report("week"))
        assertEquals("walk_now_search/r1", Routes.walkNowSearch("r1"))
    }

    @Test
    fun everyRegisteredRouteIsKnown() {
        // Guards Nav.kt/policy drift: the policy set is the
        // checklist a new destination must be added to.
        assertEquals(25, RoutePolicy.registeredRoutes.size)
        assertTrue(Routes.ACTIVE in RoutePolicy.registeredRoutes)
        assertTrue(Routes.HEALTH in RoutePolicy.registeredRoutes)
        assertTrue(Routes.BUDDY_ROUTE in RoutePolicy.registeredRoutes)
        assertTrue(Routes.PROFILE_ROUTE in RoutePolicy.registeredRoutes)
    }

    @Test
    fun r5RoutesAreRegisteredAndStable() {
        assertEquals("settings", Routes.SETTINGS)
        assertEquals("progress", Routes.PROGRESS)
        assertEquals("badges", Routes.BADGES)
        assertEquals("settings/{section}", Routes.SETTINGS_DETAIL)
        assertEquals(
            "settings/health_connect",
            Routes.settingsDetail(Routes.SECTION_HEALTH_CONNECT)
        )
        assertTrue(Routes.SETTINGS in RoutePolicy.registeredRoutes)
        assertTrue(Routes.PROGRESS in RoutePolicy.registeredRoutes)
        assertTrue(Routes.BADGES in RoutePolicy.registeredRoutes)
        assertTrue(Routes.SETTINGS_DETAIL in RoutePolicy.registeredRoutes)
        // Detail screens are not tab roots: no bottom bar, Back pops.
        assertFalse(RoutePolicy.showBottomBar(Routes.SETTINGS))
        assertFalse(RoutePolicy.showBottomBar(Routes.PROGRESS))
        assertFalse(RoutePolicy.showBottomBar(Routes.BADGES))
        assertFalse(RoutePolicy.showBottomBar(Routes.SETTINGS_DETAIL))
        assertEquals(
            BackAction.POP,
            RoutePolicy.backAction(Routes.SETTINGS_DETAIL, Routes.SETTINGS)
        )
        assertEquals(
            BackAction.POP,
            RoutePolicy.backAction(Routes.PROGRESS, Routes.PROFILE_ROUTE)
        )
        assertEquals(
            BackAction.POP,
            RoutePolicy.backAction(Routes.BADGES, Routes.PROGRESS)
        )
    }

    @Test
    fun p3FoodRouteIsDetailInsideHealthNotATab() {
        // «أكلي» lives inside صحتي: registered, not a tab root,
        // no bottom bar, Back pops to Health hub or Today.
        assertEquals("food", Routes.FOOD)
        assertTrue(Routes.FOOD in RoutePolicy.registeredRoutes)
        assertNull(RoutePolicy.tabForRoute(Routes.FOOD))
        assertFalse(RoutePolicy.isTabRoot(Routes.FOOD))
        assertFalse(RoutePolicy.showBottomBar(Routes.FOOD))
        assertEquals(
            BackAction.POP,
            RoutePolicy.backAction(Routes.FOOD, Routes.HEALTH)
        )
        assertEquals(
            BackAction.POP,
            RoutePolicy.backAction(Routes.FOOD, Routes.HOME)
        )
    }

    @Test
    fun profileSectionHealthConnectRedirectsToDetail() {
        // The one pre-R5 deep-link value in the wild.
        assertEquals(
            "settings/health_connect",
            RoutePolicy.profileSectionRedirect(
                Routes.SECTION_HEALTH_CONNECT
            )
        )
        assertEquals(
            "profile?section=health_connect",
            Routes.profile(Routes.SECTION_HEALTH_CONNECT)
        )
    }

    @Test
    fun everyKnownSectionRedirectsToItsDetail() {
        for (section in Routes.ALL_SECTIONS) {
            assertEquals(
                "settings/$section",
                RoutePolicy.profileSectionRedirect(section)
            )
        }
        assertEquals(11, Routes.ALL_SECTIONS.size)
        assertEquals(
            Routes.ALL_SECTIONS.size,
            Routes.ALL_SECTIONS.toSet().size
        )
    }

    @Test
    fun unknownOrMissingSectionStaysOnMe() {
        assertNull(RoutePolicy.profileSectionRedirect(null))
        assertNull(RoutePolicy.profileSectionRedirect(""))
        assertNull(RoutePolicy.profileSectionRedirect("nope"))
        assertNull(RoutePolicy.profileSectionRedirect("HEALTH_CONNECT"))
    }
}
