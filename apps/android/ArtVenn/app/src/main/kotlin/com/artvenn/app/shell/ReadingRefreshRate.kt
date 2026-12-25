package com.artvenn.app.shell

import android.animation.ValueAnimator
import android.os.Build
import android.os.SystemClock
import android.os.Trace
import android.view.Display
import android.view.Window
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import com.artvenn.designsystem.MotionDuration
import com.artvenn.reading.PrimaryNavigationMotion
import kotlin.math.roundToLong

internal val LocalReadingRefreshRate = staticCompositionLocalOf<ReadingRefreshRate?> { null }

/**
 * Preserve the display rate Android has already selected for a moving reading surface. Some
 * displays drop from the touch rate to their idle rate while a fling is still drawing, leaving
 * buffers queued against the old cadence. The window preference matches the active display
 * while the reader is moving and is released when it becomes idle.
 */
internal class ReadingRefreshRate(
    private val window: Window,
    private val durationScale: () -> Float = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ValueAnimator.getDurationScale() else 1f
    },
    private val motionRate: (Display) -> Float = ::currentMotionRate,
) : NestedScrollConnection {
    private val view = window.decorView
    private var lastMotion = 0L
    private var tracking = false
    private var heldRate = 0f
    private var idleRelease = IDLE_RELEASE_MS
    private val update = Runnable { updateRate() }

    var expectsDockSettle: () -> Boolean = { false }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (consumed.y != 0f && (tracking || source == NestedScrollSource.UserInput)) {
            lastMotion = SystemClock.uptimeMillis()
            if (!tracking) {
                tracking = true
                idleRelease = IDLE_RELEASE_MS
                view.postDelayed(update, RATE_SAMPLE_MS)
            }
            if (idleRelease == IDLE_RELEASE_MS && expectsDockSettle()) {
                // The dock starts its expansion after the scroll becomes idle.
                val duration = (MotionDuration.SLOW.millis * durationScale()).roundToLong()
                idleRelease = PrimaryNavigationMotion.IDLE_EXPAND_MS + duration + DOCK_FRAME_MARGIN_MS
            }
        }
        return Offset.Zero
    }

    fun release() {
        tracking = false
        view.removeCallbacks(update)
        if (heldRate == 0f) return
        val attributes = window.attributes
        if (attributes.preferredRefreshRate == heldRate) {
            attributes.preferredRefreshRate = 0f
            window.attributes = attributes
        }
        heldRate = 0f
        Trace.setCounter(TRACE_LABEL, 0L)
    }

    private fun updateRate() {
        val remaining = idleRelease - (SystemClock.uptimeMillis() - lastMotion)
        if (remaining <= 0 || !view.hasWindowFocus()) {
            release()
            return
        }
        if (heldRate == 0f) {
            val attributes = window.attributes
            if (attributes.preferredRefreshRate != 0f || attributes.preferredDisplayModeId != 0) {
                release()
                return
            }
            val rate = view.display?.let(motionRate) ?: 0f
            if (rate > 0f) {
                attributes.preferredRefreshRate = rate
                window.attributes = attributes
                heldRate = rate
                Trace.setCounter(TRACE_LABEL, rate.roundToLong())
            }
        }
        view.postDelayed(update, if (heldRate == 0f) minOf(remaining, RATE_SAMPLE_MS) else remaining)
    }

    private companion object {
        // Sample after Android raises the touch cadence, then retain the observed rate through the fling.
        const val RATE_SAMPLE_MS = 100L
        const val IDLE_RELEASE_MS = 240L
        const val DOCK_FRAME_MARGIN_MS = 34L
        const val TRACE_LABEL = "ArtVenn:ReadingRefreshRate"
        fun currentMotionRate(display: Display): Float {
            val current = display.mode
            val activeRate = minOf(display.refreshRate, current.refreshRate)
            val variable = display.supportedModes.any {
                it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight &&
                    it.refreshRate < activeRate - 1f
            }
            return if (variable) activeRate else 0f
        }
    }
}
