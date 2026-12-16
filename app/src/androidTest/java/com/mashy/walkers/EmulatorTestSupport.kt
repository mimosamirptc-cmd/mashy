package com.mashy.walkers

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import com.mashy.walkers.data.AppPrefs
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
     * Seed the local profile + prefs, then launch the real activity.
     * [onboardingDone] false reproduces a fresh install (sign-up
     * chooser first); true lands on Today, signed out.
     */
    fun seedAndLaunch(
        onboardingDone: Boolean = true,
        language: String = "en",
        theme: AppPrefs.ThemeMode = AppPrefs.ThemeMode.LIGHT,
        fontScale: Float = 1.0f
    ): ActivityScenario<MainActivity> {
        val ctx = context
        AppContainer.init(ctx)
        runBlocking {
            val repo = AppContainer.repository
            val current = repo.getProfile()
            repo.updateProfile(
                current.copy(
                    name = "Emulator Tester",
                    city = "Giza",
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
        setFontScale(fontScale)
        return ActivityScenario.launch(MainActivity::class.java)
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

    fun screenshot(rule: ComposeContentTestRule, name: String) {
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

    fun back(rule: ComposeContentTestRule) {
        Espresso.pressBack()
        rule.waitForIdle()
        Thread.sleep(300)
    }
}

/** True when at least one node with [text] is composed. */
fun ComposeContentTestRule.hasText(
    text: String,
    substring: Boolean = false
): Boolean =
    onAllNodesWithText(text, substring = substring)
        .fetchSemanticsNodes().isNotEmpty()

fun ComposeContentTestRule.waitText(
    text: String,
    substring: Boolean = false,
    timeoutMillis: Long = 25_000
) {
    waitUntil(timeoutMillis) { hasText(text, substring) }
}

/** Scroll the tallest scrollable until [text] is composed. */
fun ComposeContentTestRule.scrollUntilText(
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

private fun ComposeContentTestRule.swipeMainScrollable(up: Boolean): Boolean {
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
fun ComposeContentTestRule.assertText(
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
fun ComposeContentTestRule.clickText(
    text: String,
    substring: Boolean = false
) {
    check(scrollUntilText(text, substring)) {
        "Cannot click, text not found: $text"
    }
    clickFirstDisplayed(onAllNodesWithText(text, substring = substring), text)
}

fun ComposeContentTestRule.hasContentDescription(
    description: String
): Boolean =
    onAllNodesWithContentDescription(description)
        .fetchSemanticsNodes().isNotEmpty()

/**
 * Click the LAST node with [text]. Bottom-sheet content composes
 * after the screen behind it, so sheet buttons that share a label
 * with screen buttons (food "Add") are the last match.
 */
fun ComposeContentTestRule.clickLastText(text: String) {
    check(scrollUntilText(text)) { "Cannot click, text not found: $text" }
    val nodes = onAllNodesWithText(text)
    runCatching { Espresso.closeSoftKeyboard() }
    waitForIdle()
    nodes[nodes.fetchSemanticsNodes().size - 1].performClick()
    waitForIdle()
    Thread.sleep(300)
}

fun ComposeContentTestRule.clickContentDescription(description: String) {
    waitUntil(25_000) {
        onAllNodesWithContentDescription(description)
            .fetchSemanticsNodes().isNotEmpty()
    }
    clickFirstDisplayed(
        onAllNodesWithContentDescription(description), description
    )
}

private fun ComposeContentTestRule.clickFirstDisplayed(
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
fun ComposeContentTestRule.clickTab(tag: String) {
    waitUntil(25_000) {
        runCatching { onNodeWithTag(tag).fetchSemanticsNode() }
            .getOrNull() != null
    }
    onNodeWithTag(tag).assertIsDisplayed().performClick()
    waitForIdle()
    Thread.sleep(300)
}
