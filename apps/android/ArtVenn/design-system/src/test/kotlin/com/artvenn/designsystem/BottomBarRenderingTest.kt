package com.artvenn.designsystem

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BottomBarRenderingTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun compactTouchFadeMatchesTheUnfocusedKeyboardGroupDuringMorphs() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        val minimized = mutableStateOf(false)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                Column {
                    DockScene("touch", InputMode.Touch, minimized.value)
                    DockScene("keyboard", InputMode.Keyboard, minimized.value)
                }
            }
        }
        rule.mainClock.advanceTimeByFrame()

        fun railWidth() = rule.onAllNodesWithContentDescription("Dock")
            .fetchSemanticsNodes().first().boundsInRoot.width

        val expanded = railWidth()
        rule.runOnUiThread { minimized.value = true }
        rule.waitForIdle()
        repeat(7) { rule.mainClock.advanceTimeByFrame() }
        rule.waitForIdle()
        val collapsing = railWidth()
        assertTrue("Collapsing from $expanded to $collapsing", collapsing in 45f..<expanded)
        comparePixels("collapse")

        rule.mainClock.advanceTimeBy(320)
        rule.waitForIdle()
        val compact = railWidth()
        rule.runOnUiThread { minimized.value = false }
        rule.waitForIdle()
        repeat(7) { rule.mainClock.advanceTimeByFrame() }
        rule.waitForIdle()
        val expanding = railWidth()
        assertTrue("Expanding from $compact to $expanding toward $expanded", expanding > compact && expanding < expanded)
        comparePixels("expand")
    }

    private fun comparePixels(phase: String) {
        val touch = rule.onNodeWithTag("touch").captureToImage().toPixelMap()
        val keyboard = rule.onNodeWithTag("keyboard").captureToImage().toPixelMap()
        assertEquals(keyboard.width, touch.width)
        assertEquals(keyboard.height, touch.height)
        var difference = 0
        var maximum = 0
        for (y in 0 until touch.height) {
            for (x in 0 until touch.width) {
                val before = keyboard[x, y].toArgb()
                val after = touch[x, y].toArgb()
                if (before == after) continue
                difference++
                for (shift in 0..24 step 8) {
                    val delta = abs((before ushr shift and 255) - (after ushr shift and 255))
                    maximum = maxOf(maximum, delta)
                }
            }
        }
        // Moving the native alpha surface can round an antialiased pixel by one channel level.
        assertTrue("Channel delta during $phase: $maximum", maximum <= 1)
        assertTrue("Changed pixels during $phase: $difference", difference <= 22 * 22)
    }
}

@Composable
@OptIn(ExperimentalComposeUiApi::class)
private fun DockScene(tag: String, mode: InputMode, minimized: Boolean) {
    val input = object : InputModeManager {
        override val inputMode = mode
        override fun requestInputMode(inputMode: InputMode) = false
    }
    CompositionLocalProvider(LocalInputModeManager provides input) {
        Box(
            Modifier.size(320.dp, 88.dp).background(Color.White).testTag(tag),
            contentAlignment = Alignment.BottomCenter,
        ) {
            ArtVennBottomBar(
                destinations = listOf(
                    ArtVennDestination("home", "首页", ArtVennDestinationIcons.Home),
                    ArtVennDestination("discussion", "讨论", ArtVennDestinationIcons.Discussion),
                    ArtVennDestination("user", "用户", ArtVennDestinationIcons.User),
                ),
                selectedIndex = 1,
                onSelect = {},
                minimized = minimized,
                onExpand = {},
                navigationLabel = "Dock",
                glassMode = GlassMode.FALLBACK,
            )
        }
    }
}
