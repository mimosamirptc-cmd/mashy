package com.mashy.walkers

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import com.mashy.walkers.data.AppPrefs
import com.mashy.walkers.service.TrackingService
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.runBlocking

/**
 * Shared support for the free GitHub Actions emulator tests.
 *
 * Every test seeds its own local state BEFORE launching MainActivity,
 * so test order never matters and no real account, GPS fix, push or
 * cloud data is involved: the profile is a local Room row, exactly
 * like a signed-out user who finished onboarding on this phone.
 * Screenshots land in the app external files dir
 * (emulator-screenshots/) for the workflow to pull as an artifact.
 */
object EmulatorTestSupport {

    val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    /**
     * Discard any live walk and clear the rows the emulator tests
     * themselves create (finished walks, daily steps, food, water,
     * detected workouts), so no test can poison the next one: a
     * walk left running turns Today into "Walk in progress" with
     * no "Start walk" button, and a walk finished today also
     * removes that button (it only shows on a first day with no
     * walk yet). Runs before every launch (see [seedAndLaunch])
     * and from each test class's @After, so order, a previous
     * failure, and a dirty emulator left by an earlier run all
     * stop mattering. [preserveWalks] keeps walk + daily-step
     * rows for a test that seeded its own finished walk before
     * relaunching; the live session is discarded either way.
     */
    fun clearTestState(preserveWalks: Boolean = false) {
        val ctx = context
        AppContainer.init(ctx)
        runBlocking {
            // Mirror the UI discard path (LiveWalkScreen): clear
            // the session row FIRST, then STOP — the service then
            // finishes nothing (no session to save), it only stops
            // GPS / the still-walking prompt and keeps counting
            // background steps. STOP first would save the walk.
            AppContainer.repository.discardLiveWalk()
            TrackingService.sendAction(ctx, TrackingService.ACTION_STOP)
            TrackingService.clearAutoPause()
            TrackingService.clearAutoResumeFailed()
            val db = AppContainer.db
            if (!preserveWalks) {
                db.walkDao().clearAll()
                db.dailyStepDao().clearAll()
            }
            db.foodEntryDao().clearAll()
            db.waterEntryDao().clearAll()
            db.sleepEntryDao().clearAll()
            db.detectedWorkoutDao().clearAll()
        }
    }

    /**
     * Seed the local profile + prefs, then launch the real activity.
     * [onboardingDone] false reproduces a fresh install (sign-up
     * chooser first); true lands on Today, signed out.
     * [preserveWalks] is only for a test that seeded a finished
     * walk itself between launches (history detail).
     */
    fun seedAndLaunch(
        onboardingDone: Boolean = true,
        language: String = "en",
        theme: AppPrefs.ThemeMode = AppPrefs.ThemeMode.LIGHT,
        fontScale: Float = 1.0f,
        preserveWalks: Boolean = false
    ): ActivityScenario<MainActivity> {
        seedOnly(onboardingDone, language, theme, fontScale, preserveWalks)
        return ActivityScenario.launch(MainActivity::class.java)
    }

    /**
     * Seed exactly like [seedAndLaunch] but launch nothing.
     * For tests that compose a screen directly under their own
     * compose-rule activity: launching MainActivity on top of
     * that activity and closing it destroys the rule activity.
     */
    fun seedOnly(
        onboardingDone: Boolean = true,
        language: String = "en",
        theme: AppPrefs.ThemeMode = AppPrefs.ThemeMode.LIGHT,
        fontScale: Float = 1.0f,
        preserveWalks: Boolean = false
    ) {
        val ctx = context
        AppContainer.init(ctx)
        runBlocking {
            val repo = AppContainer.repository
            val current = repo.getProfile()
            repo.updateProfile(
                current.copy(
                    // A fresh install has no name/city yet.
                    // Seeding them with onboarding incomplete
                    // pre-fills the onboarding form from the
                    // profile, so its blank-field validation can
                    // never fire.
                    name = if (onboardingDone) "Emulator Tester" else "",
                    city = if (onboardingDone) "Giza" else "",
                    language = language,
                    onboardingDone = onboardingDone,
                    birthYear = 1995,
                    sex = "MALE",
                    heightCm = 175,
                    firebaseUid = "",
                    authId = ""
                )
            )
        }
        ctx.getSharedPreferences("mashy_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("profile_language", language)
            .putBoolean("permanent_step_counting_opt_in", true)
            .apply()
        // The one-time Health Connect offer was already seen; the
        // offer dialog itself is not what these tests exercise.
        ctx.getSharedPreferences("mashy_home", Context.MODE_PRIVATE)
            .edit().putBoolean("hc_offer_shown", true).apply()
        AppPrefs.setThemeMode(ctx, theme)
        grantPermissions()
        // Isolate BEFORE launch, after the opt-in pref + grants
        // above so the discard STOP keeps background counting
        // instead of stopping the service outright.
        clearTestState(preserveWalks)
        setFontScale(fontScale)
    }

    private fun grantPermissions() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val pkg = instrumentation.targetContext.packageName
        listOf(
            Manifest.permission.ACTIVITY_RECOGNITION,
            Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ).forEach { permission ->
            runCatching {
                instrumentation.uiAutomation
                    .grantRuntimePermission(pkg, permission)
            }
        }
        // Emulator location on, so the walk pre-start screen can show
        // its map state instead of the location-off state.
        shell("settings put secure location_mode 3")
    }

    fun setFontScale(scale: Float) {
        shell("settings put system font_scale $scale")
        Thread.sleep(400)
    }

    private fun shell(command: String) {
        runCatching {
            InstrumentationRegistry.getInstrumentation().uiAutomation
                .executeShellCommand(command).close()
        }
    }

    fun screenshot(rule: ComposeTestRule, name: String) {
        runCatching {
            rule.waitForIdle()
            Thread.sleep(350)
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val bitmap: Bitmap = instrumentation.uiAutomation.takeScreenshot()
            val dir = File(
                instrumentation.targetContext.getExternalFilesDir(null),
                "emulator-screenshots"
            ).apply { mkdirs() }
            FileOutputStream(File(dir, "$name.png")).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }
    }

    fun back(rule: ComposeTestRule) {
        Espresso.pressBack()
        rule.waitForIdle()
        Thread.sleep(300)
    }
}

/** True when at least one node with [text] is composed. */
fun ComposeTestRule.hasText(
    text: String,
    substring: Boolean = false
): Boolean =
    onAllNodesWithText(text, substring = substring)
        .fetchSemanticsNodes().isNotEmpty()

fun ComposeTestRule.waitText(
    text: String,
    substring: Boolean = false,
    timeoutMillis: Long = 25_000
) {
    waitUntil(timeoutMillis) { hasText(text, substring) }
}

/**
 * Wait until Today is loaded. Deliberately NOT "Start walk":
 * that button only renders on a first day with no walk yet and
 * no live walk, so any earlier test that finished (or left
 * running) a walk removes it and every later wait times out.
 * The steps hero label is on Today in every state (first day,
 * walk in progress, walk already done today) and only once the
 * screen has loaded. Entry to a walk is the centre Walk tab
 * (tab_walk), never this button.
 */
fun ComposeTestRule.waitToday() {
    waitText("Steps today")
}

/** Scroll the tallest scrollable until [text] is composed. */
fun ComposeTestRule.scrollUntilText(
    text: String,
    substring: Boolean = false
): Boolean {
    if (hasText(text, substring)) return true
    repeat(10) {
        if (!swipeMainScrollable(up = true)) return@repeat
        waitForIdle()
        if (hasText(text, substring)) return true
    }
    repeat(10) {
        if (!swipeMainScrollable(up = false)) return@repeat
        waitForIdle()
        if (hasText(text, substring)) return true
    }
    return hasText(text, substring)
}

private fun ComposeTestRule.swipeMainScrollable(up: Boolean): Boolean {
    val nodes = onAllNodes(hasScrollAction()).fetchSemanticsNodes()
    if (nodes.isEmpty()) return false
    val tallest = nodes.maxByOrNull { it.boundsInRoot.height } ?: return false
    val index = nodes.indexOf(tallest)
    return runCatching {
        onAllNodes(hasScrollAction())[index].performTouchInput {
            if (up) swipeUp(durationMillis = 250)
            else swipeDown(durationMillis = 250)
        }
        true
    }.getOrDefault(false)
}

/** Assert [text] is on screen, scrolling it into view first. */
fun ComposeTestRule.assertText(
    text: String,
    substring: Boolean = false
) {
    check(scrollUntilText(text, substring)) {
        "Text not found after scrolling: $text"
    }
    val nodes = onAllNodesWithText(text, substring = substring)
    runCatching { nodes[0].performScrollTo() }
    waitForIdle()
    // At least one instance must actually be displayed.
    var displayed = false
    for (i in 0 until nodes.fetchSemanticsNodes().size) {
        if (runCatching { nodes[i].assertIsDisplayed() }.isSuccess) {
            displayed = true
            break
        }
    }
    check(displayed) { "Text composed but not displayed: $text" }
}

/** Click the first displayed node with [text], scrolling first. */
fun ComposeTestRule.clickText(
    text: String,
    substring: Boolean = false
) {
    check(scrollUntilText(text, substring)) {
        "Cannot click, text not found: $text"
    }
    clickFirstDisplayed(onAllNodesWithText(text, substring = substring), text)
}

/**
 * Click the clickable row/button that owns [text].
 *
 * Health and Settings rows put the click action on the row, while
 * the visible title is a child text node. Tapping that child can
 * miss on a slow emulator when the row is partly under a bar or
 * the title has been shrunk to fit, so select the clickable
 * ancestor explicitly instead of relying on touch fall-through.
 */
fun ComposeTestRule.clickClickableText(text: String) {
    check(scrollUntilText(text)) {
        "Cannot click, text not found: $text"
    }
    runCatching { Espresso.closeSoftKeyboard() }
    waitForIdle()

    // Fully qualified: this file also defines ComposeTestRule.hasText,
    // which would otherwise shadow the SemanticsMatcher factory.
    val direct = onAllNodes(
        androidx.compose.ui.test.hasText(text).and(hasClickAction())
    )
    if (direct.fetchSemanticsNodes().isNotEmpty()) {
        clickFirstDisplayed(direct, text)
        return
    }

    val labels = onAllNodesWithText(text)
    for (i in 0 until labels.fetchSemanticsNodes().size) {
        var node = labels[i]
        repeat(8) {
            val parent = runCatching { node.onParent() }.getOrNull()
                ?: return@repeat
            val clickable = runCatching {
                SemanticsActions.OnClick in
                    parent.fetchSemanticsNode().config
            }.getOrDefault(false)
            if (clickable) {
                runCatching { parent.performScrollTo() }
                waitForIdle()
                parent.performClick()
                waitForIdle()
                Thread.sleep(300)
                return
            }
            node = parent
        }
    }

    // Last resort for a plain text button with no separate
    // clickable ancestor in the semantics tree.
    clickText(text)
}

fun ComposeTestRule.hasContentDescription(
    description: String
): Boolean =
    onAllNodesWithContentDescription(description)
        .fetchSemanticsNodes().isNotEmpty()

fun ComposeTestRule.waitContentDescription(
    description: String,
    timeoutMillis: Long = 25_000
) {
    waitUntil(timeoutMillis) { hasContentDescription(description) }
}

/**
 * Click the LAST node with [text]. Bottom-sheet content composes
 * after the screen behind it, so sheet buttons that share a label
 * with screen buttons (food "Add") are the last match.
 */
fun ComposeTestRule.clickLastText(text: String) {
    check(scrollUntilText(text)) { "Cannot click, text not found: $text" }
    val nodes = onAllNodesWithText(text)
    runCatching { Espresso.closeSoftKeyboard() }
    waitForIdle()
    nodes[nodes.fetchSemanticsNodes().size - 1].performClick()
    waitForIdle()
    Thread.sleep(300)
}

/**
 * Click by content description. Required for icon buttons whose
 * visible label is a separate, non-clickable text under the
 * button (live-walk Pause/Resume): clickText("Pause") taps that
 * label and nothing happens, so the walk never pauses.
 */
fun ComposeTestRule.clickContentDescription(description: String) {
    waitUntil(25_000) {
        onAllNodesWithContentDescription(description)
            .fetchSemanticsNodes().isNotEmpty()
    }
    clickFirstDisplayed(
        onAllNodesWithContentDescription(description), description
    )
}

private fun ComposeTestRule.clickFirstDisplayed(
    nodes: SemanticsNodeInteractionCollection,
    label: String
) {
    val count = nodes.fetchSemanticsNodes().size
    check(count > 0) { "No node to click: $label" }
    // A soft keyboard left open by a text field can cover the
    // button and swallow the injected touch.
    runCatching { Espresso.closeSoftKeyboard() }
    waitForIdle()
    for (i in 0 until count) {
        runCatching { nodes[i].performScrollTo() }
        waitForIdle()
        if (runCatching { nodes[i].assertIsDisplayed() }.isSuccess) {
            nodes[i].performClick()
            waitForIdle()
            Thread.sleep(300)
            return
        }
    }
    // Nothing passed assertIsDisplayed (e.g. partially under a bar):
    // click the first node anyway rather than silently skipping.
    nodes[0].performClick()
    waitForIdle()
    Thread.sleep(300)
}

/** Tap a bottom-bar tab by its stable test tag (see Nav.kt). */
fun ComposeTestRule.clickTab(tag: String) {
    waitUntil(25_000) {
        runCatching { onNodeWithTag(tag).fetchSemanticsNode() }
            .getOrNull() != null
    }
    onNodeWithTag(tag).assertIsDisplayed().performClick()
    waitForIdle()
    Thread.sleep(300)
}
