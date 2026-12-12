package com.mashy.walkers.ui

import android.content.res.Configuration
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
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
import com.mashy.walkers.ui.screens.LiveGpsState
import com.mashy.walkers.ui.screens.LiveWalkContent
import com.mashy.walkers.ui.screens.WalkNowContent
import com.mashy.walkers.ui.screens.WalkNowPhase
import com.mashy.walkers.ui.screens.liveWalkSampleState
import com.mashy.walkers.ui.screens.walkNowSampleState
import com.mashy.walkers.ui.theme.LocalMashyColors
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
 * R3a screenshot tests (Roborazzi, JVM): Live walk
 * (running, paused, GPS off, auto-paused) and Walk Now
 * (searching, accepted, expired, location unavailable,
 * offline) — AR dark + EN light, AR dark fontScale 1.3 for
 * Live running and Walk Now accepted. Correct ar/en
 * qualifiers, real phone height h914dp (R3a.1). Sample states labelled
 * مثال/Example; the map slot is a labelled placeholder (no
 * tile network in tests, no fake route or walkers). The
 * R4b screens touched in Part A re-shoot via
 * HealthDetailScreenshotTest with the new copy/samples.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class WalkScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Composable
    private fun MapPlaceholder() {
        val colors = LocalMashyColors.current
        Box(
            Modifier
                .fillMaxSize()
                .background(colors.surfaceContainer),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.live_map_placeholder) +
                    " · " +
                    stringResource(R.string.design_catalog_example),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(16.dp)
            )
        }
    }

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
                    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.size(width = 411.dp, height = 914.dp)) {
                        content()
                    }
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(1_000)
        val outDir = File("build/outputs/roborazzi").apply { mkdirs() }
        val outFile = File(outDir, "r3a-$name.png")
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

    private fun live(
        name: String,
        arabic: Boolean,
        fontScale: Float = 1f,
        paused: Boolean = false,
        autoPaused: Boolean = false,
        gpsState: LiveGpsState = LiveGpsState.OK
    ) = capture(
        name, if (arabic) "ar" else "en", arabic, fontScale
    ) {
        LiveWalkContent(
            state = liveWalkSampleState(
                arabic = arabic,
                paused = paused,
                autoPaused = autoPaused,
                gpsState = gpsState
            ),
            mapContent = { MapPlaceholder() }
        )
    }

    private fun walkNow(
        name: String,
        arabic: Boolean,
        phase: WalkNowPhase,
        fontScale: Float = 1f
    ) = capture(
        name, if (arabic) "ar" else "en", arabic, fontScale
    ) {
        WalkNowContent(
            state = walkNowSampleState(arabic, phase),
            mapContent = { MapPlaceholder() }
        )
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun liveRunningArabicDark() = live("live-running-ar-dark", true)

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun liveRunningEnglishLight() = live("live-running-en-light", false)

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun liveRunningArabicDarkFontScale13() =
        live("live-running-ar-dark-13", true, fontScale = 1.3f)

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun livePausedArabicDark() =
        live("live-paused-ar-dark", true, paused = true)

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun livePausedEnglishLight() =
        live("live-paused-en-light", false, paused = true)

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun liveGpsOffArabicDark() =
        live("live-gpsoff-ar-dark", true, gpsState = LiveGpsState.OFF)

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun liveGpsOffEnglishLight() =
        live("live-gpsoff-en-light", false, gpsState = LiveGpsState.OFF)

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun liveAutoPausedArabicDark() = live(
        "live-autopaused-ar-dark", true,
        paused = true, autoPaused = true
    )

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun liveAutoPausedEnglishLight() = live(
        "live-autopaused-en-light", false,
        paused = true, autoPaused = true
    )

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun walkNowSearchingArabicDark() =
        walkNow("walknow-searching-ar-dark", true, WalkNowPhase.SEARCHING)

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun walkNowSearchingEnglishLight() = walkNow(
        "walknow-searching-en-light", false, WalkNowPhase.SEARCHING
    )

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun walkNowAcceptedArabicDark() =
        walkNow("walknow-accepted-ar-dark", true, WalkNowPhase.ACCEPTED)

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun walkNowAcceptedEnglishLight() = walkNow(
        "walknow-accepted-en-light", false, WalkNowPhase.ACCEPTED
    )

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun walkNowAcceptedArabicDarkFontScale13() = walkNow(
        "walknow-accepted-ar-dark-13", true,
        WalkNowPhase.ACCEPTED, fontScale = 1.3f
    )

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun walkNowExpiredArabicDark() =
        walkNow("walknow-expired-ar-dark", true, WalkNowPhase.EXPIRED)

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun walkNowExpiredEnglishLight() =
        walkNow("walknow-expired-en-light", false, WalkNowPhase.EXPIRED)

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun walkNowLocationArabicDark() = walkNow(
        "walknow-location-ar-dark", true,
        WalkNowPhase.LOCATION_UNAVAILABLE
    )

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun walkNowLocationEnglishLight() = walkNow(
        "walknow-location-en-light", false,
        WalkNowPhase.LOCATION_UNAVAILABLE
    )

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun walkNowOfflineArabicDark() =
        walkNow("walknow-offline-ar-dark", true, WalkNowPhase.OFFLINE)

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun walkNowOfflineEnglishLight() =
        walkNow("walknow-offline-en-light", false, WalkNowPhase.OFFLINE)
}
