package com.artvenn.app.shell

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.artvenn.app.discussion.discussionReader
import com.artvenn.app.editorial.LocalEditorialSources
import com.artvenn.app.media.ImagePipeline
import androidx.lifecycle.viewmodel.compose.viewModel
import com.artvenn.model.ArticlePresentation
import com.artvenn.reading.HomeFeed
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** One optional first page per shell and reader. Never start the image stack or prefetch a detail. */
@Composable
internal fun rememberDiscussionWarmup(state: ShellState, readerKey: String?): CompletableDeferred<ImagePipeline> {
    val ready = remember(readerKey) { CompletableDeferred<ImagePipeline>() }
    val attempted = remember(ready) { AtomicBoolean() }
    val handle = LocalEditorialSources.current
    val publishing = viewModel<LayerViewModelStores>().queued != null
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val discover = state.destination == Destination.HOME && state.homeFeed == HomeFeed.DISCOVER
    val onDiscover = rememberUpdatedState(discover)
    // Keep a request already in progress when navigating directly to the warmed section.
    val eligible = !publishing && state.layers.isEmpty() && (discover || state.destination == Destination.DISCUSSION)
    val section = when (state.discussionTab) {
        DiscussionTab.NEWS -> ArticlePresentation.NEWS
        DiscussionTab.TOPICS -> ArticlePresentation.ACADEMIC
        DiscussionTab.THREADS -> null
    }
    LaunchedEffect(ready, lifecycle, eligible, section, handle) {
        if (!eligible || handle == null || section == null || attempted.get()) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (attempted.get()) return@repeatOnLifecycle
            val images = ready.await()
            delay(1_500)
            if (!onDiscover.value ||
                !images.discoveryIdle() || !withContext(Dispatchers.IO) { canWarmDiscussion(context) }
            ) return@repeatOnLifecycle
            if (!onDiscover.value || !images.discoveryIdle() || !attempted.compareAndSet(false, true)) return@repeatOnLifecycle
            val source = handle.value
            val identity = source.identity.value
            if (identity.checking || (identity.accountId != null && identity.confirmedAccountId == null)) return@repeatOnLifecycle
            try {
                source.articles.first(identity.discussionReader(), source.contentRevision.value, section)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A normal foreground visit will load the section on demand.
            }
        }
    }
    return ready
}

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
