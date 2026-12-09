package com.artvenn.app.discussion

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import com.artvenn.model.DiscussionTarget

internal val LocalFeedColophonVisitStore = staticCompositionLocalOf<FeedColophonVisitStore?> { null }

/** Reading visits follow card composition. Opening a writer keeps that visit for this feed route. */
internal class FeedColophonVisitStore : AutoCloseable {
    private class Visit : ViewModelStoreOwner {
        override val viewModelStore = ViewModelStore()
        var readers = 0
        var retained = false
    }

    private val visits = mutableMapOf<DiscussionTarget, Visit>()

    /** Acquires the owner. Every acquisition pairs with [release]. */
    fun ownerFor(target: DiscussionTarget): ViewModelStoreOwner =
        visits.getOrPut(target, ::Visit).also { it.readers++ }

    fun hasRetained(target: DiscussionTarget): Boolean = visits[target]?.retained == true

    fun retain(target: DiscussionTarget) {
        visits[target]?.retained = true
    }

    fun release(target: DiscussionTarget) {
        val visit = visits[target] ?: return
        check(visit.readers > 0)
        visit.readers--
        if (visit.readers == 0 && !visit.retained) {
            visits.remove(target)
            visit.viewModelStore.clear()
        }
    }

    override fun close() {
        val closing = visits.values.toList()
        visits.clear()
        closing.forEach { it.viewModelStore.clear() }
    }
}
