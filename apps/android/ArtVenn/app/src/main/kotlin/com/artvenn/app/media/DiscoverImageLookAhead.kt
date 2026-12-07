package com.artvenn.app.media

import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.artvenn.reading.ResponsiveMedia
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.awaitCancellation

/** Geometry shared by the prefetch and the painter that will use its decoded image. */
internal data class InlineImageFrame(
    val width: Int,
    val height: Int,
    val framing: ImageFraming,
    val renditionDemandPx: Double? = null,
) {
    fun demandPx(media: ResponsiveMedia): Double = renditionDemandPx
        ?: framing.demandPx(width.toDouble(), height.toDouble(), media)
}

internal data class InlinePrefetchTarget(val media: ImageMedia, val frame: InlineImageFrame)

/** Gallery reading takes precedence while the next image is still pending. */
internal enum class DiscoverImageLookAhead { GALLERY, FEED }

internal val LocalDiscoverGalleryLookAhead = staticCompositionLocalOf { false }
internal val LocalCoordinatedInlineImages = staticCompositionLocalOf { false }
internal val LocalDiscoverPrefetchEnabled = staticCompositionLocalOf { true }

internal data class GalleryPosition(val page: Int, val direction: Int = 1) {
    fun settledAt(next: Int): GalleryPosition =
        if (next == page) this else GalleryPosition(next, if (next > page) 1 else -1)

    fun adjacent(count: Int): Int? = (page + direction).takeIf { page in 0 until count && it in 0 until count }
}

/** The active Detail follows the pager's last settled direction, one image at a time. */
@Composable
internal fun PagerImageLookAhead(pager: PagerState, count: Int, targetAt: (Int) -> InlinePrefetchTarget?) {
    if (!LocalCoordinatedInlineImages.current) return
    var last by remember(pager) { mutableStateOf(GalleryPosition(pager.settledPage)) }
    val position = last.settledAt(pager.settledPage)
    LaunchedEffect(position) { last = position }
    DiscoverImageLookAheadEffect(DiscoverImageLookAhead.GALLERY, position.adjacent(count)?.let(targetAt))
}

@Composable
internal fun DiscoverImageLookAheadEffect(lane: DiscoverImageLookAhead, target: InlinePrefetchTarget?) {
    if (!LocalDiscoverPrefetchEnabled.current || target == null) return
    if (LocalOwnerWorkImageReader.current?.let { target.media.id in it.mediaIds } == true) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by lifecycle.currentStateFlow.collectAsState()
    if (!state.isAtLeast(Lifecycle.State.RESUMED)) return
    val pipeline = LocalImagePipeline.current?.value ?: return
    LaunchedEffect(pipeline, lane, target) {
        awaitLookAheadFrame(lane)
        val release = pipeline.lookAhead(lane, target)
        try {
            awaitCancellation()
        } finally {
            release?.invoke()
        }
    }
}

internal suspend fun awaitLookAheadFrame(lane: DiscoverImageLookAhead) {
    // Let new visible images register, then give this layout's gallery the first opportunity.
    withFrameNanos { }
    if (lane == DiscoverImageLookAhead.FEED) withFrameNanos { }
}

/** One speculative request per image pipeline, including its decode. */
internal class DiscoverImagePrefetchQueue(
    private val start: (Request, () -> Unit) -> (() -> Unit),
) {
    internal data class Request(val source: ImageSource, val frame: InlineImageFrame) {
        // Feed crop alignment changes draw placement, not the bitmap cache's decode geometry.
        val key = Key(source.cacheIdentity, frame.width, frame.height, frame.framing is ImageFraming.Cover)
    }

    internal data class Key(val cacheIdentity: String, val width: Int, val height: Int, val fills: Boolean)
    internal class Visible(val ready: Deferred<Unit>?, val finish: () -> Unit)

    private class Candidate(val request: Request, val owners: MutableSet<Any> = mutableSetOf(), var started: Boolean = false)
    private class Active(
        val key: Key,
        val ready: CompletableDeferred<Unit> = CompletableDeferred(),
        var cancel: (() -> Unit)? = null,
        var cancelling: Boolean = false,
    )

    private val slots = mutableMapOf<DiscoverImageLookAhead, Candidate>()
    private val visible = mutableMapOf<Any, Key>()
    private var active: Active? = null

    @Synchronized
    fun submit(lane: DiscoverImageLookAhead, request: Request): () -> Unit {
        val registration = Any()
        val candidate = slots[lane]?.takeIf { it.request.key == request.key }
            ?: Candidate(request).also { slots[lane] = it }
        candidate.owners += registration
        advance()
        return { remove(lane, candidate, registration) }
    }

    @Synchronized
    fun isFetching(request: Request): Boolean = active?.key == request.key

    @Synchronized
    fun show(request: Request): Visible {
        val slot = Any()
        visible[slot] = request.key
        // This slot already has a real request or is about to attach to its ongoing prefetch.
        slots.values.filter { it.request.key == request.key }.forEach { it.started = true }
        val pending = active?.takeIf { it.key == request.key }?.ready
        advance()
        return Visible(pending) { finish(slot) }
    }

    @Synchronized
    fun clear() {
        slots.clear()
        visible.clear()
        cancelActive()
    }

    @Synchronized
    private fun remove(lane: DiscoverImageLookAhead, candidate: Candidate, registration: Any) {
        candidate.owners -= registration
        if (candidate.owners.isEmpty() && slots[lane] === candidate) slots.remove(lane)
        advance()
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

    private fun advance() {
        active?.let { work ->
            val promoted = work.key in visible.values
            val stillWanted = slots.values.any { it.request.key == work.key }
            if (!work.cancelling && !promoted && (!stillWanted || visible.isNotEmpty())) {
                if (stillWanted) slots.values.filter { it.request.key == work.key }.forEach { it.started = false }
                cancelActive()
            }
        }
        if (active != null || visible.isNotEmpty()) return
        val next = DiscoverImageLookAhead.entries.firstNotNullOfOrNull { lane -> slots[lane]?.takeUnless { it.started } }
            ?: return
        val key = next.request.key
        slots.values.filter { it.request.key == key }.forEach { it.started = true }
        val work = Active(key)
        active = work
        work.cancel = start(next.request) { complete(work) }
    }

    private fun cancelActive() {
        val work = active ?: return
        if (work.cancelling) return
        work.cancelling = true
        // Keep the permit until the request has actually unwound.
        work.cancel?.invoke()
    }
}
