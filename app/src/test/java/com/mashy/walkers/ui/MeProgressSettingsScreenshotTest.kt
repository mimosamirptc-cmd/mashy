package com.mashy.walkers.ui

import android.content.res.Configuration
import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.mashy.walkers.R
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.design.LabelChip
import com.mashy.walkers.data.Levels
import com.mashy.walkers.ui.screens.BadgesContent
import com.mashy.walkers.ui.screens.BadgesPreviewSectionContent
import com.mashy.walkers.ui.screens.LevelsContent
import com.mashy.walkers.ui.screens.MeContent
import com.mashy.walkers.ui.screens.MonthlyGoalSheetContent
import com.mashy.walkers.ui.screens.ProgressContent
import com.mashy.walkers.ui.screens.SettingsContent
import com.mashy.walkers.ui.screens.SAMPLE_LIFETIME_KM
import com.mashy.walkers.ui.screens.SAMPLE_STREAK_LONGEST
import com.mashy.walkers.ui.screens.SAMPLE_TOTAL_WALKS
import com.mashy.walkers.ui.screens.badgesSampleState
import com.mashy.walkers.ui.screens.levelsSampleState
import com.mashy.walkers.ui.screens.meSampleState
import com.mashy.walkers.ui.screens.progressSampleState
import com.mashy.walkers.ui.screens.settingsSampleState
import com.mashy.walkers.ui.theme.MashySpacing
import com.mashy.walkers.ui.theme.MashyTheme
import org.junit.Assert.assertEquals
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
 * R5/R5.1 screenshot tests (Roborazzi, JVM): Me, Progress
 * (incl. the badges preview), Levels (top + current-level
 * area), Badges screen, Settings list and the
 * monthly-goal sheet — AR dark + EN light each, plus AR light
 * + EN dark for Me and Progress, and AR dark fontScale 1.3
 * for Me, Progress and Settings. Surface background, ar/en
 * qualifiers w411dp-h2400dp, plain Application, Record mode,
 * non-blank asserts. Sample states labelled مثال/Example;
 * real composables only. The BZ2.1 accepted card is re-shot
 * by BuddyScreenshotTest (bz2-accepted-*).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class MeProgressSettingsScreenshotTest {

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
                    Surface(
                        color = MaterialTheme.colorScheme.background,
                        modifier = Modifier.size(
                            width = 411.dp, height = 2400.dp
                        )
                    ) {
                        content()
                    }
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(1_000)
        val outDir = File("build/outputs/roborazzi").apply { mkdirs() }
        val outFile = File(outDir, "r5-$name.png")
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

    // ---- Me ----
    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun meArabicDark() = capture("me-ar-dark", "ar", true) {
        MeContent(meSampleState(arabic = true))
    }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun meEnglishLight() = capture("me-en-light", "en", false) {
        MeContent(meSampleState(arabic = false))
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun meArabicLight() = capture("me-ar-light", "ar", false) {
        MeContent(meSampleState(arabic = true))
    }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun meEnglishDark() = capture("me-en-dark", "en", true) {
        MeContent(meSampleState(arabic = false))
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun meArabicDarkFontScale13() =
        capture("me-ar-dark-13", "ar", true, fontScale = 1.3f) {
            MeContent(meSampleState(arabic = true))
        }

    // ---- Progress ----
    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun progressArabicDark() = capture("progress-ar-dark", "ar", true) {
        ProgressContent(progressSampleState(arabic = true))
    }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun progressEnglishLight() =
        capture("progress-en-light", "en", false) {
            ProgressContent(progressSampleState(arabic = false))
        }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun progressArabicLight() =
        capture("progress-ar-light", "ar", false) {
            ProgressContent(progressSampleState(arabic = true))
        }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun progressEnglishDark() =
        capture("progress-en-dark", "en", true) {
            ProgressContent(progressSampleState(arabic = false))
        }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun progressArabicDarkFontScale13() =
        capture("progress-ar-dark-13", "ar", true, fontScale = 1.3f) {
            ProgressContent(progressSampleState(arabic = true))
        }

    // ---- Levels: top + current-level area ----
    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun levelsTopArabicDark() = capture("levels-ar-dark", "ar", true) {
        LevelsContent(levelsSampleState(arabic = true))
    }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun levelsTopEnglishLight() =
        capture("levels-en-light", "en", false) {
            LevelsContent(levelsSampleState(arabic = false))
        }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun levelsCurrentArabicDark() =
        capture("levels-current-ar-dark", "ar", true) {
            LevelsContent(
                levelsSampleState(arabic = true, currentArea = true)
            )
        }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun levelsCurrentEnglishLight() =
        capture("levels-current-en-light", "en", false) {
            LevelsContent(
                levelsSampleState(arabic = false, currentArea = true)
            )
        }

    // ---- Badges preview (Progress section, R5.1) ----
    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun badgesPreviewArabicDark() =
        capture("badges-preview-ar-dark", "ar", true) {
            BadgesPreviewSample(arabic = true)
        }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun badgesPreviewEnglishLight() =
        capture("badges-preview-en-light", "en", false) {
            BadgesPreviewSample(arabic = false)
        }

    @Composable
    private fun BadgesPreviewSample(arabic: Boolean) {
        Column(
            Modifier.padding(
                horizontal = MashySpacing.screenMargin,
                vertical = MashySpacing.l
            )
        ) {
            LabelChip(stringResource(R.string.design_catalog_example))
            Spacer(Modifier.height(MashySpacing.m))
            BadgesPreviewSectionContent(
                arabic = arabic,
                earnedBadgeIds = progressSampleState(arabic)
                    .earnedBadgeIds
            )
        }
    }

    // ---- Badges screen (R5.1 sections) ----
    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun badgesArabicDark() = capture("badges-ar-dark", "ar", true) {
        BadgesContent(badgesSampleState(arabic = true))
    }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun badgesEnglishLight() = capture("badges-en-light", "en", false) {
        BadgesContent(badgesSampleState(arabic = false))
    }

    /**
     * R5.1: every sample XP is computed via Levels.xpFor from
     * the sample km / walks / best streak, so Me, Progress and
     * Levels samples agree with the XP explanation.
     */
    @Test
    fun sampleXpAgreesWithXpExplanation() {
        val expectedXp = Levels.xpFor(
            SAMPLE_LIFETIME_KM,
            SAMPLE_TOTAL_WALKS,
            SAMPLE_STREAK_LONGEST
        )
        // 8.2 km, 1 walk, best streak 12 -> 820 + 50 + 300.
        assertEquals(1_170L, expectedXp)
        val me = meSampleState(arabic = true)
        val progress = progressSampleState(arabic = true)
        val levels = levelsSampleState(arabic = true)
        assertEquals(expectedXp, me.xp)
        assertEquals(expectedXp, progress.xp)
        assertEquals(expectedXp, levels.xp)
        val expectedLevel = Levels.levelForXp(expectedXp).index
        assertEquals(expectedLevel, me.levelIndex)
        assertEquals(expectedLevel, progress.levelIndex)
        assertEquals(expectedLevel, levels.currentLevelIndex)
        val expectedToNext =
            Levels.nextLevelForXp(expectedXp).thresholdXp - expectedXp
        assertEquals(expectedToNext, me.xpToNext)
        assertEquals(expectedToNext, progress.xpToNext)
        // Current-area Levels sample: 300 km, 20 walks, streak 20.
        val currentArea = levelsSampleState(
            arabic = true, currentArea = true
        )
        assertEquals(Levels.xpFor(300.0, 20, 20), currentArea.xp)
        assertEquals(
            Levels.levelForXp(currentArea.xp).index,
            currentArea.currentLevelIndex
        )
    }

    // ---- Settings list ----
    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun settingsArabicDark() = capture("settings-ar-dark", "ar", true) {
        SettingsContent(settingsSampleState(arabic = true))
    }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun settingsEnglishLight() =
        capture("settings-en-light", "en", false) {
            SettingsContent(settingsSampleState(arabic = false))
        }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun settingsArabicDarkFontScale13() =
        capture("settings-ar-dark-13", "ar", true, fontScale = 1.3f) {
            SettingsContent(settingsSampleState(arabic = true))
        }

    // ---- Monthly-goal sheet ----
    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun monthlyGoalSheetArabicDark() =
        capture("monthly-goal-ar-dark", "ar", true) {
            MonthlyGoalSample(arabic = true)
        }

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun monthlyGoalSheetEnglishLight() =
        capture("monthly-goal-en-light", "en", false) {
            MonthlyGoalSample(arabic = false)
        }

    @Composable
    private fun MonthlyGoalSample(arabic: Boolean) {
        Column(
            Modifier.padding(
                horizontal = MashySpacing.screenMargin,
                vertical = MashySpacing.l
            )
        ) {
            LabelChip(stringResource(R.string.design_catalog_example))
            Spacer(Modifier.height(MashySpacing.m))
            DesignCard {
                MonthlyGoalSheetContent(
                    arabic = arabic,
                    currentDays = 20
                )
            }
        }
    }
}
