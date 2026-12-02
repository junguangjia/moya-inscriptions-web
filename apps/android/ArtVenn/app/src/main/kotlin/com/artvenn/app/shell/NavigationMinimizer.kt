package com.artvenn.app.shell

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
 * apps/web/features/product-shell/product-shell.tsx: the active scroll owner's position
 * drives [PrimaryNavigationMotion]; every scroll event restarts a 400 ms idle timer that
 * expands the bar again; a destination change expands it; nothing happens while a layer is
 * open ([enabled] false).
 *
 * The position is followed through nested scrolling, in dp (1 Web px = 1 dp): consumed
 * vertical scroll moves it, and scroll left over towards the top (the list cannot scroll
 * further up) pins it to 0. Each scroll owner ([owner], a destination and its feed) keeps
 * its own position, and switching owners re-seeds the state as the Web re-attaches.
 */
@Stable
class NavigationMinimizer(private val scope: CoroutineScope, private val density: () -> Float) {
    var minimized: Boolean by mutableStateOf(false)
        private set

    var enabled: Boolean = true

    private var owner: String = ""
    private val positions = mutableMapOf<String, Float>()
    private var state = PrimaryNavigationMotion.create(0f)
    private var idle: Job? = null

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
        idle?.cancel()
        idle = if (minimized) {
            scope.launch {
                delay(PrimaryNavigationMotion.IDLE_EXPAND_MS)
                expand()
            }
        } else {
            null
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
