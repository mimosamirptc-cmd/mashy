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
import com.mashy.walkers.data.FoodMeal
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.screens.AddFoodSheetContent
import com.mashy.walkers.ui.screens.FoodContent
import com.mashy.walkers.ui.screens.FoodSampleVariant
import com.mashy.walkers.ui.screens.ManualEntrySheetContent
import com.mashy.walkers.ui.screens.OnboardingContent
import com.mashy.walkers.ui.screens.TodayContent
import com.mashy.walkers.ui.screens.caloriesSampleState
import com.mashy.walkers.ui.screens.foodSampleCatalog
import com.mashy.walkers.ui.screens.foodSampleState
import com.mashy.walkers.ui.screens.onboardingSampleState
import com.mashy.walkers.ui.screens.todaySampleState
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
 * P3 screenshots (Roborazzi, JVM): «أكلي» with entries / empty /
 * missing-age-sex card, add-food sheet (search + unit),
 * manual entry, Today calories tile (numbers + missing card),
 * onboarding step 2 with the new birth-year/sex fields.
 * AR dark + EN light each; h2400dp scrolling, h914dp
 * onboarding; AR dark fontScale 1.3 for أكلي + add-food.
 * Surface background like the R6 harness; sample data labelled
 * مثال/Example; real composables only.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class P3ScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun capture(
        name: String,
        language: String,
        dark: Boolean,
        heightDp: Int = 2400,
        fontScale: Float = 1f,
        content: @Composable () -> Unit
    ) {
        // Claude: resources must resolve in the screenshot language
        // and the window must match the capture size (R4a.3 rule).
        org.robolectric.RuntimeEnvironment.setQualifiers(
            "+$language-w411dp-h${heightDp}dp"
        )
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
        val outFile = File(outDir, "p3-$name.png")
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

    @Composable
    private fun SheetPadding(content: @Composable () -> Unit) {
        Box(
            modifier = Modifier.padding(
                horizontal = MashySpacing.screenMargin,
                vertical = MashySpacing.l
            )
        ) {
            DesignCard { content() }
        }
    }

    private fun food(
        name: String,
        arabic: Boolean,
        variant: FoodSampleVariant,
        fontScale: Float = 1f
    ) = capture(
        name, if (arabic) "ar" else "en", arabic,
        fontScale = fontScale
    ) {
        FoodContent(state = foodSampleState(arabic, variant))
    }

    private fun addFood(
        name: String,
        arabic: Boolean,
        fontScale: Float = 1f
    ) = capture(
        name, if (arabic) "ar" else "en", arabic,
        fontScale = fontScale
    ) {
        val catalog = foodSampleCatalog()
        SheetPadding {
            AddFoodSheetContent(
                arabic = arabic,
                catalog = catalog,
                catalogError = false,
                initialMeal = FoodMeal.BREAKFAST.name,
                busy = false,
                isSample = true,
                initialQuery = if (arabic) "فول" else "ful",
                initialSelected = catalog.first(),
                onAdd = { _, _, _, _ -> },
                onManualClick = {}
            )
        }
    }

    private fun manual(name: String, arabic: Boolean) = capture(
        name, if (arabic) "ar" else "en", arabic
    ) {
        SheetPadding {
            ManualEntrySheetContent(
                arabic = arabic,
                initialMeal = FoodMeal.LUNCH.name,
                busy = false,
                isSample = true,
                initialName = if (arabic) "كشري" else "Koshari",
                initialKcalText = if (arabic) "٤٥٠" else "450",
                onAddManual = { _, _, _ -> },
                onBackToList = {}
            )
        }
    }

    private fun todayCalories(
        name: String,
        arabic: Boolean,
        missingAgeSex: Boolean
    ) = capture(name, if (arabic) "ar" else "en", arabic) {
        TodayContent(
            state = todaySampleState(arabic = arabic).copy(
                calories = caloriesSampleState(missingAgeSex)
            )
        )
    }

    private fun onboardingStep2(name: String, arabic: Boolean) =
        capture(
            name, if (arabic) "ar" else "en", arabic,
            heightDp = 914
        ) {
            OnboardingContent(
                state = onboardingSampleState(arabic, 1)
            )
        }

    @Test
    fun foodEntriesArDark() =
        food("food-entries-ar-dark", true, FoodSampleVariant.ENTRIES)

    @Test
    fun foodEntriesEnLight() =
        food("food-entries-en-light", false, FoodSampleVariant.ENTRIES)

    @Test
    fun foodEmptyArDark() =
        food("food-empty-ar-dark", true, FoodSampleVariant.EMPTY)

    @Test
    fun foodEmptyEnLight() =
        food("food-empty-en-light", false, FoodSampleVariant.EMPTY)

    @Test
    fun foodMissingAgeSexArDark() = food(
        "food-missing-age-sex-ar-dark", true,
        FoodSampleVariant.MISSING_AGE_SEX
    )

    @Test
    fun foodMissingAgeSexEnLight() = food(
        "food-missing-age-sex-en-light", false,
        FoodSampleVariant.MISSING_AGE_SEX
    )

    @Test
    fun addFoodArDark() = addFood("add-food-ar-dark", true)

    @Test
    fun addFoodEnLight() = addFood("add-food-en-light", false)

    @Test
    fun manualEntryArDark() = manual("manual-entry-ar-dark", true)

    @Test
    fun manualEntryEnLight() = manual("manual-entry-en-light", false)

    @Test
    fun todayCaloriesNumbersArDark() =
        todayCalories("today-calories-ar-dark", true, false)

    @Test
    fun todayCaloriesNumbersEnLight() =
        todayCalories("today-calories-en-light", false, false)

    @Test
    fun todayCaloriesMissingArDark() =
        todayCalories("today-calories-missing-ar-dark", true, true)

    @Test
    fun todayCaloriesMissingEnLight() =
        todayCalories("today-calories-missing-en-light", false, true)

    @Test
    fun onboardingStep2ArDark() =
        onboardingStep2("onboarding-step2-ar-dark", true)

    @Test
    fun onboardingStep2EnLight() =
        onboardingStep2("onboarding-step2-en-light", false)

    @Test
    fun foodEntriesArDarkFontScale13() = food(
        "food-entries-ar-dark-fs13", true,
        FoodSampleVariant.ENTRIES, fontScale = 1.3f
    )

    @Test
    fun addFoodArDarkFontScale13() =
        addFood("add-food-ar-dark-fs13", true, fontScale = 1.3f)
}
