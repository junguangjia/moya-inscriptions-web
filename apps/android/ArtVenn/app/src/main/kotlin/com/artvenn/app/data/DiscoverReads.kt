package com.artvenn.app.data

import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTarget
import com.artvenn.model.DiscoverInterestOption
import com.artvenn.model.DiscoverQueueRequest
import com.artvenn.reading.ContentCardReader
import com.artvenn.reading.DevicePreferences
import com.artvenn.reading.DiscoverPreferences
import com.artvenn.reading.DiscoverProgressStore
import com.artvenn.reading.DiscoverQueueApi
import com.artvenn.reading.DiscoverSnapshot
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow

/**
 * What 发现 reads and writes (M11 to M17, M28): the queue and card reads and the interest options
 * on the Public API, the queue record in device storage, the device preferences, and the stored
 * 发现 cards (the cold start's read, then each change).
 */
interface DiscoverSources {
    val queue: DiscoverQueueApi
    val cards: ContentCardReader
    val progressStore: DiscoverProgressStore

    /** The current preferences, then every change. */
    val preferences: Flow<DevicePreferences>

    /** The preferences already read in this process (after the splash), or null. */
    val latestPreferences: DevicePreferences?

    /** The 隐私政策 page on the Web origin (D26), or null when no Web origin is configured. */
    val privacyPolicyUrl: String?

    /** `GET v1/community/discover/interests`; failures are thrown. */
    suspend fun interestOptions(): List<DiscoverInterestOption>

    suspend fun setDiscoverPreferences(preferences: DiscoverPreferences)

    suspend fun storedSnapshot(): DiscoverSnapshot?

    suspend fun storeSnapshot(snapshot: DiscoverSnapshot)
}

/**
 * [DiscoverSources] on the app's Public API access, DataStore and snapshot store. Every read runs
 * on [io]; the resume token travels only inside the queue request body (acceptance criterion 7).
 */
class PublicDiscoverSources(
    private val api: PublicApiAccess,
    override val progressStore: DiscoverProgressStore,
    private val preferenceStore: () -> DevicePreferenceStore,
    private val snapshots: () -> ReaderSnapshotStore,
    private val coldStartSnapshot: Deferred<DiscoverSnapshot?>,
    webOrigin: String,
    private val io: CoroutineDispatcher,
) : DiscoverSources {
    private val coldStartTaken = AtomicBoolean(false)

    override val queue = DiscoverQueueApi { request: DiscoverQueueRequest ->
        api.reading(io) { it.serveDiscoverQueue(request) }
    }

    override val cards = ContentCardReader { target: ContentTarget ->
        api.reading<ContentCard>(io) { it.contentCard(target.type, target.id) }
    }

    override val preferences: Flow<DevicePreferences> get() = preferenceStore().preferences

    override val latestPreferences: DevicePreferences? get() = preferenceStore().latest

    override val privacyPolicyUrl: String? = webOrigin.takeIf { it.isNotEmpty() }?.let { it + PRIVACY_PATH }

    override suspend fun interestOptions(): List<DiscoverInterestOption> = api.reading(io) { it.interestOptions().options }

    override suspend fun setDiscoverPreferences(preferences: DiscoverPreferences) {
        preferenceStore().setDiscover(preferences)
    }

    /**
     * The cold start's read the first time; a 发现 feed rebuilt later in the process (a product
     * access reload, N16) reads the stored cards as they are now.
     */
    override suspend fun storedSnapshot(): DiscoverSnapshot? =
        if (coldStartTaken.compareAndSet(false, true)) coldStartSnapshot.await() else snapshots().readDiscover()

    override suspend fun storeSnapshot(snapshot: DiscoverSnapshot) {
        snapshots().writeDiscover(snapshot)
    }

    private companion object {
        /** apps/web/features/authors/discover-interest-card.tsx (`/policies/privacy`). */
        const val PRIVACY_PATH = "/policies/privacy"
    }
}
