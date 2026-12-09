package com.artvenn.designsystem

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/** Token durations (packages/design-tokens/src/motion.ts). */
public enum class MotionDuration(internal val token: String) {
    INSTANT("instant"),
    FAST("fast"),
    NORMAL("normal"),
    SLOW("slow"),
    ;

    public val millis: Int get() = GeneratedAndroidTokens.durations.getValue(token)
}

/** Token easings (packages/design-tokens/src/motion.ts). */
public enum class MotionEasing(internal val token: String) {
    STANDARD("standard"),
    EMPHASIZED("emphasized"),
    EXIT("exit"),
    ;

    public val easing: Easing get() = GeneratedAndroidTokens.easings.getValue(token)
}

/**
 * Motion uses token durations and easings only (motion-and-accessibility.md). Compose scales
 * every running animation by the system animator duration scale; a scale of 0 is the
 * reduced-motion setting, under which [spec] snaps so selected, expanded and error states
 * appear at once (the Web's 1 ms transitions under prefers-reduced-motion).
 */
public object ArtVennMotion {
    public fun <T> spec(
        duration: MotionDuration,
        easing: MotionEasing,
        reducedMotion: Boolean,
    ): FiniteAnimationSpec<T> =
        if (reducedMotion) snap() else tween(durationMillis = duration.millis, easing = easing.easing)
}

/** Reduced motion is the system animator duration scale set to 0 (animations off). */
public fun isReducedMotion(animatorDurationScale: Float): Boolean = animatorDurationScale == 0f

/** Reads the animator duration scale and follows changes to it while composed. */
@Composable
public fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    val resolver = context.contentResolver
    var scale by remember(resolver) { mutableFloatStateOf(readAnimatorScale(resolver)) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                scale = readAnimatorScale(resolver)
            }
        }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            observer,
        )
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return isReducedMotion(scale)
}

private fun readAnimatorScale(resolver: android.content.ContentResolver): Float =
    Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
