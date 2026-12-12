package com.mashy.walkers.ui

import android.content.res.Configuration
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.screens.HealthHubContent
import com.mashy.walkers.ui.screens.HistoryContent
import com.mashy.walkers.ui.screens.PeriodKind
import com.mashy.walkers.ui.screens.ReportContent
import com.mashy.walkers.ui.screens.StepsContent
import com.mashy.walkers.ui.screens.WalkDetailContent
import com.mashy.walkers.ui.screens.healthHubSampleState
import com.mashy.walkers.ui.screens.historyEmptySampleState
import com.mashy.walkers.ui.screens.historySampleState
import com.mashy.walkers.ui.screens.reportSampleState
import com.mashy.walkers.ui.screens.stepsEmptySampleState
import com.mashy.walkers.ui.screens.stepsSampleState
import com.mashy.walkers.ui.screens.walkDetailSampleState
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashyRadius
import com.mashy.walkers.ui.theme.MashySpacing
import com.mashy.walkers.ui.theme.MashyTheme
import androidx.compose.foundation.shape.RoundedCornerShape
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
 * R4a screenshot tests (Roborazzi, JVM, R1/R2 pattern;
 * R4a.3: ar/en qualifiers so resources resolve in-language):
 * Health hub, Steps week/month/year, Reports month,
 * History, Walk detail — AR dark + EN light, AR dark
 * fontScale 1.3 for hub + history, empty History + Steps.
 * Sample states are labelled مثال/Example. Walk detail map
 * slot renders a labelled placeholder (tile map needs
 * network; route polyline thumbnail is in History rows).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class HealthScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun capture(
        name: String,
        language: String,
        dark: Boolean,
        fontScale: Float = 1f,
        heightDp: Int = 2400,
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
        val outFile = File(outDir, "r4a-$name.png")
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
    fun healthHubArabicDark() = capture("hub-ar-dark", "ar", true) {
        HealthHubContent(healthHubSampleState(arabic = true))
    }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun healthHubEnglishLight() = capture("hub-en-light", "en", false) {
        HealthHubContent(healthHubSampleState(arabic = false))
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun healthHubArabicDarkFontScale13() =
        capture("hub-ar-dark-13", "ar", true, fontScale = 1.3f) {
            HealthHubContent(healthHubSampleState(arabic = true))
        }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun stepsWeekArabicDark() = capture("steps-week-ar-dark", "ar", true) {
        StepsContent(stepsSampleState(arabic = true, kind = PeriodKind.WEEK))
    }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun stepsWeekEnglishLight() = capture("steps-week-en-light", "en", false) {
        StepsContent(stepsSampleState(arabic = false, kind = PeriodKind.WEEK))
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun stepsMonthArabicDark() = capture("steps-month-ar-dark", "ar", true) {
        StepsContent(stepsSampleState(arabic = true, kind = PeriodKind.MONTH))
    }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun stepsMonthEnglishLight() = capture("steps-month-en-light", "en", false) {
        StepsContent(stepsSampleState(arabic = false, kind = PeriodKind.MONTH))
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun stepsYearArabicDark() = capture("steps-year-ar-dark", "ar", true) {
        StepsContent(stepsSampleState(arabic = true, kind = PeriodKind.YEAR))
    }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun stepsYearEnglishLight() = capture("steps-year-en-light", "en", false) {
        StepsContent(stepsSampleState(arabic = false, kind = PeriodKind.YEAR))
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun stepsEmptyArabicDark() = capture("steps-empty-ar-dark", "ar", true) {
        StepsContent(stepsEmptySampleState(arabic = true))
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun reportMonthArabicDark() = capture("report-month-ar-dark", "ar", true) {
        ReportContent(reportSampleState(arabic = true))
    }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun reportMonthEnglishLight() = capture("report-month-en-light", "en", false) {
        ReportContent(reportSampleState(arabic = false))
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun historyArabicDark() = capture("history-ar-dark", "ar", true) {
        HistoryContent(historySampleState(arabic = true))
    }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun historyEnglishLight() = capture("history-en-light", "en", false) {
        HistoryContent(historySampleState(arabic = false))
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun historyArabicDarkFontScale13() =
        capture("history-ar-dark-13", "ar", true, fontScale = 1.3f) {
            HistoryContent(historySampleState(arabic = true))
        }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun historyEmptyArabicDark() = capture("history-empty-ar-dark", "ar", true) {
        HistoryContent(historyEmptySampleState(arabic = true))
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun walkDetailArabicDark() = capture("detail-ar-dark", "ar", true) {
        WalkDetailContent(
            state = walkDetailSampleState(arabic = true),
            mapContent = { SampleMapPlaceholder(arabic = true) }
        )
    }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun walkDetailEnglishLight() = capture("detail-en-light", "en", false) {
        WalkDetailContent(
            state = walkDetailSampleState(arabic = false),
            mapContent = { SampleMapPlaceholder(arabic = false) }
        )
    }


    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun healthHubArabicLight() = capture("hub-ar-light", "ar", false) {
        HealthHubContent(healthHubSampleState(arabic = true))
    }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun healthHubEnglishDark() = capture("hub-en-dark", "en", true) {
        HealthHubContent(healthHubSampleState(arabic = false))
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun stepsWeekArabicLight() = capture("steps-week-ar-light", "ar", false) {
        StepsContent(stepsSampleState(arabic = true, kind = PeriodKind.WEEK))
    }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun stepsWeekEnglishDark() = capture("steps-week-en-dark", "en", true) {
        StepsContent(stepsSampleState(arabic = false, kind = PeriodKind.WEEK))
    }

    @Composable
    private fun SampleMapPlaceholder(arabic: Boolean) {
        val colors = LocalMashyColors.current
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(320.dp)
                .clip(RoundedCornerShape(MashyRadius.card))
                .background(colors.surfaceContainer)
                .padding(MashySpacing.l)
        ) {
            FitText(
                text = if (arabic) {
                    "خريطة المسار (مثال) · © OpenStreetMap contributors"
                } else {
                    "Route map (example) · © OpenStreetMap contributors"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
        }
    }
}
