package com.mashy.walkers.ui

import android.content.res.Configuration
import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.Box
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
import com.mashy.walkers.ui.navigation.MashyBottomBar
import com.mashy.walkers.ui.navigation.Routes
import com.mashy.walkers.ui.screens.TodayContent
import com.mashy.walkers.ui.screens.TodayPermissionState
import com.mashy.walkers.ui.screens.todaySampleState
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
 * R2 screenshot tests (Roborazzi, JVM, same pattern as R1):
 * Today from ONE sample state in AR/EN x light/dark + AR dark
 * fontScale 1.3, the first-day / activity-denied banner /
 * permission-card states, and the bottom nav in AR and EN.
 * Record-mode tolerant: captures assert non-blank and write
 * under build/outputs/roborazzi for the CI artifact.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// Plain Application, not MashyApp (Firebase under Robolectric).
@Config(sdk = [34], application = android.app.Application::class)
class TodayScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun capture(
        name: String,
        language: String,
        dark: Boolean,
        fontScale: Float = 1f,
        heightDp: Int = 3200,
        minBytes: Long = 10_000,
        content: @Composable () -> Unit
    ) {
        val locale = Locale(language)
        val config = Configuration().apply {
            setLocale(locale)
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
                    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.size(width = 411.dp, height = heightDp.dp)) {
                        content()
                    }
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(1_000)
        val outDir = File("build/outputs/roborazzi").apply { mkdirs() }
        val outFile = File(outDir, "today-$name.png")
        outFile.delete() // no stale-file false pass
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
        // Sample every 4px, not 16: the 411x200 bottom-nav captures
        // are mostly background, so a 16px grid saw only 7-8 colours
        // in a correctly rendered bar (run 48950632937) and tripped
        // the >8 blank check. At 4px the same images sample 58-80.
        val colors = HashSet<Int>()
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                colors.add(bitmap.getPixel(x, y))
                x += 4
            }
            y += 4
        }
        assertTrue(
            "screenshot looks blank (${colors.size} sampled colours)",
            colors.size > 8
        )
    }

    private fun captureToday(
        name: String,
        language: String,
        dark: Boolean,
        fontScale: Float = 1f,
        permissionState: TodayPermissionState = TodayPermissionState.NONE,
        firstDay: Boolean = false
    ) = capture(name, language, dark, fontScale) {
        TodayContent(
            state = todaySampleState(
                arabic = language == "ar",
                permissionState = permissionState,
                firstDay = firstDay
            )
        )
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h3200dp")
    fun todayArabicLight() = captureToday("ar-light", "ar", dark = false)

    @Test
    @Config(qualifiers = "ar-w411dp-h3200dp")
    fun todayArabicDark() = captureToday("ar-dark", "ar", dark = true)

    @Test
    @Config(qualifiers = "en-w411dp-h3200dp")
    fun todayEnglishLight() = captureToday("en-light", "en", dark = false)

    @Test
    @Config(qualifiers = "en-w411dp-h3200dp")
    fun todayEnglishDark() = captureToday("en-dark", "en", dark = true)

    @Test
    @Config(qualifiers = "ar-w411dp-h3200dp")
    fun todayArabicDarkFontScale13() =
        captureToday("ar-dark-font13", "ar", dark = true, fontScale = 1.3f)

    @Test
    @Config(qualifiers = "ar-w411dp-h3200dp")
    fun todayFirstDay() = captureToday(
        "ar-dark-first-day", "ar", dark = true, firstDay = true
    )

    @Test
    @Config(qualifiers = "ar-w411dp-h3200dp")
    fun todayActivityDeniedBanner() = captureToday(
        "ar-dark-activity-denied", "ar", dark = true,
        permissionState = TodayPermissionState.BANNER_SETTINGS
    )

    @Test
    @Config(qualifiers = "ar-w411dp-h3200dp")
    fun todayPermissionCard() = captureToday(
        "ar-dark-permission-card", "ar", dark = true,
        permissionState = TodayPermissionState.CARD
    )

    @Test
    @Config(qualifiers = "ar-w411dp-h200dp")
    fun bottomNavArabic() = capture(
        "nav-ar-dark", "ar", dark = true, heightDp = 200, minBytes = 2_000
    ) {
        MashyBottomBar(
            currentRoute = Routes.HOME,
            onTab = {},
            onWalk = {},
            onWalkNow = {}
        )
    }

    @Test
    @Config(qualifiers = "en-w411dp-h200dp")
    fun bottomNavEnglish() = capture(
        "nav-en-light", "en", dark = false, heightDp = 200, minBytes = 2_000
    ) {
        MashyBottomBar(
            currentRoute = Routes.HOME,
            onTab = {},
            onWalk = {},
            onWalkNow = {}
        )
    }
}
