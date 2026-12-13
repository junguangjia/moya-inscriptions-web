package com.artvenn.app.media

import android.content.Context
import coil3.Image
import coil3.ImageLoader
import coil3.Uri
import coil3.decode.Decoder
import coil3.fetch.Fetcher
import coil3.memory.MemoryCache
import coil3.network.DeDupeConcurrentRequestStrategy
import coil3.network.NetworkFetcher
import coil3.network.ktor3.asNetworkClient
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.serviceLoaderEnabled
import coil3.size.Dimension
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size
import com.artvenn.app.graph.RenditionTag
import com.artvenn.app.graph.RequestObservation
import com.artvenn.model.MediaSources
import com.artvenn.model.PublicApiOperation
import com.artvenn.model.PublishedLivePhoto
import com.artvenn.reading.RenditionCandidate
import com.artvenn.reading.RenditionSelection
import io.ktor.client.HttpClient
import java.io.File
import java.io.FileDescriptor
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import com.artvenn.app.storage.CachePressure
import com.artvenn.app.storage.ImageDisks
import com.artvenn.app.storage.SizedImageClient

/**
 * The image pipeline of one reader identity (M27, M28, P4): one Coil [ImageLoader] with a bounded memory cache and a bounded disk cache under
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
    private val platformDisplay: Boolean = false,
    ownerWorkImageFetcher: Fetcher.Factory<OwnerWorkImage>? = null,
    private val activeReader: () -> String = { readerIdentity },
) {
    private val appContext = context.applicationContext
    internal var pressure: CachePressure? = null

    /** `cacheDir/images/<identity>/`, resolved on Coil's disk thread at first use. */
    val diskDirectory: File get() = imageCacheDirectory(appContext, readerIdentity)

    @OptIn(coil3.annotation.ExperimentalCoilApi::class)
    val imageLoader: ImageLoader = ImageLoader.Builder(appContext)
        // Only the explicitly configured client can fetch images.
        .serviceLoaderEnabled(false)
        .components {
            // Fetchers given here are asked before the network fetcher.
            fetchers.forEach { add(it) }
            ownerWorkImageFetcher?.let { add(it) }
            add(NetworkFetcher.Factory(
                networkClient = {
                    val shared = httpClient().asNetworkClient()
                    SizedImageClient(DiscoverNetworkClient(if (platformDisplay) withPublicDisplayHttp3(appContext, shared) else shared))
                },
                concurrentRequestStrategy = { DeDupeConcurrentRequestStrategy() },
            ))
            decoders.forEach { add(it) }
        }
        .memoryCache { MemoryCache.Builder().maxSizePercent(appContext, MEMORY_CACHE_PERCENT).build() }
        .diskCache {
            ImageDisks.attach(diskDirectory, pressure, activeReader)
        }
        .build()

    private val discoverPrefetch = DiscoverImagePrefetchQueue { work, complete ->
        val failed = AtomicBoolean()
        val model = inlineRequest(work.source, work.frame).newBuilder()
            .listener(onError = { _, _ -> failed.set(true) })
            .build()
        val request = imageLoader.enqueue(model)
        request.job.invokeOnCompletion { cause -> complete(cause == null && failed.get()) }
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

    internal fun inlineRequest(source: ImageSource, frame: InlineImageFrame, preview: Image? = null): ImageRequest =
        requestBuilder(source, preview)
            .size(frame.width, frame.height)
            .scale(if (frame.framing is ImageFraming.Cover) Scale.FILL else Scale.FIT)
            .apply {
                if (frame.discoverPost) {
                    precision(Precision.INEXACT)
                    if (canLookAhead(source, allowCleartext, backendOrigin)) {
                        val work = DiscoverImagePrefetchQueue.Request(source, frame)
                        extras[DiscoverTransferKey] = DiscoverTransfer(source.url) { discoverPrefetch.capacity(work, it) }
                    }
                }
            }
            .build()

    internal fun setLookAhead(lane: DiscoverImageLookAhead, registration: Any, targets: List<InlinePrefetchTarget>) {
        updateLookAhead(lane, registration, lookAheadRequests(targets))
    }

    internal fun lookAheadRequests(targets: List<InlinePrefetchTarget>): List<DiscoverImagePrefetchQueue.Request> =
        buildList {
            var firstCoverId: String? = null
            for ((media, frame, afterCoverId) in targets) {
                if (frame.width <= 0 || frame.height <= 0) continue
                // Owner and non-public filtering can remove the parent cover independently.
                if (afterCoverId != null && afterCoverId != firstCoverId) continue
                val regular = inlineSource(media, frame.demandPx(media.responsive)) ?: continue
                if (!canLookAhead(regular, allowCleartext, backendOrigin)) continue
                if (firstCoverId == null) firstCoverId = media.id
                add(DiscoverImagePrefetchQueue.Request(regular, frame, afterCover = afterCoverId != null))
            }
        }

    internal fun updateLookAhead(
        lane: DiscoverImageLookAhead,
        registration: Any,
        requests: List<DiscoverImagePrefetchQueue.Request>,
    ) {
        discoverPrefetch.update(lane, registration, requests)
    }

    /** Match CommunityPersonAvatar's 48 dp list slot. Never speculate on an original or owner URL. */
    internal suspend fun prepareInboxAvatar(media: ImageMedia) {
        if (media.owner != null || media.responsive.renditions.isNullOrEmpty()) return
        val demand = 48f * appContext.resources.displayMetrics.density
        val source = inlineSource(media, demand.toDouble()) ?: return
        val raw = source.candidate.src
        if (MediaSources.resolve(raw, backendOrigin, allowCleartext)?.operation != PublicApiOperation.READ_PROFILE_MEDIA_RENDITION ||
            raw.substringAfterLast('/') !in setOf("avatar-128", "avatar-512") || inlineMemoryReady(source)
        ) return
        val px = demand.roundToInt().coerceAtLeast(1)
        imageLoader.execute(requestBuilder(source, null).size(px, px).scale(Scale.FILL).precision(Precision.INEXACT).build())
    }

    internal fun canPrepareReading(large: Boolean): Boolean = discoverPrefetch.idle(large)

    internal fun inlineMemoryReady(source: ImageSource): Boolean =
        imageLoader.memoryCache?.get(MemoryCache.Key(source.cacheIdentity)) != null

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

        /** One 128 MiB installation allowance, handed off between active readers. */
        const val DISK_CACHE_BYTES: Long = com.artvenn.app.storage.IMAGE_BYTES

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
