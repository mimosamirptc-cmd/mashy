package com.mashy.walkers.ui.navigation

import android.net.Uri
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.launch
import androidx.navigation.navArgument
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.ui.screens.BuddyScreen
import com.mashy.walkers.ui.screens.ChallengesScreen
import com.mashy.walkers.ui.screens.ChatScreen
import com.mashy.walkers.ui.screens.CommunityScreen
import com.mashy.walkers.ui.screens.HistoryScreen
import com.mashy.walkers.ui.screens.HomeScreen
import com.mashy.walkers.ui.screens.LiveWalkScreen
import com.mashy.walkers.ui.screens.OnboardingScreen
import com.mashy.walkers.ui.screens.ProfileScreen
import com.mashy.walkers.ui.screens.ReportScreen
import com.mashy.walkers.ui.screens.StepsScreen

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
    const val STEPS = "steps"

    /** SavedStateHandle key for a chat's title (see [navigateToChat]). */
    const val CHAT_TITLE_KEY = "chat_title"

    fun chat(chatId: String, isGroup: Boolean): String =
        "chat/${Uri.encode(chatId)}/$isGroup"

    fun report(period: String): String = "report/$period"
}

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
    val scope = rememberCoroutineScope()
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
                    onOpenSteps = { navController.navigate(Routes.STEPS) }
                )
            }
            composable(Routes.LIVE_WALK) {
                // Generic localised label for the chat title fallback: a raw
                // walker id must never leak into the UI when the lookup fails.
                val walkerFallback = stringResource(R.string.chat_walker_fallback)
                LiveWalkScreen(
                    onWalkFinished = { navController.popBackStack() },
                    // Open that buddy's 1:1 chat (title resolved from the
                    // stored walker; the generic "Walking buddy" label is
                    // the fallback, never a fabricated name or a raw id).
                    onOpenChat = { buddyId ->
                        scope.launch {
                            val name = try {
                                AppContainer.features.getWalker(buddyId)?.name
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            } ?: walkerFallback
                            navController.navigateToChat(buddyId, false, name)
                        }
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
                ChatScreen(
                    chatId = backStackEntry.arguments?.getString("chatId").orEmpty(),
                    isGroup = backStackEntry.arguments?.getBoolean("isGroup") == true,
                    // Title from the entry's SavedStateHandle (set by
                    // navigateToChat), never from the route — see above.
                    // Blank falls back to the generic title in ChatScreen.
                    title = backStackEntry.savedStateHandle.get<String>(Routes.CHAT_TITLE_KEY).orEmpty(),
                    onBack = { navController.popBackStack() }
                )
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
            // Steps detail screen (not a bottom tab: no bottom bar here,
            // same as History/Report — Back returns to Home).
            composable(Routes.STEPS) { StepsScreen(navController) }
        }
    }
}
