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
import com.mashy.walkers.ui.screens.ActiveContent
import com.mashy.walkers.ui.screens.SleepContent
import com.mashy.walkers.ui.screens.SleepHcState
import com.mashy.walkers.ui.screens.WaterContent
import com.mashy.walkers.ui.screens.WeightContent
import com.mashy.walkers.ui.screens.activeSampleState
import com.mashy.walkers.ui.screens.sleepSampleState
import com.mashy.walkers.ui.screens.waterSampleState
import com.mashy.walkers.ui.screens.weightSampleState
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
 * R4b screenshot tests (Roborazzi, JVM): Sleep (data, empty,
 * HC not connected), log-sleep sheet, Weight (data, no
 * height), Water, Active minutes — AR dark + EN light, AR
 * dark fontScale 1.3 for Sleep + Water. Correct ar/en
 * qualifiers so resources resolve in-language (R4a.3 lesson).
 * Sample states labelled مثال/Example.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class HealthDetailScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun capture(
        name: String,
        language: String,
        dark: Boolean,
        fontScale: Float = 1f,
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
                    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.size(width = 411.dp, height = 2400.dp)) {
                        content()
                    }
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(1_000)
        val outDir = File("build/outputs/roborazzi").apply { mkdirs() }
        val outFile = File(outDir, "r4b-$name.png")
        outFile.delete()
        composeRule.onRoot().captureRoboImage(
            outFile,
            RoborazziOptions(taskType = RoborazziTaskType.Record)
        )
        assertTrue("screenshot missing: $outFile", outFile.exists())
        assertTrue(
            "screenshot suspiciously small: ${outFile.length()}",
            outFile.length() > 10_000
        )
        val bitmap = BitmapFactory.decodeFile(outFile.absolutePath)
        assertTrue("screenshot undecodable", bitmap != null)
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

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun sleepArabicDark() = capture("sleep-ar-dark", "ar", true) {
        SleepContent(sleepSampleState(arabic = true))
    }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun sleepEnglishLight() = capture("sleep-en-light", "en", false) {
        SleepContent(sleepSampleState(arabic = false))
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun sleepArabicDarkFontScale13() =
        capture("sleep-ar-dark-13", "ar", true, fontScale = 1.3f) {
            SleepContent(sleepSampleState(arabic = true))
        }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun sleepEmptyArabicDark() = capture("sleep-empty-ar-dark", "ar", true) {
        SleepContent(
            sleepSampleState(
                arabic = true,
                withData = false,
                hcState = SleepHcState.NOT_CONNECTED
            )
        )
    }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun sleepEmptyEnglishLight() =
        capture("sleep-empty-en-light", "en", false) {
            SleepContent(
                sleepSampleState(
                    arabic = false,
                    withData = false,
                    hcState = SleepHcState.NOT_CONNECTED
                )
            )
        }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun sleepHcNotConnectedArabicDark() =
        capture("sleep-hc-ar-dark", "ar", true) {
            SleepContent(
                sleepSampleState(
                    arabic = true,
                    hcState = SleepHcState.NOT_CONNECTED
                )
            )
        }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun sleepHcNotConnectedEnglishLight() =
        capture("sleep-hc-en-light", "en", false) {
            SleepContent(
                sleepSampleState(
                    arabic = false,
                    hcState = SleepHcState.NOT_CONNECTED
                )
            )
        }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun logSleepSheetArabicDark() =
        capture("sleep-log-ar-dark", "ar", true) {
            SleepContent(
                sleepSampleState(arabic = true, showLogSheet = true)
            )
        }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun logSleepSheetEnglishLight() =
        capture("sleep-log-en-light", "en", false) {
            SleepContent(
                sleepSampleState(arabic = false, showLogSheet = true)
            )
        }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun weightArabicDark() = capture("weight-ar-dark", "ar", true) {
        WeightContent(weightSampleState(arabic = true))
    }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun weightEnglishLight() = capture("weight-en-light", "en", false) {
        WeightContent(weightSampleState(arabic = false))
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun weightNoHeightArabicDark() =
        capture("weight-noheight-ar-dark", "ar", true) {
            WeightContent(
                weightSampleState(arabic = true, withHeight = false)
            )
        }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun weightNoHeightEnglishLight() =
        capture("weight-noheight-en-light", "en", false) {
            WeightContent(
                weightSampleState(arabic = false, withHeight = false)
            )
        }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun waterArabicDark() = capture("water-ar-dark", "ar", true) {
        WaterContent(waterSampleState(arabic = true))
    }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun waterEnglishLight() = capture("water-en-light", "en", false) {
        WaterContent(waterSampleState(arabic = false))
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun waterArabicDarkFontScale13() =
        capture("water-ar-dark-13", "ar", true, fontScale = 1.3f) {
            WaterContent(waterSampleState(arabic = true))
        }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun activeArabicDark() = capture("active-ar-dark", "ar", true) {
        ActiveContent(activeSampleState(arabic = true))
    }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun activeEnglishLight() = capture("active-en-light", "en", false) {
        ActiveContent(activeSampleState(arabic = false))
    }
}
