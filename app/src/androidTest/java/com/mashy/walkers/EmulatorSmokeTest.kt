package com.mashy.walkers

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import org.junit.After
import org.junit.Rule
import org.junit.Test

/**
 * Emulator smoke test (free GitHub Actions emulator job).
 *
 * Fresh-install journey only: launch -> sign-up chooser ->
 * Arabic/English toggle -> email form -> local validation errors ->
 * switch to sign-in. It never submits valid credentials, so no
 * account is created and no real user data is touched. The profile
 * is seeded onboarding-incomplete before launch (see
 * EmulatorTestSupport), so the result does not depend on test order.
 */
class EmulatorSmokeTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    /**
     * Isolation, same as the UX tours: never leave a live walk
     * or test rows behind for the next class. seedAndLaunch
     * also clears before launching (and seeds this fresh-install
     * profile with a blank name/city), so a walk left running
     * by an earlier failure cannot hijack this launch either.
     */
    @After
    fun discardLiveWalkAndClearState() {
        runCatching { EmulatorTestSupport.clearTestState() }
    }

    @Test
    fun freshInstallSignUpJourney() {
        val scenario = EmulatorTestSupport.seedAndLaunch(
            onboardingDone = false, language = "en"
        )
        try {
            // Launch: splash resolves to the sign-up chooser.
            composeRule.waitText("Create your account")
            composeRule.assertText("Mashy")
            composeRule.assertText("Sign up with Google")
            composeRule.assertText("Sign up with Email")
            EmulatorTestSupport.screenshot(composeRule, "01-signup-chooser-en")

            // Language toggle: Arabic applies to the whole screen.
            composeRule.clickText("العربية")
            composeRule.waitText("اعمل حسابك")
            composeRule.assertText("اعمل حسابك")
            EmulatorTestSupport.screenshot(composeRule, "02-signup-chooser-ar")
            composeRule.clickText("English")
            composeRule.waitText("Create your account")

            // Email sign-up form opens in place with both fields.
            composeRule.clickText("Sign up with Email")
            composeRule.waitText("Email")
            val fields = composeRule.onAllNodes(hasSetTextAction())
            fields[0].performClick()
            fields[0].performTextInput("not-an-email")
            fields[1].performClick()
            fields[1].performTextInput("123")
            EmulatorTestSupport.screenshot(composeRule, "03-email-signup-form")

            // Local validation: invalid email is rejected on-device,
            // nothing is sent anywhere.
            composeRule.clickLastText("Create account")
            composeRule.waitText("Enter a valid email address.")
            composeRule.assertText("Enter a valid email address.")

            // Fix the email, keep the short password: weak-password
            // validation fires locally too.
            val fieldsAfter = composeRule.onAllNodes(hasSetTextAction())
            fieldsAfter[0].performClick()
            fieldsAfter[0].performTextClearance()
            fieldsAfter[0].performTextInput("smoke@example.com")
            composeRule.clickLastText("Create account")
            composeRule.waitText("Password must be at least 6 characters.")
            EmulatorTestSupport.screenshot(composeRule, "04-email-validation")

            // Switch to sign-in mode without submitting anything.
            composeRule.clickText("Already have an account? Sign in")
            composeRule.waitText("New to Mashy? Sign up")
            composeRule.assertText("Sign in with Google")
            EmulatorTestSupport.screenshot(composeRule, "05-email-signin-form")

            // And back to sign-up.
            composeRule.clickText("New to Mashy? Sign up")
            composeRule.waitText("Create your account")
        } finally {
            scenario.close()
        }
    }
}
