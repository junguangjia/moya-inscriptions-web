package com.artvenn.app.media

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.IntSize
import com.artvenn.model.CardGalleryItem
import com.artvenn.model.CardMedia
import com.artvenn.model.CatalogDetailMedia
import com.artvenn.model.CatalogMedia
import com.artvenn.model.FeedFit
import com.artvenn.model.FeedFrame
import com.artvenn.model.MediaSources
import com.artvenn.model.PublicApiOperation
import com.artvenn.reading.MediaCacheIdentity
import com.artvenn.reading.RenditionCandidate
import com.artvenn.reading.RenditionSelection
import com.artvenn.reading.ResponsiveMedia
import com.artvenn.reading.SlotDemand
import kotlin.math.ceil

/**
 * One image as the pipeline sees it: the API media id, its rendition fields and its placeholder
 * color. Built from the core-model card, gallery, Catalog and Detail media.
 */
@Immutable
data class ImageMedia(
    val id: String,
    val responsive: ResponsiveMedia,
    val placeholderColor: String?,
    val owner: OwnerWorkImageReader? = null,
) {
    companion object {
        fun of(media: CardMedia): ImageMedia = ImageMedia(media.id, ResponsiveMedia.of(media), media.placeholderColor)

        fun of(media: CardGalleryItem): ImageMedia = ImageMedia(media.id, ResponsiveMedia.of(media), media.placeholderColor)

        fun of(media: CatalogMedia): ImageMedia = ImageMedia(media.id, ResponsiveMedia.of(media), media.placeholderColor)

        fun of(media: CatalogDetailMedia): ImageMedia = ImageMedia(media.id, ResponsiveMedia.of(media), media.placeholderColor)
    }
}

/**
 * How an image fills its slot. [Contain] shows the whole image (never cropped) on the slot's
 * surface; [Cover] fills the slot over the placeholder color, with [y] the vertical position
 * (the Web's `object-position: 50% y`, 0 = top, 0.5 = centred, 1 = bottom).
 */
@Immutable
sealed interface ImageFraming {
    data object Contain : ImageFraming

    data class Cover(val y: Float = CENTRE) : ImageFraming

    /** The width actually drawn by a fitted or cropped image, in physical pixels. */
    fun demandPx(slotWidth: Double, slotHeight: Double, media: ResponsiveMedia): Double =
        when (this) {
            Contain -> SlotDemand.contain(slotWidth, slotHeight, media.width, media.height)
            is Cover -> SlotDemand.cover(slotWidth, slotHeight, media.width, media.height)
        }

    companion object {
        /** MEDIA_FEED_CENTRE (packages/contracts/src/work-publishing-schemas.ts). */
        const val CENTRE: Float = 0.5f

        /** The API feed frame as a framing: `contain`, or `cover` with its `y`; unknown fits show whole. */
        fun of(frame: FeedFrame?, default: ImageFraming): ImageFraming = when (frame?.fit) {
            null -> default
            FeedFit.CONTAIN, FeedFit.UNKNOWN -> Contain
            FeedFit.COVER -> Cover((frame.y ?: CENTRE.toDouble()).coerceIn(0.0, 1.0).toFloat())
        }
    }
}

/** A chosen candidate, its resolved URL and its stable cache identity. */
data class ImageSource(
    val candidate: RenditionCandidate,
    val url: String,
    val cacheIdentity: String,
    val beyondAnchor: Boolean,
    val ownerRequest: OwnerWorkImage? = null,
) {
    /** Normal still derivatives issued by the publication path, without a signed query. */
    internal val publishedInline: Boolean
        get() = ownerRequest == null && !beyondAnchor && PUBLIC_DERIVATIVE.matches(candidate.src)

    /** Only unsigned published HTTPS derivatives may cross visible reading surfaces. */
    internal val reusablePreview: Boolean
        get() = publishedInline && candidate.src.startsWith("https://")

    // The URL may carry a volatile signature; it never appears in logs or toString.
    override fun toString(): String = "ImageSource(${candidate.width}x${candidate.height})"

    private companion object {
        // Matches the published image key shape. Owner/relay and signed URLs carry no such signal.
        val PUBLIC_DERIVATIVE = Regex(
            "https?://[^/?#]+/v1/[0-9a-f]{32}/[0-9a-f]{32}/(?:base|[0-9a-f]{32})/" +
                "(?:thumb|cover|display|viewer)\\.r[1-9][0-9]{0,9}\\.(?:webp|jpg)",
        )
    }
}

/** Choosing and resolving a source (M27, D25). Pure, so it is tested without Android. */
object ImageSources {
    /**
     * The inline source for a slot of [demandPx] physical pixels: the smallest inline rendition
     * that covers it (never a zoom level), resolved through [MediaSources.resolve]. Null when
     * the source is unusable, which shows the failed-media presentation.
     */
    fun inline(
        media: ImageMedia,
        demandPx: Double,
        readerIdentity: String,
        backendOrigin: String?,
        allowCleartext: Boolean,
    ): ImageSource? = resolve(media, RenditionSelection.inlineRendition(media.responsive, demandPx), readerIdentity, backendOrigin, allowCleartext)

    /** Any listed candidate, zoom levels included. Only the Viewer asks for one beyond the anchor. */
    fun resolve(
        media: ImageMedia,
        candidate: RenditionCandidate,
        readerIdentity: String,
        backendOrigin: String?,
        allowCleartext: Boolean,
    ): ImageSource? {
        val resolved = MediaSources.resolve(candidate.src, backendOrigin, allowCleartext) ?: return null
        val candidates = RenditionSelection.usable(media.responsive).ifEmpty { listOf(media.responsive.anchor) }
        val identity = MediaCacheIdentity.of(readerIdentity, media.id, candidate, candidates, resolved.url)
        val owner = media.owner
        val request = owner?.let {
            if (media.id !in it.mediaIds || resolved.operation !in setOf(
                    PublicApiOperation.READ_PUBLISHING_MEDIA, PublicApiOperation.READ_ELIGIBLE_OWNED_MEDIA,
                )
            ) return null
            OwnerWorkImage(candidate.src, media.id, it.accountId, it.revision)
        }
        return ImageSource(candidate, resolved.url, if (owner == null) identity else "$identity:${owner.revision}",
            beyondAnchor = candidate.width > media.responsive.anchor.width, ownerRequest = request)
    }
}

/** Measured before entering the vertically unbounded detail list. A page always decodes
 * for its own final size, even while the preceding image still owns the pager height. */
internal data class DetailImageBounds(val width: Int, val available: Int, val touchTarget: Int) {
    fun sizeFor(media: ResponsiveMedia): IntSize {
        val limit = available.coerceAtLeast(1)
        val height = ceil(width / SlotDemand.aspect(media.width, media.height) - 1e-9).toInt()
        return IntSize(width, height.coerceIn(minOf(touchTarget, limit), limit))
    }
}
