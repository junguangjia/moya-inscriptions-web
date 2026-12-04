package com.artvenn.reading

import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTargetType
import com.artvenn.model.FeedFrame
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

// The single-column post of 发现 in 书法模式 (M12), ported from
// apps/web/features/authors/feed-post.tsx (heading, body, trailing action, PostDate),
// feed-post-media.ts (feedPostMedia), feed-post-strip-geometry.ts (stripProgress, stripIndex),
// feed-post-dots.tsx with apps/web/features/detail/media-dot-window.ts (the dot row) and
// feed-post-body.tsx (collapsedOpening). Under the A2a rules a work's title, body and trailing
// 查看详情 open its Detail as a Catalog item's do; still absent (A1 ruling 1, A2a rulings 2 and 3):
// the actions but the trailing one, colophons (so no seal and no comments region), the like and
// the long press.

/** One image of a post's stage. [feed] is the author's framing, kept for works only. */
public data class PostImage(
    public val id: String,
    public val responsive: ResponsiveMedia,
    public val placeholderColor: String?,
    public val feed: FeedFrame?,
)

/** `feedPostMedia`: the post's images in card order. */
public object FeedPostMedia {
    /** CARD_GALLERY_MAXIMUM (packages/contracts/src/schemas.ts): a gallery holds at most 10 images. */
    public const val GALLERY_MAXIMUM: Int = 10

    /**
     * The gallery, or else the card image, or nothing. A work keeps each image's feed framing;
     * a Catalog image is never framed. Gallery `live` flags are ignored: motion never plays.
     */
    public fun images(card: ContentCard): List<PostImage> {
        val work = card.target.type == ContentTargetType.WORK
        val gallery = card.gallery
        return if (gallery != null) {
            gallery.take(GALLERY_MAXIMUM).map {
                PostImage(it.id, ResponsiveMedia.of(it), it.placeholderColor, it.feed.takeIf { work })
            }
        } else {
            listOfNotNull(card.media).map {
                PostImage(it.id, ResponsiveMedia.of(it), it.placeholderColor, it.feed.takeIf { work })
            }
        }
    }
}

/** What a post shows above its title. */
public enum class PostStage {
    /** The image stage (with dots from two images). */
    IMAGES,

    /** The 暂无公开图像 box: a Catalog item without media, or a work with no media and no text. */
    MISSING,

    /** Nothing: a text-only work, whose text is the post. */
    NONE,
}

/** The line under the stage. */
public sealed interface PostHeading {
    /** The title (two lines until expanded). A Catalog or work title opens its Detail (`打开{label}`). */
    public data class Title(public val text: String, public val opensDetail: Boolean) : PostHeading

    /** The opening of an untitled item that is not a work (two lines, never interactive). */
    public data class Summary(public val text: String) : PostHeading

    /** No line: an untitled work's body serves as its opening line. */
    public data object None : PostHeading
}

/** The trailing action of a post. */
public enum class PostTrailing {
    /** 展开正文 / 收起正文: a work whose body overflows three lines. */
    EXPAND,

    /** 查看详情: a Catalog item, or a work without body text, which opens its Detail. */
    DETAIL,

    /** Nothing: a work whose body fits (its body opens the Detail). */
    NONE,
}

/** The parts of a post (feed-post.tsx) under the A2a rules. */
public object FeedPostParts {
    public fun stage(card: ContentCard): PostStage = when {
        FeedPostMedia.images(card).isNotEmpty() -> PostStage.IMAGES
        CardText.textOnly(card) -> PostStage.NONE
        else -> PostStage.MISSING
    }

    public fun heading(card: ContentCard): PostHeading {
        val work = card.target.type == ContentTargetType.WORK
        val excerpt = CardText.excerpt(card)
        return when {
            card.title.isNotEmpty() -> PostHeading.Title(card.title, opensDetail = card.target.type != ContentTargetType.UNKNOWN)
            work || excerpt.isEmpty() -> PostHeading.None
            else -> PostHeading.Summary(excerpt)
        }
    }

    /** `hasBody`: a work with a non-empty excerpt shows it as its body. */
    public fun hasBody(card: ContentCard): Boolean =
        card.target.type == ContentTargetType.WORK && CardText.excerpt(card).isNotEmpty()

    /**
     * The trailing action (`FeedPostActions`): 查看详情 for a Catalog item and for a work without
     * body text; 展开正文 for a work whose body overflows; otherwise none (the body opens Detail).
     */
    public fun trailing(card: ContentCard, bodyOverflows: Boolean): PostTrailing = when {
        card.target.type == ContentTargetType.CATALOG -> PostTrailing.DETAIL
        !hasBody(card) -> PostTrailing.DETAIL
        bodyOverflows -> PostTrailing.EXPAND
        else -> PostTrailing.NONE
    }

    /** The province badge sits on the stage of Catalog items only. */
    public fun showsProvince(card: ContentCard): Boolean = card.target.type == ContentTargetType.CATALOG
}

/** JavaScript `Math.round`: halves round towards positive infinity. */
internal fun jsRound(value: Double): Double = floor(value + 0.5)

/**
 * The right-to-left image strip (feed-post-strip-geometry.ts). The first image sits at the
 * right edge; a rightward swipe brings the next one in from the left, one image per fling.
 */
public object PostStrip {
    /** `stripProgress`: the distance from the right edge in image widths; 0 without a width. */
    public fun progress(offset: Double, width: Double): Double = if (width <= 0) 0.0 else offset / width

    /** `stripIndex`: the settled image, the nearest one within the strip. */
    public fun index(progress: Double, count: Int): Int =
        min(max(0, count - 1).toDouble(), max(0.0, jsRound(progress))).toInt()
}

/** One dot of the window: the image [index] and whether it is a smaller edge dot. */
public data class PostDot(public val index: Int, public val edge: Boolean)

/** The dot row under a post's stage (feed-post-dots.tsx, media-dot-window.ts), without the seal. */
public object PostDots {
    /** `mediaDotWindow`: at most this many dots. */
    public const val WINDOW: Int = MediaDotWindow.MAXIMUM

    /**
     * Whether the row shows: from two images. Without colophons there is no seal, so a
     * single-image post has no row (`count < 2 && !hasComments`).
     */
    public fun shown(count: Int): Boolean = count >= 2

    /** The dot the live swipe progress points at. */
    public fun indicated(progress: Double, count: Int): Int =
        min(max(0, count - 1).toDouble(), max(0.0, jsRound(progress))).toInt()

    /** `mediaDotWindow`: five dots around [active], smaller at an edge where more images continue. */
    public fun window(total: Int, active: Int): List<PostDot> = MediaDotWindow.window(total, active)

    /** How near the swipe progress is to [index]: 1 on it, 0 a whole image or more away. */
    public fun nearness(progress: Double, index: Int): Double = max(0.0, 1 - abs(progress - index))

    /** The dot's size: 6 grows to 8, or an edge dot 4 grows to 8, with [near] (dp, from the Web's px). */
    public fun size(edge: Boolean, near: Double): Double = (if (edge) 4.0 else 6.0) + (if (edge) 4.0 else 2.0) * near
}

/** A work's body text (feed-post-body.tsx). */
public object PostBody {
    /** The collapsed body shows three lines. */
    public const val COLLAPSED_LINES: Int = 3

    /** The accessible opening keeps at most this many characters. */
    public const val OPENING_MAXIMUM: Int = 160

    /**
     * `collapsedOpening`: what assistive technology reads of a collapsed body that overflows.
     * It keeps whole code points: at most [OPENING_MAXIMUM], never the whole text, and, when
     * [fittingLength] (the UTF-16 length of the text laid out within the three lines) is
     * known, only those that fit; then trims trailing whitespace and adds "…".
     */
    public fun collapsedOpening(value: String, fittingLength: Int? = null): String {
        if (value.isEmpty()) return ""
        val ends = ArrayList<Int>()
        var offset = 0
        while (offset < value.length) {
            offset += Character.charCount(value.codePointAt(offset))
            ends += offset
        }
        var count = min(OPENING_MAXIMUM, ends.size - 1)
        if (fittingLength != null) count = min(count, ends.count { it <= fittingLength })
        val kept = if (count <= 0) "" else value.substring(0, ends[count - 1])
        return kept.trimEnd(JsText::isWhitespace) + "…"
    }
}

/** A post's publication day: [year] is null within the current year (M月d日), else yyyy年M月d日. */
public data class PublicationDay(public val year: Int?, public val month: Int, public val day: Int)

/** `PostDate` (feed-post.tsx): the first publication day in the device time zone. */
public object PublicationDate {
    /**
     * The day of [value], or null when it is absent or unparsable (no date row). An instant
     * with an offset is read as such; a date-time without an offset is local time and a bare
     * date is UTC midnight, as JavaScript's `Date` reads them.
     */
    public fun day(value: String?, now: Instant, zone: ZoneId): PublicationDay? {
        if (value.isNullOrEmpty()) return null
        val instant = parse(value, zone) ?: return null
        val published = instant.atZone(zone)
        val current = now.atZone(zone)
        return PublicationDay(
            year = published.year.takeIf { it != current.year },
            month = published.monthValue,
            day = published.dayOfMonth,
        )
    }

    /**
     * The day of [value] with its year always set (`Intl.DateTimeFormat("zh-CN", {dateStyle:
     * "long"})`, the work Detail's publication line), or null when absent or unparsable.
     */
    public fun fullDay(value: String?, zone: ZoneId): PublicationDay? {
        if (value.isNullOrEmpty()) return null
        val published = (parse(value, zone) ?: return null).atZone(zone)
        return PublicationDay(published.year, published.monthValue, published.dayOfMonth)
    }

    private fun parse(value: String, zone: ZoneId): Instant? =
        attempt { OffsetDateTime.parse(value).toInstant() }
            ?: attempt { LocalDateTime.parse(value).atZone(zone).toInstant() }
            ?: attempt { LocalDate.parse(value).atStartOfDay(ZoneOffset.UTC).toInstant() }

    private inline fun attempt(block: () -> Instant): Instant? = try {
        block()
    } catch (_: DateTimeParseException) {
        null
    }
}
