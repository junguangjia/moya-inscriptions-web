package com.artvenn.app.data

import com.artvenn.model.ContentTarget
import kotlinx.coroutines.flow.Flow

/**
 * The device history (r6 ruling 6, N12): the Catalog and work Details the reader opened, newest
 * first, at most 200, stored only on the device under the reader identity and cleared with it
 * (the Web's `readLocalHistory` / `recordLocalHistory` in local-library.ts). The 用户 历史 tab
 * reads [history]; a Detail shown non-provisionally calls [record].
 */
interface DeviceHistoryStore {
    /** The history now (read on first collection), then every change. */
    val history: Flow<List<ContentTarget>>

    /** The history now, newest first. */
    suspend fun read(): List<ContentTarget>

    /** Puts [target] first; false when the device refused the write (the history is unchanged). */
    suspend fun record(target: ContentTarget): Boolean
}

/** [DeviceHistoryStore] as a file of the reader identity's snapshot store, cleared with it. */
class SnapshotDeviceHistoryStore(private val snapshots: () -> ReaderSnapshotStore) : DeviceHistoryStore {
    override val history: Flow<List<ContentTarget>> get() = snapshots().history

    override suspend fun read(): List<ContentTarget> = snapshots().readHistory()

    override suspend fun record(target: ContentTarget): Boolean = snapshots().recordHistory(target)
}
