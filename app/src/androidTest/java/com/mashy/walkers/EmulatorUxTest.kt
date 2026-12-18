package com.mashy.walkers

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.navigation.compose.rememberNavController
import com.mashy.walkers.data.AppPrefs
import com.mashy.walkers.data.DailyStepEntity
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.WalkEntity
import com.mashy.walkers.data.WalkKind
import com.mashy.walkers.data.WalkStatus
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.screens.OnboardingScreen
import com.mashy.walkers.ui.theme.MashyTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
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

    /**
     * Isolation: a test that fails mid-walk must not leave the
     * walk running for the next test (Today then shows "Walk in
     * progress" instead of the usual entries and every wait
     * cascades). seedAndLaunch also clears before launching, so
     * this is the prompt stop, not the only line of defence.
     * Wrapped so a cleanup failure never masks the real failure.
     */
    @After
    fun discardLiveWalkAndClearState() {
        runCatching { EmulatorTestSupport.clearTestState() }
    }

    private fun shot(name: String) =
        EmulatorTestSupport.screenshot(composeRule, name)

    private fun back() = EmulatorTestSupport.back(composeRule)

    @Test
    fun allTabsRenderAndBackFromTabRootGoesToday() {
        val scenario = EmulatorTestSupport.seedAndLaunch()
        try {
            // Today
            composeRule.waitToday()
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
            composeRule.waitToday()

            // Me tab
            composeRule.clickTab("tab_profile")
            composeRule.assertText("Emulator Tester")
            composeRule.assertText("My progress")
            composeRule.assertText("You are not signed in")
            shot("14-me-en")
            back()
            composeRule.waitToday()
        } finally {
            scenario.close()
        }
    }

    @Test
    fun todayEntriesRankingChallengesAndStreakDialog() {
        val scenario = EmulatorTestSupport.seedAndLaunch()
        try {
            composeRule.waitToday()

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
            composeRule.waitToday()

            // Challenges entry.
            composeRule.clickText("Challenges")
            composeRule.waitText("Create challenge")
            shot("17-challenges")
            back()
            composeRule.waitToday()
        } finally {
            scenario.close()
        }
    }

    @Test
    fun healthDetailScreensOpenAndReturn() {
        val scenario = EmulatorTestSupport.seedAndLaunch()
        try {
            composeRule.waitToday()
            composeRule.clickTab("tab_health")
            composeRule.assertText("My food")

            composeRule.clickClickableText("Steps")
            composeRule.waitText("Total steps")
            shot("20-steps")
            back()

            composeRule.clickClickableText("Sleep")
            // No sleep is seeded, so the "Last 7 nights" chart is
            // intentionally absent (B12: no orphan chart title);
            // the log button is always visible on the screen.
            composeRule.waitText("Log sleep")
            shot("21-sleep")
            back()

            composeRule.clickClickableText("Water intake")
            // Quick-add row is +150/+250/+500 ml (no "(glass)" suffix).
            composeRule.waitText("+250 ml")
            composeRule.clickText("+250 ml")
            composeRule.waitText("Added 250 ml")
            shot("22-water")
            back()

            composeRule.clickClickableText("Active minutes")
            composeRule.waitText("Active minutes")
            shot("23-active-minutes")
            back()

            composeRule.clickClickableText("Weight & BMI")
            composeRule.waitText("Log weight")
            shot("24-weight")
            back()

            composeRule.clickClickableText("Reports")
            composeRule.waitText("Weekly report")
            composeRule.clickText("Month")
            composeRule.waitText("Monthly report")
            composeRule.clickText("Year")
            composeRule.waitText("Yearly report")
            shot("25-reports")
            back()

            composeRule.clickClickableText("Walk history")
            composeRule.waitText("Walk history")
            shot("26-history")
            back()
            composeRule.assertText("My food")
        } finally {
            scenario.close()
        }
    }


    @Test
    fun chartBarsShowDayMonthYearDetailsAndActiveTime() {
        EmulatorTestSupport.seedAndLaunch().close()
        val today = Dates.todayLocalDate()
        val yesterday = maxOf(
            Dates.weekStart(today), today.withDayOfMonth(1)
        )
        val yesterdaySteps = if (yesterday == today) 2979 else 4321
        runBlocking {
            val dao = AppContainer.db.dailyStepDao()
            dao.upsert(
                DailyStepEntity(
                    date = Dates.format(yesterday),
                    steps = yesterdaySteps,
                    goal = 8000, backgroundSteps = yesterdaySteps
                )
            )
            dao.upsert(
                DailyStepEntity(
                    date = Dates.format(today), steps = 2979,
                    goal = 8000, backgroundSteps = 2979
                )
            )
        }
        val scenario = EmulatorTestSupport.seedAndLaunch(
            preserveWalks = true
        )
        try {
            composeRule.waitToday()
            // 2,979 real steps outside a saved walk are about
            // 30 active minutes, never 0.
            composeRule.assertText("≈ 30 min")
            composeRule.clickTab("tab_health")
            composeRule.clickClickableText("Steps")
            composeRule.waitText("Total steps")
            val yesterdayDetail = formatDisplayDate(
                Dates.format(yesterday), false
            ) + " · " + "%,d".format(
                java.util.Locale.US, yesterdaySteps
            ) + " steps · Goal 8,000"
            composeRule.clickContentDescription(yesterdayDetail)
            composeRule.assertText(yesterdayDetail)
            composeRule.clickText("Month")
            composeRule.clickContentDescription(yesterdayDetail)
            composeRule.assertText(yesterdayDetail)
            composeRule.clickText("Year")
            val monthRows = listOf(
                yesterday to yesterdaySteps, today to 2979
            ).distinctBy { it.first }
                .filter { it.first.month == today.month &&
                    it.first.year == today.year }
            val monthTotal = monthRows.sumOf { it.second }
            val goalDays = monthRows.count { it.second >= 8000 }
            val monthLabel = today.month.getDisplayName(
                java.time.format.TextStyle.FULL, java.util.Locale.US
            ) + " " + today.year
            val monthDetail = monthLabel + " · " +
                "%,d".format(java.util.Locale.US, monthTotal) +
                " steps · " + goalDays + " goal days"
            composeRule.clickContentDescription(monthDetail)
            composeRule.assertText(monthDetail)
            shot("27-steps-chart-details")
            back()
            composeRule.clickClickableText("Reports")
            composeRule.waitText("Weekly report")
            composeRule.clickContentDescription(yesterdayDetail)
            composeRule.assertText(yesterdayDetail)
            composeRule.clickText("Month")
            composeRule.waitText("Monthly report")
            composeRule.clickContentDescription(yesterdayDetail)
            composeRule.assertText(yesterdayDetail)
            composeRule.clickText("Year")
            composeRule.waitText("Yearly report")
            composeRule.clickContentDescription(monthDetail)
            composeRule.assertText(monthDetail)
            shot("28-report-chart-details")
        } finally {
            scenario.close()
        }
    }


    @Test
    fun quickSetupContactFieldStaysAboveKeyboard() {
        val scenario = EmulatorTestSupport.seedAndLaunch()
        try {
            composeRule.waitToday()
            composeRule.assertText("Quick setup")
            composeRule.clickContentDescription("Expand quick setup")
            composeRule.assertText("Phone number")
            val fields = composeRule.onAllNodes(hasSetTextAction())
            check(fields.fetchSemanticsNodes().size >= 2) {
                "Quick setup contact fields not found"
            }
            fields[0].performClick()
            fields[0].performTextInput("Keyboard Tester")
            Thread.sleep(700)
            composeRule.waitForIdle()
            composeRule.assertText("Keyboard Tester")
            fields[1].performClick()
            fields[1].performTextInput("01001234567")
            Thread.sleep(700)
            composeRule.waitForIdle()
            composeRule.assertText("01001234567")
            shot("29-quick-setup-keyboard")
        } finally {
            scenario.close()
        }
    }

    @Test
    fun foodAddFlowManualEntryAndSearch() {
        val scenario = EmulatorTestSupport.seedAndLaunch()
        try {
            composeRule.waitToday()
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
        // preserveWalks: the relaunch must not clear the walk
        // seeded just above (seedAndLaunch isolates by default).
        val scenario =
            EmulatorTestSupport.seedAndLaunch(preserveWalks = true)
        try {
            composeRule.waitToday()
            composeRule.clickTab("tab_health")
            composeRule.clickClickableText("Walk history")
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
            composeRule.waitToday()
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
                "Backup" to "Export"
            )
            for ((row, proof) in sections) {
                composeRule.clickClickableText(row)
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
            composeRule.waitToday()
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
            composeRule.waitToday()
            // Centre Walk opens the pre-start screen; the walk must
            // NOT auto-start (Mahmoud's rule).
            composeRule.clickTab("tab_walk")
            composeRule.waitText("Ready to walk?")
            composeRule.assertText("Start walk")
            shot("70-walk-prestart")
            // Back without starting returns cleanly to Today.
            back()
            composeRule.waitToday()

            composeRule.clickTab("tab_walk")
            composeRule.waitText("Ready to walk?")
            composeRule.clickText("Start walk")
            // Live walk: pause/end controls prove the session runs.
            // Pause/Resume is an icon button whose only semantics
            // are its content description; the "Pause" text under
            // it is a non-clickable label, so clickText("Pause")
            // taps the label, the walk never pauses, and the wait
            // for Resume times out with the walk still running.
            composeRule.waitContentDescription("Pause")
            composeRule.assertText("End")
            shot("71-walk-live")
            composeRule.clickContentDescription("Pause")
            composeRule.waitContentDescription("Resume")
            composeRule.clickContentDescription("Resume")
            composeRule.waitContentDescription("Pause")
            composeRule.clickText("End")
            composeRule.waitText("Finish this walk?")
            shot("72-walk-finish-dialog")
            composeRule.clickText("End and save")
            composeRule.waitText("Walk summary")
            shot("73-walk-summary")
            composeRule.clickText("Done")
            // Back on Today. Not "Start walk": a walk was just
            // finished today, so that first-day button is gone.
            composeRule.waitToday()
        } finally {
            scenario.close()
        }
    }

    @Test
    fun arabicWholeAppTour() {
        val scenario = EmulatorTestSupport.seedAndLaunch(language = "ar")
        try {
            // Arabic "Steps today" hero: proves Today itself
            // loaded, unlike the النهاردة tab label, which the
            // bottom bar shows on every tab root.
            composeRule.waitText("خطوات النهاردة")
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
            composeRule.waitText("خطوات النهاردة")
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
            composeRule.waitToday()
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

    @After
    fun discardLiveWalkAndClearState() {
        runCatching { EmulatorTestSupport.clearTestState() }
    }

    @Test
    fun onboardingStepsValidationAndNavigation() {
        // Onboarding is only reachable after a real sign-up in the
        // app, so compose the real screen directly (same Room
        // profile, no account) and walk its steps without finishing.
        // onboardingDone = false also seeds a blank name/city, so
        // the form is not pre-filled from the profile and the
        // blank-field validation below can actually fire.
        // Seed only, never launch MainActivity here: this class's
        // compose rule already owns a ComponentActivity, and
        // launching + closing MainActivity destroyed the rule's
        // activity before setContent could run (onActivity NPE
        // on the GitHub emulator, run 50207583626).
        EmulatorTestSupport.seedOnly(onboardingDone = false)
        composeRule.setContent {
            MashyTheme(darkTheme = false) {
                OnboardingScreen(rememberNavController())
            }
        }
        // Skip the welcome-title wait: it is decorative copy and
        // was the flaky title wait on the slow emulator. The
        // profile heading proves step 1 is actually composed.
        composeRule.waitText("Set up your profile")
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
        composeRule.clickClickableText("Back")
        composeRule.waitText("Set up your profile")
    }
}
