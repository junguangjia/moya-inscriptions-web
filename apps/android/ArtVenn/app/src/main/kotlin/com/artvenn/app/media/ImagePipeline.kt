package com.artvenn.app.media

import android.content.Context
import coil3.Image
import coil3.ImageLoader
import coil3.Uri
import coil3.decode.Decoder
import coil3.fetch.Fetcher
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.DeDupeConcurrentRequestStrategy
import coil3.network.ktor3.KtorNetworkFetcherFactory
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.serviceLoaderEnabled
import coil3.size.Dimension
import coil3.size.Scale
import coil3.size.Size
import com.artvenn.app.graph.RenditionTag
import com.artvenn.app.graph.RequestObservation
import com.artvenn.reading.RenditionCandidate
import com.artvenn.reading.RenditionSelection
import io.ktor.client.HttpClient
import com.artvenn.model.PublishedLivePhoto
import java.io.FileDescriptor
import java.io.File
import java.net.URI
import kotlinx.coroutines.CompletableDeferred
import okio.Path.Companion.toOkioPath

/**
 * The image pipeline of one reader identity (M27, M28, P4): one Coil [ImageLoader] on the shared
 * image Ktor client, a bounded memory cache and a bounded disk cache under
 * `cacheDir/images/<identity>/`. Memory and disk entries are keyed by the stable cache identity
 * ([com.artvenn.reading.MediaCacheIdentity]), never by the volatile URL; every fetch uses the
 * resolved URL exactly. Decoding runs on Coil's background dispatchers. [decoders] and [fetchers]
 * are additions for tests and the debug build's QA harness, which serves its synthetic media from
 * debug assets; the product graph passes none.
 */
class ImagePipeline(
    context: Context,
    val readerIdentity: String,
    private val backendOrigin: String?,
    private val allowCleartext: Boolean,
    httpClient: () -> HttpClient,
    private val observation: RequestObservation? = null,
    decoders: List<Decoder.Factory> = emptyList(),
    fetchers: List<Fetcher.Factory<Uri>> = emptyList(),
    private val livePhotoRemote: LivePhotoRemote? = null,
    ownerWorkImageFetcher: Fetcher.Factory<OwnerWorkImage>? = null,
) {
    private val appContext = context.applicationContext

    /** `cacheDir/images/<identity>/`, resolved on Coil's disk thread at first use. */
    val diskDirectory: File get() = imageCacheDirectory(appContext, readerIdentity)

    val imageLoader: ImageLoader = ImageLoader.Builder(appContext)
        // No other network stack: Coil's service loader would add a fetcher with its own client.
        .serviceLoaderEnabled(false)
        .components {
            // Fetchers given here are asked before the network fetcher.
            fetchers.forEach { add(it) }
            ownerWorkImageFetcher?.let { add(it) }
            add(KtorNetworkFetcherFactory(httpClient = httpClient, concurrentRequestStrategy = { DeDupeConcurrentRequestStrategy() }))
            decoders.forEach { add(it) }
        }
        .memoryCache { MemoryCache.Builder().maxSizePercent(appContext, MEMORY_CACHE_PERCENT).build() }
        .diskCache {
            DiskCache.Builder()
                .directory(diskDirectory.toOkioPath())
                .maxSizeBytes(DISK_CACHE_BYTES)
                .build()
        }
        .build()

    private val discoverPrefetch = DiscoverImagePrefetchQueue { work, complete ->
        var decoded: Image? = null
        val capture: ((Image?) -> Unit)? = work.onDecoded?.let { { image -> decoded = image } }
        val request = imageLoader.enqueue(inlineRequest(work.source, work.frame, onDecoded = capture))
        request.job.invokeOnCompletion { failure ->
            complete()
            if (failure == null) work.onDecoded?.invoke(decoded)
        }
        request::dispose
    }

    /** The inline source of [media] for a slot of [demandPx] physical pixels, or null when unusable. */
    fun inlineSource(media: ImageMedia, demandPx: Double): ImageSource? =
        ImageSources.inline(media, demandPx, readerIdentity, backendOrigin, allowCleartext)

    /** The widest already-decoded inline preview of a published image, if the target needs a load. */
    internal fun cachedInlinePreview(media: ImageMedia, target: ImageSource): Image? {
        if (!target.reusablePreview) return null
        val cache = imageLoader.memoryCache ?: return null
        if (cache[MemoryCache.Key(target.cacheIdentity)] != null) return null
        return RenditionSelection.inline(media.responsive).asReversed().firstNotNullOfOrNull { candidate ->
            if (candidate.width >= target.candidate.width) return@firstNotNullOfOrNull null
            val preview = ImageSources.resolve(media, candidate, readerIdentity, backendOrigin, allowCleartext)
                ?.takeIf { it.reusablePreview } ?: return@firstNotNullOfOrNull null
            cache[MemoryCache.Key(preview.cacheIdentity)]?.image?.takeIf { it.shareable }
        }
    }

    /** The request a slot issues for [source]; [sizePx] bounds the decode for prefetches. */
    fun request(source: ImageSource, sizePx: Int? = null, preview: Image? = null): ImageRequest =
        requestBuilder(source, preview)
            .apply { if (sizePx != null) size(Size(Dimension(sizePx), Dimension.Undefined)) }
            .build()

    internal fun inlineRequest(source: ImageSource, frame: InlineImageFrame, preview: Image? = null, onDecoded: ((Image?) -> Unit)? = null): ImageRequest =
        requestBuilder(source, preview)
            .size(frame.width, frame.height)
            .scale(if (frame.framing is ImageFraming.Cover) Scale.FILL else Scale.FIT)
            .apply {
                if (onDecoded != null) listener(onSuccess = { _, result -> onDecoded(result.image) }, onError = { _, _ -> onDecoded(null) })
            }
            .build()

    internal fun setLookAhead(lane: DiscoverImageLookAhead, registration: Any, targets: List<InlinePrefetchTarget>) {
        updateLookAhead(lane, registration, lookAheadRequests(targets, null))
    }

    internal fun lookAheadRequests(targets: List<InlinePrefetchTarget>, homeSlow: Boolean?): List<DiscoverImagePrefetchQueue.Request> =
        targets.take(DISCOVER_LOOK_AHEAD_COUNT).mapNotNull { (media, frame, homeStill) ->
            if (frame.width <= 0 || frame.height <= 0) return@mapNotNull null
            val regular = inlineSource(media, frame.demandPx(media.responsive)) ?: return@mapNotNull null
            val preview = if (homeStill && homeSlow != null && !inlineMemoryReady(regular)) homePreviewSource(media, regular) else null
            val source = preview?.takeIf { homeSlow == true || (hasDiskBytes(it) && !hasDiskBytes(regular)) } ?: regular
            if (!canLookAhead(source, allowCleartext, backendOrigin)) return@mapNotNull null
            DiscoverImagePrefetchQueue.Request(source, frame, homePreview = source != regular)
        }

    internal fun updateLookAhead(
        lane: DiscoverImageLookAhead,
        registration: Any,
        requests: List<DiscoverImagePrefetchQueue.Request>,
        homeWindow: Boolean = false,
    ) {
        discoverPrefetch.update(lane, registration, requests, homeWindow)
    }

    internal fun homePreviewSource(media: ImageMedia, regular: ImageSource): ImageSource? {
        if (media.owner != null || !canLookAhead(regular, allowCleartext, backendOrigin)) return null
        val candidate = homePreviewCandidate(media.responsive, regular.candidate) ?: return null
        return ImageSources.resolve(media, candidate, readerIdentity, backendOrigin, allowCleartext)
            ?.takeIf { canLookAhead(it, allowCleartext, backendOrigin) }
    }

    internal fun inlineMemoryReady(source: ImageSource): Boolean =
        imageLoader.memoryCache?.get(MemoryCache.Key(source.cacheIdentity)) != null

    private fun hasDiskBytes(source: ImageSource): Boolean =
        imageLoader.diskCache?.openSnapshot(source.cacheIdentity)?.use { true } == true

    internal fun refreshHomeLookAhead() = discoverPrefetch.refreshHomeWindows()

    internal suspend fun upgradeHomeImage(source: ImageSource, frame: InlineImageFrame): Image? {
        val completed = CompletableDeferred<Image?>()
        val lane = DiscoverImageLookAhead.UPGRADE
        val registration = Any()
        val request = DiscoverImagePrefetchQueue.Request(source, frame) { completed.complete(it) }
        try {
            updateLookAhead(lane, registration, listOf(request))
            return completed.await()
        } finally {
            updateLookAhead(lane, registration, emptyList())
        }
    }

    internal fun showInlineImage(source: ImageSource, frame: InlineImageFrame): DiscoverImagePrefetchQueue.Visible =
        discoverPrefetch.show(DiscoverImagePrefetchQueue.Request(source, frame))

    internal fun isLookingAhead(source: ImageSource, frame: InlineImageFrame): Boolean =
        discoverPrefetch.isFetching(DiscoverImagePrefetchQueue.Request(source, frame))

    private fun requestBuilder(source: ImageSource, preview: Image?): ImageRequest.Builder {
        val owner = source.ownerRequest
        if (owner == null) {
            observation?.registerImage(
                source.url,
                source.cacheIdentity,
                RenditionTag(source.candidate.width, source.candidate.height, source.beyondAnchor),
            )
        }
        return ImageRequest.Builder(appContext)
            .data(owner ?: source.url)
            .memoryCacheKey(source.cacheIdentity)
            .diskCacheKey(source.cacheIdentity)
            .apply {
                if (owner != null) {
                    memoryCachePolicy(CachePolicy.DISABLED)
                    diskCachePolicy(CachePolicy.DISABLED)
                }
            }
            .apply {
                if (preview != null) {
                    placeholder(preview)
                    error(preview)
                }
            }
    }

    /**
     * Prefetch the card renditions of a next page: each entry is a card's cover media and its
     * slot demand in physical pixels. Only inline renditions are requested (never `full`), at
     * most [MAX_PREFETCH] of them; the decoded images land in the same caches the slots read.
     */
    fun prefetchCards(cards: List<Pair<ImageMedia, Double>>) {
        for ((media, demandPx) in cards.take(MAX_PREFETCH)) {
            val source = inlineSource(media, demandPx) ?: continue
            imageLoader.enqueue(request(source, sizePx = demandPx.toInt().coerceAtLeast(1)))
        }
    }

    /**
     * The Viewer's request for any listed candidate, zoom levels included. This is the only way
     * to request a rendition wider than the anchor (`full`), and only the Viewer calls it.
     */
    fun viewerRequest(media: ImageMedia, candidate: RenditionCandidate): ImageRequest? =
        viewerSource(media, candidate)?.let { request(it) }

    /** The resolved Viewer source of [candidate] (its URL and cache identity), or null when unusable. */
    fun viewerSource(media: ImageMedia, candidate: RenditionCandidate): ImageSource? =
        ImageSources.resolve(media, candidate, readerIdentity, backendOrigin, allowCleartext)

    internal suspend fun prepareLivePhoto(photo: PublishedLivePhoto, consume: suspend (FileDescriptor) -> Unit) {
        checkNotNull(livePhotoRemote).prepare(appContext.cacheDir, photo, consume)
    }

    /** Remove every cached image of this identity (memory and disk). Call off the main thread. */
    fun clear() {
        discoverPrefetch.clear()
        imageLoader.memoryCache?.clear()
        imageLoader.diskCache?.clear()
    }

    companion object {
        /** The memory cache: 20 % of the app's memory class (Coil's own default is 20 to 25 %). */
        const val MEMORY_CACHE_PERCENT: Double = 0.20

        /** The disk cache of one identity: 128 MiB. */
        const val DISK_CACHE_BYTES: Long = 128L * 1024 * 1024

        /** Prefetch covers at most one next page of cards (the Catalog list's 24). */
        const val MAX_PREFETCH: Int = 24

        fun imageCacheDirectory(context: Context, readerIdentity: String): File =
            File(context.cacheDir, "images/$readerIdentity")
    }
}

/** Only the normal, versioned still variants on the public delivery channel are speculative. */
internal fun canLookAhead(source: ImageSource, allowCleartext: Boolean, backendOrigin: String?): Boolean {
    if (!source.publishedInline) return false
    val url = runCatching { URI(source.url) }.getOrNull() ?: return false
    val host = url.host ?: return false
    if (url.rawQuery != null || url.rawFragment != null || url.rawUserInfo != null) return false
    val backend = backendOrigin?.let { runCatching { URI(it) }.getOrNull() }
    if (url.scheme == "https") return !host.equals(backend?.host, ignoreCase = true)
    // A versioned test fixture may use the configured Development origin.
    return allowCleartext && url.scheme == "http" && backend?.scheme == "http" &&
        host.equals(backend.host, ignoreCase = true) && url.port == backend.port
}
