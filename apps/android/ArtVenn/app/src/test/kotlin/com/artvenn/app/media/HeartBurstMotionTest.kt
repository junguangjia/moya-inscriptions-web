package com.artvenn.app.media

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The heart's keyframes (A2b B23): `post-burst` and `post-burst-still` of
 * apps/web/features/home/home-screen.module.css, with the easing applied per keyframe interval.
 */
class HeartBurstMotionTest {
    private val emphasized = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

    private fun assertFrame(expected: HeartBurstMotion.Frame, actual: HeartBurstMotion.Frame) {
        assertEquals(expected.alpha, actual.alpha, 0.001f)
        assertEquals(expected.scale, actual.scale, 0.001f)
        assertEquals(expected.translateYDp, actual.translateYDp, 0.001f)
    }

    @Test
    fun theBurstPassesThroughTheWebKeyframes() {
        assertEquals(720L, HeartBurstMotion.durationMillis(still = false))
        assertFrame(HeartBurstMotion.Frame(0f, 0.4f, 0f), HeartBurstMotion.frame(0f, still = false, emphasized))
        assertFrame(HeartBurstMotion.Frame(1f, 1.12f, 0f), HeartBurstMotion.frame(0.18f, still = false, emphasized))
        assertFrame(HeartBurstMotion.Frame(1f, 0.96f, 0f), HeartBurstMotion.frame(0.32f, still = false, emphasized))
        assertFrame(HeartBurstMotion.Frame(1f, 1f, 0f), HeartBurstMotion.frame(0.46f, still = false, emphasized))
        assertFrame(HeartBurstMotion.Frame(1f, 1f, 0f), HeartBurstMotion.frame(0.78f, still = false, emphasized))
        assertFrame(HeartBurstMotion.Frame(0f, 1f, -6f), HeartBurstMotion.frame(1f, still = false, emphasized))
    }

    @Test
    fun eachIntervalIsEased() {
        // Half way through 0 % → 18 %, the emphasized curve is well past half.
        val linear = HeartBurstMotion.frame(0.09f, still = false, LinearEasing)
        val eased = HeartBurstMotion.frame(0.09f, still = false, emphasized)
        assertEquals(0.5f, linear.alpha, 0.001f)
        assertEquals(emphasized.transform(0.5f), eased.alpha, 0.001f)
        assertEquals(0.4f + 0.72f * emphasized.transform(0.5f), eased.scale, 0.001f)
    }

    @Test
    fun theStillVariantHoldsThenFadesLinearly() {
        assertEquals(600L, HeartBurstMotion.durationMillis(still = true))
        assertFrame(HeartBurstMotion.Frame(1f, 1f, 0f), HeartBurstMotion.frame(0f, still = true, emphasized))
        assertFrame(HeartBurstMotion.Frame(1f, 1f, 0f), HeartBurstMotion.frame(0.6f, still = true, emphasized))
        assertFrame(HeartBurstMotion.Frame(0.5f, 1f, 0f), HeartBurstMotion.frame(0.8f, still = true, emphasized))
        assertFrame(HeartBurstMotion.Frame(0f, 1f, 0f), HeartBurstMotion.frame(1f, still = true, emphasized))
    }
}
