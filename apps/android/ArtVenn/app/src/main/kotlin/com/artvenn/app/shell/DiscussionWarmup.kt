package com.artvenn.app.shell

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.artvenn.app.discussion.LocalThreadSources
import com.artvenn.app.discussion.discussionReader
import com.artvenn.app.editorial.LocalEditorialSources
import com.artvenn.app.media.ImagePipeline
import com.artvenn.app.messages.LocalMessageSources
import com.artvenn.app.messages.messageActor
import com.artvenn.app.messages.prepareInbox
import com.artvenn.model.ArticlePresentation
import com.artvenn.reading.HomeFeed
import com.artvenn.reading.account.IdentityState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal enum class ReadingPage { NEWS, THREADS, ARTICLES, INBOX, TIMELINE }

private fun DiscussionTab.page() = when (this) {
    DiscussionTab.NEWS -> ReadingPage.NEWS
    DiscussionTab.THREADS -> ReadingPage.THREADS
    DiscussionTab.TOPICS -> ReadingPage.ARTICLES
}

/**
 * One light read at a time. Let a foreground visit adopt a fetch instead of cancelling it on every tab change.
 * Each page is attempted at most once: this is preparation for a first visit, never a poller.
 */
internal class ReadingWarmup {
    private val attempted = mutableSetOf<ReadingPage>()

    /** Every page this reader could warm has been attempted; a settle has nothing left to do. */
    fun done(signedIn: Boolean): Boolean =
        ReadingPage.entries.all { it in attempted || it == ReadingPage.INBOX && !signedIn }

    suspend fun run(
        preferred: ReadingPage,
        signedIn: Boolean,
        viewing: () -> ReadingPage?,
        available: (large: Boolean) -> Boolean,
        allowed: suspend () -> Boolean = { true },
        prepare: suspend (ReadingPage) -> Unit,
    ) = coroutineScope {
        suspend fun start(page: ReadingPage) {
            if (page == viewing() || page == ReadingPage.INBOX && !signedIn || page in attempted) return
            val large = page == ReadingPage.TIMELINE
            // A busy gallery when the first photo appears must not disable preparation for the session.
            val free = withTimeoutOrNull(if (large) 10_000L else 3_000L) {
                while (!available(large)) delay(250)
                true
            }
            if (free != true || !allowed() || page == viewing() || !available(large)) return
            attempted += page
            try {
                prepare(page)
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                // No retry loop. A real visit owns its own error and retry UI.
            }
        }
        launch { start(ReadingPage.TIMELINE) }
        for (page in listOf(preferred, ReadingPage.INBOX, ReadingPage.NEWS, ReadingPage.THREADS, ReadingPage.ARTICLES).distinct()) {
            start(page)
        }
    }
}

/** No eagerly created feature handles. A local directory may be restored even on a metered link. */
@Composable
internal fun rememberReadingWarmup(
    state: ShellState,
    identity: IdentityState?,
    navigation: NavigationMinimizer,
): CompletableDeferred<ImagePipeline> {
    val ready = remember(identity?.accountId) { CompletableDeferred<ImagePipeline>() }
    val articles = LocalEditorialSources.current
    val threads = LocalThreadSources.current
    val messages = LocalMessageSources.current
    val publishing = viewModel<LayerViewModelStores>().queued != null
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val visible by rememberUpdatedState(when (state.destination) {
        Destination.HOME -> if (state.homeFeed == HomeFeed.TIMELINE) ReadingPage.TIMELINE else null
        Destination.DISCUSSION -> state.discussionTab.page()
        else -> null
    })
    val preferred by rememberUpdatedState(state.discussionTab.page())
    val warmup = remember(identity?.accountId) { processWarmup(identity?.accountId) }
    val eligible = state.layers.isEmpty() && !publishing && state.destination != Destination.USER
    LaunchedEffect(ready, lifecycle, identity, eligible, articles, threads, messages) {
        if (!eligible || identity == null) return@LaunchedEffect
        val reader = identity.discussionReader()
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // Keep the splash path untouched. This local read runs even with no connection,
            // missing photos or a pending account check. The panel can join the same read.
            delay(320)
            val editorial = articles?.value ?: return@repeatOnLifecycle
            editorial.prepareTimeline(reader, editorial.contentRevision.value, allowNetwork = false)
            if (identity.checking || identity.accountId != identity.confirmedAccountId) return@repeatOnLifecycle
            val images = ready.await()
            val signedIn = identity.confirmedAccountId != null
            if (warmup.done(signedIn)) return@repeatOnLifecycle
            var lastVisit: ReadingPage? = null
            var lastStart: Long? = null
            // Wait for the dock to settle so a scroll keeps the network. Pages already attempted for
            // this account stay done; a later settle only picks up pages that were skipped. Once every
            // page has been attempted the collector ends, so no settle checks the network again.
            snapshotFlow { visible to navigation.minimized }.takeWhile { !warmup.done(signedIn) }.collect { (page, moving) ->
                if (moving) return@collect
                val now = android.os.SystemClock.elapsedRealtime()
                if (page == lastVisit && lastStart?.let { now - it < 60_000L } == true) return@collect
                delay(320)
                if (page != visible || navigation.minimized) return@collect
                lastVisit = page
                lastStart = now
                val revision = editorial.contentRevision.value
                if (!withContext(Dispatchers.IO) { canWarmDiscussion(context) }) return@collect
                warmup.run(
                    preferred, signedIn, { visible }, { large -> !navigation.minimized && images.canPrepareReading(large) },
                    // A page counts as attempted only when its read would still go out now.
                    allowed = {
                        withContext(Dispatchers.IO) { canWarmDiscussion(context) } &&
                            editorial.identity.value == identity && editorial.contentRevision.value == revision
                    },
                ) { page ->
                    if (editorial.identity.value != identity || editorial.contentRevision.value != revision) return@run
                    when (page) {
                        ReadingPage.NEWS -> editorial.articles.first(reader, revision, ArticlePresentation.NEWS)
                        ReadingPage.ARTICLES -> editorial.articles.first(reader, revision, ArticlePresentation.ACADEMIC)
                        ReadingPage.THREADS -> threads?.value?.prepareThreads(reader)
                        ReadingPage.INBOX -> identity.messageActor()?.let { actor -> messages?.value?.prepareInbox(actor) }
                        ReadingPage.TIMELINE -> editorial.prepareTimeline(reader, revision)
                    }
                }
            }
        }
    }
    return ready
}

private var lastWarmup: Pair<String?, ReadingWarmup>? = null

/** One warm-up per account and app process. A new activity or identity re-check does not repeat it. */
internal fun processWarmup(account: String?): ReadingWarmup =
    lastWarmup?.takeIf { it.first == account }?.second ?: ReadingWarmup().also { lastWarmup = account to it }

private fun canWarmDiscussion(context: Context): Boolean = runCatching {
    val network = context.getSystemService(ConnectivityManager::class.java) ?: return false
    val caps = network.getNetworkCapabilities(network.activeNetwork) ?: return false
    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_CONGESTED) &&
        network.restrictBackgroundStatus != ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED &&
        context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == false &&
        context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == false
}.getOrDefault(false)
