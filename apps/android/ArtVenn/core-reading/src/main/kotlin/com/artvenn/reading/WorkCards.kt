package com.artvenn.reading

import com.artvenn.model.CardGalleryItem
import com.artvenn.model.CardMedia
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.UserWork
import com.artvenn.model.WorkCoverSource
import com.artvenn.model.WorkMediaKind

// The 作品 tab's cards made from the works themselves (N03): apps/web/features/authors/
// profile-list.tsx `workCard` and `workCardExcerpt`, with packages/contracts/src/
// work-publishing-text.ts (`normalizePublishingBody`, WORK_EXCERPT_MAXIMUM) and
// packages/contracts/src/schemas.ts (CARD_GALLERY_MAXIMUM).

/** A work as the card a feed or profile grid shows. Pure; ported as-is from the Web. */
public object WorkCards {
    /** Card excerpts: the opening of the body, in code points. */
    public const val EXCERPT_MAXIMUM: Int = 160

    /** The shown images a card lists. */
    public const val GALLERY_MAXIMUM: Int = 10

    /**
     * `workCardExcerpt`: CRLF and lone CR become LF, outer ECMAScript whitespace is trimmed, then
     * a body longer than [EXCERPT_MAXIMUM] code points is cut there and trimmed again.
     */
    public fun excerpt(body: String): String {
        val normalized = JsText.trim(body.replace("\r\n", "\n").replace('\r', '\n'))
        if (normalized.codePointCount(0, normalized.length) <= EXCERPT_MAXIMUM) return normalized
        return JsText.trim(normalized.substring(0, normalized.offsetByCodePoints(0, EXCERPT_MAXIMUM)))
    }

    /**
     * `workCard`: the cover is the media named by `coverMediaId`, else the first. The card still
     * is `coverSrc` when the field is present (null means the revision has no presentable cover,
     * so the card is its text), else the cover's own source. The `coverRenditions` entry that is
     * the still gives the cover's size and its candidates. The gallery lists the first
     * [GALLERY_MAXIMUM] images (each keeping only candidates no larger than itself, the Live flag
     * instead of motion); it and the image count are present only with a shown cover.
     */
    public fun card(work: UserWork): ContentCard {
        val cover = work.media.firstOrNull { it.id == work.coverMediaId } ?: work.media.firstOrNull()
        val src: String? = when (val stated = work.coverSrc) {
            WorkCoverSource.Unstated -> cover?.src
            WorkCoverSource.None -> null
            is WorkCoverSource.Source -> stated.src
        }
        val anchor = if (src == null) null else work.coverRenditions?.firstOrNull { it.src == src }
        val excerpt = excerpt(work.text)
        val gallery = work.media.take(GALLERY_MAXIMUM).map { entry ->
            val renditions = entry.renditions?.filter { it.width <= entry.width && it.height <= entry.height }
            CardGalleryItem(
                id = entry.id,
                src = entry.src,
                width = entry.width.toLong(),
                height = entry.height.toLong(),
                placeholderColor = entry.placeholderColor,
                renditions = renditions?.takeIf { it.isNotEmpty() },
                feed = entry.feed,
                live = if (entry.kind == WorkMediaKind.LIVE) true else null,
            )
        }
        val media = if (cover == null || src == null) {
            null
        } else {
            CardMedia(
                id = cover.id,
                src = src,
                width = (anchor?.width ?: cover.width).toLong(),
                height = (anchor?.height ?: cover.height).toLong(),
                placeholderColor = cover.placeholderColor,
                renditions = if (anchor == null) null else work.coverRenditions,
                feed = work.coverFeed,
            )
        }
        val listsGallery = media != null && gallery.isNotEmpty()
        return ContentCard(
            target = ContentTarget(ContentTargetType.WORK, work.id),
            title = work.title,
            aliases = emptyList(),
            authorId = work.authorId,
            firstPublishedAt = work.firstPublishedAt,
            kind = null,
            media = media,
            excerpt = excerpt.ifEmpty { null },
            gallery = if (listsGallery) gallery else null,
            live = cover?.kind == WorkMediaKind.LIVE && src != null,
            mediaCount = if (listsGallery) work.media.size.toLong() else null,
        )
    }
}
