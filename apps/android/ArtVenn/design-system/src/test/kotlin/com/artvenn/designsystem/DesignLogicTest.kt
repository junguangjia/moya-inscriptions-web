package com.artvenn.designsystem

import android.app.UiModeManager
import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure decisions of the design system: no Android runtime needed. */
class DesignLogicTest {
    @Test
    fun glassBlursOnlyOnEligibleDevicesWithTheSwitchOn() {
        assertEquals(GlassMode.BLUR, resolveGlassMode(31, lowRamDevice = false, highContrastText = false, blurAllowed = true))
        assertEquals(GlassMode.BLUR, resolveGlassMode(35, lowRamDevice = false, highContrastText = false, blurAllowed = true))
        assertEquals(GlassMode.FALLBACK, resolveGlassMode(30, lowRamDevice = false, highContrastText = false, blurAllowed = true))
        assertEquals(GlassMode.FALLBACK, resolveGlassMode(29, lowRamDevice = false, highContrastText = false, blurAllowed = true))
        assertEquals(GlassMode.FALLBACK, resolveGlassMode(35, lowRamDevice = true, highContrastText = false, blurAllowed = true))
        assertEquals(GlassMode.FALLBACK, resolveGlassMode(35, lowRamDevice = false, highContrastText = false, blurAllowed = false))
        assertEquals(GlassMode.HIGH_CONTRAST, resolveGlassMode(35, lowRamDevice = false, highContrastText = true, blurAllowed = true))
        assertEquals(GlassMode.HIGH_CONTRAST, resolveGlassMode(29, lowRamDevice = true, highContrastText = true, blurAllowed = false))
    }

    @Test
    fun cssBlurSigmaMapsToTheAndroidBlurRadius() {
        // 20 dp at density 1: sigma 20 px -> radius (20 - 0.5) / 0.57735.
        assertEquals(33.775f, cssBlurToAndroidRadius(20f), 0.001f)
        assertEquals(0f, cssBlurToAndroidRadius(0.2f), 0f)
        assertEquals(20f, 0.57735f * cssBlurToAndroidRadius(20f) + 0.5f, 0.0001f)
    }

    @Test
    fun appearanceResolvesExplicitAndSystemChoices() {
        assertFalse(resolveDarkTheme(ArtVennAppearance.LIGHT, systemDark = true))
        assertTrue(resolveDarkTheme(ArtVennAppearance.DARK, systemDark = false))
        assertTrue(resolveDarkTheme(ArtVennAppearance.SYSTEM, systemDark = true))
        assertFalse(resolveDarkTheme(ArtVennAppearance.SYSTEM, systemDark = false))
        assertEquals(UiModeManager.MODE_NIGHT_NO, ArtVennWindowAppearance.applicationNightMode(ArtVennAppearance.LIGHT))
        assertEquals(UiModeManager.MODE_NIGHT_YES, ArtVennWindowAppearance.applicationNightMode(ArtVennAppearance.DARK))
        assertEquals(UiModeManager.MODE_NIGHT_AUTO, ArtVennWindowAppearance.applicationNightMode(ArtVennAppearance.SYSTEM))
        assertTrue(ArtVennWindowAppearance.systemBarsUseDarkIcons(dark = false))
        assertFalse(ArtVennWindowAppearance.systemBarsUseDarkIcons(dark = true))
    }

    @Test
    fun reducedMotionIsAnAnimatorScaleOfZero() {
        assertTrue(isReducedMotion(0f))
        assertFalse(isReducedMotion(1f))
        assertFalse(isReducedMotion(0.5f))
        assertFalse(isReducedMotion(10f))
    }

    @Test
    fun motionSpecsUseTokensAndSnapUnderReducedMotion() {
        val normal = ArtVennMotion.spec<Float>(MotionDuration.NORMAL, MotionEasing.STANDARD, reducedMotion = false)
        assertTrue(normal is TweenSpec<Float>)
        normal as TweenSpec<Float>
        assertEquals(200, normal.durationMillis)
        assertEquals(GeneratedAndroidTokens.easings.getValue("standard"), normal.easing)
        assertEquals(140, MotionDuration.FAST.millis)
        assertEquals(280, MotionDuration.SLOW.millis)
        val reduced = ArtVennMotion.spec<Float>(MotionDuration.SLOW, MotionEasing.EMPHASIZED, reducedMotion = true)
        assertTrue(reduced is SnapSpec<Float>)
    }

    @Test
    fun topTabsFollowThePagerPosition() {
        // animated-top-tabs.test.tsx "selection is not progress": progress 0.5.
        assertEquals(0.5f, topTabActivation(0, 0.5f), 0f)
        assertEquals(0.5f, topTabActivation(1, 0.5f), 0f)
        assertEquals(0f, topTabActivation(2, 0.5f), 0f)
        // Clamp and NaN.
        assertEquals(2f, topTabPosition(40f, 0, 3), 0f)
        assertEquals(1f, topTabActivation(2, topTabPosition(40f, 0, 3)), 0f)
        assertEquals(1f, topTabPosition(Float.NaN, 1, 3), 0f)
        assertEquals(0f, topTabPosition(-3f, 2, 3), 0f)
        // "underline from real geometry": all {x20,w60}, inscriptions {x88,w100}, 0.5.
        val (left, width) = topTabIndicator(intArrayOf(20, 88, 196), intArrayOf(60, 100, 60), 0.5f)
        assertEquals(54f, left, 0.001f)
        assertEquals(80f, width, 0.001f)
        assertEquals(196f to 60f, topTabIndicator(intArrayOf(20, 88, 196), intArrayOf(60, 100, 60), 2f))
    }

    @Test
    fun timelineGlyphBuildsInTheWebOrder() {
        assertEquals(0f, timelinePartProgress(0.1f, 0), 0f)
        assertEquals(0.5f, timelinePartProgress(0.3f, 0), 0.0001f)
        assertEquals(1f, timelinePartProgress(0.5f, 0), 0.0001f)
        assertEquals(0f, timelinePartProgress(0.5f, 4), 0f) // node-1 starts at 0.5
        assertEquals(1f, timelinePartProgress(1f, 6), 0.0001f) // node-3 complete at 1
        assertEquals(0.5f, timelinePartProgress(0.9f, 6), 0.0001f)
        assertEquals(7, GeneratedArtVennIcons.timeline.size)
    }

    @Test
    fun placeholderColorAcceptsOnlyLowercaseHex() {
        assertEquals(Color(0xFF4A4038), parsePlaceholderColor("#4a4038"))
        assertNull(parsePlaceholderColor("#4A4038"))
        assertNull(parsePlaceholderColor("#4a403"))
        assertNull(parsePlaceholderColor("red"))
        assertNull(parsePlaceholderColor(null))
    }

    @Test
    fun provinceLabelsFollowTheWebBadge() {
        assertEquals("山东", provinceBadgeLabel("山东"))
        assertEquals("山东", provinceBadgeLabel(" 山东省 "))
        assertEquals("台湾", provinceBadgeLabel("台湾地区"))
        assertEquals("浙江", provinceBadgeLabel("浙江省"))
        assertNull(provinceBadgeLabel("  "))
        assertNull(provinceBadgeLabel(null))
    }
}
