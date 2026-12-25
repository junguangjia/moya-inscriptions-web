package com.artvenn.app

import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.StrictMode
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.artvenn.app.article.ArticleEditorAccess
import com.artvenn.app.article.ArticleEditorOrigin
import com.artvenn.app.article.LocalArticleEditorAccess
import com.artvenn.app.article.ArticleLocalStore
import com.artvenn.app.article.NativeArticleSources
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.catalog.LocalListSources
import com.artvenn.app.appeal.LocalRestrictedAppealSources
import com.artvenn.app.data.LocalContentActions
import com.artvenn.app.data.LocalPostReads
import com.artvenn.app.data.LocalProfileMediaSources
import com.artvenn.app.profile.LocalOwnHeaderBoxes
import com.artvenn.app.data.LocalSocialState
import com.artvenn.app.data.LocalProfileSources
import com.artvenn.app.data.LocalSessionIdentity
import com.artvenn.app.data.LocalSignInSources
import com.artvenn.app.data.LocalUserPageSources
import com.artvenn.app.data.LocalWorkDetailSources
import com.artvenn.app.detail.LocalDetailSources
import com.artvenn.app.discussion.LocalDiscussionSources
import com.artvenn.app.publishing.LocalPublishingSources
import com.artvenn.app.discussion.LocalThreadSources
import com.artvenn.app.editorial.LocalEditorialSources
import com.artvenn.app.discover.LocalDiscoverSources
import com.artvenn.app.messages.LocalMessageSources
import com.artvenn.app.messages.LocalSupportSources
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.media.LocalImagePipeline
import com.artvenn.app.links.ShellLinks
import com.artvenn.app.search.LocalSearchSources
import com.artvenn.app.settings.LocalAccountSettingsSources
import com.artvenn.app.settings.LocalSettingsSources
import com.artvenn.app.shell.AccessSession
import com.artvenn.app.shell.LocalReadingRefreshRate
import com.artvenn.app.shell.ProductAccessRoute
import com.artvenn.app.shell.ReadingRefreshRate
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellRoute
import com.artvenn.app.shell.ShellViewModel
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.designsystem.ArtVennWindowAppearance
import com.artvenn.designsystem.ArtVennWindowEffect
import com.artvenn.reading.DevicePreferences
import com.artvenn.reading.ThemePreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The single activity (M01). The system splash shows the brand mark and stays only until the
 * first-frame data is ready, all read off the main thread and bounded together by
 * [FIRST_FRAME_TIMEOUT_MS]: the stored preferences, the stored 发现 cards (exposed to the feed
 * through [com.artvenn.app.graph.AppGraph.discoverSnapshot]) and a saved shell to restore. The
 * theme and the opaque paper window background then apply before the first frame.
 */
class MainActivity : ComponentActivity() {
    private lateinit var shell: ShellViewModel
    private val links = ShellLinks(
        BuildConfig.LINK_SCHEME,
        BuildConfig.WEB_ORIGIN.takeIf { BuildConfig.APP_LINKS_ENABLED },
    )
    private var readingRefreshRate: ReadingRefreshRate? = null
    private var orientationRequest: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        applyOrientation(resources.configuration, isInMultiWindowMode)
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build())
            StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().detectAll().penaltyLog().build())
        }
        enableEdgeToEdge()
        shell = ViewModelProvider(this, ShellFactory)[ShellViewModel::class.java]
        // A recreated activity restores its shell; only a fresh launch follows its link (not
        // a relaunch from Recents, which replays the original intent).
        val fromHistory = (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
        if (savedInstanceState == null && !fromHistory) route(intent)

        val graph = (application as ArtVennApplication).graph
        val store = graph.preferenceStore
        val known = store.latest
        if (known != null && shell.isRestored) {
            show(graph, known)
            return
        }
        var ready = false
        splash.setKeepOnScreenCondition { !ready }
        lifecycleScope.launch {
            var first: DevicePreferences? = null
            withTimeoutOrNull(FIRST_FRAME_TIMEOUT_MS) {
                val snapshot = async { graph.discoverSnapshot.await() }
                val restored = async { shell.awaitRestored() }
                first = store.preferences.first()
                snapshot.await()
                restored.await()
            }
            show(graph, first ?: store.latest ?: DevicePreferences())
            ready = true
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyOrientation(newConfig, isInMultiWindowMode)
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        applyOrientation(newConfig, isInMultiWindowMode)
    }

    private fun applyOrientation(configuration: Configuration, inMultiWindow: Boolean) {
        val orientation = appScreenOrientation(smallestDisplayWidthDp(configuration), inMultiWindow)
        if (orientation == orientationRequest) return
        orientationRequest = orientation
        requestedOrientation = orientation
    }

    private fun smallestDisplayWidthDp(configuration: Configuration): Float {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Max bounds follow the active display when a foldable moves to its inner screen.
            // They also ignore sizing imposed by the current app window.
            val bounds = windowManager.maximumWindowMetrics.bounds
            val shortestSide = minOf(bounds.width(), bounds.height())
            if (shortestSide > 0) return shortestSide / resources.displayMetrics.density
        }
        return configuration.smallestScreenWidthDp.toFloat()
    }

    // The product access question is asked only while the app is in the foreground (N16); a
    // configuration change is not a return.
    override fun onStart() {
        super.onStart()
        (application as ArtVennApplication).graph.setForeground(true)
    }

    override fun onStop() {
        readingRefreshRate?.release()
        super.onStop()
        if (!isChangingConfigurations) (application as ArtVennApplication).graph.setForeground(false)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) readingRefreshRate?.release()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        route(intent)
    }

    private fun route(intent: Intent?) {
        val destination = links.route(intent?.action, intent?.dataString) ?: return
        shell.dispatch(ShellAction.ApplyLink(destination))
    }

    private fun show(graph: AppGraph, first: DevicePreferences) {
        ArtVennWindowAppearance.apply(window, first.theme.appearance)
        val refreshRate = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ReadingRefreshRate(window) else null
        readingRefreshRate = refreshRate
        val lifecycle = graph.sessionLifecycle
        val access = AccessSession(graph)
        // No Keystore work until the first frame is on screen (criterion 5): a read that needs the
        // credential (the signed-in 发现 queue) waits for it.
        graph.holdUntilFirstFrame()
        // The transport exists from the cold start's session read (no cipher, no network).
        val identity = graph.sessionTransportHandle.value.identity
        val articleEditor = if (BuildConfig.ARTICLE_EDITOR_ENABLED) {
            ArticleEditorOrigin.from(BuildConfig.WEB_ORIGIN, BuildConfig.LOOPBACK_CLEARTEXT)
                ?.let { origin ->
                    ArticleEditorAccess(origin, native = { actor ->
                        NativeArticleSources(actor, graph.sessionTransportHandle.value, ArticleLocalStore(graph.articleDraftFiles))
                    }) { graph.accountSessions.currentCredential() }
                }
        } else null
        setContent {
            // The first frame is drawn once the frame clock ticks after the first composition;
            // only then do the credential and the session work start (criterion 5).
            LaunchedEffect(Unit) {
                withFrameNanos { }
                graph.firstFrameShown()
                lifecycle.afterFirstFrame()
                // A2b ruling 23: the avatar save resumes only after the first frame.
                graph.afterFirstFrame()
            }
            // A session reset (ruling 4) closes the layers and lands on 发现 or 切换账号.
            val reset by lifecycle.resets.collectAsStateWithLifecycle()
            LaunchedEffect(reset) { reset?.let(shell::applyReset) }
            // The one-time notice of a partial 退出所有账号 (B15), shown once after its reset.
            val notice by lifecycle.notice.collectAsStateWithLifecycle()
            LaunchedEffect(notice) {
                val shown = notice ?: return@LaunchedEffect
                graph.contentActionsHandle.value.showSessionNotice(shown)
                lifecycle.noticeShown()
            }
            // Images belong to the reader identity (account-bounded media cache).
            val reader by graph.readerIdentities.collectAsStateWithLifecycle()
            PreferenceTheme(graph.preferenceStore.preferences, first) {
                CompositionLocalProvider(
                    LocalReadingRefreshRate provides refreshRate,
                    LocalImagePipeline provides graph.imagePipelineHandleFor(reader),
                    LocalSessionIdentity provides identity,
                    com.artvenn.app.data.LocalRecentLists provides graph.recentListsHandle,
                    LocalArticleEditorAccess provides articleEditor,
                    LocalMessageSources provides graph.messageSourcesHandle,
                    LocalSupportSources provides graph.supportSourcesHandle,
                    LocalRestrictedAppealSources provides graph.restrictedAppealSourcesHandle,
                    LocalListSources provides graph.listSourcesHandle,
                    LocalDiscoverSources provides graph.discoverSourcesHandle,
                    LocalPostReads provides graph.postReadsHandle,
                    LocalDetailSources provides graph.detailSourcesHandle,
                    LocalDiscussionSources provides graph.discussionSourcesHandle,
                    LocalPublishingSources provides graph.publishingSourcesHandle,
                    LocalThreadSources provides graph.threadSourcesHandle,
                    LocalEditorialSources provides graph.editorialSourcesHandle,
                    LocalWorkDetailSources provides graph.workDetailSourcesHandle,
                    LocalProfileSources provides graph.profileSourcesHandle,
                    LocalSearchSources provides graph.catalogSearchHandle,
                    LocalSettingsSources provides graph.settingsSourcesHandle,
                    com.artvenn.app.storage.LocalDeviceStorage provides graph.storageHandle,
                    LocalAccountSettingsSources provides graph.accountSettingsSourcesHandle,
                    LocalUserPageSources provides graph.userPageSourcesHandle,
                    LocalContentActions provides graph.contentActionsHandle,
                    LocalSocialState provides graph.socialStateHandle,
                    LocalSignInSources provides graph.signInSourcesHandle,
                    LocalProfileMediaSources provides graph.profileMediaSourcesHandle,
                    LocalOwnHeaderBoxes provides graph.ownHeaderBoxes,
                ) {
                    // The product, or the product access notice in its place after a refused read
                    // (N16, B17); each reset rebuilds the product from nothing.
                    ProductAccessRoute(
                        gates = graph.productAccessGate,
                        resets = lifecycle.resets,
                        session = access,
                        shell = shell,
                    ) { ShellRoute(shell) }
                }
            }
        }
    }

    private companion object {
        /** The longest the splash waits for the first-frame data before the defaults show. */
        const val FIRST_FRAME_TIMEOUT_MS = 400L

        val ShellFactory = viewModelFactory {
            initializer { ShellViewModel(createSavedStateHandle()) }
        }
    }
}

/**
 * The app theme from the stored preferences (M08): a change of 主题 applies at once, without a
 * restart, and 跟随系统 follows the system night mode live (through the configuration).
 */
@Composable
internal fun PreferenceTheme(preferences: Flow<DevicePreferences>, first: DevicePreferences, content: @Composable () -> Unit) {
    val current by preferences.collectAsStateWithLifecycle(initialValue = first)
    val appearance = current.theme.appearance
    SyncNightMode(appearance)
    // Eligible devices blur the navigation glass; only a benchmark build made for the M30 blur
    // measurement turns it off (app/build.gradle.kts, apps/android/PERFORMANCE.md).
    ArtVennTheme(appearance, glassBlurAllowed = BuildConfig.GLASS_BLUR_ALLOWED) {
        ArtVennWindowEffect(appearance)
        content()
    }
}

internal val ThemePreference.appearance: ArtVennAppearance
    get() = when (this) {
        ThemePreference.LIGHT -> ArtVennAppearance.LIGHT
        ThemePreference.DARK -> ArtVennAppearance.DARK
        ThemePreference.SYSTEM -> ArtVennAppearance.SYSTEM
    }

/**
 * Keeps the app's night mode in step with the stored theme (API 31+), so the next cold
 * start's splash and starting window already use it. The activity handles the resulting
 * uiMode change itself (manifest `configChanges`), so nothing is recreated.
 */
@Composable
private fun SyncNightMode(appearance: ArtVennAppearance) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val context = LocalContext.current.applicationContext
    LaunchedEffect(appearance) {
        withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ArtVennWindowAppearance.syncApplicationNightMode(context, appearance)
            }
        }
    }
}
