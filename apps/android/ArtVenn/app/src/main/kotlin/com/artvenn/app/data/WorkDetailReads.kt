package com.artvenn.app.data

import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.UserWork
import com.artvenn.reading.FeedLayout
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The reads and kept copies of a work Detail (N05 to N07, N12): `readExistingWork` on the Public
 * API, the works received in this process ([known], the Web's work snapshots), the opened work
 * Details in the reader's snapshot store (with the Catalog Details' bounds), the device history
 * and the feed layout that chooses the composition.
 */
interface WorkDetailSources {
    /** The work; failures arrive as [com.artvenn.reading.ReadingRequestException]. */
    suspend fun read(workId: String): UserWork

    /** A work received in this process (a post's full-text read, an earlier Detail read), at once. */
    fun known(workId: String): UserWork?

    suspend fun stored(workId: String): UserWork?

    /** Keep a work its own read returned, in memory and on the device. */
    suspend fun store(work: UserWork)

    /** Drop every kept copy of a work the reader may not read any more (401, 403, 404). */
    suspend fun forget(workId: String)

    /**
     * Record the work in the device history: it is shown from its own read and available (N12).
     * False when the device refused the write (the history is unchanged).
     */
    suspend fun recordOpened(workId: String): Boolean

    /** The layout known now (null before the preferences were first read), then every change. */
    val currentFeedLayout: FeedLayout?
    val feedLayout: Flow<FeedLayout>
}

/** [WorkDetailSources] on the community reads, the known works, the snapshot store and the preferences. */
class PublicWorkDetailSources(
    private val community: () -> CommunitySources,
    private val known: KnownWorks,
    private val snapshots: () -> ReaderSnapshotStore,
    private val preferences: () -> DevicePreferenceStore,
    private val history: () -> DeviceHistoryStore,
) : WorkDetailSources {
    override suspend fun read(workId: String): UserWork = community().work(workId)

    override fun known(workId: String): UserWork? = known.get(workId)

    override suspend fun stored(workId: String): UserWork? = snapshots().readWork(workId)

    override suspend fun store(work: UserWork) {
        known.record(work)
        snapshots().writeWork(work)
    }

    override suspend fun forget(workId: String) {
        known.forget(workId)
        snapshots().removeWork(workId)
    }

    override suspend fun recordOpened(workId: String): Boolean =
        history().record(ContentTarget(ContentTargetType.WORK, workId))

    override val currentFeedLayout: FeedLayout? get() = preferences().latest?.effectiveFeedLayout

    override val feedLayout: Flow<FeedLayout>
        get() = preferences().preferences.map { it.effectiveFeedLayout }.distinctUntilChanged()
}

/** The work Detail reads and stores, as a lazy handle: nothing is built until a work Detail opens. */
val LocalWorkDetailSources = staticCompositionLocalOf<Lazy<WorkDetailSources>?> { null }
