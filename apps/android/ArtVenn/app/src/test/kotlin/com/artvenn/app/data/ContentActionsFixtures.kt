package com.artvenn.app.data

import com.artvenn.model.ContentState
import com.artvenn.model.ContentTarget
import com.artvenn.reading.DeviceFavorites
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/** The configured Web origin of the share tests (synthetic). */
internal const val SHARE_WEB_ORIGIN = "https://web.example.test"

/**
 * Device favorites in memory: [refuse] makes the device refuse writes, [gate] holds a write and
 * [readGate] holds the first read.
 */
internal class MemoryFavoritesStore(initial: DeviceFavorites = DeviceFavorites.EMPTY) : DeviceFavoritesStore {
    val state = MutableStateFlow(initial)
    var refuse = false
    var gate: CompletableDeferred<Unit>? = null
    var readGate: CompletableDeferred<Unit>? = null
    var writes = 0
    var collected = 0

    override val favorites: Flow<DeviceFavorites>
        get() {
            collected++
            return flow {
                readGate?.await()
                emitAll(state)
            }
        }

    override suspend fun targets(): List<ContentTarget> = state.value.targets

    override suspend fun update(change: (DeviceFavorites) -> DeviceFavorites): DeviceFavorites? {
        gate?.await()
        if (refuse) return null
        val next = change(state.value)
        writes++
        state.value = next
        return next
    }
}

/** The guest state reads of the Detail actions: [counts] by target, a failure for any other. */
internal class FakeContentStates {
    val counts = HashMap<ContentTarget, Long>()
    val requests = mutableListOf<ContentTarget>()

    suspend fun read(target: ContentTarget): ContentState {
        requests += target
        val count = counts[target] ?: throw IllegalStateException("No state")
        return ContentState(favorite = false, liked = false, favoriteCount = count, likeCount = 9, commentCount = 3)
    }
}
