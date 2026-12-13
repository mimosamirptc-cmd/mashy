package com.mashy.walkers.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Scaffold
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.mashy.walkers.ui.navigation.MashyBottomBar
import com.mashy.walkers.ui.navigation.Routes
import com.mashy.walkers.ui.theme.MashyTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Blank-screen regression (a3f7a93): the centre Walk button once
 * used fillMaxHeight, so the bottom bar took the whole 914dp
 * (M51) height and Today/Me content vanished. At 411x914 the
 * bar must stay a bar (< 140dp) and Scaffold content must keep
 * most of the screen (> 600dp).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// Plain Application, not MashyApp (Firebase under Robolectric).
@Config(sdk = [34], application = android.app.Application::class)
class BottomBarLayoutTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "ar-w411dp-h914dp")
    fun bottomBarStaysBarSizedAtM51Size() {
        composeRule.setContent {
            MashyTheme(darkTheme = true) {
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
                        )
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
        val barHeightDp = bar.height / density
        val contentHeightDp = content.height / density
        assertTrue(
            "bottom bar ${barHeightDp}dp must stay < 140dp",
            barHeightDp < 140f
        )
        assertTrue(
            "content ${contentHeightDp}dp must stay > 600dp",
            contentHeightDp > 600f
        )
        assertTrue(
            "content bottom ${content.bottom} overlaps bar top ${bar.top}",
            content.bottom <= bar.top + 1f
        )
    }
}
