package com.mashy.walkers.ui

import android.content.res.Configuration
import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.mashy.walkers.ui.design.DesignCatalogScreen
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
 * R1 screenshot tests: design catalog in AR/EN x light/dark plus
 * AR dark at fontScale 1.3, on the JVM with Roborazzi + Robolectric
 * NATIVE graphics (no emulator).
 *
 * Record-mode tolerant by design: there are no committed goldens
 * yet, so each test captures the catalog, writes the PNG under
 * build/outputs/roborazzi/, and asserts the image is non-blank.
 * Uploading those PNGs as a CI artifact needs a workflow change,
 * which is outside the R1 boundary (Claude adds it on his workflow
 * branch, like ci/lintdebug); once goldens are committed from a
 * reviewed run, switch these to verify mode.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// Plain Application, not MashyApp: MashyApp.onCreate builds the
// Firebase-backed repositories, which throw under Robolectric
// (no default FirebaseApp). Same pattern as the migration test.
@Config(sdk = [34], application = android.app.Application::class)
class DesignCatalogScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun capture(
        name: String,
        language: String,
        dark: Boolean,
        fontScale: Float = 1f
    ) {
        val locale = Locale(language)
        val config = Configuration().apply {
            setLocale(locale)
            this.fontScale = fontScale
        }
        // Indeterminate spinners in the catalog never go idle.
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
                    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.size(width = 411.dp, height = 3600.dp)) {
                        DesignCatalogScreen()
                    }
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(1_000)
        val outDir = File("build/outputs/roborazzi").apply { mkdirs() }
        val outFile = File(outDir, "design-catalog-$name.png")
        outFile.delete() // no stale-file false pass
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
                x += 16
            }
            y += 16
        }
        assertTrue(
            "screenshot looks blank (${colors.size} sampled colours)",
            colors.size > 8
        )
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h3600dp")
    fun catalogArabicLight() = capture("ar-light", "ar", dark = false)

    @Test
    @Config(qualifiers = "ar-w411dp-h3600dp")
    fun catalogArabicDark() = capture("ar-dark", "ar", dark = true)

    @Test
    @Config(qualifiers = "en-w411dp-h3600dp")
    fun catalogEnglishLight() = capture("en-light", "en", dark = false)

    @Test
    @Config(qualifiers = "en-w411dp-h3600dp")
    fun catalogEnglishDark() = capture("en-dark", "en", dark = true)

    @Test
    @Config(qualifiers = "ar-w411dp-h3600dp")
    fun catalogArabicDarkFontScale13() =
        capture("ar-dark-font13", "ar", dark = true, fontScale = 1.3f)
}
