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
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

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

    /**
     * The stored 发现 cards as they are now. The first call of the process takes the cold start's
     * read (the one the splash waited for); every later call (a new 发现 after a warm relaunch in a
     * live process) reads the store again, so it sees what the previous 发现 stored.
     */
    suspend fun storedSnapshot(): DiscoverSnapshot?

    suspend fun storeSnapshot(snapshot: DiscoverSnapshot)

    /**
     * B20: true from a queue read that failed because the Backend refused the current account (the
     * transport's identity re-check refused it too, so the app is a guest now) until the next queue
     * read starts. The feed then restarts as a new guest queue from its first page.
     */
    val guestRestart: StateFlow<Boolean> get() = NO_GUEST_RESTART

    /** The guest restart of [guestRestart] has started. */
    fun guestRestartStarted() {}

    /**
     * Ruling 15: a count that grows when the cards on screen are due a revalidation (after a
     * block, an unblock or an identity change), emitted once no identity check is under way. The
     * first value is the count when collection starts.
     */
    val revalidations: Flow<Long> get() = emptyFlow()

    /** Works refused or withdrawn for the reader: each leaves the shown cards, with no read. */
    val refusedWorks: Flow<String> get() = emptyFlow()
}

/** Sources without a session never restart as a guest. */
private val NO_GUEST_RESTART: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()

/**
 * [DiscoverSources] on the app's Public API access, DataStore and snapshot store. Every read runs
 * on [io]; the resume token travels only inside the queue request body (acceptance criterion 7).
 * [coldStartSnapshot] is the process's first read of the stored cards; only the first
 * [storedSnapshot] uses it.
 */
class PublicDiscoverSources(
    private val api: PublicApiAccess,
    private val transport: () -> SessionTransport,
    override val progressStore: DiscoverProgressStore,
    private val preferenceStore: () -> DevicePreferenceStore,
    private val snapshots: () -> ReaderSnapshotStore,
    private val coldStartSnapshot: Deferred<DiscoverSnapshot?>,
    webOrigin: String,
    private val io: CoroutineDispatcher,
    private val revisions: RevisionBus? = null,
    private val known: (() -> KnownWorks)? = null,
) : DiscoverSources {
    private val coldStartTaken = AtomicBoolean(false)

    private val restart = MutableStateFlow(false)

    override val guestRestart: StateFlow<Boolean> = restart.asStateFlow()

    override fun guestRestartStarted() {
        restart.value = false
    }

    /**
     * The queue carries the current account's credential (B20). When the Backend refuses it and
     * the identity check then refuses the account (ruling 3), the request is not repeated with the
     * account's queue: it fails as a refused queue (409) and raises [guestRestart]. A first load
     * of a queue the account held is answered by the queue session itself with a new guest queue
     * (`guestRecovery`), whose request clears the flag; in every other case (no record of the
     * account, as right after a switch, or a continued list) the 发现 feed restarts as a new guest
     * queue from its first page (DiscoverViewModel). Each queue read clears the flag as it starts.
     */
    override val queue = DiscoverQueueApi { request: DiscoverQueueRequest ->
        restart.value = false
        val memory = known?.invoke()
        val ticket = memory?.begin()
        var carried = false
        transport().reading { client, credential ->
            if (carried && credential == null) {
                restart.value = true
                throw ReadingRequestException(ReadingFailure.CONFLICT, GUEST_RESTART_STATUS)
            }
            carried = credential != null
            client.serveDiscoverQueue(request, credential)
        }.also { page -> page.items.forEach { memory?.remember(ticket, it) } }
    }

    // With a session the card is read as the account (A2b): a blocked author's card answers 404,
    // so the revalidation after a block removes it (ruling 15), as the Web's relay read does.
    override val cards = ContentCardReader { target: ContentTarget ->
        readCard(transport(), target, known?.invoke(), snapshots())
    }

    override val refusedWorks: Flow<String> get() = revisions?.refusedWorks ?: emptyFlow()

    override val revalidations: Flow<Long>
        get() {
            val bus = revisions ?: return emptyFlow()
            return combine(bus.revalidations, transport().identity) { count, identity -> count to identity.checking }
                .filter { (_, checking) -> !checking }
                .map { (count, _) -> count }
                .distinctUntilChanged()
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

        /** A refused account's queue restarts as a guest queue, as a refused queue does. */
        const val GUEST_RESTART_STATUS = 409
    }
}
