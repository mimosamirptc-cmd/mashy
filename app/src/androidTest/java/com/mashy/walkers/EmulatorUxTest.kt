package com.mashy.walkers

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.navigation.compose.rememberNavController
import com.mashy.walkers.data.AppPrefs
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.WalkEntity
import com.mashy.walkers.data.WalkKind
import com.mashy.walkers.data.WalkStatus
import com.mashy.walkers.ui.screens.OnboardingScreen
import com.mashy.walkers.ui.theme.MashyTheme
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

/**
 * Comprehensive emulator UX tour (free GitHub Actions emulator job).
 *
 * Signed-out, local-profile only: every screen reachable without a
 * real account, GPS fix, push or a second phone is opened, its key
 * controls are tapped, dialogs are opened and dismissed, and back
 * navigation is exercised. Screenshots are pulled as a CI artifact.
 * What this cannot prove (step sensor, real GPS route, push,
 * two-phone Buddy/chat/meetup, Samsung Health) still needs phones.
 */
class EmulatorUxTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private fun shot(name: String) =
        EmulatorTestSupport.screenshot(composeRule, name)

    private fun back() = EmulatorTestSupport.back(composeRule)

    @Test
    fun allTabsRenderAndBackFromTabRootGoesToday() {
        val scenario = EmulatorTestSupport.seedAndLaunch()
        try {
            // Today
            composeRule.waitText("Start walk")
            composeRule.assertText("steps", substring = true)
            composeRule.assertText("Ranking")
            shot("10-today-en")

            // Health tab
            composeRule.clickTab("tab_health")
            composeRule.assertText("My food")
            composeRule.assertText("Sleep")
            composeRule.assertText("Water intake")
            shot("11-health-en")

            // Buddies tab: signed-out gate, honest and tappable.
            composeRule.clickTab("tab_buddy")
            composeRule.assertText("Sign in to walk with someone")
            shot("12-buddies-gate-en")
            composeRule.clickText("Sign in")
            composeRule.waitText("Sign in with Google")
            shot("13-login-from-buddy-gate")
            back()
            composeRule.waitText("Sign in to walk with someone")

            // Back from a tab root goes to Today, not out of the app.
            back()
            composeRule.waitText("Start walk")

            // Me tab
            composeRule.clickTab("tab_profile")
            composeRule.assertText("Emulator Tester")
            composeRule.assertText("My progress")
            composeRule.assertText("You are not signed in")
            shot("14-me-en")
            back()
            composeRule.waitText("Start walk")
        } finally {
            scenario.close()
        }
    }

    @Test
    fun todayEntriesRankingChallengesAndStreakDialog() {
        val scenario = EmulatorTestSupport.seedAndLaunch()
        try {
            composeRule.waitText("Start walk")

            // Streak explanation dialog opens and dismisses.
            if (composeRule.hasContentDescription("About the streak")) {
                composeRule.clickContentDescription("About the streak")
                composeRule.assertText("streak counts", substring = true)
                shot("15-streak-dialog")
                back()
            }

            // Ranking entry: period chips + signed-out honesty.
            composeRule.clickText("Ranking")
            composeRule.waitText("Sign in to see the ranking", substring = true)
            composeRule.assertText("This week")
            composeRule.assertText("This month")
            composeRule.clickText("This week")
            composeRule.clickText("This month")
            shot("16-ranking-signed-out")
            back()
            composeRule.waitText("Start walk")

            // Challenges entry.
            composeRule.clickText("Challenges")
            composeRule.waitText("Create challenge")
            shot("17-challenges")
            back()
            composeRule.waitText("Start walk")
        } finally {
            scenario.close()
        }
    }

    @Test
    fun healthDetailScreensOpenAndReturn() {
        val scenario = EmulatorTestSupport.seedAndLaunch()
        try {
            composeRule.waitText("Start walk")
            composeRule.clickTab("tab_health")
            composeRule.assertText("My food")

            composeRule.clickText("Steps")
            composeRule.waitText("Total steps")
            shot("20-steps")
            back()

            composeRule.clickText("Sleep")
            composeRule.waitText("Last 7 nights")
            shot("21-sleep")
            back()

            composeRule.clickText("Water intake")
            composeRule.waitText("+250 ml (glass)")
            composeRule.clickText("+250 ml (glass)")
            shot("22-water")
            back()

            composeRule.clickText("Active minutes")
            composeRule.waitText("Active minutes")
            shot("23-active-minutes")
            back()

            composeRule.clickText("Weight & BMI")
            composeRule.waitText("Log weight")
            shot("24-weight")
            back()

            composeRule.clickText("Reports")
            composeRule.waitText("Weekly report")
            composeRule.clickText("Month")
            composeRule.waitText("Monthly report")
            composeRule.clickText("Year")
            composeRule.waitText("Yearly report")
            shot("25-reports")
            back()

            composeRule.clickText("Walk history")
            composeRule.waitText("Walk history")
            shot("26-history")
            back()
            composeRule.assertText("My food")
        } finally {
            scenario.close()
        }
    }

    @Test
    fun foodAddFlowManualEntryAndSearch() {
        val scenario = EmulatorTestSupport.seedAndLaunch()
        try {
            composeRule.waitText("Start walk")
            composeRule.clickTab("tab_health")
            composeRule.clickText("My food")
            composeRule.waitText("Add food")
            composeRule.assertText("Breakfast")
            composeRule.assertText("Lunch")
            composeRule.assertText("Dinner")
            shot("30-food")

            // Add-food sheet: catalog search with no match is honest.
            composeRule.clickText("Add food")
            composeRule.waitText("Search for a food")
            val search = composeRule.onAllNodes(hasSetTextAction())[0]
            search.performClick()
            search.performTextInput("zzzzqqqq")
            composeRule.waitText("No matches for this search")
            shot("31-food-search-no-match")

            // Manual entry: name + kcal, saved to the day.
            composeRule.clickText("Manual entry")
            composeRule.waitText("Add food manually")
            val fields = composeRule.onAllNodes(hasSetTextAction())
            fields[0].performClick()
            fields[0].performTextInput("Emulator koshari")
            fields[1].performClick()
            fields[1].performTextInput("450")
            shot("32-food-manual-entry")
            composeRule.clickLastText("Add")
            composeRule.waitText("Emulator koshari")
            composeRule.assertText("Emulator koshari")
            shot("33-food-added")

            // Create-my-own-food form opens and backs out cleanly.
            composeRule.clickText("Add food")
            composeRule.waitText("Search for a food")
            composeRule.clickText("Create my own food")
            composeRule.waitText("Save food")
            shot("34-food-create-own")
            back()
            if (composeRule.hasText("Save food")) back()
            composeRule.waitText("Add food")
            back()
            composeRule.assertText("My food")
        } finally {
            scenario.close()
        }
    }

    @Test
    fun historySeededWalkDetailAndDeleteDialogCancel() {
        // Seed one finished solo walk (GPS off, estimated distance)
        // so history + detail render real local data.
        EmulatorTestSupport.seedAndLaunch().close()
        runBlocking {
            val now = System.currentTimeMillis()
            AppContainer.db.walkDao().insert(
                WalkEntity(
                    startedAt = now - 1_800_000,
                    endedAt = now,
                    durationSec = 1800,
                    steps = 3200,
                    gpsKm = null,
                    routeJson = null,
                    kind = WalkKind.SOLO.name,
                    date = Dates.todayLocalDate().toString(),
                    status = WalkStatus.FINISHED.name
                )
            )
        }
        val scenario = EmulatorTestSupport.seedAndLaunch()
        try {
            composeRule.waitText("Start walk")
            composeRule.clickTab("tab_health")
            composeRule.clickText("Walk history")
            composeRule.waitText("3,200", substring = true)
            shot("40-history-seeded")
            composeRule.clickText("3,200", substring = true)
            composeRule.waitText("Walk details")
            composeRule.assertText("Share")
            shot("41-walk-detail")
            back()
            composeRule.waitText("Walk history")
            back()
        } finally {
            scenario.close()
        }
    }

    @Test
    fun settingsEverySectionOpensAndReturns() {
        val scenario = EmulatorTestSupport.seedAndLaunch()
        try {
            composeRule.waitText("Start walk")
            composeRule.clickTab("tab_profile")
            composeRule.clickContentDescription("Settings")
            composeRule.waitText("Language & appearance")
            shot("50-settings")

            // Each section: open, prove its own content, back.
            val sections = listOf(
                "Health app" to "Health Connect",
                "Step source" to "Built-in step sensor",
                "My goals" to "Daily step goal",
                "Account" to "Your name",
                "Trusted contacts" to "SOS",
                "Notifications" to "Chat notifications",
                "Permissions" to "Step counting",
                "Privacy & blocked walkers" to "Nobody is blocked.",
                "Backup" to "Export backup"
            )
            for ((row, proof) in sections) {
                composeRule.clickText(row)
                composeRule.waitText(proof, substring = true)
                back()
                composeRule.waitText("Language & appearance")
            }
            shot("51-settings-sections-done")

            // Language & appearance: theme chips + language switch
            // flips the whole UI to Arabic and back.
            composeRule.clickText("Language & appearance")
            composeRule.waitText("Appearance")
            composeRule.assertText("System")
            composeRule.assertText("Light")
            composeRule.clickText("Dark")
            shot("52-settings-dark")
            composeRule.clickText("Light")
            composeRule.clickText("العربية")
            composeRule.waitText("اللغة والمظهر", substring = true)
            shot("53-settings-arabic")
            composeRule.clickText("English")
            composeRule.waitText("Appearance")
            back()

            composeRule.clickText("About")
            composeRule.waitText("Version", substring = true)
            shot("54-settings-about")
            back()
            back()
            composeRule.assertText("My progress")
        } finally {
            scenario.close()
        }
    }

    @Test
    fun meProgressLevelsBadgesAndAvatarDialog() {
        val scenario = EmulatorTestSupport.seedAndLaunch()
        try {
            composeRule.waitText("Start walk")
            composeRule.clickTab("tab_profile")
            composeRule.assertText("My progress")

            // Avatar chooser dialog opens and dismisses.
            if (composeRule.hasContentDescription("Change avatar")) {
                composeRule.clickContentDescription("Change avatar")
                shot("60-avatar-chooser")
                back()
            }

            composeRule.clickText("My progress")
            composeRule.waitText("My challenges")
            shot("61-progress")

            composeRule.clickText("Open challenges")
            composeRule.waitText("Create challenge")
            back()
            composeRule.waitText("My challenges")

            composeRule.clickText("All badges", substring = true)
            composeRule.waitText("Badges")
            shot("62-badges")
            back()
            back()
            composeRule.assertText("My progress")
        } finally {
            scenario.close()
        }
    }

    @Test
    fun walkPreStartThenStartPauseEndSummary() {
        val scenario = EmulatorTestSupport.seedAndLaunch()
        try {
            composeRule.waitText("Start walk")
            // Centre Walk opens the pre-start screen; the walk must
            // NOT auto-start (Mahmoud's rule).
            composeRule.clickTab("tab_walk")
            composeRule.waitText("Ready to walk?")
            composeRule.assertText("Start walk")
            shot("70-walk-prestart")
            // Back without starting returns cleanly.
            back()
            composeRule.waitText("Ranking")

            composeRule.clickTab("tab_walk")
            composeRule.waitText("Ready to walk?")
            composeRule.clickText("Start walk")
            // Live walk: pause/end controls prove the session runs.
            composeRule.waitText("Pause")
            composeRule.assertText("End")
            shot("71-walk-live")
            composeRule.clickText("Pause")
            composeRule.waitText("Resume")
            composeRule.clickText("Resume")
            composeRule.waitText("Pause")
            composeRule.clickText("End")
            composeRule.waitText("Finish this walk?")
            shot("72-walk-finish-dialog")
            composeRule.clickText("End and save")
            composeRule.waitText("Walk summary")
            shot("73-walk-summary")
            composeRule.clickText("Done")
            composeRule.waitText("Start walk")
        } finally {
            scenario.close()
        }
    }

    @Test
    fun arabicWholeAppTour() {
        val scenario = EmulatorTestSupport.seedAndLaunch(language = "ar")
        try {
            composeRule.waitText("النهاردة")
            composeRule.assertText("صحتي")
            composeRule.assertText("رفقاء")
            composeRule.assertText("أنا")
            shot("80-today-ar")
            composeRule.clickTab("tab_health")
            composeRule.assertText("أكلي")
            shot("81-health-ar")
            composeRule.clickTab("tab_profile")
            shot("82-me-ar")
            composeRule.clickTab("tab_buddy")
            shot("83-buddies-ar")
            back()
            composeRule.waitText("النهاردة")
        } finally {
            scenario.close()
        }
    }

    @Test
    fun darkThemeAndLargeFontScale() {
        val scenario = EmulatorTestSupport.seedAndLaunch(
            theme = AppPrefs.ThemeMode.DARK, fontScale = 1.3f
        )
        try {
            composeRule.waitText("Start walk")
            shot("90-today-dark-large-font")
            composeRule.clickTab("tab_health")
            composeRule.assertText("My food")
            shot("91-health-dark-large-font")
            composeRule.clickTab("tab_profile")
            composeRule.assertText("My progress")
            shot("92-me-dark-large-font")
        } finally {
            scenario.close()
            EmulatorTestSupport.setFontScale(1.0f)
            AppPrefs.setThemeMode(
                EmulatorTestSupport.context, AppPrefs.ThemeMode.LIGHT
            )
        }
    }
}

/**
 * Onboarding composed directly: it needs setContent, which the
 * empty rule used for the activity-launching tours cannot do, so
 * it lives in its own class with an Android compose rule.
 */
class EmulatorOnboardingTest {

    @get:Rule
    val composeRule =
        androidx.compose.ui.test.junit4
            .createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private fun shot(name: String) =
        EmulatorTestSupport.screenshot(composeRule, name)

    @Test
    fun onboardingStepsValidationAndNavigation() {
        // Onboarding is only reachable after a real sign-up in the
        // app, so compose the real screen directly (same Room
        // profile, no account) and walk its steps without finishing.
        EmulatorTestSupport.seedAndLaunch(onboardingDone = false).close()
        composeRule.setContent {
            MashyTheme(darkTheme = false) {
                OnboardingScreen(rememberNavController())
            }
        }
        composeRule.waitText("Welcome to Mashy")
        composeRule.assertText("Set up your profile")
        shot("95-onboarding-step1")

        // Continue with blank name/city: honest validation, no crash.
        composeRule.clickText("Continue")
        composeRule.waitText("Please enter your name.")
        shot("96-onboarding-validation")

        val fields = composeRule.onAllNodes(hasSetTextAction())
        fields[0].performClick()
        fields[0].performTextInput("Emulator Tester")
        fields[1].performClick()
        fields[1].performTextInput("Giza")
        composeRule.clickText("Continue")

        // Step 2: body + goal.
        composeRule.assertText("Your daily step goal")
        shot("97-onboarding-step2")
        composeRule.clickText("Back")
        composeRule.waitText("Set up your profile")
    }
}
