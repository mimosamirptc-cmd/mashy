package com.mashy.walkers.ui

import android.content.res.Configuration
import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.mashy.walkers.ui.screens.BackupContent
import com.mashy.walkers.ui.screens.HcLinkStatus
import com.mashy.walkers.ui.screens.HcScreenContent
import com.mashy.walkers.ui.screens.ImportConfirmContent
import com.mashy.walkers.ui.screens.LoginContent
import com.mashy.walkers.ui.screens.MashyPermission
import com.mashy.walkers.ui.screens.ObAvatarPicker
import com.mashy.walkers.ui.screens.OnboardingContent
import com.mashy.walkers.ui.screens.PermissionExplainerContent
import com.mashy.walkers.ui.screens.PermissionsScreenContent
import com.mashy.walkers.ui.screens.SosContactsContent
import com.mashy.walkers.ui.screens.SplashContent
import com.mashy.walkers.ui.screens.backupSampleState
import com.mashy.walkers.ui.screens.hcStatusSampleState
import com.mashy.walkers.ui.screens.loginSampleState
import com.mashy.walkers.ui.screens.onboardingSampleState
import com.mashy.walkers.ui.screens.permissionsSampleState
import com.mashy.walkers.ui.screens.sosContactsSampleState
import com.mashy.walkers.ui.theme.MashySpacing
import com.mashy.walkers.ui.theme.MashyTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Locale

/**
 * R6 Part B screenshots (Roborazzi, JVM): splash, create
 * account, sign in, the 3 onboarding steps, offline sign-up,
 * permission explainer, full-screen Permissions and Health
 * Connect (connected / needs update / missing) with top bar,
 * card and actions,
 * SOS contacts empty / with contacts, SOS preview + drill,
 * Backup none / last, import confirm / summary / corrupt.
 * AR dark + EN light; full screens h914dp, scrolling screens
 * h2400dp, ar/en qualifiers; AR dark fontScale 1.3 for create,
 * onboarding step 2, contacts and Backup. Sample data labelled
 * مثال/Example; real composables only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class R6ScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun capture(
        name: String,
        language: String,
        dark: Boolean,
        heightDp: Int = 914,
        fontScale: Float = 1f,
        // Splash is legitimately minimal (stride + name on a
        // plain background = a handful of solid colours), so it
        // passes a lower threshold with finer sampling; every
        // other screen keeps the strict >8 check. A truly blank
        // frame samples 1 colour and still fails either way.
        minColors: Int = 9,
        sampleStep: Int = 4,
        // Splash compresses to a tiny PNG (plain background +
        // stride + name), so it passes a lower byte threshold;
        // the colour check below still catches a blank frame.
        minBytes: Long = 10_000,
        content: @Composable () -> Unit
    ) {
        val config = Configuration().apply {
            setLocale(Locale(language))
            this.fontScale = fontScale
        }
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalConfiguration provides config,
                LocalDensity provides Density(
                    composeRule.density.density, fontScale
                ),
                LocalLayoutDirection provides if (language == "ar") {
                    LayoutDirection.Rtl
                } else {
                    LayoutDirection.Ltr
                }
            ) {
                MashyTheme(darkTheme = dark) {
                    Surface(
                        color = MaterialTheme.colorScheme.background,
                        modifier = Modifier.size(
                            width = 411.dp, height = heightDp.dp
                        )
                    ) {
                        content()
                    }
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(1_000)
        val outDir = File("build/outputs/roborazzi").apply { mkdirs() }
        val outFile = File(outDir, "r6-$name.png")
        outFile.delete()
        composeRule.onRoot().captureRoboImage(
            outFile,
            RoborazziOptions(taskType = RoborazziTaskType.Record)
        )
        assertTrue("screenshot missing: $outFile", outFile.exists())
        assertTrue(
            "screenshot suspiciously small: ${outFile.length()}",
            outFile.length() > minBytes
        )
        val bitmap = BitmapFactory.decodeFile(outFile.absolutePath)
        assertTrue("screenshot undecodable", bitmap != null)
        val colors = HashSet<Int>()
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                colors.add(bitmap.getPixel(x, y))
                x += sampleStep
            }
            y += sampleStep
        }
        assertTrue(
            "screenshot looks blank (${colors.size} sampled colours)",
            colors.size >= minColors
        )
    }

    @Composable
    private fun DetailPadding(content: @Composable () -> Unit) {
        Box(
            modifier = Modifier.padding(
                horizontal = MashySpacing.screenMargin,
                vertical = MashySpacing.l
            )
        ) { content() }
    }

    private fun onboarding(name: String, arabic: Boolean, step: Int) =
        capture(name, if (arabic) "ar" else "en", arabic) {
            OnboardingContent(
                state = onboardingSampleState(arabic, step),
                avatarContent = {
                    ObAvatarPicker(
                        avatarUri = null,
                        avatarIndex = 0,
                        name = if (arabic) "سارة" else "Sara",
                        onPickPhoto = {},
                        onRemovePhoto = {}
                    )
                }
            )
        }

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun splashArabicDark() = capture("splash-ar-dark", "ar", true, minColors = 4, sampleStep = 2, minBytes = 2_000) {
        SplashContent(isSample = true)
    }

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun splashEnglishLight() = capture("splash-en-light", "en", false, minColors = 4, sampleStep = 2, minBytes = 2_000) {
        SplashContent(isSample = true)
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun createArabicDark() = capture("create-ar-dark", "ar", true) {
        LoginContent(loginSampleState("create", arabic = true))
    }

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun createEnglishLight() = capture("create-en-light", "en", false) {
        LoginContent(loginSampleState("create"))
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun createArabicDarkFontScale13() = capture(
        "create-ar-dark-13", "ar", true, fontScale = 1.3f
    ) {
        LoginContent(loginSampleState("create", arabic = true))
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun signInArabicDark() = capture("signin-ar-dark", "ar", true) {
        LoginContent(loginSampleState("signin", arabic = true))
    }

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun signInEnglishLight() = capture("signin-en-light", "en", false) {
        LoginContent(loginSampleState("signin"))
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun onboarding1ArabicDark() =
        onboarding("onboarding1-ar-dark", true, 0)

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun onboarding1EnglishLight() =
        onboarding("onboarding1-en-light", false, 0)

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun onboarding2ArabicDark() =
        onboarding("onboarding2-ar-dark", true, 1)

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun onboarding2EnglishLight() =
        onboarding("onboarding2-en-light", false, 1)

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun onboarding2ArabicDarkFontScale13() = capture(
        "onboarding2-ar-dark-13", "ar", true, fontScale = 1.3f
    ) {
        OnboardingContent(state = onboardingSampleState(true, 1))
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun onboarding3ArabicDark() =
        onboarding("onboarding3-ar-dark", true, 2)

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun onboarding3EnglishLight() =
        onboarding("onboarding3-en-light", false, 2)

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun offlineSignupArabicDark() =
        capture("offline-signup-ar-dark", "ar", true) {
            LoginContent(loginSampleState("offline", arabic = true))
        }

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun offlineSignupEnglishLight() =
        capture("offline-signup-en-light", "en", false) {
            LoginContent(loginSampleState("offline"))
        }

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun explainerArabicDark() = capture("explainer-ar-dark", "ar", true) {
        DetailPadding {
            PermissionExplainerContent(
                permission = MashyPermission.LOCATION,
                isSample = true
            )
        }
    }

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun explainerEnglishLight() =
        capture("explainer-en-light", "en", false) {
            DetailPadding {
                PermissionExplainerContent(
                    permission = MashyPermission.LOCATION,
                    isSample = true
                )
            }
        }

    // R6.1: full-screen Permissions — top bar + card + actions
    // on the Surface background, not a floating card.
    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun permissionsArabicDark() = capture(
        "permissions-ar-dark", "ar", true
    ) {
        PermissionsScreenContent(permissionsSampleState())
    }

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun permissionsEnglishLight() = capture(
        "permissions-en-light", "en", false
    ) {
        PermissionsScreenContent(permissionsSampleState())
    }

    // R6.1: full-screen Health Connect — top bar + card +
    // status actions.
    private fun hc(name: String, arabic: Boolean, status: HcLinkStatus) =
        capture(name, if (arabic) "ar" else "en", arabic) {
            HcScreenContent(hcStatusSampleState(status, arabic))
        }

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun hcConnectedArabicDark() =
        hc("hc-connected-ar-dark", true, HcLinkStatus.CONNECTED)

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun hcConnectedEnglishLight() =
        hc("hc-connected-en-light", false, HcLinkStatus.CONNECTED)

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun hcNotConnectedArabicDark() =
        hc("hc-not-connected-ar-dark", true, HcLinkStatus.NOT_CONNECTED)

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun hcNotConnectedEnglishLight() =
        hc("hc-not-connected-en-light", false, HcLinkStatus.NOT_CONNECTED)

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun hcNeedsUpdateArabicDark() =
        hc("hc-needs-update-ar-dark", true, HcLinkStatus.NEEDS_UPDATE)

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun hcNeedsUpdateEnglishLight() =
        hc("hc-needs-update-en-light", false, HcLinkStatus.NEEDS_UPDATE)

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun hcUnavailableArabicDark() =
        hc("hc-unavailable-ar-dark", true, HcLinkStatus.UNAVAILABLE)

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun hcUnavailableEnglishLight() =
        hc("hc-unavailable-en-light", false, HcLinkStatus.UNAVAILABLE)

    private fun contacts(
        name: String,
        arabic: Boolean,
        withContacts: Boolean,
        withDrill: Boolean = false,
        fontScale: Float = 1f
    ) = capture(
        name, if (arabic) "ar" else "en", arabic,
        heightDp = 2400, fontScale = fontScale
    ) {
        DetailPadding {
            SosContactsContent(
                sosContactsSampleState(arabic, withContacts, withDrill)
            )
        }
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun contactsEmptyArabicDark() =
        contacts("contacts-empty-ar-dark", true, withContacts = false)

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun contactsEmptyEnglishLight() =
        contacts("contacts-empty-en-light", false, withContacts = false)

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun contactsWithArabicDark() =
        contacts("contacts-with-ar-dark", true, withContacts = true)

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun contactsWithEnglishLight() =
        contacts("contacts-with-en-light", false, withContacts = true)

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun contactsArabicDarkFontScale13() = contacts(
        "contacts-ar-dark-13", true,
        withContacts = true, fontScale = 1.3f
    )

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun sosPreviewDrillArabicDark() = contacts(
        "sos-preview-drill-ar-dark", true,
        withContacts = true, withDrill = true
    )

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun sosPreviewDrillEnglishLight() = contacts(
        "sos-preview-drill-en-light", false,
        withContacts = true, withDrill = true
    )

    private fun backup(
        name: String,
        arabic: Boolean,
        withLast: Boolean,
        withSummary: Boolean = false,
        corrupt: Boolean = false,
        fontScale: Float = 1f
    ) = capture(
        name, if (arabic) "ar" else "en", arabic,
        heightDp = 2400, fontScale = fontScale
    ) {
        DetailPadding {
            BackupContent(
                backupSampleState(arabic, withLast, withSummary, corrupt)
            )
        }
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun backupNoneArabicDark() =
        backup("backup-none-ar-dark", true, withLast = false)

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun backupNoneEnglishLight() =
        backup("backup-none-en-light", false, withLast = false)

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun backupLastArabicDark() =
        backup("backup-last-ar-dark", true, withLast = true)

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun backupLastEnglishLight() =
        backup("backup-last-en-light", false, withLast = true)

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun backupArabicDarkFontScale13() = backup(
        "backup-ar-dark-13", true,
        withLast = true, fontScale = 1.3f
    )

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun importConfirmArabicDark() =
        capture("import-confirm-ar-dark", "ar", true) {
            DetailPadding {
                ImportConfirmContent(
                    arabic = true, typed = "استبدال", isSample = true
                )
            }
        }

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun importConfirmEnglishLight() =
        capture("import-confirm-en-light", "en", false) {
            DetailPadding {
                ImportConfirmContent(
                    arabic = false, typed = "REPLACE", isSample = true
                )
            }
        }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun importSummaryArabicDark() = backup(
        "import-summary-ar-dark", true,
        withLast = true, withSummary = true
    )

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun importSummaryEnglishLight() = backup(
        "import-summary-en-light", false,
        withLast = true, withSummary = true
    )

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun importCorruptArabicDark() = backup(
        "import-corrupt-ar-dark", true,
        withLast = false, corrupt = true
    )

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun importCorruptEnglishLight() = backup(
        "import-corrupt-en-light", false,
        withLast = false, corrupt = true
    )
}
