package com.mashy.walkers.ui.navigation

/**
 * R2 navigation policy, pure Kotlin so the route map, the back
 * policy and the notification deep-link parsing are unit-tested
 * without a NavController (RoutePolicyTest).
 *
 * P3 adds «أكلي» (food) as a detail screen inside the Health
 * hub — not a new bottom tab; Back pops to Health or Today.
 *
 * Bottom navigation (Mahmoud 2026-12-12, design section 3):
 * Today / Health / Walk (centre action, not a destination) /
 * Buddy / Me. Community and Challenges leave the nav; their
 * routes stay registered so existing deep links keep working,
 * and nothing new links to Community (Challenges is reached from
 * Today's weekly-challenge card until R5 moves it under Me).
 *
 * The graph stays flat (one NavHost, start = Today): each tab
 * keeps its own back stack/state through navigateToTab's
 * popUpTo(Today) { saveState } + launchSingleTop + restoreState
 * idiom, detail screens pop back to the tab they were opened
 * from, and every pre-R2 route string is unchanged, so deep
 * links (profile?section=…, notification destinations, FCM
 * opens) resolve exactly as before.
 */
enum class BottomTabKind { TODAY, HEALTH, WALK, BUDDY, ME }

enum class BackAction {
    /** Back on Today: let the system exit the app. */
    EXIT,

    /** Back on a tab root: go to Today (saving the tab's state). */
    TO_TODAY,

    /** Ordinary pop: detail screens, and tab roots that were
     * pushed from a detail screen (e.g. Profile from Weight). */
    POP
}

/** Parsed chat notification destination (still Uri-encoded;
 * MainActivity decodes, as before). */
data class ChatDeepLink(
    val chatIdEncoded: String,
    val isGroup: Boolean,
    val titleEncoded: String
)

object RoutePolicy {

    /** Tab kind for a destination route PATTERN (destination.route),
     * or null for detail / non-tab destinations. WALK is an action
     * and never a destination, so it never appears here. */
    fun tabForRoute(route: String?): BottomTabKind? = when (route) {
        Routes.HOME -> BottomTabKind.TODAY
        Routes.HEALTH -> BottomTabKind.HEALTH
        Routes.BUDDY_ROUTE -> BottomTabKind.BUDDY
        Routes.PROFILE_ROUTE -> BottomTabKind.ME
        else -> null
    }

    fun isTabRoot(route: String?): Boolean = tabForRoute(route) != null

    /** The bottom bar shows on tab roots only (pre-R2 behaviour:
     * detail screens hide it and Back returns to their tab). */
    fun showBottomBar(route: String?): Boolean = isTabRoot(route)

    /**
     * Whether a tab tap restores that tab's saved stack.
     * Health and Buddy restore (they carry no required arguments;
     * Buddy's optional tab=quick force is consumed once per entry
     * via SavedStateHandle, so a restore keeps the chosen tab).
     * Today never restores: with restoreState, the popUpTo
     * saveState mapping revives the tab just popped in the same
     * navigate() call — the Defect 4 Home-tab no-op. Me never
     * restores: a saved Profile entry can carry
     * section=health_connect, and a tab tap must land on the
     * tab's top.
     */
    fun restoreState(tabRoute: String): Boolean =
        tabRoute != Routes.HOME && tabRoute != Routes.PROFILE

    /**
     * Back policy (design section 3): back from any tab root goes
     * to Today, back on Today exits, detail screens pop to the
     * tab they came from. A tab root pushed from a detail screen
     * (previous route is not Today / a tab root / nothing) pops
     * normally instead of jumping to Today.
     */
    fun backAction(currentRoute: String?, previousRoute: String?): BackAction {
        val tab = tabForRoute(currentRoute) ?: return BackAction.POP
        if (tab == BottomTabKind.TODAY) return BackAction.EXIT
        val pushedFromDetail = previousRoute != null &&
            previousRoute != Routes.HOME &&
            !isTabRoot(previousRoute)
        return if (pushedFromDetail) BackAction.POP else BackAction.TO_TODAY
    }

    /** Every registered destination pattern, for the route-map
     * test: a route added to Nav.kt without a policy entry (or a
     * deep link pointing at an unregistered route) fails there. */
    val registeredRoutes: Set<String> = setOf(
        Routes.ONBOARDING,
        Routes.HOME,
        Routes.HEALTH,
        Routes.LIVE_WALK,
        Routes.BUDDY_ROUTE,
        Routes.CHAT,
        Routes.CHALLENGES,
        Routes.COMMUNITY,
        Routes.PROFILE_ROUTE,
        Routes.WALK_NOW_SEARCH,
        Routes.REPORT,
        Routes.HISTORY,
        Routes.WALK_DETAIL,
        Routes.STEPS,
        Routes.WEIGHT,
        Routes.WATER,
        Routes.SLEEP,
        Routes.ACTIVE,
        Routes.FOOD,
        Routes.LEVELS,
        Routes.LOGIN_ROUTE,
        Routes.SETTINGS,
        Routes.PROGRESS,
        Routes.BADGES,
        Routes.SETTINGS_DETAIL
    )

    /**
     * R5 deep-link redirect: a profile?section=… value naming a
     * known Settings section resolves to that section's own
     * detail screen; null / unknown values stay on Me (null).
     * The only pre-R5 value in the wild is health_connect; the
     * other section keys redirect identically so future links
     * behave the same way.
     */
    fun profileSectionRedirect(section: String?): String? =
        if (section != null && section in Routes.ALL_SECTIONS) {
            Routes.settingsDetail(section)
        } else {
            null
        }

    /**
     * Notification / FCM destination string -> route to navigate
     * to, for the two tab/action destinations. Chat destinations
     * parse via [parseChatDestination]; unknown destinations
     * return null and the caller stays on Today (pre-R2
     * behaviour). Destination strings are the Notifications
     * constants ("buddy" / "livewalk") — unchanged by R2, so
     * already-posted notifications still open the right place.
     */
    fun notificationRoute(destination: String): String? = when (destination) {
        Routes.BUDDY -> Routes.BUDDY
        Routes.LIVE_WALK -> Routes.LIVE_WALK
        Routes.BADGES -> Routes.BADGES
        else -> null
    }

    /**
     * "chat/{encodedId}/{isGroup}/{encodedTitle}" -> parts, or
     * null when malformed. The id/title stay Uri-encoded here;
     * the caller decodes (a "/" in an id must not break the
     * split, so decoding happens only after it).
     */
    fun parseChatDestination(destination: String): ChatDeepLink? {
        if (!destination.startsWith("chat/")) return null
        val parts = destination.split("/")
        if (parts.size != 4) return null
        val isGroup = parts[2].toBooleanStrictOrNull() ?: return null
        if (parts[1].isEmpty()) return null
        return ChatDeepLink(parts[1], isGroup, parts[3])
    }
}
