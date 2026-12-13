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

internal data class InlinePrefetchTarget(
    val media: ImageMedia,
    val frame: InlineImageFrame,
    val afterCoverId: String? = null,
)

internal enum class DiscoverImageLookAhead { LEAD, GALLERY, FEED }

internal const val DISCOVER_LOOK_AHEAD_COUNT = 2
internal const val DISCOVER_POST_SLIDES_AHEAD = 3
private const val CAPACITY_TTL_NS = 8_000_000_000L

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
                    // Even an empty last-post feed must allow the new gallery to adopt
                    // its in-flight second photo before the previous feed is removed.
                    if (requests.isNotEmpty() || lane == DiscoverImageLookAhead.FEED) awaitLookAheadFrame(lane)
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

/** One speculative transfer by default. A measured fast public host can overlap two. */
internal class DiscoverImagePrefetchQueue(
    private val start: (Request, (failed: Boolean) -> Unit) -> (() -> Unit),
) {
    internal data class Request(
        val source: ImageSource,
        val frame: InlineImageFrame,
        val afterCover: Boolean = false,
    ) {
        // Feed crop alignment changes draw placement, not the bitmap cache's decode geometry.
        val host = source.url.substringAfter("://").substringBefore('/')
        val key = Key(source.cacheIdentity, frame.width, frame.height, frame.framing is ImageFraming.Cover)
    }

    internal data class Key(val cacheIdentity: String, val width: Int, val height: Int, val fills: Boolean)
    internal class Visible(val ready: Deferred<Boolean>?, val finish: () -> Unit)

    private class Candidate(val request: Request, var started: Boolean = false)
    private class Window(val registration: Any, val candidates: List<Candidate>)
    private class Active(val request: Request, val lead: Boolean) {
        val key = request.key
        val ready = CompletableDeferred<Boolean>()
        var cancel: (() -> Unit)? = null
        var cancelling = false
    }

    private val windows = mutableMapOf<DiscoverImageLookAhead, Window>()
    private val visible = mutableMapOf<Any, Request>()
    private val active = mutableMapOf<Key, Active>()
    private var fastHost: String? = null
    private var fastUntil = Long.MIN_VALUE
    private var slowHost: String? = null
    private var slowUntil = Long.MIN_VALUE
    private var leadBarrier: CompletableDeferred<Boolean>? = null
    private var failedLead: Key? = null

    @Synchronized
    fun update(lane: DiscoverImageLookAhead, registration: Any, requests: List<Request>) {
        val before = windows[lane]
        if (requests.isEmpty()) {
            if (before?.registration !== registration) return
            windows.remove(lane)
        } else {
            val retained = before?.candidates.orEmpty().associateBy { it.request.key }
            val limit = when {
                lane == DiscoverImageLookAhead.LEAD -> 1
                lane == DiscoverImageLookAhead.GALLERY && requests.first().frame.discoverPost -> DISCOVER_POST_SLIDES_AHEAD
                else -> DISCOVER_LOOK_AHEAD_COUNT
            }
            val entries = requests.filterNot { it.afterCover }.distinctBy { it.key }.take(limit)
            val follow = if (lane == DiscoverImageLookAhead.FEED && entries.firstOrNull()?.frame?.discoverPost == true) {
                requests.firstOrNull { extra ->
                    extra.afterCover && extra.frame.discoverPost && entries.none { it.key == extra.key }
                }
            } else null
            val candidates = (if (follow == null) entries else entries + follow).map { request ->
                val key = request.key
                val started = retained[key]?.started == true || active[key]?.cancelling == false || visible.values.any { it.key == key }
                Candidate(request, started)
            }
            windows[lane] = Window(registration, candidates)
        }
        if (lane == DiscoverImageLookAhead.LEAD) {
            val key = windows[lane]?.candidates?.firstOrNull()?.request?.key
            if (key != failedLead) failedLead = null
            if (key == null || key !in active) releaseLead()
        }
        if (windows.isEmpty()) fastHost = null
        advance()
    }

    private fun releaseLead() {
        val pending = leadBarrier
        leadBarrier = null
        pending?.complete(true)
    }

    @Synchronized
    fun isFetching(request: Request): Boolean = request.key in active || request.key == failedLead ||
        (request.frame.discoverPost && leadBarrier != null)

    @Synchronized
    fun show(request: Request): Visible {
        val slot = Any()
        visible[slot] = request
        setStarted(request.key, true)
        val gallery = windows[DiscoverImageLookAhead.GALLERY]
        if (leadBarrier != null && gallery?.candidates?.any { it.request.key == request.key } == true) {
            // An incoming horizontal slide may be on screen before the outgoing one is disposed.
            releaseLead()
        }
        val pending = if (request.key == failedLead) {
            failedLead = null
            CompletableDeferred(false)
        } else active[request.key]?.ready ?: leadBarrier.takeIf { request.frame.discoverPost }
        advance()
        return Visible(pending) { finish(slot) }
    }

    @Synchronized
    fun idle(large: Boolean = true): Boolean = visible.isEmpty() && leadBarrier == null &&
        active.values.none { it.lead } && (!large || (active.isEmpty() && System.nanoTime() >= slowUntil))

    @Synchronized
    fun clear() {
        windows.clear()
        visible.clear()
        failedLead = null
        fastHost = null
        slowHost = null
        slowUntil = Long.MIN_VALUE
        releaseLead()
        active.values.toList().forEach(::cancelActive)
    }

    /** A late sample cannot change another reader's or another host's budget. */
    @Synchronized
    fun capacity(request: Request, fast: Boolean) {
        val now = System.nanoTime()
        if (!request.frame.discoverPost) return
        if (active[request.key]?.cancelling != false && visible.values.none { it.key == request.key }) return
        if (!fast) {
            if (fastHost == request.host) fastHost = null
            slowHost = request.host
            slowUntil = now + CAPACITY_TTL_NS
        } else if (request.host != slowHost || now >= slowUntil) {
            fastHost = request.host
            fastUntil = now + CAPACITY_TTL_NS
            if (active[request.key]?.lead == true) releaseLead()
        }
        advance()
    }

    @Synchronized
    private fun finish(slot: Any) {
        val gone = visible.remove(slot) ?: return
        // The first photo is no longer the reader's destination after swiping away.
        // Never leave other visible slots waiting on its network connection.
        val leadKey = windows[DiscoverImageLookAhead.LEAD]?.candidates?.firstOrNull()?.request?.key
        if (gone.key == leadKey && visible.values.none { it.key == gone.key }) {
            windows.remove(DiscoverImageLookAhead.LEAD)
            releaseLead()
        }
        advance()
    }

    @Synchronized
    private fun complete(work: Active, failed: Boolean) {
        if (active[work.key] !== work) return
        active.remove(work.key)
        val unavailable = failed && !work.cancelling
        if (work.lead && windows[DiscoverImageLookAhead.LEAD]?.candidates?.firstOrNull()?.request?.key == work.key) {
            if (unavailable && visible.values.none { it.key == work.key }) failedLead = work.key
            releaseLead()
        }
        work.ready.complete(!unavailable)
        advance()
    }

    private fun nextCandidate(host: String?): Candidate? {
        val gallery = windows[DiscoverImageLookAhead.GALLERY]?.candidates.orEmpty()
        val feed = windows[DiscoverImageLookAhead.FEED]?.candidates.orEmpty()
        fun List<Candidate>.pending(index: Int) = getOrNull(index)?.takeUnless { it.started || it.request.afterCover }
        val third = gallery.pending(2)
        val prioritizeThird = host != null && third?.request?.host == host && feed.pending(1)?.request?.host == host
        return gallery.pending(0) ?: feed.pending(0) ?: gallery.pending(1)
            ?: (if (prioritizeThird) third else feed.pending(1) ?: third)
            ?: feed.lastOrNull()?.takeIf { it.request.afterCover && !it.started }
    }

    private fun advance() {
        val lead = windows[DiscoverImageLookAhead.LEAD]?.candidates?.firstOrNull()
        val host = fastHost?.takeIf { System.nanoTime() < fastUntil }
        fun accelerated(r: Request) = host != null && r.frame.discoverPost && r.host == host
        val occupied = visible.isNotEmpty() || leadBarrier != null
        val spare = visible.values.all { accelerated(it) }
        fun canOverlap(request: Request) = spare && accelerated(request) && active.values.all { accelerated(it.request) }
        // On a slowdown retain the nearest unclaimed request. A cancelled job still
        // occupies its permit until Coil reports completion.
        val pending = active.values.filterNot { work ->
            work.lead || work.cancelling || visible.values.any { it.key.cacheIdentity == work.key.cacheIdentity }
        }
        // A gallery or cover can adopt the next post's secondary image while it is loading.
        val idle = pending.firstOrNull { work ->
            work.request.afterCover && windows.values.none { window ->
                window.candidates.any { it.request.key == work.key && !it.request.afterCover }
            }
        }
        val excess = if (pending.size > 1 && pending.any { !accelerated(it.request) }) {
            idle ?: pending.maxBy { work ->
                windows.values.mapNotNull { window ->
                    window.candidates.indexOfFirst { it.request.key == work.key }.takeIf { it >= 0 }
                }.minOrNull() ?: Int.MAX_VALUE
            }
        } else null
        for (work in active.values.toList()) {
            if (work.cancelling || visible.values.any { it.key.cacheIdentity == work.key.cacheIdentity }) continue
            val wanted = windows.values.any { window -> window.candidates.any { it.request.key == work.key } }
            if (work.lead && lead?.request?.key == work.key) continue
            // Keep the bytes already received if all higher-priority work can start
            // immediately in the other measured slot. Never delay a new lead.
            val yieldExtra = work === idle && (lead?.started == false || nextCandidate(host)?.let { next ->
                active.size > 1 || !canOverlap(next.request) || windows.values.any { window ->
                    window.candidates.any { !it.started && !it.request.afterCover && it.request.key != next.request.key }
                }
            } == true)
            if (!wanted || yieldExtra || work === excess || (occupied && !(spare && accelerated(work.request)))) {
                if (wanted && work !== idle) setStarted(work.key, false)
                cancelActive(work)
            }
        }
        if (lead != null && !lead.started && active.isEmpty() && visible.isEmpty()) {
            leadBarrier = CompletableDeferred()
            begin(lead, true)
            return
        }
        while (active.values.none { it.cancelling }) {
            val next = nextCandidate(host) ?: return
            if (next.request.afterCover && (occupied || active.isNotEmpty())) return
            val fast = canOverlap(next.request)
            if (occupied && !fast) return
            if (active.values.count { !it.lead } >= if (fast) 2 else 1) return
            begin(next, false)
        }
    }

    private fun begin(next: Candidate, lead: Boolean) {
        val work = Active(next.request, lead)
        setStarted(work.key, true)
        active[work.key] = work
        work.cancel = start(next.request) { failed -> complete(work, failed) }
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
