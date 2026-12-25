package com.artvenn.app.data

import com.artvenn.model.CatalogDetail
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.FeedLayout
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * The reads and stored copies of Catalog Detail (M22, M28, M33): `getCatalogById` on the Public
 * API, the opened Details in the reader's snapshot store, the device history (N12) and the feed
 * layout that chooses the Detail composition (书法模式 or 正常模式, M09).
 */
interface DetailSources {
    /** The record; failures arrive as [com.artvenn.reading.ReadingRequestException]. */
    suspend fun read(catalogId: String): CatalogDetail

    suspend fun stored(catalogId: String): CatalogDetail?

    suspend fun store(detail: CatalogDetail)

    /** Drop the stored copy of a record that answered 404. */
    suspend fun forget(catalogId: String)

    /**
     * Record the record in the device history: it is shown from its own read (N12). False when the
     * device refused the write (the history is unchanged).
     */
    suspend fun recordOpened(catalogId: String): Boolean

    /** The layout known now (null before the preferences were first read), then every change. */
    val currentFeedLayout: FeedLayout?
    val feedLayout: Flow<FeedLayout>
}

/** [DetailSources] on the app's Public API access, snapshot store and preference store. */
class PublicDetailSources(
    private val api: PublicApiAccess,
    private val snapshots: () -> ReaderSnapshotStore,
    private val preferences: () -> DevicePreferenceStore,
    private val history: () -> DeviceHistoryStore,
    private val io: CoroutineDispatcher,
    private val known: KnownWorks? = null,
) : DetailSources {
    override suspend fun read(catalogId: String): CatalogDetail {
        val ticket = known?.begin()
        val result = api.reading(io) { it.catalogDetail(catalogId) }
        if (result.id == catalogId) known?.remember(ticket, result)
        return result
    }

    override suspend fun stored(catalogId: String): CatalogDetail? = snapshots().readDetail(catalogId)

    override suspend fun store(detail: CatalogDetail) {
        snapshots().writeDetail(detail)
    }

    override suspend fun forget(catalogId: String) {
        known?.withdraw(ContentTarget(ContentTargetType.CATALOG, catalogId))
        snapshots().removeDetail(catalogId)
    }

    override suspend fun recordOpened(catalogId: String): Boolean =
        history().record(ContentTarget(ContentTargetType.CATALOG, catalogId))

    override val currentFeedLayout: FeedLayout? get() = preferences().latest?.effectiveFeedLayout

    override val feedLayout: Flow<FeedLayout>
        get() = preferences().preferences.map { it.effectiveFeedLayout }.distinctUntilChanged()
}
