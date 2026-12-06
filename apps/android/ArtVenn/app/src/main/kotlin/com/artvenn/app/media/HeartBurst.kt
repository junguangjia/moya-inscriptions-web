package com.artvenn.app.media

import androidx.compose.animation.core.Easing
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.dp
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.designsystem.MotionEasing

// The double-tap heart (A2b B23): `.postBurst` and the `post-burst` / `post-burst-still`
// keyframes of apps/web/features/home/home-screen.module.css (1 px = 1 dp), drawn by
// apps/web/features/authors/feed-post-stage.tsx: the like glyph (QUICK_ACTION_LIKE_PATH, filled)
// 96 px in seal-red, centred over the stage, hidden from accessibility, taking no touch. The
// Web's drop shadow `0 4px 12px rgb(0 0 0 / .24)` is a literal color with no token, so it is not
// drawn (the contract admits token colors only). The animation runs on the frame clock, so the
// still variant stays visible with animations off (reduced motion), as the Web's does.
private val BurstSize = 96.dp

/** The test tag of the heart while it plays. */
internal const val POST_BURST_TAG: String = "post-burst"

/**
 * The keyframes of the heart. `post-burst` (720 ms, the emphasized easing on every keyframe
 * interval, as CSS applies `animation-timing-function` per interval): opacity 0 → 1 by 18 %, held,
 * → 0 from 78 %; scale 0.4 → 1.12 (18 %) → 0.96 (32 %) → 1 (46 %); translateY 0 → −6 px from 78 %.
 * `post-burst-still` (600 ms, linear): opacity 1 until 60 %, then → 0; no movement.
 */
internal object HeartBurstMotion {
    /** `animation: post-burst 720ms` (a Web literal, not a token duration). */
    const val DURATION_MS: Long = 720

    /** `animation: post-burst-still 600ms linear` under reduced motion (a Web literal). */
    const val STILL_DURATION_MS: Long = 600

    data class Frame(val alpha: Float, val scale: Float, val translateYDp: Float)

    fun durationMillis(still: Boolean): Long = if (still) STILL_DURATION_MS else DURATION_MS

    /** The heart at [fraction] (0 to 1) of its animation. */
    fun frame(fraction: Float, still: Boolean, easing: Easing): Frame {
        val f = fraction.coerceIn(0f, 1f)
        if (still) return Frame(alpha = if (f <= 0.6f) 1f else 1f - (f - 0.6f) / 0.4f, scale = 1f, translateYDp = 0f)
        val alpha = interpolate(f, ALPHA, easing)
        val scale = interpolate(f, SCALE, easing)
        val translate = interpolate(f, TRANSLATE, easing)
        return Frame(alpha, scale, translate)
    }

    private val ALPHA = listOf(0f to 0f, 0.18f to 1f, 0.78f to 1f, 1f to 0f)
    private val SCALE = listOf(0f to 0.4f, 0.18f to 1.12f, 0.32f to 0.96f, 0.46f to 1f, 1f to 1f)
    private val TRANSLATE = listOf(0f to 0f, 0.78f to 0f, 1f to -6f)

    private fun interpolate(f: Float, stops: List<Pair<Float, Float>>, easing: Easing): Float {
        val end = stops.indexOfFirst { it.first >= f }.coerceAtLeast(1)
        val (t0, v0) = stops[end - 1]
        val (t1, v1) = stops[end]
        if (t1 <= t0) return v1
        val local = easing.transform(((f - t0) / (t1 - t0)).coerceIn(0f, 1f))
        return v0 + (v1 - v0) * local
    }
}

/** One heart, restarted by its caller's key; [onEnd] runs when it has played. */
@Composable
internal fun HeartBurst(onEnd: () -> Unit) {
    val still = ArtVennDesign.reducedMotion
    val easing = MotionEasing.EMPHASIZED.easing
    val end by rememberUpdatedState(onEnd)
    var fraction by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val duration = HeartBurstMotion.durationMillis(still).toFloat()
        val start = withFrameMillis { it }
        while (fraction < 1f) {
            val now = withFrameMillis { it }
            fraction = ((now - start) / duration).coerceAtMost(1f)
        }
        end()
    }
    Box(
        Modifier
            .fillMaxSize()
            .semantics {
                hideFromAccessibility()
                testTag = POST_BURST_TAG
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = ArtVennIcons.PostLikeFilled,
            contentDescription = null,
            tint = ArtVennDesign.colors.getValue("seal-red"),
            modifier = Modifier
                .size(BurstSize)
                .graphicsLayer {
                    val frame = HeartBurstMotion.frame(fraction, still, easing)
                    alpha = frame.alpha
                    scaleX = frame.scale
                    scaleY = frame.scale
                    translationY = frame.translateYDp.dp.toPx()
                },
        )
    }
}
