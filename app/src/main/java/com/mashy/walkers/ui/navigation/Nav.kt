package com.mashy.walkers.ui.navigation

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.CancellationException
import androidx.navigation.navArgument
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.ui.screens.BuddyScreen
import com.mashy.walkers.ui.screens.ChallengesScreen
import com.mashy.walkers.ui.screens.ChatScreen
import com.mashy.walkers.ui.screens.CommunityScreen
import com.mashy.walkers.ui.screens.HistoryScreen
import com.mashy.walkers.ui.screens.HomeScreen
import com.mashy.walkers.ui.screens.WalkDetailScreen
import com.mashy.walkers.ui.screens.LiveWalkScreen
import com.mashy.walkers.ui.screens.LoginScreen
import com.mashy.walkers.ui.screens.OnboardingScreen
import com.mashy.walkers.ui.screens.ProfileScreen
import com.mashy.walkers.ui.screens.ReportScreen
import com.mashy.walkers.ui.screens.SignInGateBox
import com.mashy.walkers.ui.screens.StepsScreen
import com.mashy.walkers.ui.screens.WaterScreen
import com.mashy.walkers.ui.screens.WeightScreen

/** All routes in the app. */
object Routes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val LIVE_WALK = "livewalk"
    const val BUDDY = "buddy"
    const val CHAT = "chat/{chatId}/{isGroup}"
    const val CHALLENGES = "challenges"
    const val COMMUNITY = "community"
    const val PROFILE = "profile"
    const val REPORT = "report/{period}"
    const val HISTORY = "history"
    const val WALK_DETAIL = "walk_detail/{walkId}"
    const val STEPS = "steps"
    const val WEIGHT = "weight"
    const val WATER = "water"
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

private data class BottomTab(
    val route: String,
    val labelRes: Int,
    val icon: ImageVector
)

private val BOTTOM_TABS = listOf(
    BottomTab(Routes.HOME, R.string.nav_today, Icons.Filled.Home),
    BottomTab(Routes.BUDDY, R.string.nav_buddy, Icons.Filled.People),
    BottomTab(Routes.CHALLENGES, R.string.nav_challenges, Icons.Filled.EmojiEvents),
    BottomTab(Routes.COMMUNITY, R.string.nav_community, Icons.Filled.Group),
    BottomTab(Routes.PROFILE, R.string.nav_profile, Icons.Filled.Person)
)

private val BOTTOM_ROUTES = BOTTOM_TABS.map { it.route }.toSet()

/**
 * Screens owned by other agents (onboarding, challenges, community,
 * profile, report, history) are called directly here by their real
 * composable names; the routes and bottom-bar wiring live in this file.
 */

@Composable
fun MashyNavHost(
    navController: NavHostController = rememberNavController(),
    startDestination: String = Routes.HOME
) {
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val showBottomBar = currentDestination?.hierarchy?.any { it.route in BOTTOM_ROUTES } == true

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    BOTTOM_TABS.forEach { tab ->
                        val selected = currentDestination?.hierarchy?.any { it.route == tab.route } == true
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                navController.navigate(tab.route) {
                                    popUpTo(Routes.HOME) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(tab.icon, contentDescription = null) },
                            // Single line, never split: long labels (Challenges,
                            // Community, Walking Buddy, الملف الشخصي) wrapped
                            // mid-word at the default 12sp label size. 10sp
                            // fits all 5 labels in EN and AR on one line;
                            // Ellipsis is the last-resort guard if the user
                            // enlarges the system font.
                            label = {
                                Text(
                                    text = stringResource(tab.labelRes),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    fontSize = 10.sp,
                                    textAlign = TextAlign.Center
                                )
                            }
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(Routes.ONBOARDING) { OnboardingScreen(navController) }
            composable(Routes.HOME) {
                HomeScreen(
                    onStartWalk = { navController.navigate(Routes.LIVE_WALK) },
                    onOpenBuddy = { navController.navigate(Routes.BUDDY) },
                    // D17: Home's Health Connect button opens Profile's
                    // Health Connect section — linking lives there only.
                    onOpenProfile = { navController.navigate(Routes.PROFILE) },
                    onOpenSteps = { navController.navigate(Routes.STEPS) },
                    onOpenWater = { navController.navigate(Routes.WATER) }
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
            composable(Routes.BUDDY) {
                BuddyScreen(navController = navController)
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
                    chatKind == null -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                    currentUser == null && chatKind == ChatKind.CLOUD -> {
                        SignInGateBox(onSignIn = { navController.navigate(Routes.login(Routes.LOGIN_MODE_SIGNIN)) })
                    }
                    else -> {
                        ChatScreen(
                            chatId = chatId,
                            isGroup = isGroup,
                            title = title,
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
            composable(Routes.CHALLENGES) { ChallengesScreen(navController) }
            composable(Routes.COMMUNITY) { CommunityScreen(navController) }
            composable(Routes.PROFILE) { ProfileScreen(navController) }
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
            // Weight & BMI screen (not a bottom tab: no bottom bar here,
            // same as Steps/History — Back returns to Profile).
            composable(Routes.WEIGHT) { WeightScreen(navController) }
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
}
