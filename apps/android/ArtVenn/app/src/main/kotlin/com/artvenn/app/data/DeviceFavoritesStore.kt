package com.artvenn.app.data

import com.artvenn.model.ContentTarget
import com.artvenn.reading.DeviceFavorites
import kotlinx.coroutines.flow.Flow

/**
 * The device favorites (r6 ruling 5, N10): newest first, at most 500, stored only on the device
 * under the reader identity and cleared with it (the Web guest store `artvenn.phase4.local.v1` of
 * local-library.ts; its merge batch model is prepared for A2b). The 用户 收藏 tab reads [targets]; the
 * post row and the Detail actions toggle through [update] with
 * [com.artvenn.reading.DeviceFavoriteToggle]. Every read and write runs off the main thread.
 */
interface DeviceFavoritesStore {
    /** The favorites now (read on first collection), then every change. */
    val favorites: Flow<DeviceFavorites>

    /** `readGuestFavorites`: the favorite targets, newest first. */
    suspend fun targets(): List<ContentTarget>

    /**
     * Apply [change] to the stored favorites atomically (read, change and write under one lock).
     * Returns the stored favorites, or null when the device refused the write (they are unchanged).
     */
    suspend fun update(change: (DeviceFavorites) -> DeviceFavorites): DeviceFavorites?

    /** `setGuestFavorite`; false when the device refused the write. */
    suspend fun set(target: ContentTarget, enabled: Boolean): Boolean = update { it.with(target, enabled) } != null
}

/** [DeviceFavoritesStore] as a file of the reader identity's snapshot store, cleared with it. */
class SnapshotDeviceFavoritesStore(private val snapshots: () -> ReaderSnapshotStore) : DeviceFavoritesStore {
    override val favorites: Flow<DeviceFavorites> get() = snapshots().favorites

    override suspend fun targets(): List<ContentTarget> = snapshots().readFavorites().targets

    override suspend fun update(change: (DeviceFavorites) -> DeviceFavorites): DeviceFavorites? = snapshots().updateFavorites(change)
}
