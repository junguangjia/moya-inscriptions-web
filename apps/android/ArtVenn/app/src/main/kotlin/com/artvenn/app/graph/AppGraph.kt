package com.artvenn.app.graph

import android.content.Context
import com.artvenn.app.messages.MessageSources
import com.artvenn.app.messages.InboxAvatarWarmup
import com.artvenn.app.messages.LocalInbox
import com.artvenn.app.data.RecentLists
import com.artvenn.app.storage.CachePressure
import com.artvenn.app.storage.StorageFiles
import com.artvenn.app.messages.PublicMessageSources
import com.artvenn.app.messages.SupportSources
import com.artvenn.app.discussion.DiscussionSources
import com.artvenn.app.discussion.PublicDiscussionSources
import com.artvenn.app.discussion.PublicThreadSources
import com.artvenn.app.discussion.ThreadSources
import com.artvenn.app.editorial.EditorialSources
import android.os.SystemClock
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import coil3.decode.Decoder
import com.artvenn.app.data.AccountSettingsSources
import com.artvenn.app.data.AvatarSaves
import com.artvenn.app.data.FileAvatarSaveStore
import com.artvenn.app.data.OwnHeaderBoxes
import com.artvenn.app.data.ProfileMediaSources
import com.artvenn.app.data.ProfileNotice
import com.artvenn.app.data.PublicAvatarSaveRequests
import com.artvenn.app.data.PublicProfileMediaSources
import com.artvenn.app.media.PlatformPhotoTools
import com.artvenn.app.media.ProfilePhotoTools
import android.net.ConnectivityManager
import android.net.Network
import com.artvenn.app.data.CommunitySources
import com.artvenn.app.data.PublicAccountSettingsSources
import com.artvenn.app.data.CredentialFiles
import com.artvenn.app.data.FileCredentialPersistence
import com.artvenn.app.data.KeystoreCredentialCipher
import com.artvenn.app.data.PublicSessionGateway
import com.artvenn.app.data.PublicSignInSources
import com.artvenn.app.publishing.FilePublishingRecovery
import com.artvenn.app.publishing.PlatformPublishingPhotoStore
import com.artvenn.app.publishing.PublicPublishingSources
import com.artvenn.app.publishing.PublishingSources
import com.artvenn.app.data.SessionTransport
import com.artvenn.app.data.SignInSources
import com.artvenn.app.data.ContentActions
import com.artvenn.app.data.ContentActionsHandle
import com.artvenn.app.data.DataStoreDiscoverProgressStore
import com.artvenn.app.BuildConfig
import com.artvenn.app.appeal.RestrictedAppealSources
import com.artvenn.app.data.DetailSources
import com.artvenn.app.data.DeviceFavoritesStore
import com.artvenn.app.data.DeviceHistoryStore
import com.artvenn.app.data.DevicePreferenceStore
import com.artvenn.app.data.DiscoverSources
import com.artvenn.app.data.KnownWorks
import com.artvenn.app.data.ListSources
import com.artvenn.app.data.PostReads
import com.artvenn.app.data.ProductAccessGate
import com.artvenn.app.data.ProfileSources
import com.artvenn.app.data.PublicProfileSources
import com.artvenn.app.data.PublicApiAccess
import com.artvenn.app.data.PublicCommunitySources
import com.artvenn.app.data.PublicCatalogSearch
import com.artvenn.app.data.PublicDetailSources
import com.artvenn.app.data.PublicDiscoverSources
import com.artvenn.app.data.PublicListSources
import com.artvenn.app.data.PublicSettingsSources
import com.artvenn.app.data.PublicWorkDetailSources
import com.artvenn.app.data.ReaderCaches
import com.artvenn.app.data.ReaderSnapshotStore
import com.artvenn.app.data.TimelineDirectory
import com.artvenn.app.data.SettingsSources
import com.artvenn.app.data.SnapshotDeviceFavoritesStore
import com.artvenn.app.data.SnapshotDeviceHistoryStore
import com.artvenn.app.data.PublicUserPageSources
import com.artvenn.app.data.OwnedDiscoverProgressStore
import com.artvenn.app.data.RevisionBus
import com.artvenn.app.data.SessionLifecycle
import com.artvenn.app.data.SocialState
import com.artvenn.app.data.reading
import com.artvenn.app.data.UserPageSources
import com.artvenn.app.data.WorkDetailChange
import com.artvenn.app.data.WorkDetailSources
import com.artvenn.app.media.ImagePipeline
import com.artvenn.app.media.LivePhotoRemote
import com.artvenn.app.media.OwnerWorkImageFetcherFactory
import com.artvenn.reading.CatalogSearchApi
import com.artvenn.reading.DiscoverProgressStore
import com.artvenn.reading.DiscoverSnapshot
import com.artvenn.reading.ProductAccessApi
import com.artvenn.reading.ReaderIdentity
import com.artvenn.reading.account.AccountSessions
import com.artvenn.reading.account.AuthBuild
import com.artvenn.reading.account.CredentialCipher
import com.artvenn.reading.account.CredentialStore
import com.artvenn.reading.account.PublicSessionState
import com.artvenn.reading.account.SessionGateway
import com.artvenn.reading.social.DeviceFavoritesStorage
import com.artvenn.reading.social.FavoriteMergeApi
import com.artvenn.reading.social.FavoriteMergeEvent
import com.artvenn.reading.social.FavoriteMergeRunner
import com.artvenn.model.GuestFavoriteMerge
import com.artvenn.reading.DeviceFavorites
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The app's dependencies, each created on first use (P5): nothing here runs at process start.
 * Content and image caches are scoped to the reader identity: `guest`, or the current account's
 * id (A2b ruling 4); the device favorites belong to the device (the guest identity's store). [network] is the
 * production configuration unless a test supplies a request observer and a fake network;
 * [imageDecoders] lets a JVM test decode without the platform's ImageDecoder. [webOrigin] is the
 * Web origin of policy and share links (D26); empty hides them. [credentialCipher] seals stored
 * credentials (the Android Keystore key in the app; a JVM test passes a software cipher).
 */
class AppGraph(
    context: Context,
    private val network: NetworkConfig = NetworkConfig(),
    private val webOrigin: String = BuildConfig.WEB_ORIGIN,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val imageDecoders: List<Decoder.Factory> = emptyList(),
    private val credentialCipher: () -> CredentialCipher = { KeystoreCredentialCipher() },
) {
    private val appContext: Context = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + io)

    private val readerIdentityState = MutableStateFlow(ReaderIdentity.GUEST)

    /** The reader identity the caches belong to: the current account's id, or `guest`. */
    val readerIdentities: StateFlow<String> = readerIdentityState.asStateFlow()

    val readerIdentity: String get() = readerIdentityState.value

    /** The one DataStore Preferences file: preferences, interests and Discover queue progress. */
    private val dataStore: DataStore<Preferences> by lazy {
        PreferenceDataStoreFactory.create(
            scope = CoroutineScope(SupervisorJob() + io),
            // DataStore resolves the file on its own (IO) scope, never on the main thread.
            produceFile = { appContext.preferencesDataStoreFile(PREFERENCES_FILE) },
        )
    }

    val preferenceStore: DevicePreferenceStore by lazy { DevicePreferenceStore(dataStore, io) }

    /** The one device queue slot, tagged with the account that owns it (A2b B20). */
    val discoverProgressStore: DiscoverProgressStore by lazy {
        OwnedDiscoverProgressStore(
            DataStoreDiscoverProgressStore(dataStore, io),
            owner = { sessionTransportHandle.value.identity.value.accountId },
            io = io,
        )
    }

    /** The single OkHttp client and the two Ktor clients on it. */
    val networkStack: NetworkStack by lazy { NetworkStack(appContext, network) }

    /**
     * Public API reads; with no configured origin every read is unavailable. A read refused with
     * 401 or 403 reaches the product access gate (creating it on the first refusal).
     */
    val publicApi: PublicApiAccess by lazy {
        PublicApiAccess(
            onRefused = { status -> productAccessHandle.value.onRefused(status) },
            client = { networkStack.publicApi },
        )
    }

    /** Whether the product activity is in the foreground (started), set by [setForeground]. */
    private val foreground = AtomicBoolean(false)

    private val accessGates = MutableStateFlow<ProductAccessGate?>(null)

    /** The product access gate once a refusal created it (N16), else null: the shell shows the product. */
    val productAccessGate: StateFlow<ProductAccessGate?> = accessGates.asStateFlow()

    /**
     * The product access watcher (N16), created by the first read refused with 401 or 403, never at
     * launch (P5). Its question (`getProductAccess`) is read and decoded on [io] and is never itself
     * reported as a refusal.
     */
    val productAccessHandle: Lazy<ProductAccessGate> = lazy {
        ProductAccessGate(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            // With a session the answer is this account's standing (B17).
            api = ProductAccessApi { sessionTransportHandle.value.read { api, credential -> api.productAccess(credential) } },
            isForeground = foreground::get,
            onReload = {
                forgetProductMemory()
                recentListsHandle.value.invalidate()
                val ticket = localInbox.invalidate()
                scope.launch { localInbox.clear(ticket) }
            },
            sessionHeld = { sessionTransportHandle.isInitialized() && sessionTransportHandle.value.identity.value.accountId != null },
        ).also { accessGates.value = it }
    }

    /**
     * The activity came to the foreground or left it (not for a configuration change). Coming back
     * lets an existing product access gate ask again (N16); nothing is created here.
     */
    fun setForeground(visible: Boolean) {
        val was = foreground.getAndSet(visible)
        if (!visible) {
            if (was && avatarSavesHandle.isInitialized()) avatarSavesHandle.value.pause()
            if (was && communityInboxHandle.isInitialized()) {
                communityInboxHandle.value.previews.clear()
                localInbox.leaveForeground()
            }
            return
        }
        if (was) return
        if (productAccessHandle.isInitialized()) productAccessHandle.value.onForeground()
        if (sessionLifecycleHandle.isInitialized()) sessionLifecycleHandle.value.onForeground()
        // A2b ruling 23: the avatar save resumes on every return to the foreground.
        if (avatarSavesHandle.isInitialized()) avatarSavesHandle.value.resume()
    }

    /**
     * A product access reload (N16, the Web's full reload): drops what this process holds in memory
     * from earlier reads (known works, post authors and bodies, kept profiles). Device storage, the
     * snapshots and the image caches stay, as the browser's storage does.
     */
    private fun forgetProductMemory() {
        if (knownWorksHandle.isInitialized()) knownWorks.clear()
        if (postReadsHandle.isInitialized()) postReadsHandle.value.clear()
        if (profileSourcesHandle.isInitialized()) profileSourcesHandle.value.forgetAllAuthors()
        if (editorialSourcesHandle.isInitialized()) editorialSourcesHandle.value.clearReader()
        if (threadSourcesHandle.isInitialized()) threadSourcesHandle.value.clearThreadMemory()
        if (communityInboxHandle.isInitialized()) communityInboxHandle.value.previews.clear()
    }

    private val pipelines = HashMap<String, Lazy<ImagePipeline>>()

    /**
     * The image pipeline of [identity], as a handle the composition holds, so the image stack is
     * built only when an image loads.
     */
    fun imagePipelineHandleFor(identity: String): Lazy<ImagePipeline> = synchronized(pipelines) {
        pipelines.getOrPut(identity) {
            lazy {
                ImagePipeline(
                    context = appContext,
                    readerIdentity = identity,
                    activeReader = { this@AppGraph.readerIdentity },
                    backendOrigin = network.origin,
                    allowCleartext = network.allowCleartext,
                    httpClient = { networkStack.imageHttp },
                    // Test interceptors and request observers must retain complete visibility.
                    platformDisplay = network.interceptors.isEmpty() && network.observer == null &&
                        network.transportObserver == null && imageDecoders.isEmpty(),
                    observation = networkStack.observation,
                    decoders = imageDecoders,
                    ownerWorkImageFetcher = OwnerWorkImageFetcherFactory(appContext.cacheDir) { sessionTransportHandle.value },
                    livePhotoRemote = LivePhotoRemote(
                        anonymousHttp = { networkStack.publicApiHttp },
                        transport = { sessionTransportHandle.value },
                        io = io,
                        expectedAccountId = identity.takeUnless { it == ReaderIdentity.GUEST },
                        readerIsCurrent = { identity == readerIdentity },
                    ),
                ).also { it.pressure = cachePressure }
            }
        }
    }

    /** The current reader identity's image pipeline handle. */
    val imagePipelineHandle: Lazy<ImagePipeline> get() = imagePipelineHandleFor(readerIdentity)
    val imagePipeline: ImagePipeline get() = imagePipelineHandle.value

    private val snapshotStores = HashMap<String, ReaderSnapshotStore>()

    /** The content snapshots of [identity] (`filesDir/reader/<identity>/`), opened on first use. */
    fun snapshotsFor(identity: String): ReaderSnapshotStore = synchronized(snapshotStores) {
        snapshotStores.getOrPut(identity) {
            ReaderSnapshotStore({ ReaderSnapshotStore.directory(appContext.filesDir, identity) }, io, activeReader = { readerIdentity }).also { it.pressure = cachePressure }
        }
    }

    /** The current reader identity's snapshots. */
    val snapshots: ReaderSnapshotStore get() = snapshotsFor(readerIdentity)

    /** The reads and first-page snapshots of 碑刻 and 书帖, created when one of them first opens. */
    val listSourcesHandle: Lazy<ListSources> = lazy {
        PublicListSources(publicApi, { snapshots }, io, transport = { sessionTransportHandle.value })
    }
    val listSources: ListSources by listSourcesHandle

    /** The Search read, created when Search first opens. */
    val catalogSearchHandle: Lazy<CatalogSearchApi> = lazy { PublicCatalogSearch(publicApi, io) }

    /**
     * The device history (N12), a file of the current reader identity's snapshots (each account
     * keeps its own, plus the guest list; A2b ruling 13), created on first use.
     */
    val deviceHistoryHandle: Lazy<DeviceHistoryStore> = lazy { SnapshotDeviceHistoryStore { snapshots } }

    /**
     * The device favorites (N10), owned by the device: a file of the guest identity's snapshots,
     * whoever is signed in (A2b ruling 11 merges them into an account). Created on first use: by
     * the 用户 收藏 tab, a favorite toggle or a merge.
     */
    val deviceFavoritesHandle: Lazy<DeviceFavoritesStore> = lazy {
        SnapshotDeviceFavoritesStore { snapshotsFor(ReaderIdentity.GUEST) }
    }

    /**
     * Share and device favorites (N09, N10, N13) and the feedback region's toasts, created when a
     * post row, a Detail row or a refused history write first asks (the feedback region only
     * watches [ContentActionsHandle.built], so launch builds nothing); it builds nothing else until used: the device favorites are read
     * when a 收藏 button first shows, the guest state only by a Detail's actions.
     */
    val contentActionsHandle: ContentActionsHandle = ContentActionsHandle {
        ContentActions(
            store = { deviceFavoritesHandle.value },
            readState = { target -> publicApi.reading(io) { it.contentState(target.type, target.id) } },
            webOrigin = webOrigin,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            clock = SystemClock::elapsedRealtime,
            onRetryMerge = { sessionLifecycleHandle.value.check() },
            onAccountUndo = { socialStateHandle.value.undoUnfavorite() },
            onRetryAvatar = { avatarSavesHandle.value.retry() },
        )
    }

    /**
     * The signed-in social state (A2b B21, B24 to B26): the per-content states, the post headers,
     * follow and block. Created when a post, card, Detail row or profile first asks; it reads
     * nothing until a surface composes, and nothing while the identity is being checked.
     */
    val socialStateHandle: Lazy<SocialState> = lazy {
        SocialState(
            transport = { sessionTransportHandle.value },
            revisions = revisions,
            feedback = { contentActionsHandle.value },
            forgetAuthor = ::forgetBlockedAuthor,
            profiles = { profileSourcesHandle.value },
            reportRefusal = { publicApi.reportFailure(it) },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        )
    }

    /**
     * A blocked author (B26): their works held in this process and their stored work Details and
     * 发现 cards (whichever process stored them; the bounded store is scanned on the IO dispatcher)
     * no longer seed Detail or post bodies, and their kept profile is dropped.
     */
    private suspend fun forgetBlockedAuthor(authorId: String) {
        recentListsHandle.value.clear()
        localInbox.clear()
        if (postReadsHandle.isInitialized()) postReadsHandle.value.forgetAuthor(authorId)
        else profileSourcesHandle.value.forgetAuthor(authorId)
        val held = knownWorks.forgetAuthor(authorId)
        val store = snapshots
        held.forEach { store.removeWork(it) }
        val stored = store.forgetAuthor(authorId)
        if (postReadsHandle.isInitialized()) postReadsHandle.value.forgetBodies((held + stored).distinct())
    }

    /** The 用户 guest page's device lists and card reads, created when the 用户 destination first opens. */
    val userPageSourcesHandle: Lazy<UserPageSources> = lazy {
        PublicUserPageSources(
            transport = { sessionTransportHandle.value },
            favoritesStore = { deviceFavoritesHandle.value },
            historyStore = { deviceHistoryHandle.value },
            preferences = { preferenceStore },
            revisions = revisions,
            known = knownWorks,
            profiles = { profileSourcesHandle.value }, readerIdentity = { readerIdentity }, snapshots = { snapshots },
            recent = recentListsHandle.value,
        )
    }

    /** The Detail read, the opened Details and the feed layout, created when a Detail first opens. */
    /** The discussion source first binds only when the reader opens an actual Detail discussion. */
    internal val discussionSourcesHandle: Lazy<DiscussionSources> = lazy {
        PublicDiscussionSources(
            publicApi, { sessionTransportHandle.value }, io, com.artvenn.app.discussion.DiscussionDraftStore(localInbox, scope),
        )
    }

    private val workDetailChanges by lazy { MutableSharedFlow<WorkDetailChange>() }

    /** Created only by the exposed topic tab in the normal app shell. */
    internal val publishingSourcesHandle: Lazy<PublicPublishingSources> = lazy {
        PublicPublishingSources(
            sessionTransportHandle.value,
            FilePublishingRecovery(java.io.File(appContext.noBackupFilesDir, "standard-publishing"), io),
            PlatformPublishingPhotoStore(appContext, io),
            PlatformPublishingPhotoStore(appContext, io, temporary = true),
            networkStack.publishingDirectParts,
            onContentChanged = { actor, workId ->
                revisions.bump()
                workDetailChanges.emit(WorkDetailChange(workId, actor.id, actor.revision))
            },
            onWithdrawn = { actor, workId ->
                if (actor.id == readerIdentity && actor.revision == sessionTransportHandle.value.identity.value.revision) {
                    val store = snapshotsFor(actor.id)
                    knownWorks.forget(workId)
                    // Only the lists that may show this work drop it: no broad card revalidation.
                    recentListsHandle.value.invalidateWorkLists()
                    revisions.refuseWork(workId)
                    store.removeWork(workId)
                    workDetailChanges.emit(WorkDetailChange(workId, actor.id, actor.revision))
                }
            },
        )
    }

    internal val threadSourcesHandle: Lazy<ThreadSources> = lazy {
        PublicThreadSources(publicApi, { sessionTransportHandle.value }, io, scope, revisions.revalidations, knownWorks)
    }

    /** Public text updates are independent of reader caches. Never put live media or counts here. */
    internal val publicDirectoryStore by lazy {
        ReaderSnapshotStore({ java.io.File(appContext.noBackupFilesDir, "public-timeline") }, io).also { it.pressure = cachePressure }
    }

    /** The published reader and timeline must stay lazy at startup. */
    internal val editorialSourcesHandle: Lazy<EditorialSources> = lazy {
        EditorialSources(
            publicApi, { sessionTransportHandle.value }, io, revisions.contentRevision, publicDirectoryStore,
            bundledDirectory = { appContext.assets.open(TimelineDirectory.ASSET) }, snapshots = { snapshots },
        )
    }

    val detailSourcesHandle: Lazy<DetailSources> = lazy {
        PublicDetailSources(publicApi, { snapshots }, { preferenceStore }, { deviceHistoryHandle.value }, io, knownWorks)
    }

    /** The works received in this process (post body reads, work Details), for instant work Details. */
    private val knownWorksHandle: Lazy<KnownWorks> = lazy { KnownWorks(reader = { sessionTransportHandle.value.identity.value }) }
    private val knownWorks: KnownWorks by knownWorksHandle

    /** The work Detail read and kept copies, created when a work Detail first opens. */
    val workDetailSourcesHandle: Lazy<WorkDetailSources> = lazy {
        PublicWorkDetailSources(
            community = { communitySourcesHandle.value },
            transport = { sessionTransportHandle.value },
            known = knownWorks,
            snapshots = { snapshots },
            preferences = { preferenceStore },
            history = { deviceHistoryHandle.value },
            workChanges = workDetailChanges,
            onRefused = { workId ->
                if (sessionTransportHandle.value.identity.value.accountId != null) recentListsHandle.value.invalidateWorkLists()
                revisions.refuseWork(workId)
            },
        )
    }

    val readerCaches: ReaderCaches by lazy {
        ReaderCaches(
            filesDir = { appContext.filesDir },
            cacheDir = { appContext.cacheDir },
            openSnapshots = { identity -> synchronized(snapshotStores) { snapshotStores[identity] } },
            openPipeline = { identity ->
                synchronized(pipelines) { pipelines[identity] }?.takeIf { it.isInitialized() }?.value
            },
            io = io,
        )
    }

    /**
     * The cold start's session (criterion 5): the stored current account and its public profile,
     * read without the cipher and without the network, make the reader identity and the
     * transport's first identity (shown at once, cache-first) before the first frame.
     */
    val startupSession: Deferred<Unit> by lazy {
        scope.async(start = CoroutineStart.LAZY) {
            val stored = publicSession.await()
            readerIdentityState.compareAndSet(ReaderIdentity.GUEST, stored.currentAccountId ?: ReaderIdentity.GUEST)
            sessionTransportHandle.value.load()
        }
    }

    /**
     * The stored 发现 cards of the starting reader identity, read once per process off the main
     * thread. The cold start waits for it (within its bound) so the first frame can show cached
     * cards, and the process's first 发现 feed restores from the same read; a later 发现 (a warm
     * relaunch) reads the store again.
     */
    val discoverSnapshot: Deferred<DiscoverSnapshot?> by lazy {
        scope.async(start = CoroutineStart.LAZY) {
            startupSession.await()
            snapshots.readDiscover()
        }
    }

    /** The reads, stores and preferences of 发现, created when the 发现 panel first composes. */
    val discoverSourcesHandle: Lazy<DiscoverSources> = lazy {
        PublicDiscoverSources(
            api = publicApi,
            transport = { sessionTransportHandle.value },
            progressStore = discoverProgressStore,
            preferenceStore = { preferenceStore },
            snapshots = { snapshots },
            coldStartSnapshot = discoverSnapshot,
            known = { knownWorks },
            webOrigin = webOrigin.trim().trimEnd('/'),
            io = io,
            revisions = revisions,
        )
    }
    val discoverSources: DiscoverSources by discoverSourcesHandle

    /** The community reads (authors and works), created when the first of them is needed. */
    val communitySourcesHandle: Lazy<CommunitySources> = lazy { PublicCommunitySources(publicApi, io) }

    /**
     * The author and body reads of work posts, created when a work post's header or body first
     * asks. Its answers are applied on the main thread; the reads run on [io].
     */
    val postReadsHandle: Lazy<PostReads> = lazy {
        PostReads(
            communitySourcesHandle.value, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            knownWorks, profiles = { profileSourcesHandle.value },
        )
    }

    /** The profile reads (author, lists, people) and the feed layout, created when a profile first opens. */
    val profileSourcesHandle: Lazy<ProfileSources> = lazy {
        PublicProfileSources(
            { sessionTransportHandle.value }, { preferenceStore },
            recent = recentListsHandle.value,
            displays = com.artvenn.app.data.DisplayProfiles(
                { appContext.filesDir }, { readerIdentity }, { sessionTransportHandle.value.identity.value },
                network.origin.orEmpty(), io, revision = { revisions.revision.value }, scope = scope,
            ),
        )
    }

    /** The preferences, interest options and policy links of Settings, created when Settings first opens. */
    val settingsSourcesHandle: Lazy<SettingsSources> = lazy {
        PublicSettingsSources(publicApi, { preferenceStore }, webOrigin, io)
    }

    /**
     * The account part of Settings (A2b B28): created when Settings first opens; the session
     * transport it reaches exists from the cold start's session read.
     */
    val accountSettingsSourcesHandle: Lazy<AccountSettingsSources> = lazy {
        PublicAccountSettingsSources(publicApi, { sessionTransportHandle.value }, revisions, io, avatarSavesHandle.value.saving)
    }

    // A2b profile media (B30 to B32, B06; rulings 21 to 24). Nothing here runs before the first
    // frame: the avatar save is created and resumed only after it ([afterFirstFrame]).

    /** The own header as last laid out by the own profile (ruling 24). */
    val ownHeaderBoxes: OwnHeaderBoxes = OwnHeaderBoxes()

    /** The avatar intents in app-private files (`filesDir/avatar-save/`), never the credential store. */
    private val avatarSaveStore: FileAvatarSaveStore by lazy {
        FileAvatarSaveStore({ FileAvatarSaveStore.directory(appContext.filesDir) }, io)
    }

    /**
     * The durable avatar save (ruling 23), created on first use; it starts reading and resuming the
     * current account's intent once the first frame is on screen.
     */
    val avatarSavesHandle: Lazy<AvatarSaves> = lazy {
        AvatarSaves(
            store = avatarSaveStore,
            requests = PublicAvatarSaveRequests({ sessionTransportHandle.value }, avatarSaveStore::png) { publicApi.reportFailure(it) },
            identity = sessionTransportHandle.value.identity,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            isForeground = foreground::get,
            onStatus = { status ->
                // The feedback bar is created only when there is a status to show.
                if (status != null || contentActionsHandle.isInitialized()) contentActionsHandle.value.setAvatarStatus(status)
            },
            onSaved = { accountId, selectedIsCurrent ->
                forgetOwnProfile(accountId)
                revisions.bump()
                contentActionsHandle.value.showProfile(if (selectedIsCurrent) ProfileNotice.AVATAR_CHANGED else ProfileNotice.AVATAR_ELSEWHERE)
            },
        ).also { saves -> if (firstFrame.isCompleted) startAvatarSaves(saves) }
    }

    private val photoTools: ProfilePhotoTools by lazy { PlatformPhotoTools(appContext, io) }

    /** What the profile editors reach, created when an editor or an own entry first asks. */
    val profileMediaSourcesHandle: Lazy<ProfileMediaSources> = lazy {
        PublicProfileMediaSources(
            transport = { sessionTransportHandle.value },
            avatars = { avatarSavesHandle.value },
            photoTools = { photoTools },
            revisions = revisions,
            feedback = { contentActionsHandle.value },
            forgetOwn = ::forgetOwnProfile,
            headers = ownHeaderBoxes,
            reportRefusal = { publicApi.reportFailure(it) },
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        )
    }

    /** The own profile changed: its kept copy is dropped so every surface reads it again. */
    private fun forgetOwnProfile(accountId: String) {
        if (postReadsHandle.isInitialized()) postReadsHandle.value.forgetAuthor(accountId)
        else profileSourcesHandle.value.forgetAuthor(accountId)
    }

    private val avatarSavesStarted = AtomicBoolean(false)
    private val avatarAccountWatched = AtomicBoolean(false)

    /**
     * After the first frame (criterion 5, ruling 23): a signed-in launch reads and resumes its
     * avatar intent; a guest launch builds nothing, and only waits for an account: the first sign-in
     * (or a stored account read later) starts the avatar save, so a pending intent resumes on its
     * confirmation, on each return to the foreground and on connectivity without any surface
     * having asked for it.
     */
    private val pendingDeletion by lazy {
        com.artvenn.app.data.PendingDeletion(
            java.io.File(appContext.noBackupFilesDir, "pending-cleanup"),
            listOf(
                { account ->
                    val erased = readerCaches.clear(account)
                    synchronized(snapshotStores) { snapshotStores.remove(account) }
                    synchronized(pipelines) { pipelines.remove(account) }
                    erased
                },
                { _ -> recentListsHandle.value.clear() },
                { account -> localInbox.eraseDeleted(account) },
                { account -> articleDraftFiles.eraseDeleted(account) },
                { account -> avatarSaveStore.eraseDeleted(account) },
                { account -> publishingSourcesHandle.value.eraseDeleted(account); true },
            ),
        )
    }

    fun afterFirstFrame() {
        cachePressure.start()
        scope.launch(io) {
            // Complete any article-only receipts left by versions before shared cleanup.
            pendingDraftDeletion.resume()
            pendingDeletion.resume()
        }
        val signedIn = sessionTransportHandle.isInitialized() && sessionTransportHandle.value.identity.value.accountId != null
        if (avatarSavesHandle.isInitialized() || signedIn) {
            startAvatarSaves(avatarSavesHandle.value)
        } else if (sessionTransportHandle.isInitialized()) {
            watchForAccount(sessionTransportHandle.value)
        }
    }

    /** Starts the avatar save once [transport] holds an account (after the first frame only). */
    private fun watchForAccount(transport: SessionTransport) {
        if (avatarSavesStarted.get() || !avatarAccountWatched.compareAndSet(false, true)) return
        // Dispatched (not immediate): it may be called while the transport itself is being built.
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            transport.identity.first { it.accountId != null }
            startAvatarSaves(avatarSavesHandle.value)
        }
    }

    private fun startAvatarSaves(saves: AvatarSaves) {
        if (!avatarSavesStarted.compareAndSet(false, true)) return
        saves.start()
        watchConnectivity(saves)
    }

    /** Connectivity regained while in the foreground resumes the avatar save (ruling 23). */
    private fun watchConnectivity(saves: AvatarSaves) {
        val manager = appContext.getSystemService(ConnectivityManager::class.java) ?: return
        val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            manager.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        main.launch { saves.resume() }
                    }
                },
            )
        } catch (_: RuntimeException) {
            // Without connectivity callbacks the foreground return and the backoff still resume it.
        }
    }

    // A2b sessions (rulings 1 to 3, B09, B10). Nothing here runs before it is first used: the
    // first frame may read only [publicSession] (no cipher, no network; criterion 5).

    private val credentialPersistence: FileCredentialPersistence by lazy {
        FileCredentialPersistence({ CredentialFiles.store(appContext) }, io)
    }

    /**
     * The stored current account and its public profile, read once off the main thread without
     * the cipher. Unreadable bytes read as signed out.
     */
    val publicSession: Deferred<PublicSessionState> by lazy {
        scope.async(start = CoroutineStart.LAZY) {
            val bytes = try {
                credentialPersistence.read()
            } catch (_: java.io.IOException) {
                null
            }
            CredentialStore.readPublic(bytes, Dispatchers.Default)
        }
    }

    /** The encrypted, account-scoped credential store with its one serialized writer (B09). */
    val credentialStore: CredentialStore by lazy {
        CredentialStore(credentialPersistence, credentialCipher(), { UUID.randomUUID().toString() }, Dispatchers.Default) {
            recentListsHandle.value.clear()
            localInbox.forgetLogin()
        }
    }

    private val cachePressure: CachePressure by lazy {
        CachePressure(
            scope, { StorageFiles(appContext.filesDir, appContext.cacheDir, appContext.noBackupFilesDir) },
            { readerIdentity }, ::snapshotsFor, { localInbox.reclaim() },
        )
    }

    internal val recentListsHandle: Lazy<RecentLists> = lazy {
        val key by lazy { LocalInbox.secret("artvenn.recent-lists.v1") }
        RecentLists(
            java.io.File(appContext.noBackupFilesDir, "local-inbox/summaries"),
            network.origin.orEmpty(), { sessionTransportHandle.value.identity.value },
            { credentialStore.snapshots.value?.current?.takeIf { it.accountId == readerIdentity }?.entryId },
            { foreground.get() && appContext.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == false },
            { LocalInbox.time(appContext) }, KeystoreCredentialCipher { key }, scope, io,
            onWrite = { cachePressure.privateWrite() },
            canStore = { cachePressure.canStorePrivate() },
            eraseKey = {
                java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                    .deleteEntry("artvenn.recent-lists.v1")
            },
        )
    }

    internal val storageHandle = lazy {
        com.artvenn.app.storage.DeviceStorage(appContext, readerCaches, { readerIdentity }, io) {
            val lists = recentListsHandle.value.clear()
            localInbox.clear() && lists
        }
    }

    internal val localInbox: LocalInbox by lazy {
        LocalInbox.create(appContext, network.origin.orEmpty()) { account ->
            credentialStore.snapshots.value?.current?.takeIf { it.accountId == account }?.entryId
        }.also {
            it.onCacheWrite = cachePressure::privateWrite
            it.mayWriteCache = cachePressure::canStorePrivate
        }
    }

    // Article input lives in the private drafts area and follows the current login.
    internal val articleDraftFiles: com.artvenn.app.article.ArticleDraftFiles by lazy {
        com.artvenn.app.article.ArticleDraftFiles.create(appContext, network.origin.orEmpty()) { account ->
            credentialStore.snapshots.value?.current?.takeIf { it.accountId == account }?.entryId
        }
    }

    private val pendingDraftDeletion by lazy {
        com.artvenn.app.data.PendingDeletion(
            java.io.File(appContext.noBackupFilesDir, "pending-article-cleanup"),
            listOf({ account -> articleDraftFiles.eraseDeleted(account) }),
        )
    }

    private val sessionGateway: SessionGateway by lazy { PublicSessionGateway(publicApi, io) }

    val accountSessions: AccountSessions by lazy { AccountSessions(credentialStore, sessionGateway) }

    private val communityInboxHandle: Lazy<PublicMessageSources> = lazy {
        PublicMessageSources(
            scope, revisions.revalidations, foreground::get,
            InboxAvatarWarmup(postReadsHandle, ::imagePipelineHandleFor), localInbox, recent = recentListsHandle.value,
        ) { sessionTransportHandle.value }
    }

    internal val messageSourcesHandle: Lazy<MessageSources> get() = communityInboxHandle
    internal val supportSourcesHandle: Lazy<SupportSources> get() = communityInboxHandle

    /** The session transport: which credential goes on which call, identity checks, session changes. */
    val sessionTransportHandle: Lazy<SessionTransport> = lazy {
        SessionTransport(
            api = publicApi,
            sessions = { accountSessions },
            gateway = { sessionGateway },
            publicState = { publicSession.await() },
            scope = CoroutineScope(SupervisorJob() + io),
            io = io,
            firstFrame = ::awaitFirstFrame,
            identityConfirmed = { localInbox.confirm(it) },
            invalidatePrivate = { recentListsHandle.value.clear(); localInbox.forgetLogin() },
            deletionConfirmed = { pendingDeletion.record(it) },
        ).also { transport ->
            // A transport first built after the first frame (a guest's first sign-in) watches for
            // the account that starts the avatar save; before it, [afterFirstFrame] decides.
            if (firstFrame.isCompleted) watchForAccount(transport)
        }
    }

    /** The sign-in layer's calls, created when the layer first opens. */
    internal val restrictedAppealSourcesHandle = lazy {
        RestrictedAppealSources(publicApi, Dispatchers.IO, BuildConfig.DEVELOPMENT_AUTH)
    }

    val signInSourcesHandle: Lazy<SignInSources> = lazy {
        PublicSignInSources(
            api = publicApi,
            transport = { sessionTransportHandle.value },
            build = if (BuildConfig.DEVELOPMENT_AUTH) AuthBuild.DEVELOPMENT else AuthBuild.RELEASE,
            io = io,
        )
    }

    /**
     * The first frame of the process is on screen (criterion 5). Completed by the activity from
     * inside its first frame callback, never before `setContent`; the session's credential waits
     * for it ([awaitFirstFrame]).
     */
    private val firstFrame = CompletableDeferred<Unit>()

    /** Set by the activity before it shows anything: from then on the credential waits for [firstFrame]. */
    @Volatile
    private var firstFrameHeld = false

    /** True once the first frame was drawn (the P5 startup test reads it). */
    val contentShown: Boolean get() = firstFrame.isCompleted

    /**
     * The activity is about to show its first frame: no Keystore work until [firstFrameShown]
     * (criterion 5). A graph used without the activity (tests of the data layer) never waits.
     */
    fun holdUntilFirstFrame() {
        if (!firstFrame.isCompleted) firstFrameHeld = true
    }

    /** The first frame is on screen. */
    fun firstFrameShown() {
        firstFrame.complete(Unit)
    }

    /** Suspends until the first frame while the activity holds the credential back. */
    private suspend fun awaitFirstFrame() {
        if (firstFrameHeld) firstFrame.await()
    }

    /** The revision bus (ruling 15). */
    val revisions: RevisionBus = RevisionBus(
        collectionChanged = { favorite -> recentListsHandle.value.invalidateCollection(favorite) },
        listsChanged = { recentListsHandle.value.invalidate() },
    )

    /** The device favorites merge (ruling 11), created by the first confirmed identity check. */
    private val favoriteMerge: FavoriteMergeRunner by lazy {
        FavoriteMergeRunner(
            scope = CoroutineScope(SupervisorJob() + io),
            storage = object : DeviceFavoritesStorage {
                override suspend fun read(): DeviceFavorites = snapshotsFor(ReaderIdentity.GUEST).readFavorites()

                override suspend fun update(transform: (DeviceFavorites) -> DeviceFavorites): DeviceFavorites =
                    snapshotsFor(ReaderIdentity.GUEST).updateFavorites(transform) ?: throw java.io.IOException()
            },
            api = FavoriteMergeApi { requestId, expectedAccountId, items ->
                sessionTransportHandle.value.write { api, credential, account ->
                    // Another confirmed account fails the run, which then reports nothing.
                    check(account == expectedAccountId)
                    api.mergeGuestFavorites(GuestFavoriteMerge(requestId, expectedAccountId, items), credential, account)
                }
            },
        )
    }

    /**
     * The session in the shell (A2b rulings 2 to 4, 11, 12 and 15): started by the first frame,
     * never before (criterion 5).
     */
    val sessionLifecycleHandle: Lazy<SessionLifecycle> = lazy {
        SessionLifecycle(
            transport = { sessionTransportHandle.value },
            merge = { favoriteMerge },
            revisions = revisions,
            readerIdentity = readerIdentityState,
            leave = ::leaveReaderIdentity,
            forgetMemory = ::forgetProductMemory,
            onSessionChange = { if (productAccessHandle.isInitialized()) productAccessHandle.value.onSessionChange() },
            onMergeEvent = ::showMergeEvent,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            eraseDeleted = { identity ->
                kotlinx.coroutines.withContext(io) { pendingDeletion.finish(identity) }
            },
        )
    }
    val sessionLifecycle: SessionLifecycle by sessionLifecycleHandle

    /**
     * An account left the current place (ruling 4): its content snapshots and images are cleared
     * (its history and the device favorites stay), and its open stores are let go.
     */
    private suspend fun leaveReaderIdentity(identity: String) {
        readerCaches.clearContent(identity)
        if (identity != readerIdentity) {
            synchronized(snapshotStores) { snapshotStores.remove(identity) }
            synchronized(pipelines) { pipelines.remove(identity) }
        }
    }

    private fun showMergeEvent(event: FavoriteMergeEvent) {
        val notice = when (event) {
            is FavoriteMergeEvent.Round -> event.notice
            is FavoriteMergeEvent.Notice -> event.notice
        }
        contentActionsHandle.value.showMerge(notice)
    }

    private companion object {
        const val PREFERENCES_FILE = "device_preferences"
    }
}
