package com.mashy.walkers

import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.FileOutputStream
import org.junit.Rule
import org.junit.Test

/**
 * Emulator smoke/UX test (free GitHub Actions emulator job).
 *
 * Fresh-install journey only: launch -> sign-up chooser -> Arabic/English
 * toggle -> email form -> switch to sign-in. It never submits credentials,
 * so no account is created and no real user data is touched.
 * Screenshots land in the app external files dir (emulator-screenshots/)
 * for the workflow to pull as an artifact.
 */
class EmulatorSmokeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun waitForText(text: String) {
        composeRule.waitUntil(timeoutMillis = 30_000) {
            composeRule.onAllNodesWithText(text)
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun screenshot(name: String) {
        runCatching {
            composeRule.waitForIdle()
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

    @Test
    fun freshInstallSignUpJourney() {
        // Launch: splash resolves to the sign-up chooser (English default).
        waitForText("Create your account")
        composeRule.onNodeWithText("Mashy").assertIsDisplayed()
        composeRule.onNodeWithText("Create your account").assertIsDisplayed()
        composeRule.onNodeWithText("Sign up with Google")
            .performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Sign up with Email")
            .performScrollTo().assertIsDisplayed()
        screenshot("01-signup-chooser-en")

        // Language toggle: Arabic applies to the whole screen, then back.
        composeRule.onNodeWithText("العربية").performClick()
        waitForText("اعمل حسابك")
        composeRule.onNodeWithText("اعمل حسابك").assertIsDisplayed()
        screenshot("02-signup-chooser-ar")
        composeRule.onNodeWithText("English").performClick()
        waitForText("Create your account")

        // Email sign-up form opens in place with both fields.
        composeRule.onNodeWithText("Sign up with Email")
            .performScrollTo().performClick()
        waitForText("Email")
        composeRule.onNodeWithText("Email").performScrollTo()
            .assertIsDisplayed().performTextInput("smoke@example.com")
        composeRule.onNodeWithText("Password").performScrollTo()
            .assertIsDisplayed().performTextInput("smoke-password")
        screenshot("03-email-signup-form")

        // Switch to sign-in mode without submitting anything.
        composeRule.onNodeWithText("Already have an account? Sign in")
            .performScrollTo().performClick()
        waitForText("New to Mashy? Sign up")
        composeRule.onNodeWithText("New to Mashy? Sign up")
            .performScrollTo().assertIsDisplayed()
        screenshot("04-email-signin-form")
    }
}
