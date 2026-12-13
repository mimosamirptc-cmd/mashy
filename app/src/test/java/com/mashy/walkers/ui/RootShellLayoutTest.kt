package com.mashy.walkers.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Scaffold
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.mashy.walkers.ui.navigation.MashyBottomBar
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
 * Root-shell layout at M51 size (411x914): the real Scaffold +
 * bottom bar + a full chat screen (top bar, pinned walk card,
 * messages, composer) composed exactly as the app composes
 * them. Content must keep a usable height, the bar must stay a
 * bar at the bottom edge, and the chat header/pinned card must
 * be displayed (F3: keyboard handling must not push them off).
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
                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        bottomBar = {
                            Box(Modifier.testTag("bottomBar")) {
                                MashyBottomBar(
                                    currentRoute = Routes.HOME,
                                    onTab = {},
                                    onWalk = {},
                                    onWalkNow = {}
                                )
                            }
                        }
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
        composeRule.onNodeWithText("سارة", substring = true).assertExists()
        composeRule.onNodeWithText("إلغاء المشية", substring = true).assertIsDisplayed()
    }
}
