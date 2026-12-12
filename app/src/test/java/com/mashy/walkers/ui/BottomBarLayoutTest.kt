package com.mashy.walkers.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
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

/**
 * Claude (M51 blank-screen bug): the real app puts MashyBottomBar in
 * a full-screen Scaffold, where the bar gets LOOSE constraints up to
 * the whole window height. Any child with fillMaxHeight() inside the
 * NavigationBar row makes the bar as tall as the screen, so the
 * content area (innerPadding) collapses to zero: blank screen, tabs
 * in the middle. Screenshot tests rendered the bar in a fixed
 * 411x200 box, which hid it. This test measures it the real way.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h914dp")
class BottomBarLayoutTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun bottomBarStaysBarHeightAndContentGetsTheScreen() {
        rule.setContent {
            MashyTheme {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    bottomBar = {
                        Box(Modifier.testTag("bar")) {
                            MashyBottomBar(
                                currentRoute = Routes.HOME,
                                onTab = {}, onWalk = {}, onWalkNow = {}
                            )
                        }
                    }
                ) { inner ->
                    Box(Modifier.fillMaxSize().padding(inner).testTag("content")) {
                        Text("content")
                    }
                }
            }
        }
        val bar = rule.onNodeWithTag("bar").getUnclippedBoundsInRoot()
        val content = rule.onNodeWithTag("content").getUnclippedBoundsInRoot()
        val barH = bar.bottom - bar.top
        val contentH = content.bottom - content.top
        println("BOTTOMBAR height=$barH content height=$contentH")
        assertTrue("bottom bar is $barH tall (must be < 140dp)", barH < 140.dp)
        assertTrue("content is $contentH tall (must be > 600dp)", contentH > 600.dp)
    }
}
