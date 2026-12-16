package com.mashy.walkers.ui.navigation

import com.mashy.walkers.startActivityFromUi

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.navigation.navArgument
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.AccountSwitchPolicy
import com.mashy.walkers.data.RequestStatus
import com.mashy.walkers.data.WalkKind
import com.mashy.walkers.ui.screens.KEY_LIVE_CLOUD_REQUEST_ID
import com.mashy.walkers.ui.screens.BuddyScreen
import com.mashy.walkers.ui.screens.ChallengesScreen
import com.mashy.walkers.ui.screens.LeaderboardScreen
import com.mashy.walkers.ui.screens.ChatScreen
import com.mashy.walkers.ui.screens.CommunityScreen
import com.mashy.walkers.ui.screens.HistoryScreen
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.screens.HealthHubScreen
import com.mashy.walkers.ui.screens.TodayPermissionState
import com.mashy.walkers.ui.screens.TodayScreen
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.screens.LevelsScreen
import com.mashy.walkers.ui.screens.WalkDetailScreen
import com.mashy.walkers.ui.screens.WalkNowSearchScreen
import com.mashy.walkers.ui.screens.LiveWalkScreen
import com.mashy.walkers.ui.screens.MeetupScreen
import com.mashy.walkers.ui.screens.LoginScreen
import com.mashy.walkers.ui.screens.OnboardingScreen
import com.mashy.walkers.ui.screens.BadgesScreen
import com.mashy.walkers.ui.screens.ProfileScreen
import com.mashy.walkers.ui.screens.ProgressScreen
import com.mashy.walkers.ui.screens.SettingsDetailScreen
import com.mashy.walkers.ui.screens.SettingsScreen
import com.mashy.walkers.ui.screens.ReportScreen
import com.mashy.walkers.ui.screens.SignInGateBox
import com.mashy.walkers.ui.screens.StepsScreen
import com.mashy.walkers.ui.screens.ActiveScreen
import com.mashy.walkers.ui.screens.SleepScreen
import com.mashy.walkers.ui.screens.FoodScreen
import com.mashy.walkers.ui.screens.WaterScreen
import com.mashy.walkers.ui.screens.WeightScreen

/** All routes in the app. */
object Routes {
    const val ONBOARDING = "onboarding"

    /** Today tab. The route string stays "home" (pre-R2) so every
     * existing deep link, notification destination and saved
     * back stack keeps resolving; only the label/screen changed. */
    const val HOME = "home"

    /** R2 Health hub tab. */
    const val HEALTH = "health"
    const val LIVE_WALK = "livewalk"
    const val BUDDY = "buddy"

    /**
     * Buddy destination pattern with the optional tab argument.
     * The bare "buddy" route still matches (null default), so the
     * notification destination and every existing navigate call
     * keep working. tab=quick (the centre Walk button's
     * long-press) forces the Walk Now / Quick tab.
     */
    const val BUDDY_ROUTE = "buddy?tab={tab}"
    const val BUDDY_TAB_QUICK = "quick"

    fun buddyQuick(): String = "buddy?tab=$BUDDY_TAB_QUICK"
    const val CHAT = "chat/{chatId}/{isGroup}"
    const val CHALLENGES = "challenges"
    const val LEADERBOARD = "leaderboard"
    const val COMMUNITY = "community"
    const val PROFILE = "profile"

    /**
     * Profile route pattern with the optional section query argument
     * (Defect 3). The bare "profile" route still matches — a query
     * argument with a null default is optional — so every existing
     * navigate(Routes.PROFILE) call keeps working and lands on Profile
     * with section == null (top of the screen). The bottom-bar
     * selected/visibility checks match against this pattern, not the
     * bare string: destination.route is the registered pattern (see
     * BottomTab.matchRoute).
     */
    const val PROFILE_ROUTE = "profile?section={section}"

    /** Section key for Profile's Health Connect section (Defect 3).
     * R5: the section now lives on its own Settings detail
     * screen; profile?section=health_connect redirects there
     * (RoutePolicy.profileSectionRedirect), so every existing
     * deep link keeps working. */
    const val SECTION_HEALTH_CONNECT = "health_connect"

    /** Profile route, optionally deep-linked to a section. */
    fun profile(section: String? = null): String =
        if (section == null) PROFILE else "profile?section=$section"

    /** R5 Settings list (own screen, reached from Me's gear). */
    const val SETTINGS = "settings"

    /** R5 Progress ("تقدّمي", reached from Me). */
    const val PROGRESS = "progress"

    /** R5.1 Badges ("الشارات", reached from Progress). */
    const val BADGES = "badges"

    /** R5 Settings detail screen for one large section. */
    const val SETTINGS_DETAIL = "settings/{section}"

    fun settingsDetail(section: String): String = "settings/$section"

    // R5 Settings section keys (detail route argument values).
    // health_connect above is the pre-R5 deep-link value; the
    // rest are new in R5 and redirect the same way.
    const val SECTION_STEP_SOURCE = "step_source"
    const val SECTION_GOALS = "goals"
    const val SECTION_ACCOUNT = "account"
    const val SECTION_CONTACTS = "contacts"
    const val SECTION_NOTIFICATIONS = "notifications"
    const val SECTION_PRIVACY_BLOCKED = "privacy_blocked"

    /** R6 Settings → Permissions (real status + Open settings). */
    const val SECTION_PERMISSIONS = "permissions"
    const val SECTION_BACKUP = "backup"
    const val SECTION_LANGUAGE_THEME = "language_theme"
    const val SECTION_ABOUT = "about"

    /** Every known Settings section key, in Mahmoud's order. */
    val ALL_SECTIONS: List<String> = listOf(
        SECTION_HEALTH_CONNECT,
        SECTION_STEP_SOURCE,
        SECTION_GOALS,
        SECTION_ACCOUNT,
        SECTION_CONTACTS,
        SECTION_NOTIFICATIONS,
        SECTION_PRIVACY_BLOCKED,
        SECTION_PERMISSIONS,
        SECTION_BACKUP,
        SECTION_LANGUAGE_THEME,
        SECTION_ABOUT
    )

    /** Walk Now searching screen (Buddy agent's screen, Defect 7). */
    const val WALK_NOW_SEARCH = "walk_now_search/{requestId}"

    fun walkNowSearch(requestId: String): String = "walk_now_search/$requestId"

    /** Consented live-location meetup map for an accepted request. */
    const val MEETUP = "meetup/{requestId}"

    fun meetup(requestId: String): String =
        "meetup/${Uri.encode(requestId)}"
    const val REPORT = "report/{period}"
    const val HISTORY = "history"
    const val LEVELS = "levels"
    const val WALK_DETAIL = "walk_detail/{walkId}"
    const val STEPS = "steps"
    const val WEIGHT = "weight"
    const val WATER = "water"
    const val SLEEP = "sleep"
    /** P3 food diary «أكلي»: detail inside صحتي, not a tab. */
    const val FOOD = "food"
    const val ACTIVE = "active"
    const val LOGIN = "login"

    /** Full route pattern for the login destination. The mode is an
     * optional query argument with a "signup" default, so navigating
     * to the bare "login" route still works (first-run safety net).
     * NOTE: popUpTo must NOT use the bare "login" string — this
     * pattern is the destination's route, so LoginScreen pops by
     * destination id instead (see there). */
    const val LOGIN_ROUTE = "login?mode={mode}"

    /** Login modes: SIGNUP leads with the create-account options
     * (first launch); SIGNIN opens the sign-in form directly
     * (Profile / sign-in gates). */
    const val LOGIN_MODE_SIGNUP = "signup"
    const val LOGIN_MODE_SIGNIN = "signin"

    /** Login route for the given mode. */
    fun login(mode: String = LOGIN_MODE_SIGNUP): String = "login?mode=$mode"

    /** SavedStateHandle key: this Buddy entry's tab=quick force
     * has already been applied (see the Buddy destination). */
    const val BUDDY_TAB_CONSUMED_KEY = "buddy_tab_consumed"

    /** SavedStateHandle key for a chat's title (see [navigateToChat]). */
    const val CHAT_TITLE_KEY = "chat_title"

    fun chat(chatId: String, isGroup: Boolean): String =
        "chat/${Uri.encode(chatId)}/$isGroup"

    fun report(period: String): String = "report/$period"

    /** Area C: one walk's detail screen (stats + route map). */
    fun walkDetail(walkId: Long): String = "walk_detail/$walkId"
}

/**
 * Which kind of chat a chat id is, for the sign-in gate below.
 * LOCAL: a stored walker (1:1) or a group — read-only history that
 * works signed out. CLOUD: a Firestore walk-request id — real people,
 * needs a signed-in user.
 */
private enum class ChatKind { LOCAL, CLOUD }

/** Navigate to a 1:1 or group chat. Never called without a user tap.
 * launchSingleTop: repeated Message taps on the same walker reuse the
 * chat entry on top instead of stacking duplicates that Back would
 * return to one by one. (No popUpTo: unlike the bottom tabs, which pop
 * to HOME, a chat must not pop the stack it was opened from.)
 *
 * The title travels via the new entry's SavedStateHandle, NOT in the
 * route: a title containing "/" used to be Uri-encoded as %2F, and
 * Compose Navigation decodes %2F back to "/" when parsing the
 * chat/{chatId}/{isGroup}/{title} route, breaking the 3-segment match.
 * Only chatId/isGroup are in the route (chatIds are simple seed ids
 * without slashes). The title is set on the entry immediately after
 * navigating, synchronously — before the NavHost recomposes — so the
 * ChatScreen reads it on its first composition. It also survives
 * process death with the entry's saved state. */
fun NavController.navigateToChat(chatId: String, isGroup: Boolean, title: String) {
    navigate(Routes.chat(chatId, isGroup)) {
        launchSingleTop = true
    }
    currentBackStackEntry?.savedStateHandle?.set(Routes.CHAT_TITLE_KEY, title)
}

/**
 * Navigate to a bottom tab. ALL tab taps go through here so the
 * NavOptions can never drift apart between call sites again.
 *
 * Defect 4 — ROOT CAUSE (Home tab unresponsive, navigation-compose
 * 2.7.7, NavController.navigate / popBackStackInternal):
 *
 * The old handler navigated to EVERY tab with popUpTo(HOME)
 * { saveState = true } + launchSingleTop + restoreState = true.
 * That combination resurrects the tab you just left, in the same
 * navigate() call, when the target is HOME:
 *
 * 1. popBackStackInternal with saveState, for a NON-inclusive
 *    popUpTo, maps the popped entries' saved state onto the popUpTo
 *    target itself — and onto its parents when the target is a start
 *    destination ("If this isn't an inclusive pop, we need to
 *    explicitly map the saved state to the destination you've actually
 *    passed to popUpTo as well as its parents (if it is the start
 *    destination)"). HOME is the root graph's start destination
 *    (startDestination = Routes.HOME), so tapping the Home tab from
 *    Profile runs backStackMap[HOME.id] = <id of Profile's saved
 *    stack> — even though HOME itself was never popped.
 * 2. navigate()'s restore branch is a separate `if`, NOT guarded by
 *    the launchSingleTop branch above it: `if (restoreState &&
 *    backStackMap.containsKey(node.id))` restores that saved stack
 *    even when launchSingleTop already matched the top entry.
 * 3. So one Home-tab tap did, inside a single navigate("home"):
 *    pop Profile (saving it, poisoning backStackMap[HOME.id]) →
 *    single-top match on HOME → restoreState revived the just-popped
 *    Profile on top of HOME. Net effect: nothing visibly happened,
 *    and every later Home tap repeated the same pop-and-revive loop.
 *    Only system Back (a plain popBackStack, no save/restore) escaped
 *    it. The selected-tab state was NOT stale — the screen really was
 *    Profile again, and the derivation from
 *    currentBackStackEntryAsState() was correct.
 *
 * It broke "most of the time" because ANY plain push away from Home
 * armed it: the Health Connect button → navigate(PROFILE), the Buddy
 * card → navigate(BUDDY), any drill-down (Steps, Water, Weight,
 * History…) — all push without the tab flags, so the next Home-tab
 * tap popped-and-revived them. Contributing factor, per Ian Lake's
 * rule: the same tab destinations were reached both WITH the
 * save/restore flags (bottom bar) and WITHOUT them (in-screen
 * buttons) — "you should never be mixing and matching navigating to
 * a particular top level screen without those flags and with those
 * flags".
 *
 * FIX: the HOME branch keeps popUpTo(HOME) { saveState = true } +
 * launchSingleTop but drops restoreState. With no restore, the tap
 * always lands on HOME no matter what stale entries backStackMap
 * holds — nothing ever reads HOME.id with restoreState again.
 * Buddy, Challenges and Community keep the full idiom: their restore
 * is correct (restore consumes the map entry, so no double-restore)
 * and preserves per-tab state. PROFILE drops restoreState too
 * (round 2, B-L5): a saved Profile entry can carry a
 * section=health_connect argument, and restoring it on a bottom-tab
 * tap would land on the Health Connect section instead of the tab's
 * top. A tab tap must land on the tab's top.
 *
 * Residual, bounded to Buddy only: plain pushes to a tab
 * destination (onOpenBuddy below, WeightScreen → PROFILE) can still
 * leave a stale saved stack for that tab. A later tap on the Buddy
 * tab may restore the older saved entry instead of the plain-pushed
 * one — visually the same screen, possibly with stale scroll state.
 * The Home and Profile tabs are unconditionally fixed regardless
 * (HOME drops restoreState per the note above; PROFILE drops it per
 * B-L5, so a saved section=health_connect entry can never be
 * restored by a tab tap). MainActivity's notification path now goes
 * through this helper too (B-L4), so no call site still navigates
 * to a tab with the old inline popUpTo+saveState+restoreState flags.
 */
internal fun NavController.navigateToTab(tabRoute: String) {
    navigate(tabRoute) {
        popUpTo(Routes.HOME) {
            saveState = true
        }
        launchSingleTop = true
        // No restoreState for HOME — see the Defect 4 note above: with
        // restoreState the popUpTo-saveState mapping revives the tab
        // just popped, in this same call. No restoreState for PROFILE
        // either (round 2, B-L5): a saved Profile entry can carry a
        // section=health_connect argument, and restoring it on a
        // bottom-tab tap lands on the Health Connect section instead
        // of the tab's top. A tab tap must land on the tab's top.
        // Health / Buddy keep restoreState (RoutePolicy): their
        // restored entry is their saved stack.
        if (RoutePolicy.restoreState(tabRoute)) restoreState = true
    }
}

/**
 * Centre Walk button long-press: open Walk Now — the Buddy Quick
 * tab, where Walk Now requests are created (there is no
 * standalone create destination; the searching screen needs a
 * request id). No restoreState: a saved Buddy stack could carry
 * the Scheduled tab, and this action must land on Quick.
 */
internal fun NavController.navigateToWalkNow() {
    navigate(Routes.buddyQuick()) {
        popUpTo(Routes.HOME) {
            saveState = true
        }
        launchSingleTop = true
    }
}

private data class BottomTab(
    val route: String,
    val labelRes: Int,
    val icon: ImageVector,
    /**
     * The destination.route this tab matches for selected/visibility:
     * the registered route pattern, which differs from [route] when
     * the destination carries optional arguments (Profile:
     * "profile?section={section}" vs the bare "profile" navigated
     * to). Defaults to [route].
     */
    val matchRoute: String = route
)

private val BOTTOM_TABS = listOf(
    BottomTab(Routes.HOME, R.string.nav_today, Icons.Filled.Home),
    BottomTab(Routes.HEALTH, R.string.nav_health, Icons.Filled.Favorite),
    // Centre Walk is an action, not a tab destination; it is
    // rendered between Health and Buddy by MashyBottomBar.
    BottomTab(
        Routes.BUDDY, R.string.nav_buddy, Icons.Filled.People,
        matchRoute = Routes.BUDDY_ROUTE
    ),
    BottomTab(Routes.PROFILE, R.string.nav_me, Icons.Filled.Person, matchRoute = Routes.PROFILE_ROUTE)
)


/**
 * Screens owned by other agents (onboarding, challenges, community,
 * profile, report, history) are called directly here by their real
 * composable names; the routes and bottom-bar wiring live in this file.
 */


/**
 * R2 bottom navigation: Today / Health / Walk (centre action) /
 * Buddy / Me. A tap on Walk opens Live walk; a long-press opens
 * Walk Now (Buddy Quick tab), also exposed as a TalkBack custom
 * action so the long-press is not the only way in.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun MashyBottomBar(
    currentRoute: String?,
    onTab: (String) -> Unit,
    onWalk: () -> Unit,
    onWalkNow: () -> Unit,
    buddyUnreadCount: Int = 0
) {
    val colors = LocalMashyColors.current
    NavigationBar(containerColor = colors.surface) {
        BOTTOM_TABS.forEachIndexed { index, tab ->
            if (index == 2) {
                // Centre Walk action, between Health and Buddy.
                val walkNowLabel = stringResource(R.string.nav_walk_now_action)
                val walkStartLabel =
                    stringResource(R.string.nav_walk_start_action)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 80.dp)
                        // Stable tag for the emulator UX tests; the
                        // visible "Walk" label also appears in body
                        // copy, so text lookup alone is ambiguous.
                        .testTag("tab_walk")
                        // Labels on the clickable itself, so TalkBack
                        // exposes tap = start walk and the long-press
                        // action = Walk Now on the SAME node as the
                        // button (a separate semantics modifier would
                        // create a second, disconnected node).
                        .combinedClickable(
                            onClickLabel = walkStartLabel,
                            role = Role.Button,
                            onLongClickLabel = walkNowLabel,
                            onLongClick = onWalkNow,
                            onClick = onWalk
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    // R4a (R2 note 3): 32dp icon slot, same as
                    // NavigationBarItem, so the Walk label sits
                    // on the same baseline as the other labels;
                    // the 44dp circle centres in the slot. Icon
                    // is Mahmoud's stride figure, not a play
                    // triangle (tinted vector, never mirrored).
                    Box(
                        modifier = Modifier.height(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .background(colors.primary, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(
                                    com.mashy.walkers.R.drawable.ic_notification
                                ),
                                contentDescription = null,
                                tint = colors.onPrimary,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    FitText(
                        text = stringResource(R.string.nav_walk),
                        style = androidx.compose.material3.MaterialTheme
                            .typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
            NavigationBarItem(
                selected = currentRoute == tab.matchRoute,
                onClick = { onTab(tab.route) },
                icon = {
                    // Unread direct-chat badge on Buddies: realtime
                    // from the inbox listener in MashyNavHost.
                    if (tab.route == Routes.BUDDY && buddyUnreadCount > 0) {
                        BadgedBox(badge = {
                            Badge {
                                Text(
                                    if (buddyUnreadCount > 9) "9+"
                                    else buddyUnreadCount.toString()
                                )
                            }
                        }) {
                            Icon(tab.icon, contentDescription = null)
                        }
                    } else {
                        Icon(tab.icon, contentDescription = null)
                    }
                },
                // D12: labels shrink to one line (FitText),
                // never wrap or split.
                label = {
                    FitText(
                        text = stringResource(tab.labelRes),
                        style = androidx.compose.material3.MaterialTheme
                            .typography.labelSmall,
                        textAlign = TextAlign.Center
                    )
                },
                // R4a (R2 note 3): emerald indicator, not the
                // M3 default blue secondaryContainer.
                colors = NavigationBarItemDefaults.colors(
                    indicatorColor = colors.primaryContainer,
                    selectedIconColor = colors.onPrimaryContainer,
                    selectedTextColor = colors.onSurface,
                    unselectedIconColor = colors.onSurfaceVariant,
                    unselectedTextColor = colors.onSurfaceVariant
                ),
                modifier = Modifier.weight(1f)
                    .testTag("tab_${tab.route}")
            )
        }
    }
}

/**
 * Root shell: the one Scaffold every screen sits in. Edge-to-edge
 * (targetSdk 36, MainActivity.enableEdgeToEdge): content insets are
 * the system bars PLUS the display cutout, so no screen header,
 * composer or bottom action can slide under the status bar, the
 * gesture/3-button navigation bar, or a punch-hole camera in
 * landscape. The bottom bar (NavigationBar) adds the navigation-bar
 * inset itself; when it is hidden the content still receives the
 * bottom inset from here. IME is deliberately NOT included —
 * composers that need it apply imePadding themselves (Chat, Food),
 * so the keyboard never double-pads. Extracted so the 411x914
 * root-shell layout tests compose the real shell, not a replica.
 */
@Composable
internal fun MashyRootScaffold(
    showBottomBar: Boolean,
    bottomBar: @Composable () -> Unit,
    contentWindowInsets: WindowInsets =
        WindowInsets.systemBars.union(WindowInsets.displayCutout),
    content: @Composable (PaddingValues) -> Unit
) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = contentWindowInsets,
        bottomBar = { if (showBottomBar) bottomBar() },
        content = content
    )
}

@Composable
fun MashyNavHost(
    navController: NavHostController = rememberNavController(),
    startDestination: String = Routes.HOME,
    // B0.1 (review B0-2): MainActivity owns the contextual
    // permission state; Today needs to know when the activity
    // prompt is settled so its one-time Health Connect offer
    // follows the activity card instead of preceding it.
    activityPromptSettled: Boolean = false,
    // R2: MainActivity computes the B0 activity state with the
    // exact pre-R2 overlay conditions; Today renders the card /
    // counting-off banner in-flow and these callbacks run the
    // same permission launchers as the old overlay.
    todayPermissionState: TodayPermissionState = TodayPermissionState.NONE,
    onAllowActivity: () -> Unit = {},
    onLaterActivity: () -> Unit = {},
    onOpenAppSettings: () -> Unit = {}
) {
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val currentRoute = currentDestination?.route
    val showBottomBar = RoutePolicy.showBottomBar(currentRoute)

    // R2 back policy (design section 3, RoutePolicy.backAction):
    // back from a tab root goes to Today; back on Today exits
    // (no handler); detail screens pop to their tab.
    val previousRoute = navController.previousBackStackEntry
        ?.destination?.route
    BackHandler(
        enabled = RoutePolicy.backAction(currentRoute, previousRoute) ==
            BackAction.TO_TODAY
    ) {
        navController.navigateToTab(Routes.HOME)
    }

    // M4: partner-end sync from any tab. LiveWalkScreen's own
    // observer only runs while that screen is composed; if the
    // partner ends the cloud walk while the user is on another
    // tab, bring them to the live walk so its finish/summary
    // path runs immediately instead of the walk running on.
    // Guarded by a real live session + the stored cloud link,
    // once per request, and never while already there.
    val navContext = LocalContext.current
    val navUser by AppContainer.authRepository.currentUser
        .collectAsState()
    var partnerEndHandledFor by remember { mutableStateOf<String?>(null) }
    // Partner ended the walk: explain with a dialog and let the
    // user choose when to go — never yank them mid-typing from
    // another tab.
    var partnerEndPromptFor by remember {
        mutableStateOf<String?>(null)
    }
    LaunchedEffect(currentRoute, navUser?.uid) {
        val uid = navUser?.uid ?: return@LaunchedEffect
        if (currentRoute == Routes.LIVE_WALK ||
            currentRoute == Routes.ONBOARDING
        ) return@LaunchedEffect
        val requestId = navContext
            .getSharedPreferences("mashy_prefs", android.content.Context.MODE_PRIVATE)
            .getString(KEY_LIVE_CLOUD_REQUEST_ID, null)
            ?: return@LaunchedEffect
        if (partnerEndHandledFor == requestId) return@LaunchedEffect
        val session = try {
            AppContainer.repository.getLiveSession()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return@LaunchedEffect
        if (session.kind != WalkKind.BUDDY.name) {
            return@LaunchedEffect
        }
        try {
            AppContainer.firestoreRepository.observeMyRequests(uid)
                .collect { result ->
                    val request = result.getOrNull()
                        ?.firstOrNull { it.id == requestId }
                        ?: return@collect
                    if (request.status in setOf(
                            RequestStatus.COMPLETED.name,
                            RequestStatus.CANCELLED.name
                        )
                    ) {
                        partnerEndHandledFor = requestId
                        partnerEndPromptFor = requestId
                    }
                }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Offline: LiveWalkScreen/Buddy reconcile backstop.
        }
    }

    // Realtime unread count for the Buddies badge: direct chats
    // plus walk chats. Blocked senders never badge.
    var directUnreadCount by remember { mutableStateOf(0) }
    var navMyRequests by remember {
        mutableStateOf<List<com.mashy.walkers.data.FirestoreRepository
            .CloudWalkRequest>>(emptyList())
    }
    var navBlockedIds by remember {
        mutableStateOf<Set<String>>(emptySet())
    }
    LaunchedEffect(navUser?.uid) {
        val uid = navUser?.uid
        if (uid == null) {
            navMyRequests = emptyList()
            return@LaunchedEffect
        }
        try {
            navBlockedIds =
                AppContainer.features.allBlockedIds().toSet()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        try {
            AppContainer.firestoreRepository.observeMyRequests(uid)
                .collect { result ->
                    result.getOrNull()?.let { navMyRequests = it }
                }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }
    val walkUnreadCount =
        com.mashy.walkers.ui.rememberWalkChatUnreadCount(
            navUser?.uid, navMyRequests, navBlockedIds
        )
    val buddyUnreadCount = directUnreadCount + walkUnreadCount
    LaunchedEffect(navUser?.uid) {
        val uid = navUser?.uid
        if (uid == null) {
            directUnreadCount = 0
            return@LaunchedEffect
        }
        try {
            AppContainer.firestoreRepository.observeDirectChats(uid)
                .collect { result ->
                    val chats = result.getOrNull() ?: return@collect
                    val blocked = try {
                        AppContainer.features.allBlockedIds().toSet()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptySet()
                    }
                    directUnreadCount = chats.count {
                        it.unread && it.otherUid !in blocked
                    }
                }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Offline: badge keeps its last honest value.
        }
    }

    if (partnerEndPromptFor != null) {
        AlertDialog(
            onDismissRequest = { partnerEndPromptFor = null },
            title = {
                androidx.compose.material3.Text(
                    androidx.compose.ui.res.stringResource(
                        com.mashy.walkers.R.string.partner_ended_title
                    )
                )
            },
            text = {
                androidx.compose.material3.Text(
                    androidx.compose.ui.res.stringResource(
                        com.mashy.walkers.R.string.partner_ended_body
                    )
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        partnerEndPromptFor = null
                        navController.navigate(Routes.LIVE_WALK) {
                            launchSingleTop = true
                        }
                    }
                ) {
                    androidx.compose.material3.Text(
                        androidx.compose.ui.res
                            .stringResource(
                                com.mashy.walkers.R.string
                                    .partner_ended_open
                            )
                    )
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { partnerEndPromptFor = null }
                ) {
                    androidx.compose.material3.Text(
                        androidx.compose.ui.res
                            .stringResource(
                                com.mashy.walkers.R.string
                                    .partner_ended_later
                            )
                    )
                }
            }
        )
    }

    MashyRootScaffold(
        showBottomBar = showBottomBar,
        bottomBar = {
            MashyBottomBar(
                buddyUnreadCount = buddyUnreadCount,
                currentRoute = currentRoute,
                onTab = { route -> navController.navigateToTab(route) },
                onWalk = {
                    navController.navigate(Routes.LIVE_WALK) {
                        launchSingleTop = true
                    }
                },
                onWalkNow = { navController.navigateToWalkNow() }
            )
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            // No navigation animation: default transitions kept the
            // previous screen visible and made every tap feel delayed.
            enterTransition = { EnterTransition.None },
            exitTransition = { ExitTransition.None },
            popEnterTransition = { EnterTransition.None },
            popExitTransition = { ExitTransition.None }
        ) {
            composable(Routes.ONBOARDING) { OnboardingScreen(navController) }
            composable(Routes.HOME) {
                TodayScreen(
                    onStartWalk = { navController.navigate(Routes.LIVE_WALK) },
                    // Defect 3: deep-link to Profile's Health Connect
                    // section, deliberately NO restoreState (a saved
                    // Profile stack would swallow the section arg).
                    onOpenHealthConnectSection = {
                        navController.navigate(
                            Routes.profile(Routes.SECTION_HEALTH_CONNECT)
                        ) { launchSingleTop = true }
                    },
                    onOpenSteps = { navController.navigate(Routes.STEPS) },
                    onOpenWater = { navController.navigate(Routes.WATER) },
                    onOpenFood = { navController.navigate(Routes.FOOD) },
                    onOpenSleep = { navController.navigate(Routes.SLEEP) },
                    onOpenWeight = { navController.navigate(Routes.WEIGHT) },
                    onOpenChallenges = {
                        navController.navigate(Routes.CHALLENGES)
                    },
                    onOpenLeaderboard = {
                        navController.navigate(Routes.LEADERBOARD)
                    },
                    activityPromptSettled = activityPromptSettled,
                    permissionState = todayPermissionState,
                    onAllowActivity = onAllowActivity,
                    onLaterActivity = onLaterActivity,
                    onOpenAppSettings = onOpenAppSettings
                )
            }
            // R2 Health hub: ListRows to the existing screens
            // (redesigned in R4). Detail screens pop back here.
            composable(Routes.HEALTH) {
                HealthHubScreen(
                    onOpenSteps = { navController.navigate(Routes.STEPS) },
                    onOpenHistory = { navController.navigate(Routes.HISTORY) },
                    onOpenSleep = { navController.navigate(Routes.SLEEP) },
                    onOpenWeight = { navController.navigate(Routes.WEIGHT) },
                    onOpenWater = { navController.navigate(Routes.WATER) },
                    onOpenReports = {
                        navController.navigate(Routes.report("week"))
                    },
                    onOpenActive = { navController.navigate(Routes.ACTIVE) },
                    onOpenFood = { navController.navigate(Routes.FOOD) }
                )
            }
            composable(Routes.LIVE_WALK) {
                // Generic localised label for the chat title fallback: a raw
                // id must never leak into the UI when the lookup fails.
                val walkerFallback = stringResource(R.string.chat_walker_fallback)
                LiveWalkScreen(
                    onWalkFinished = { navController.popBackStack() },
                    // M-AJOR-2: LiveWalk passes the chat id itself — the
                    // Firestore request doc id for a cloud walk, the
                    // stored walker id for a local walk — plus the
                    // partner's display name for the title. Nav only
                    // navigates: it never re-resolves the id through
                    // getWalker (a request doc id has no walker row) and
                    // never passes a Firebase uid as a chat id (the old
                    // code passed the raw buddyId, opening a bogus
                    // walkRequests/{uid}/messages doc for cloud walks).
                    // A blank title falls back to the generic label,
                    // never a fabricated name or a raw id.
                    onOpenChat = { chatId, name ->
                        navController.navigateToChat(chatId, false, name.ifBlank { walkerFallback })
                    }
                )
            }
            composable(
                route = Routes.BUDDY_ROUTE,
                arguments = listOf(
                    navArgument("tab") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    }
                )
            ) { backStackEntry ->
                // tab=quick is consumed once per entry: the flag
                // lives in the entry's SavedStateHandle, so a
                // tab-restore of this same entry (Buddy tap after
                // switching away) keeps the user's chosen tab
                // instead of forcing Quick again. A fresh Walk Now
                // navigation creates a fresh entry with no flag.
                val tabConsumed = backStackEntry.savedStateHandle
                    .get<Boolean>(Routes.BUDDY_TAB_CONSUMED_KEY) == true
                BuddyScreen(
                    navController = navController,
                    initialTab = if (tabConsumed) {
                        null
                    } else {
                        backStackEntry.arguments?.getString("tab")
                    },
                    onInitialTabConsumed = {
                        backStackEntry.savedStateHandle[Routes.BUDDY_TAB_CONSUMED_KEY] =
                            true
                    }
                )
            }
            composable(
                route = Routes.CHAT,
                arguments = listOf(
                    navArgument("chatId") { type = NavType.StringType },
                    navArgument("isGroup") { type = NavType.BoolType }
                )
            ) { backStackEntry ->
                val chatId = backStackEntry.arguments?.getString("chatId").orEmpty()
                val isGroup = backStackEntry.arguments?.getBoolean("isGroup") == true
                // Title from the entry's SavedStateHandle (set by
                // navigateToChat), never from the route — see above.
                // Blank falls back to the generic title in ChatScreen.
                val title = backStackEntry.savedStateHandle.get<String>(Routes.CHAT_TITLE_KEY).orEmpty()
                // m1: gate CLOUD chats while signed out. This destination
                // is the single choke point for every chat entry
                // (LiveWalk onOpenChat, Community group "Open chat",
                // notification deep-link), so gating here covers all of
                // them — and only the cloud kind is gated. A group chat
                // is always local, and a 1:1 chat with a stored walker
                // id is local read-only history: both work signed out,
                // so gating them would break real flows. A signed-out
                // user opening a cloud request id (only reachable via
                // an FCM chat notification) gets the sign-in gate
                // instead of ChatScreen's empty local-chat dead end.
                // While the kind is being resolved (one Room read) a
                // spinner shows; a failed read fails safe to LOCAL,
                // same as ChatScreen's own detection. The gate also
                // re-evaluates if the user signs out mid-chat.
                val currentUser by AppContainer.authRepository.currentUser.collectAsState()
                // B1.1 / B1-1: a cloud chat also requires the local
                // profile to be linked to the signed-in account.
                // While an account switch awaits the user's choice
                // the profile is unlinked but Firebase is signed in
                // as the new account — opening the chat then would
                // send under the new UID with the previous
                // account's name. Profile not loaded yet = spinner,
                // never a gate flash and never the chat.
                val chatProfile by AppContainer.repository.profileFlow()
                    .collectAsState(initial = null)
                var chatKind by remember(chatId, isGroup) { mutableStateOf<ChatKind?>(null) }
                LaunchedEffect(chatId, isGroup) {
                    if (isGroup) {
                        chatKind = ChatKind.LOCAL
                        return@LaunchedEffect
                    }
                    chatKind = try {
                        if (AppContainer.features.getWalker(chatId) != null) ChatKind.LOCAL else ChatKind.CLOUD
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        ChatKind.LOCAL
                    }
                }
                when {
                    chatKind == null ||
                        (chatKind == ChatKind.CLOUD && currentUser != null &&
                            chatProfile == null) -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                    chatKind == ChatKind.CLOUD &&
                        !AccountSwitchPolicy.canUseCloud(
                            chatProfile?.firebaseUid ?: "",
                            currentUser?.uid
                        ) -> {
                        SignInGateBox(onSignIn = { navController.navigate(Routes.login(Routes.LOGIN_MODE_SIGNIN)) })
                    }
                    else -> {
                        ChatScreen(
                            chatId = chatId,
                            isGroup = isGroup,
                            title = title,
                            onBack = { navController.popBackStack() },
                            onStartWalk = {
                                navController.navigate(Routes.LIVE_WALK) {
                                    launchSingleTop = true
                                }
                            },
                            onOpenMeetup = { requestId ->
                                navController.navigate(
                                    Routes.meetup(requestId)
                                ) { launchSingleTop = true }
                            }
                        )
                    }
                }
            }
            // R2: Challenges and Community leave the bottom nav.
            // Both routes stay registered so existing deep links
            // keep working; Challenges is reached from Today's
            // weekly-challenge card (under Me in R5), and nothing
            // new links to Community until Phase 4.
            composable(Routes.CHALLENGES) { ChallengesScreen(navController) }
            composable(Routes.LEADERBOARD) { LeaderboardScreen(navController) }
            composable(Routes.COMMUNITY) { CommunityScreen(navController) }
            // Defect 3: Profile takes an optional section argument
            // (Routes.PROFILE_ROUTE). The bare "profile" route still
            // matches — the query argument defaults to null — so the
            // bottom tab and WeightScreen keep landing on Me
            // unchanged. R5: a section value redirects to that
            // section's Settings detail screen (below).
            composable(
                route = Routes.PROFILE_ROUTE,
                arguments = listOf(
                    navArgument("section") {
                        type = NavType.StringType
                        nullable = true
                        defaultValue = null
                    }
                )
            ) { backStackEntry ->
                // R5: profile?section=… deep links redirect to the
                // section's own Settings detail screen, replacing
                // this Me entry so Back returns to where the link
                // came from. Unknown sections stay on Me.
                val section =
                    backStackEntry.arguments?.getString("section")
                val redirect = RoutePolicy.profileSectionRedirect(section)
                if (redirect != null) {
                    LaunchedEffect(redirect) {
                        navController.navigate(redirect) {
                            popUpTo(Routes.PROFILE_ROUTE) {
                                inclusive = true
                            }
                            launchSingleTop = true
                        }
                    }
                } else {
                    ProfileScreen(navController)
                }
            }
            // R5: Settings list + Progress + Settings detail
            // screens (not bottom tabs: no bottom bar, Back
            // returns to Me / Settings).
            composable(Routes.SETTINGS) { SettingsScreen(navController) }
            composable(Routes.PROGRESS) { ProgressScreen(navController) }
            // R5.1: Badges (not a bottom tab: no bottom bar,
            // Back returns to Progress).
            composable(Routes.BADGES) { BadgesScreen(navController) }
            composable(
                route = Routes.SETTINGS_DETAIL,
                arguments = listOf(
                    navArgument("section") { type = NavType.StringType }
                )
            ) { backStackEntry ->
                SettingsDetailScreen(
                    navController,
                    section = backStackEntry.arguments
                        ?.getString("section")
                        ?: Routes.SECTION_ABOUT
                )
            }
            // Walk Now searching screen (Defect 7, Buddy agent's
            // screen): a live map/search view for one Walk Now request.
            // Not a bottom tab — no bottom bar here; Back returns to
            // Buddy. onOpenChat opens the EXISTING chat destination for
            // the request: a cloud Walk Now chat is keyed by the
            // Firestore request doc id with isGroup = false, exactly as
            // Buddy's onMessage and LiveWalk's onOpenChat do (see
            // navigateToChat).
            composable(
                route = Routes.WALK_NOW_SEARCH,
                arguments = listOf(
                    navArgument("requestId") { type = NavType.StringType }
                )
            ) { backStackEntry ->
                val requestId = backStackEntry.arguments?.getString("requestId").orEmpty()
                val walkerFallback = stringResource(R.string.chat_walker_fallback)
                // A-L3 (round 2): the chat title is the other party's
                // REAL name, not the generic fallback. The screen's
                // onOpenChat only passes the request id, so Nav resolves
                // the name itself from the same live request the screen
                // observes (observeMyRequests): when I created the
                // request the other party is the accepter, otherwise
                // the creator — the same rule as the screen's
                // otherDisplayName. Blank / not-yet-loaded falls back
                // to the generic label, never a raw id and never an
                // invented name. The cleaner shape is a
                // (requestId, name) callback owned by the Buddy agent;
                // this keeps the fix inside Nav.kt (this batch's file)
                // and the Firestore SDK shares the identical query
                // listener with the screen's own observation.
                val chatNameUser by AppContainer.authRepository.currentUser.collectAsState()
                // B1.1: same account-link gate as every other cloud
                // read/write — no observing under a pending-switch
                // session.
                val chatNameProfile by AppContainer.repository.profileFlow()
                    .collectAsState(initial = null)
                val chatNameUid = chatNameUser?.uid?.takeIf { uid ->
                    chatNameProfile?.let {
                        AccountSwitchPolicy.canUseCloud(it.firebaseUid, uid)
                    } == true
                }
                var acceptedName by remember(requestId, chatNameUid) { mutableStateOf("") }
                LaunchedEffect(chatNameUid, requestId) {
                    val uid = chatNameUid ?: return@LaunchedEffect
                    try {
                        AppContainer.firestoreRepository.observeMyRequests(uid).collect { result ->
                            result.onSuccess { list ->
                                val req = list.firstOrNull { it.id == requestId }
                                if (req != null) {
                                    acceptedName =
                                        if (req.creatorUid == uid) req.accepterName else req.creatorName
                                } else {
                                    // L-4 (round 3): the request is gone
                                    // from the list (cancelled, completed
                                    // or deleted) — drop the last-known
                                    // name so the chat falls back to the
                                    // generic "Walking buddy" title, never
                                    // a stale name for a request that no
                                    // longer exists, a raw id, or an
                                    // invented name.
                                    acceptedName = ""
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Keep the generic fallback: a failed name
                        // lookup must never block opening the chat.
                    }
                }
                WalkNowSearchScreen(
                    requestId = requestId,
                    onBack = { navController.popBackStack() },
                    onOpenChat = { reqId ->
                        navController.navigateToChat(
                            reqId, false, acceptedName.ifBlank { walkerFallback }
                        )
                    },
                    // A-L4 (round 2): wire the search screen's sign-in
                    // action so a signed-out user gets a working
                    // Sign in button instead of a dead Retry.
                    onSignIn = { navController.navigate(Routes.login(Routes.LOGIN_MODE_SIGNIN)) },
                    // Accept opens the meetup map (consent prompt
                    // there; no exact location shares automatically).
                    // Search is popped so Back from meetup returns
                    // to Buddy, not into an accepted search loop.
                    onAccepted = { acceptedId ->
                        navController.navigate(Routes.meetup(acceptedId)) {
                            popUpTo(Routes.WALK_NOW_SEARCH) {
                                inclusive = true
                            }
                            launchSingleTop = true
                        }
                    }
                )
            }
            composable(
                route = Routes.MEETUP,
                arguments = listOf(
                    navArgument("requestId") { type = NavType.StringType }
                )
            ) { backStackEntry ->
                val requestId = backStackEntry.arguments
                    ?.getString("requestId").orEmpty()
                val walkerFallback =
                    stringResource(R.string.chat_walker_fallback)
                MeetupScreen(
                    requestId = requestId,
                    onBack = { navController.popBackStack() },
                    onOpenChat = { chatId, name ->
                        navController.navigateToChat(
                            chatId, false,
                            name.ifBlank { walkerFallback }
                        )
                    },
                    onStartWalk = {
                        navController.navigate(Routes.LIVE_WALK) {
                            launchSingleTop = true
                        }
                    },
                    onSignIn = {
                        navController.navigate(
                            Routes.login(Routes.LOGIN_MODE_SIGNIN)
                        )
                    }
                )
            }
            composable(
                route = Routes.REPORT,
                arguments = listOf(navArgument("period") { type = NavType.StringType })
            ) { backStackEntry ->
                ReportScreen(
                    navController = navController,
                    period = backStackEntry.arguments?.getString("period") ?: "week"
                )
            }
            composable(Routes.HISTORY) { HistoryScreen(navController) }
            // Area C: walk-detail screen (not a bottom tab: no bottom
            // bar here, same as History/Report — Back returns to the
            // history list).
            composable(
                route = Routes.WALK_DETAIL,
                arguments = listOf(navArgument("walkId") { type = NavType.LongType })
            ) { backStackEntry ->
                WalkDetailScreen(
                    navController = navController,
                    walkId = backStackEntry.arguments?.getLong("walkId") ?: -1L
                )
            }
            // Steps detail screen (not a bottom tab: no bottom bar here,
            // same as History/Report — Back returns to Home).
            composable(Routes.STEPS) { StepsScreen(navController) }
            // Water intake screen (Phase 1 health feature, not a bottom
            // tab: no bottom bar here, same as Steps/History — Back
            // returns to Home).
            composable(Routes.WATER) { WaterScreen(navController) }
            // Sleep tracking screen (Phase 2 health feature, not a
            // bottom tab: no bottom bar here, same as Steps/History —
            // Back returns to Home).
            composable(Routes.SLEEP) { SleepScreen(navController) }
            // Weight & BMI screen (not a bottom tab: no bottom bar here,
            // same as Steps/History — Back returns to Profile).
            composable(Routes.WEIGHT) { WeightScreen(navController) }
            composable(Routes.ACTIVE) { ActiveScreen(navController) }
            // P3 food diary «أكلي» (inside صحتي, not a bottom
            // tab: no bottom bar here — Back returns to the tab
            // it was opened from, Health hub or Today).
            composable(Routes.FOOD) { FoodScreen(navController) }
            // Levels screen (not a bottom tab: no bottom bar here,
            // same as Steps/History — Back returns to Profile).
            // Reached ONLY from the Profile level header tap.
            composable(Routes.LEVELS) { LevelsScreen(navController) }
            // Login screen (not a bottom tab: no bottom bar here, same
            // as Steps/History). It is both the first-run gate and the
            // Profile / sign-in-gate entry point: on a successful
            // sign-in it pops back to the caller when the profile is
            // already done, and continues to onboarding (popping the
            // login off the stack) when the profile is not set up yet.
            // The ?mode= argument decides the opening state: SIGNUP
            // (default, first launch) leads with the sign-up options;
            // SIGNIN opens the sign-in form directly. An unknown mode
            // falls back to SIGNUP.
            composable(
                route = Routes.LOGIN_ROUTE,
                arguments = listOf(
                    navArgument("mode") {
                        type = NavType.StringType
                        defaultValue = Routes.LOGIN_MODE_SIGNUP
                    }
                )
            ) { backStackEntry ->
                val mode = backStackEntry.arguments?.getString("mode")
                    ?: Routes.LOGIN_MODE_SIGNUP
                LoginScreen(navController, mode = mode)
            }
        }
    }
    // B1 / QA #12: account-switch choice, above every destination.
    AccountSwitchDialog(navController)
}

/**
 * B1 / QA #12: shown when a different account signed in over
 * existing local data. Until the user chooses, nothing is linked,
 * upserted or deleted (AuthRepository gate). Choices:
 * (a) export a backup first, then — only after a second explicit
 *     confirm — clear and start fresh for the new account;
 * (b) keep the local data for the new account;
 * Not now (and dismissing the dialog the same way): the new
 * account is signed OUT and the pending switch cleared (B1.1 /
 * B1-1), so the app continues local-only and signed out; the
 * choice returns if the new account signs in again. Leaving the
 * session signed in here let Buddy/Chat publish under the new
 * UID with the previous account's local name.
 */
@Composable
private fun AccountSwitchDialog(navController: NavHostController) {
    val pending by AppContainer.authRepository.pendingAccountSwitch.collectAsState()
    // All remembers run unconditionally, before any early return.
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exported by remember(pending?.newUid) { mutableStateOf(false) }
    var busy by remember(pending?.newUid) { mutableStateOf(false) }
    var error by remember(pending?.newUid) { mutableStateOf(false) }
    val current = pending ?: return

    AlertDialog(
        // Dismissing (tap outside / back) is "Not now": sign the
        // new account out, never leave it signed in over the
        // previous account's local data (B1.1 / B1-1).
        onDismissRequest = {
            if (!busy) AppContainer.authRepository.resolvePendingNotNow()
        },
        title = {
            Text(
                text = stringResource(R.string.acct_switch_title),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column {
                // Body / error text may wrap (D12 exception).
                Text(
                    text = stringResource(
                        if (exported) R.string.acct_switch_exported_msg
                        else R.string.acct_switch_msg
                    )
                )
                if (error) {
                    Spacer(Modifier.height(8.dp))
                    Text(text = stringResource(R.string.acct_switch_error))
                }
                Spacer(Modifier.height(16.dp))
                if (!exported) {
                    Button(
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            if (busy) return@Button
                            busy = true
                            error = false
                            scope.launch {
                                try {
                                    AppContainer.authRepository
                                        .resolvePendingKeepData()
                                        .also { if (!it) error = true }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    error = true
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    ) {
                        Text(
                            text = stringResource(R.string.acct_switch_keep),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Button(
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            if (busy) return@Button
                            busy = true
                            error = false
                            scope.launch {
                                try {
                                    // Export FIRST: the clear option only
                                    // appears after the backup file exists
                                    // and the share sheet was offered.
                                    val file = withContext(Dispatchers.IO) {
                                        val json = AppContainer.repository.exportBackupJson()
                                        val dir = File(context.cacheDir, "backup")
                                            .apply { mkdirs() }
                                        File(dir, "mashy-backup.json")
                                            .apply { writeText(json) }
                                    }
                                    val uri = FileProvider.getUriForFile(
                                        context,
                                        "${context.packageName}.fileprovider",
                                        file
                                    )
                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                        type = "application/json"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        putExtra(Intent.EXTRA_SUBJECT, "mashy-backup.json")
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivityFromUi(
                                        Intent.createChooser(
                                            intent,
                                            context.getString(R.string.prof_export_share_title)
                                        )
                                    )
                                    exported = true
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    error = true
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    ) {
                        Text(
                            text = stringResource(R.string.acct_switch_export),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    Button(
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            if (busy) return@Button
                            busy = true
                            error = false
                            scope.launch {
                                try {
                                    val cleared = AppContainer.authRepository
                                        .resolvePendingClearFresh()
                                    if (cleared) {
                                        navController.navigate(Routes.ONBOARDING) {
                                            popUpTo(navController.graph.startDestinationId) {
                                                inclusive = true
                                            }
                                            launchSingleTop = true
                                        }
                                    } else {
                                        error = true
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    error = true
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    ) {
                        Text(
                            text = stringResource(R.string.acct_switch_clear),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                enabled = !busy,
                onClick = { AppContainer.authRepository.resolvePendingNotNow() }
            ) {
                Text(
                    text = stringResource(R.string.acct_switch_not_now),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    )
}
