package com.artvenn.app.settings

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The right swipe's exclusions (use-settings-swipe.ts): never from a control or a field, never
 * while a field has focus, and never with a second touch; the thresholds are those of
 * [SettingsSwipeTest]. A bare page with a marked field, a marked button and an unmarked surface.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsSwipeGestureTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var backs = 0
    private var taps = 0
    private lateinit var focus: FocusManager

    private fun show() {
        rule.setContent {
            focus = LocalFocusManager.current
            val guard = remember { SettingsSwipeGuard() }
            CompositionLocalProvider(LocalSettingsSwipeGuard provides guard) {
                Box(Modifier.fillMaxSize().then(rememberSettingsSwipeBack(enabled = true, guard = guard) { backs++ }).testTag(PAGE)) {
                    Column(Modifier.padding(start = 40.dp, top = 120.dp)) {
                        BasicTextField(
                            state = rememberTextFieldState(),
                            modifier = Modifier.size(240.dp, 48.dp).settingsNoSwipe(textField = true).testTag(FIELD),
                        )
                        Box(Modifier.size(240.dp, 48.dp).settingsNoSwipe().clickable { taps++ }.testTag(BUTTON))
                        Box(Modifier.size(240.dp, 48.dp).testTag(PLAIN))
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    /** A slow rightward drag of 150 dp from [start] on [node]. */
    private fun drag(node: SemanticsNodeInteraction, start: TouchInjectionScope.() -> Offset) {
        node.performTouchInput {
            val from = start()
            down(from)
            for (step in 1..10) moveTo(from + Offset((step * 15).dp.toPx(), 0f))
            up()
        }
        rule.waitForIdle()
    }

    private val leftPart: TouchInjectionScope.() -> Offset = { Offset(16.dp.toPx(), centerY) }

    @Test
    fun aDragOnTheEmptyPageOrAnUnmarkedSurfaceGoesBack() {
        show()
        drag(rule.onNodeWithTag(PAGE)) { Offset(60.dp.toPx(), 40.dp.toPx()) }
        assertEquals(1, backs)
        drag(rule.onNodeWithTag(PLAIN), leftPart)
        assertEquals(2, backs)
    }

    @Test
    fun aDragFromAFieldOrAButtonDoesNotGoBack() {
        show()
        drag(rule.onNodeWithTag(FIELD), leftPart)
        // From the button's right end, so the release lands outside it and is no tap.
        drag(rule.onNodeWithTag(BUTTON)) { Offset(width - 16.dp.toPx(), centerY) }
        assertEquals(0, backs)
        assertEquals(0, taps)
        // The marks do not change the controls themselves.
        rule.onNodeWithTag(BUTTON).performTouchInput { down(center); up() }
        rule.waitForIdle()
        assertEquals(1, taps)
    }

    @Test
    fun noSwipeWhileAFieldHasFocus() {
        show()
        rule.onNodeWithTag(FIELD).performSemanticsAction(SemanticsActions.RequestFocus)
        rule.waitForIdle()
        rule.onNodeWithTag(FIELD).assertIsFocused()
        drag(rule.onNodeWithTag(PAGE)) { Offset(60.dp.toPx(), 40.dp.toPx()) }
        assertEquals(0, backs)
        rule.runOnUiThread { focus.clearFocus() }
        rule.waitForIdle()
        rule.onNodeWithTag(FIELD).assertIsNotFocused()
        drag(rule.onNodeWithTag(PAGE)) { Offset(60.dp.toPx(), 40.dp.toPx()) }
        assertEquals(1, backs)
    }

    @Test
    fun aSecondTouchEndsTheSwipe() {
        show()
        rule.onNodeWithTag(PAGE).performTouchInput {
            val start = Offset(60.dp.toPx(), 40.dp.toPx())
            val other = Offset(60.dp.toPx(), 80.dp.toPx())
            down(0, start)
            moveTo(0, start + Offset(30.dp.toPx(), 0f))
            down(1, other)
            for (step in 3..10) {
                updatePointerTo(0, start + Offset((step * 15).dp.toPx(), 0f))
                updatePointerTo(1, other + Offset((step * 15).dp.toPx(), 0f))
                move()
            }
            up(1)
            up(0)
        }
        rule.waitForIdle()
        assertEquals(0, backs)
        drag(rule.onNodeWithTag(PAGE)) { Offset(60.dp.toPx(), 40.dp.toPx()) }
        assertEquals("the next one-finger swipe works again", 1, backs)
    }

    private companion object {
        const val PAGE = "page"
        const val FIELD = "field"
        const val BUTTON = "button"
        const val PLAIN = "plain"
    }
}
