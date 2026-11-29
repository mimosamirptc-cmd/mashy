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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import androidx.navigation.NavHostController
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.mashy.walkers.R
import com.mashy.walkers.ui.screens.BuddyScreen
import com.mashy.walkers.ui.screens.ChallengesScreen
import com.mashy.walkers.ui.screens.ChatScreen
import com.mashy.walkers.ui.screens.CommunityScreen
import com.mashy.walkers.ui.screens.HistoryScreen
import com.mashy.walkers.ui.screens.HomeScreen
import com.mashy.walkers.ui.screens.LiveWalkScreen
import com.mashy.walkers.ui.screens.LoginScreen
import com.mashy.walkers.ui.screens.OnboardingScreen
import com.mashy.walkers.ui.screens.ProfileScreen
import com.mashy.walkers.ui.screens.ReportScreen

/** All routes in the app. */
object Routes {
    const val ONBOARDING = "onboarding"
    const val LOGIN = "login"
    const val HOME = "home"
    const val LIVE_WALK = "livewalk"
    const val BUDDY = "buddy"
    const val CHAT = "chat/{chatId}/{isGroup}/{title}"
    const val CHALLENGES = "challenges"
    const val COMMUNITY = "community"
    const val PROFILE = "profile"
    const val REPORT = "report/{period}"
    const val HISTORY = "history"

    fun chat(chatId: String, isGroup: Boolean, title: String): String =
        "chat/${Uri.encode(chatId)}/$isGroup/${Uri.encode(title)}"

    fun report(period: String): String = "report/$period"
}

/** Navigate to a 1:1 or group chat. Never called without a user tap. */
fun NavController.navigateToChat(chatId: String, isGroup: Boolean, title: String) {
    navigate(Routes.chat(chatId, isGroup, title))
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
 * Screens owned by other agents (onboarding, login, challenges, community,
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
                                    popUpTo(navController.graph.findStartDestination().id) {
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
            composable(Routes.LOGIN) { LoginScreen(navController) }
            composable(Routes.HOME) {
                HomeScreen(
                    onStartWalk = { navController.navigate(Routes.LIVE_WALK) },
                    onOpenBuddy = { navController.navigate(Routes.BUDDY) }
                )
            }
            composable(Routes.LIVE_WALK) {
                LiveWalkScreen(onWalkFinished = { navController.popBackStack() })
            }
            composable(Routes.BUDDY) {
                BuddyScreen(navController = navController)
            }
            composable(
                route = Routes.CHAT,
                arguments = listOf(
                    navArgument("chatId") { type = NavType.StringType },
                    navArgument("isGroup") { type = NavType.BoolType },
                    navArgument("title") { type = NavType.StringType }
                )
            ) { backStackEntry ->
                ChatScreen(
                    chatId = backStackEntry.arguments?.getString("chatId").orEmpty(),
                    isGroup = backStackEntry.arguments?.getBoolean("isGroup") == true,
                    title = backStackEntry.arguments?.getString("title").orEmpty(),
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
        }
    }
}
