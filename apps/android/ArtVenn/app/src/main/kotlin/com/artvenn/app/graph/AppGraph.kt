package com.artvenn.app.graph

import android.content.Context
import android.os.SystemClock
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStoreFile
import coil3.decode.Decoder
import com.artvenn.app.data.CommunitySources
import com.artvenn.app.data.CredentialFiles
import com.artvenn.app.data.FileCredentialPersistence
import com.artvenn.app.data.KeystoreCredentialCipher
import com.artvenn.app.data.PublicSessionGateway
import com.artvenn.app.data.PublicSignInSources
import com.artvenn.app.data.SessionTransport
import com.artvenn.app.data.SignInSources
import com.artvenn.app.data.ContentActions
import com.artvenn.app.data.DataStoreDiscoverProgressStore
import com.artvenn.app.BuildConfig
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
import com.artvenn.app.data.SettingsSources
import com.artvenn.app.data.SnapshotDeviceFavoritesStore
import com.artvenn.app.data.SnapshotDeviceHistoryStore
import com.artvenn.app.data.PublicUserPageSources
import com.artvenn.app.data.reading
import com.artvenn.app.data.UserPageSources
import com.artvenn.app.data.WorkDetailSources
import com.artvenn.app.media.ImagePipeline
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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The app's dependencies, each created on first use (P5): nothing here runs at process start.
 * Content and image caches are scoped to the reader identity, `guest` in A1. [network] is the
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

    val readerIdentity: String = ReaderIdentity.GUEST

    /** The one DataStore Preferences file: preferences, interests and Discover queue progress. */
    private val dataStore: DataStore<Preferences> by lazy {
        PreferenceDataStoreFactory.create(
            scope = CoroutineScope(SupervisorJob() + io),
            // DataStore resolves the file on its own (IO) scope, never on the main thread.
            produceFile = { appContext.preferencesDataStoreFile(PREFERENCES_FILE) },
        )
    }

    val preferenceStore: DevicePreferenceStore by lazy { DevicePreferenceStore(dataStore, io) }

    val discoverProgressStore: DiscoverProgressStore by lazy { DataStoreDiscoverProgressStore(dataStore, io) }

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
            api = ProductAccessApi { withContext(io) { publicApi.read { it.productAccess() } } },
            isForeground = foreground::get,
            onReload = ::forgetProductMemory,
        ).also { accessGates.value = it }
    }

    /**
     * The activity came to the foreground or left it (not for a configuration change). Coming back
     * lets an existing product access gate ask again (N16); nothing is created here.
     */
    fun setForeground(visible: Boolean) {
        val was = foreground.getAndSet(visible)
        if (visible && !was && productAccessHandle.isInitialized()) productAccessHandle.value.onForeground()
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
    }

    /** A handle the composition holds, so the image stack is built only when an image loads. */
    val imagePipelineHandle: Lazy<ImagePipeline> = lazy {
        ImagePipeline(
            context = appContext,
            readerIdentity = readerIdentity,
            backendOrigin = network.origin,
            allowCleartext = network.allowCleartext,
            httpClient = { networkStack.imageHttp },
            observation = networkStack.observation,
            decoders = imageDecoders,
        )
    }
    val imagePipeline: ImagePipeline by imagePipelineHandle

    val snapshots: ReaderSnapshotStore by lazy {
        ReaderSnapshotStore({ ReaderSnapshotStore.directory(appContext.filesDir, readerIdentity) }, io)
    }

    /** The reads and first-page snapshots of 碑刻 and 书帖, created when one of them first opens. */
    val listSourcesHandle: Lazy<ListSources> = lazy { PublicListSources(publicApi, { snapshots }, io) }
    val listSources: ListSources by listSourcesHandle

    /** The Search read, created when Search first opens. */
    val catalogSearchHandle: Lazy<CatalogSearchApi> = lazy { PublicCatalogSearch(publicApi, io) }

    /** The device history (N12), a file of the reader identity's snapshots, created on first use. */
    val deviceHistoryHandle: Lazy<DeviceHistoryStore> = lazy { SnapshotDeviceHistoryStore { snapshots } }

    /**
     * The device favorites (N10), a file of the reader identity's snapshots (cleared with them),
     * created on first use: by the 用户 收藏 tab or a favorite toggle.
     */
    val deviceFavoritesHandle: Lazy<DeviceFavoritesStore> = lazy { SnapshotDeviceFavoritesStore { snapshots } }

    /**
     * Share and device favorites (N09, N10, N13), created when a post row, a Detail row or the
     * feedback region first asks; it builds nothing else until used: the device favorites are read
     * when a 收藏 button first shows, the guest state only by a Detail's actions.
     */
    val contentActionsHandle: Lazy<ContentActions> = lazy {
        ContentActions(
            store = { deviceFavoritesHandle.value },
            readState = { target -> publicApi.reading(io) { it.contentState(target.type, target.id) } },
            webOrigin = webOrigin,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
            clock = SystemClock::elapsedRealtime,
        )
    }

    /** The 用户 guest page's device lists and card reads, created when the 用户 destination first opens. */
    val userPageSourcesHandle: Lazy<UserPageSources> = lazy {
        PublicUserPageSources(
            api = publicApi,
            favoritesStore = { deviceFavoritesHandle.value },
            historyStore = { deviceHistoryHandle.value },
            preferences = { preferenceStore },
            io = io,
        )
    }

    /** The Detail read, the opened Details and the feed layout, created when a Detail first opens. */
    val detailSourcesHandle: Lazy<DetailSources> = lazy {
        PublicDetailSources(publicApi, { snapshots }, { preferenceStore }, { deviceHistoryHandle.value }, io)
    }

    /** The works received in this process (post body reads, work Details), for instant work Details. */
    private val knownWorksHandle: Lazy<KnownWorks> = lazy { KnownWorks() }
    private val knownWorks: KnownWorks by knownWorksHandle

    /** The work Detail read and kept copies, created when a work Detail first opens. */
    val workDetailSourcesHandle: Lazy<WorkDetailSources> = lazy {
        PublicWorkDetailSources(
            community = { communitySourcesHandle.value },
            known = knownWorks,
            snapshots = { snapshots },
            preferences = { preferenceStore },
            history = { deviceHistoryHandle.value },
        )
    }

    val readerCaches: ReaderCaches by lazy {
        ReaderCaches(
            filesDir = { appContext.filesDir },
            cacheDir = { appContext.cacheDir },
            openSnapshots = { identity -> snapshots.takeIf { identity == readerIdentity } },
            openPipeline = { identity ->
                if (identity == readerIdentity && imagePipelineHandle.isInitialized()) imagePipeline else null
            },
            io = io,
        )
    }

    /**
     * The stored 发现 cards, read once off the main thread. The cold start waits for it (within its
     * bound) so the first frame can show cached cards; the 发现 feed restores from the same read.
     */
    val discoverSnapshot: Deferred<DiscoverSnapshot?> by lazy {
        scope.async(start = CoroutineStart.LAZY) { snapshots.readDiscover() }
    }

    /** The reads, stores and preferences of 发现, created when the 发现 panel first composes. */
    val discoverSourcesHandle: Lazy<DiscoverSources> = lazy {
        PublicDiscoverSources(
            api = publicApi,
            progressStore = discoverProgressStore,
            preferenceStore = { preferenceStore },
            snapshots = { snapshots },
            coldStartSnapshot = discoverSnapshot,
            webOrigin = webOrigin.trim().trimEnd('/'),
            io = io,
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
        PostReads(communitySourcesHandle.value, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate), knownWorks)
    }

    /** The profile reads (author, lists, people) and the feed layout, created when a profile first opens. */
    val profileSourcesHandle: Lazy<ProfileSources> = lazy {
        PublicProfileSources(publicApi, knownWorks, { preferenceStore }, io)
    }

    /** The preferences, interest options and policy links of Settings, created when Settings first opens. */
    val settingsSourcesHandle: Lazy<SettingsSources> = lazy {
        PublicSettingsSources(publicApi, { preferenceStore }, webOrigin, io)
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
        CredentialStore(credentialPersistence, credentialCipher(), { UUID.randomUUID().toString() }, Dispatchers.Default)
    }

    private val sessionGateway: SessionGateway by lazy { PublicSessionGateway(publicApi, io) }

    val accountSessions: AccountSessions by lazy { AccountSessions(credentialStore, sessionGateway) }

    /** The session transport: which credential goes on which call, identity checks, session changes. */
    val sessionTransportHandle: Lazy<SessionTransport> = lazy {
        SessionTransport(
            api = publicApi,
            sessions = { accountSessions },
            gateway = { sessionGateway },
            publicState = { publicSession.await() },
            scope = CoroutineScope(SupervisorJob() + io),
            io = io,
        )
    }

    /** The sign-in layer's calls, created when the layer first opens. */
    val signInSourcesHandle: Lazy<SignInSources> = lazy {
        PublicSignInSources(
            api = publicApi,
            transport = { sessionTransportHandle.value },
            build = if (BuildConfig.DEBUG) AuthBuild.DEVELOPMENT else AuthBuild.RELEASE,
            io = io,
        )
    }

    private companion object {
        const val PREFERENCES_FILE = "device_preferences"
    }
}
