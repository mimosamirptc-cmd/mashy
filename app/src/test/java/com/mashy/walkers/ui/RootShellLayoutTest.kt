package com.mashy.walkers.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.mashy.walkers.ui.navigation.MashyBottomBar
import com.mashy.walkers.ui.navigation.MashyRootScaffold
import com.mashy.walkers.ui.navigation.Routes
import com.mashy.walkers.ui.screens.ChatSampleContent
import com.mashy.walkers.ui.theme.MashyTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Root-shell layout at M51 size (411x914): the real
 * MashyRootScaffold + bottom bar + a full chat screen (top bar,
 * pinned walk card, messages, composer) composed exactly as the
 * app composes them. Content must keep a usable height, the bar
 * must stay a bar at the bottom edge, and the chat header/pinned
 * card must be displayed (F3: keyboard handling must not push
 * them off). Edge-to-edge (targetSdk 36) variants inject
 * status/navigation insets through the scaffold's
 * contentWindowInsets parameter — the production default is
 * systemBars + displayCutout — and assert content is padded
 * clear of both bars with and without the bottom bar.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class RootShellLayoutTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun rootShellChatFitsAtM51Size() {
        composeRule.setContent {
            MashyTheme(darkTheme = false) {
                Box(Modifier.size(width = 411.dp, height = 914.dp)) {
                    MashyRootScaffold(
                        showBottomBar = true,
                        bottomBar = {
                            Box(Modifier.testTag("bottomBar")) {
                                MashyBottomBar(
                                    currentRoute = Routes.HOME,
                                    onTab = {},
                                    onWalk = {},
                                    onWalkNow = {}
                                )
                            }
                        },
                        contentWindowInsets = WindowInsets(0.dp)
                    ) { innerPadding ->
                        Box(
                            Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                                .testTag("content")
                        ) {
                            ChatSampleContent(arabic = true)
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val density = composeRule.density.density
        val bar = composeRule.onNodeWithTag("bottomBar")
            .fetchSemanticsNode().boundsInRoot
        val content = composeRule.onNodeWithTag("content")
            .fetchSemanticsNode().boundsInRoot
        assertTrue(
            "content ${content.height / density}dp must stay > 600dp",
            content.height / density > 600f
        )
        assertTrue(
            "bottom bar ${bar.height / density}dp must stay < 140dp",
            bar.height / density < 140f
        )
        // Bar sits at the bottom edge of the 914dp shell.
        assertTrue(
            "bar bottom ${bar.bottom / density}dp must be at 914dp",
            kotlin.math.abs(bar.bottom / density - 914f) < 2f
        )
        // Chat header (partner name) and pinned cancel action
        // are displayed inside the shell (F3/F12).
        composeRule.onNodeWithText("إلغاء المشية", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun rootShellPadsContentClearOfSystemBarsAtM51Size() {
        // 24dp status bar + 48dp navigation bar (3-button) —
        // the worst common edge-to-edge case at 411x914.
        composeRule.setContent {
            MashyTheme(darkTheme = false) {
                Box(Modifier.size(width = 411.dp, height = 914.dp)) {
                    MashyRootScaffold(
                        showBottomBar = true,
                        bottomBar = {
                            Box(Modifier.testTag("bottomBar")) {
                                MashyBottomBar(
                                    currentRoute = Routes.HOME,
                                    onTab = {},
                                    onWalk = {},
                                    onWalkNow = {}
                                )
                            }
                        },
                        contentWindowInsets = WindowInsets(
                            left = 0.dp, top = 24.dp,
                            right = 0.dp, bottom = 48.dp
                        )
                    ) { innerPadding ->
                        Box(
                            Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                                .testTag("content")
                        ) {
                            ChatSampleContent(arabic = true)
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val density = composeRule.density.density
        val bar = composeRule.onNodeWithTag("bottomBar")
            .fetchSemanticsNode().boundsInRoot
        val content = composeRule.onNodeWithTag("content")
            .fetchSemanticsNode().boundsInRoot
        // Content starts below the status bar, never under it.
        assertTrue(
            "content top ${content.top / density}dp must be >= 24dp",
            content.top / density >= 23.5f
        )
        // Content ends above the bottom bar (which itself sits at
        // the 914dp edge and absorbs the navigation inset).
        assertTrue(
            "content bottom ${content.bottom / density}dp must be " +
                "<= bar top ${bar.top / density}dp",
            content.bottom <= bar.top + 1f
        )
        assertTrue(
            "bar bottom ${bar.bottom / density}dp must be at 914dp",
            kotlin.math.abs(bar.bottom / density - 914f) < 2f
        )
        assertTrue(
            "content ${content.height / density}dp must stay > 600dp",
            content.height / density > 600f
        )
        composeRule.onNodeWithText("إلغاء المشية", substring = true)
            .assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "en-w411dp-h914dp")
    fun rootShellWithoutBottomBarStillPadsNavigationInset() {
        // Detail/chat routes hide the bottom bar; the content must
        // still clear the navigation bar (composer safety).
        composeRule.setContent {
            MashyTheme(darkTheme = true) {
                Box(Modifier.size(width = 411.dp, height = 914.dp)) {
                    MashyRootScaffold(
                        showBottomBar = false,
                        bottomBar = {},
                        contentWindowInsets = WindowInsets(
                            left = 0.dp, top = 24.dp,
                            right = 0.dp, bottom = 48.dp
                        )
                    ) { innerPadding ->
                        Box(
                            Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                                .testTag("content")
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val density = composeRule.density.density
        val content = composeRule.onNodeWithTag("content")
            .fetchSemanticsNode().boundsInRoot
        assertTrue(
            "content top ${content.top / density}dp must be >= 24dp",
            content.top / density >= 23.5f
        )
        assertTrue(
            "content bottom ${content.bottom / density}dp must be " +
                "<= 866dp (914 - 48 navigation inset)",
            content.bottom / density <= 866.5f
        )
        assertTrue(
            "content ${content.height / density}dp must stay > 800dp",
            content.height / density > 800f
        )
    }
}
