package com.artvenn.app.media

import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.artvenn.reading.ResponsiveMedia
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.collectLatest

/** Geometry shared by the prefetch and the painter that will use its decoded image. */
internal data class InlineImageFrame(
    val width: Int,
    val height: Int,
    val framing: ImageFraming,
    val renditionDemandPx: Double? = null,
    val discoverPost: Boolean = false,
) {
    fun demandPx(media: ResponsiveMedia): Double {
        val drawnWidth = renditionDemandPx ?: framing.demandPx(width.toDouble(), height.toDouble(), media)
        // The Web offers the full stage width (100vw) for every slide, including tall contained art.
        return if (discoverPost) maxOf(width.toDouble(), drawnWidth) else drawnWidth
    }
}

internal data class InlinePrefetchTarget(val media: ImageMedia, val frame: InlineImageFrame)

internal enum class DiscoverImageLookAhead { GALLERY, FEED }

internal const val DISCOVER_LOOK_AHEAD_COUNT = 2
internal const val DISCOVER_POST_SLIDES_AHEAD = 3

internal val LocalDiscoverPost = staticCompositionLocalOf { false }
internal val LocalDiscoverGalleryLookAhead = staticCompositionLocalOf { false }
internal val LocalCoordinatedInlineImages = staticCompositionLocalOf { false }
internal val LocalDiscoverPrefetchEnabled = staticCompositionLocalOf { true }

internal data class GalleryPosition(val page: Int, val direction: Int = 1) {
    fun settledAt(next: Int): GalleryPosition =
        if (next == page) this else GalleryPosition(next, if (next > page) 1 else -1)

    fun upcoming(count: Int, limit: Int = DISCOVER_LOOK_AHEAD_COUNT): List<Int> {
        if (page !in 0 until count) return emptyList()
        return (1..limit).map { page + it * direction }.filter { it in 0 until count }
    }
}

/** The active Detail anticipates consecutive pages in the last settled direction. */
@Composable
internal fun PagerImageLookAhead(pager: PagerState, count: Int, targetAt: (Int) -> InlinePrefetchTarget?) {
    if (!LocalCoordinatedInlineImages.current) return
    var last by remember(pager) { mutableStateOf(GalleryPosition(pager.settledPage)) }
    val position = last.settledAt(pager.settledPage)
    LaunchedEffect(position) { last = position }
    DiscoverImageLookAheadEffect(DiscoverImageLookAhead.GALLERY, position.upcoming(count).mapNotNull(targetAt))
}

@Composable
internal fun DiscoverImageLookAheadEffect(lane: DiscoverImageLookAhead, targets: List<InlinePrefetchTarget>) {
    if (!LocalDiscoverPrefetchEnabled.current) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by lifecycle.currentStateFlow.collectAsState()
    if (!state.isAtLeast(Lifecycle.State.RESUMED)) return
    val ownerIds = LocalOwnerWorkImageReader.current?.mediaIds.orEmpty()
    val currentTargets by rememberUpdatedState(targets.filterNot { it.media.id in ownerIds })
    val handle = LocalImagePipeline.current ?: return
    LaunchedEffect(handle, lane) {
        val registration = Any()
        try {
            snapshotFlow { currentTargets }.collectLatest { upcoming ->
                if (handle.isInitialized() || upcoming.isNotEmpty()) {
                    val pipeline = handle.value
                    val requests = pipeline.lookAheadRequests(upcoming)
                    if (requests.isNotEmpty()) awaitLookAheadFrame(lane)
                    pipeline.updateLookAhead(lane, registration, requests)
                }
            }
        } finally {
            if (handle.isInitialized()) handle.value.setLookAhead(lane, registration, emptyList())
        }
    }
}

internal suspend fun awaitLookAheadFrame(lane: DiscoverImageLookAhead) {
    // Let new visible images register, then give this layout's gallery the first opportunity.
    withFrameNanos { }
    if (lane == DiscoverImageLookAhead.FEED) withFrameNanos { }
}

/** The gallery and feed share one speculative request, including its decode. */
internal class DiscoverImagePrefetchQueue(
    private val start: (Request, () -> Unit) -> (() -> Unit),
) {
    internal data class Request(
        val source: ImageSource,
        val frame: InlineImageFrame,
    ) {
        // Feed crop alignment changes draw placement, not the bitmap cache's decode geometry.
        val key = Key(source.cacheIdentity, frame.width, frame.height, frame.framing is ImageFraming.Cover)
    }

    internal data class Key(val cacheIdentity: String, val width: Int, val height: Int, val fills: Boolean)
    internal class Visible(val ready: Deferred<Unit>?, val finish: () -> Unit)

    private class Candidate(val request: Request, var started: Boolean = false)
    private class Window(val registration: Any, val candidates: List<Candidate>)
    private class Active(
        val key: Key,
        val ready: CompletableDeferred<Unit> = CompletableDeferred(),
        var cancel: (() -> Unit)? = null,
        var cancelling: Boolean = false,
    )

    private val windows = mutableMapOf<DiscoverImageLookAhead, Window>()
    private val visible = mutableMapOf<Any, Key>()
    private var active: Active? = null

    @Synchronized
    fun update(lane: DiscoverImageLookAhead, registration: Any, requests: List<Request>) {
        val before = windows[lane]
        if (requests.isEmpty()) {
            if (before?.registration === registration) windows.remove(lane)
        } else {
            val retained = before?.candidates.orEmpty().associateBy { it.request.key }
            val limit = if (lane == DiscoverImageLookAhead.GALLERY && requests.first().frame.discoverPost) {
                DISCOVER_POST_SLIDES_AHEAD
            } else DISCOVER_LOOK_AHEAD_COUNT
            val candidates = requests.distinctBy { it.key }.take(limit).map { request ->
                val key = request.key
                retained[key] ?: Candidate(
                    request,
                    started = active?.let { it.key == key && !it.cancelling } == true || key in visible.values,
                )
            }
            windows[lane] = Window(registration, candidates)
        }
        advance()
    }

    @Synchronized
    fun isFetching(request: Request): Boolean = active?.key == request.key

    @Synchronized
    fun show(request: Request): Visible {
        val slot = Any()
        visible[slot] = request.key
        // This slot already has a real request or is about to attach to its ongoing prefetch.
        setStarted(request.key, true)
        val pending = active?.takeIf { it.key == request.key }?.ready
        advance()
        return Visible(pending) { finish(slot) }
    }

    @Synchronized
    fun clear() {
        windows.clear()
        visible.clear()
        active?.let(::cancelActive)
    }

    @Synchronized
    private fun finish(slot: Any) {
        if (visible.remove(slot) != null) advance()
    }

    @Synchronized
    private fun complete(work: Active) {
        if (active !== work) return
        active = null
        work.ready.complete(Unit)
        advance()
    }

    private fun nextCandidate(): Candidate? {
        val gallery = windows[DiscoverImageLookAhead.GALLERY]?.candidates.orEmpty()
        val feed = windows[DiscoverImageLookAhead.FEED]?.candidates.orEmpty()
        // Pick the nearest pending image across both directions, gallery first at equal
        // distances. A third slide can use idle time without delaying either post cover.
        return (0 until maxOf(gallery.size, feed.size)).firstNotNullOfOrNull { index ->
            gallery.getOrNull(index)?.takeUnless { it.started } ?: feed.getOrNull(index)?.takeUnless { it.started }
        }
    }

    private fun advance() {
        active?.let { work ->
            if (!work.cancelling) {
                val wanted = windows.values.any { window -> window.candidates.any { it.request.key == work.key } }
                // Even another decode size can use the same disk bytes. Only an exact frame is adopted.
                val servesVisible = visible.values.any { it.cacheIdentity == work.key.cacheIdentity }
                if (!servesVisible && (!wanted || visible.isNotEmpty())) {
                    if (wanted) setStarted(work.key, false)
                    cancelActive(work)
                }
            }
        }
        if (active != null || visible.isNotEmpty()) return
        val next = nextCandidate() ?: return
        val key = next.request.key
        setStarted(key, true)
        val work = Active(key)
        active = work
        work.cancel = start(next.request) { complete(work) }
    }

    private fun setStarted(key: Key, started: Boolean) {
        windows.values.forEach { window ->
            window.candidates.firstOrNull { it.request.key == key }?.started = started
        }
    }

    private fun cancelActive(work: Active) {
        if (work.cancelling) return
        work.cancelling = true
        // Keep the permit until the request has actually unwound.
        work.cancel?.invoke()
    }
}
