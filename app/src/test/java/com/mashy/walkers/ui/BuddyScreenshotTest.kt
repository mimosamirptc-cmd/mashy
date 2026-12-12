package com.mashy.walkers.ui

import android.content.res.Configuration
import android.graphics.BitmapFactory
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
import com.mashy.walkers.ui.screens.BuddySampleContent
import com.mashy.walkers.ui.screens.BuddySampleKind
import com.mashy.walkers.ui.screens.ChatSampleContent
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
 * R3b screenshots (Roborazzi, JVM): Buddy الآن (requests,
 * empty, signed out, error), مجدول, المحادثات, Chat (normal,
 * pending + failed, block confirm) — AR dark + EN light,
 * AR dark fontScale 1.3 for Buddy الآن and Chat. Scrolling
 * screens at h2400dp with correct ar/en qualifiers; sample
 * data labelled مثال/Example, never real people.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class BuddyScreenshotTest {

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
        val outFile = File(outDir, "r3b-$name.png")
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

    private fun buddy(
        name: String,
        arabic: Boolean,
        kind: BuddySampleKind,
        fontScale: Float = 1f
    ) = capture(name, if (arabic) "ar" else "en", arabic, fontScale) {
        BuddySampleContent(kind = kind, arabic = arabic)
    }

    private fun chat(
        name: String,
        arabic: Boolean,
        fontScale: Float = 1f,
        pendingFailed: Boolean = false,
        blockConfirm: Boolean = false,
        blockedChat: Boolean = false
    ) = capture(name, if (arabic) "ar" else "en", arabic, fontScale) {
        ChatSampleContent(
            arabic = arabic,
            withPendingFailed = pendingFailed,
            blockConfirm = blockConfirm,
            blockedChat = blockedChat
        )
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun buddyNowRequestsArabicDark() =
        buddy("buddy-now-ar-dark", true, BuddySampleKind.NOW_REQUESTS)

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun buddyNowRequestsEnglishLight() =
        buddy("buddy-now-en-light", false, BuddySampleKind.NOW_REQUESTS)

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun buddyNowArabicDarkFontScale13() = buddy(
        "buddy-now-ar-dark-13", true,
        BuddySampleKind.NOW_REQUESTS, fontScale = 1.3f
    )

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun buddyNowEmptyArabicDark() =
        buddy("buddy-empty-ar-dark", true, BuddySampleKind.NOW_EMPTY)

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun buddyNowEmptyEnglishLight() =
        buddy("buddy-empty-en-light", false, BuddySampleKind.NOW_EMPTY)

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun buddySignedOutArabicDark() =
        buddy("buddy-signedout-ar-dark", true, BuddySampleKind.SIGNED_OUT)

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun buddySignedOutEnglishLight() =
        buddy("buddy-signedout-en-light", false, BuddySampleKind.SIGNED_OUT)

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun buddyErrorArabicDark() =
        buddy("buddy-error-ar-dark", true, BuddySampleKind.ERROR)

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun buddyErrorEnglishLight() =
        buddy("buddy-error-en-light", false, BuddySampleKind.ERROR)

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun buddyScheduledArabicDark() =
        buddy("buddy-scheduled-ar-dark", true, BuddySampleKind.SCHEDULED)

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun buddyScheduledEnglishLight() =
        buddy("buddy-scheduled-en-light", false, BuddySampleKind.SCHEDULED)

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun buddyChatsArabicDark() =
        buddy("buddy-chats-ar-dark", true, BuddySampleKind.CHATS)

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun buddyChatsEnglishLight() =
        buddy("buddy-chats-en-light", false, BuddySampleKind.CHATS)

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun chatArabicDark() = chat("chat-ar-dark", true)

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun chatEnglishLight() = chat("chat-en-light", false)

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun chatArabicDarkFontScale13() =
        chat("chat-ar-dark-13", true, fontScale = 1.3f)

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun chatPendingFailedArabicDark() =
        chat("chat-pending-ar-dark", true, pendingFailed = true)

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun chatPendingFailedEnglishLight() =
        chat("chat-pending-en-light", false, pendingFailed = true)

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun chatBlockConfirmArabicDark() =
        chat("chat-block-ar-dark", true, blockConfirm = true)

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun chatBlockConfirmEnglishLight() =
        chat("chat-block-en-light", false, blockConfirm = true)

    // BZ2: accepted card with district + distance, blocked
    // chat with no composer — AR dark + EN light.
    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun buddyAcceptedArabicDark() =
        buddy("bz2-accepted-ar-dark", true, BuddySampleKind.ACCEPTED)

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun buddyAcceptedEnglishLight() =
        buddy("bz2-accepted-en-light", false, BuddySampleKind.ACCEPTED)

    @Test
    @Config(qualifiers = "ar-w411dp-h2400dp")
    fun chatBlockedArabicDark() =
        chat("bz2-chat-blocked-ar-dark", true, blockedChat = true)

    @Test
    @Config(qualifiers = "en-w411dp-h2400dp")
    fun chatBlockedEnglishLight() =
        chat("bz2-chat-blocked-en-light", false, blockedChat = true)
}
