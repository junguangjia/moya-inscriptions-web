package com.artvenn.designsystem

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ThemeAndMotionTest {
    @get:Rule
    val rule = createComposeRule()

    private val context get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Test
    fun paperTilesAreOpaqueRepeatingBitmaps() {
        for (dark in listOf(false, true)) {
            val drawable = context.getDrawable(ArtVennWindowAppearance.paperBackground(dark)) as BitmapDrawable
            assertEquals(Shader.TileMode.REPEAT, drawable.tileModeX)
            assertEquals(Shader.TileMode.REPEAT, drawable.tileModeY)
            assertFalse(drawable.bitmap.hasAlpha())
        }
    }

    @Test
    fun windowAppearanceAppliesThePaperBeforeContent() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        ArtVennWindowAppearance.apply(activity.window, ArtVennAppearance.DARK)
        val background = activity.window.decorView.background
        assertNotNull(background)
        assertTrue(background is BitmapDrawable)
        val light = Configuration().apply { uiMode = Configuration.UI_MODE_NIGHT_NO }
        val night = Configuration().apply { uiMode = Configuration.UI_MODE_NIGHT_YES }
        assertFalse(ArtVennWindowAppearance.isDark(ArtVennAppearance.SYSTEM, light))
        assertTrue(ArtVennWindowAppearance.isDark(ArtVennAppearance.SYSTEM, night))
        assertFalse(ArtVennWindowAppearance.isDark(ArtVennAppearance.LIGHT, night))
        assertTrue(ArtVennWindowAppearance.isDark(ArtVennAppearance.DARK, light))
    }

    @Test
    @Config(qualifiers = "night")
    fun systemAppearanceFollowsTheSystemNightMode() {
        var appearance by mutableStateOf(ArtVennAppearance.SYSTEM)
        var dark: Boolean? = null
        rule.setContent {
            ArtVennTheme(appearance) { dark = ArtVennDesign.isDark }
        }
        rule.runOnIdle { assertEquals(true, dark) }
        appearance = ArtVennAppearance.LIGHT
        rule.runOnIdle { assertEquals(false, dark) }
        appearance = ArtVennAppearance.DARK
        rule.runOnIdle { assertEquals(true, dark) }
    }

    @Test
    fun animatorScaleZeroIsReducedMotion() {
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        var reduced: Boolean? = null
        rule.setContent { ArtVennTheme(ArtVennAppearance.LIGHT) { reduced = ArtVennDesign.reducedMotion } }
        rule.runOnIdle { assertEquals(true, reduced) }
    }

    @Test
    fun defaultAnimatorScaleKeepsMotion() {
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        var reduced: Boolean? = null
        rule.setContent { ArtVennTheme(ArtVennAppearance.LIGHT) { reduced = ArtVennDesign.reducedMotion } }
        rule.runOnIdle { assertEquals(false, reduced) }
    }

    @Test
    fun reducedMotionCompletesTokenAnimationsAtOnce() {
        assertEquals(1f, animatedValueAfterFourFrames(animatorScale = 0f), 0f)
    }

    @Test
    fun tokenAnimationsRunWhenMotionIsOn() {
        val value = animatedValueAfterFourFrames(animatorScale = 1f)
        assertTrue("value $value", value > 0f && value < 1f)
    }

    private fun animatedValueAfterFourFrames(animatorScale: Float): Float {
        Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, animatorScale)
        rule.mainClock.autoAdvance = false
        var target by mutableStateOf(0f)
        var shown = -1f
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                val value by androidx.compose.animation.core.animateFloatAsState(
                    targetValue = target,
                    animationSpec = ArtVennMotion.spec(MotionDuration.SLOW, MotionEasing.STANDARD, ArtVennDesign.reducedMotion),
                    label = "probe",
                )
                shown = value
            }
        }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnUiThread { target = 1f }
        rule.waitForIdle()
        repeat(4) { rule.mainClock.advanceTimeByFrame() }
        return rule.runOnIdle { shown }
    }
}
