package com.artvenn.app.shell

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalDensity
import com.artvenn.reading.PrimaryNavigationMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max

/**
 * Minimize-on-scroll for the bottom bar (M02), wired as in
 * apps/web/features/product-shell/product-shell.tsx. The active scroll owner's position
 * drives [PrimaryNavigationMotion]. The bar expands 400 ms after the last scroll event.
 * A destination change expands it. An open layer disables scroll handling ([enabled] false).
 *
 * The position is followed through nested scrolling, in dp (1 Web px = 1 dp): consumed
 * vertical scroll moves it, and scroll left over towards the top (the list cannot scroll
 * further up) pins it to 0. Each scroll owner ([owner], a destination and its feed) keeps
 * its own position, and switching owners re-seeds the state as the Web re-attaches.
 */
@Stable
class NavigationMinimizer internal constructor(
    private val scope: CoroutineScope,
    private val density: () -> Float,
    private val uptimeMillis: () -> Long,
) {
    constructor(scope: CoroutineScope, density: () -> Float) : this(scope, density, SystemClock::uptimeMillis)

    var minimized: Boolean by mutableStateOf(false)
        private set

    var enabled: Boolean = true

    private var owner: String = ""
    private val positions = mutableMapOf<String, Float>()
    private var state = PrimaryNavigationMotion.create(0f)
    private var idle: Job? = null
    private var idleDeadline = 0L

    val connection: NestedScrollConnection = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (consumed.y != 0f || available.y > 0f) {
                val previous = positions[owner] ?: 0f
                val next = if (available.y > 0f) 0f else max(0f, previous - consumed.y / density())
                onScroll(next)
            }
            return Offset.Zero
        }
    }

    /** Selects the scroll owner whose position drives the bar. */
    fun attach(key: String) {
        if (key == owner) return
        owner = key
        state = PrimaryNavigationMotion.create(positions[key] ?: 0f, minimized)
    }

    /** A new scroll position (dp) of the current owner. */
    fun onScroll(scrollTop: Float) {
        positions[owner] = max(0f, scrollTop)
        if (!enabled) return
        state = PrimaryNavigationMotion.resolve(state, scrollTop)
        minimized = state.minimized
        if (minimized) {
            idleDeadline = uptimeMillis() + PrimaryNavigationMotion.IDLE_EXPAND_MS
            if (idle?.isActive != true) {
                idle = scope.launch {
                    // New deltas extend the deadline while this job waits.
                    var remaining = idleDeadline - uptimeMillis()
                    while (remaining > 0L) {
                        delay(remaining)
                        remaining = idleDeadline - uptimeMillis()
                    }
                    idle = null
                    expand()
                }
            }
        } else {
            idle?.cancel()
            idle = null
        }
    }

    /** Expands the bar (a tap on the minimized capsule, a destination change, idle). */
    fun expand() {
        idle?.cancel()
        idle = null
        state = PrimaryNavigationMotion.create(positions[owner] ?: 0f, minimized = false)
        minimized = false
    }
}

@Composable
fun rememberNavigationMinimizer(): NavigationMinimizer {
    val scope = rememberCoroutineScope()
    val density by rememberUpdatedState(LocalDensity.current.density)
    return remember(scope) { NavigationMinimizer(scope) { density } }
}
