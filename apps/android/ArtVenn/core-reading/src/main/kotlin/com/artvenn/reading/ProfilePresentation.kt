package com.artvenn.reading

import com.artvenn.model.ContentCard
import com.artvenn.model.ProfileMedia
import kotlin.math.max
import kotlin.math.min

// The author profile's presentation rules (N02, N03): the cover geometry and stages of
// apps/web/features/authors/author-profile.tsx (restTop, pinShift, coverTooTall, coverFree,
// coverCollapse, layoutCover, markCover, cardBox), the header and cover images of
// apps/web/features/media/profile-image.ts, and the reading card's text rules of
// apps/web/features/authors/profile-reading-card.tsx with
// apps/web/features/home/desktop-card-frame.tsx (`desktopCardTitleParts`).

/**
 * The measured profile, in pixels. [coverHeight] is the profile section (the cover: its top
 * padding is the top bar), [panelTop] the identity panel's top in it and [headTop] the avatar row's
 * top in the panel; [pinShift] is the panel's bottom padding less [ProfileCover.PIN_GAP] (at least
 * 0); [footGap] is `--yoyi-space-9`. [reading] is the 书法模式 profile (`compactProfile`).
 */
public data class ProfileCoverMeasure(
    public val photo: Boolean,
    public val reading: Boolean,
    public val coverHeight: Float,
    public val barHeight: Float,
    public val panelTop: Float,
    public val headTop: Float,
    public val pinShift: Float,
    public val tabsHeight: Float,
    public val viewport: Float,
    public val footGap: Float,
    public val density: Float = 1f,
)

/**
 * The cover's layout for one measurement (`layoutCover`). Offsets are the page's scroll position
 * (`top`): 0 shows the whole cover; [collapse] is where the tabs pin. [restTop] puts the avatar
 * row [ProfileCover.REST_GAP] under the top bar. [free] is `data-cover-free` (a photo cover that
 * scrolls away whole), [snap] is `data-cover-snap` (native snapping between 0 and [collapse]).
 * [rest] is where the stage progress reaches 1 and [passedAt] where a free or photo-less top bar
 * turns solid. [pinnedHeight] is `--cover-pinned`, the compact cover's height.
 */
public data class ProfileCoverLayout(
    public val photo: Boolean,
    public val reading: Boolean,
    public val free: Boolean,
    public val snap: Boolean,
    public val restTop: Float,
    public val pinShift: Float,
    public val rest: Float,
    public val collapse: Float,
    public val passedAt: Float,
    public val pinnedHeight: Float,
    public val coverHeight: Float,
    public val barHeight: Float,
    public val density: Float = 1f,
)

/** The two stages of a photo cover: the whole photo, or the collections. */
public enum class ProfileStage { COVER, CONTENT }

/** The glass card's box in the photo layer (`cardBox`): its top and height in pixels. */
public data class ProfileCoverCard(public val top: Float, public val height: Float)

/** The profile cover's geometry and stage rules. Pure. */
public object ProfileCover {
    public const val REST_GAP: Float = 12f
    public const val PIN_GAP: Float = 16f
    public const val MIN_COLLECTIONS: Float = 160f
    public const val CARD_PAD: Float = 10f

    /**
     * A photo cover pins (compact cover, identity and tabs stay) only when the collections still
     * get [MIN_COLLECTIONS] below it; otherwise, and always in the reading profile, it is free. Only
     * a photo snaps, and a reading cover only while it fits the viewport (plus the foot gap).
     */
    public fun layout(measure: ProfileCoverMeasure): ProfileCoverLayout {
        val restTop = max(0f, measure.panelTop + measure.headTop - measure.barHeight - REST_GAP * measure.density)
        val pinShift = max(0f, measure.pinShift)
        val tooTall = measure.viewport > 0f &&
            measure.coverHeight - restTop - pinShift + measure.tabsHeight + MIN_COLLECTIONS * measure.density > measure.viewport
        val coverFree = measure.reading || tooTall
        val pinned = measure.photo && !coverFree
        val collapse = if (pinned) restTop + pinShift else max(0f, measure.coverHeight - measure.barHeight)
        val readingFits = !measure.reading || measure.viewport <= 0f || measure.coverHeight <= measure.viewport + measure.footGap
        return ProfileCoverLayout(
            photo = measure.photo,
            reading = measure.reading,
            free = measure.photo && coverFree,
            snap = measure.photo && !tooTall && readingFits,
            restTop = restTop,
            pinShift = pinShift,
            rest = if (measure.reading) collapse else restTop,
            collapse = collapse,
            passedAt = if (measure.reading) collapse - 1f else measure.panelTop - measure.barHeight - 1f,
            pinnedHeight = if (measure.reading) measure.barHeight else max(0f, measure.coverHeight - restTop - pinShift),
            coverHeight = measure.coverHeight,
            barHeight = measure.barHeight,
            density = measure.density,
        )
    }

    /** `--cover-progress`: 0 on the whole photo, 1 at the collections; always 1 without a photo. */
    public fun progress(layout: ProfileCoverLayout, top: Float): Float = when {
        !layout.photo -> 1f
        layout.rest > 0f -> min(1f, max(0f, top / layout.rest))
        top > 0f -> 1f
        else -> 0f
    }

    /** The photo stage while the progress is under one half; otherwise (and without a photo) the collections. */
    public fun stage(layout: ProfileCoverLayout, top: Float): ProfileStage =
        if (layout.photo && progress(layout, top) < 0.5f) ProfileStage.COVER else ProfileStage.CONTENT

    /** The identity stops below the bar. Only the tabs consume the remaining bottom padding. */
    public fun identityShift(layout: ProfileCoverLayout, top: Float): Float =
        if (layout.photo && !layout.free) min(top, layout.restTop) else top

    /** The top bar turns solid once passed; over a pinned photo it stays clear. */
    public fun passed(layout: ProfileCoverLayout, top: Float): Boolean = (!layout.photo || layout.free) && top >= layout.passedAt

    /** The reading profile's compact summary replaces the full identity once the cover has collapsed. */
    public fun condensed(layout: ProfileCoverLayout, top: Float, loaded: Boolean): Boolean =
        layout.reading && loaded && layout.collapse > 0f && top >= layout.collapse - 1f

    /** The glass card arrives over the last 8 % of the way (`--cover-card-fade`). */
    public fun cardFade(progress: Float): Float = ((progress - 0.92f) * 12.5f).coerceIn(0f, 1f)

    /** The identity's shade hands over to the glass card as it arrives (`--cover-identity-shade`). */
    public fun identityShade(progress: Float): Float = ((1f - progress) * 12.5f).coerceIn(0f, 1f)

    /** How far a free photo has scrolled away: it holds until [ProfileCoverLayout.rest], then moves with the page. */
    public fun photoShift(layout: ProfileCoverLayout, top: Float): Float = if (layout.free) max(0f, top - layout.rest) else 0f

    /**
     * The glass card at the collections stage, in the photo layer: from [CARD_PAD] above the
     * resting avatar row to just above the pinned tabs.
     */
    public fun card(layout: ProfileCoverLayout): ProfileCoverCard {
        val top = layout.barHeight + (REST_GAP - CARD_PAD) * layout.density
        val bottom = layout.pinnedHeight - (PIN_GAP - CARD_PAD) * layout.density
        return ProfileCoverCard(top, max(0f, bottom - top))
    }

    /**
     * Where a native snap settles a resting offset between the two places (0 and the collapse):
     * the nearer one. Offsets outside that range, or a cover that does not snap, stay.
     */
    public fun snapTarget(layout: ProfileCoverLayout, top: Float): Float = when {
        !layout.snap || top <= 0f || top >= layout.collapse -> top
        top < layout.collapse / 2f -> 0f
        else -> layout.collapse
    }

    /**
     * The scroll position after switching tabs (the Web's tab switch): an open cover keeps the same
     * position; a collapsed one keeps it collapsed, at the next tab's own position (at least the
     * collapse).
     */
    public fun tabSwitchTop(layout: ProfileCoverLayout, top: Float, nextSaved: Float?): Float =
        if (top < layout.collapse - 1f) top else max(layout.collapse, nextSaved ?: 0f)
}

/**
 * The images of a profile's avatars and cover (profile-image.ts), chosen by slot (record section 6:
 * the smallest listed rendition that covers the slot in physical pixels). Every surface offers all
 * of the profile's renditions to the A1 picker ([RenditionSelection.inlineRendition]) and the slot's
 * measured demand decides. The Web fixes the 48 px-or-less avatars to the smallest rendition
 * (`avatarThumbSrc`) and the cover to the largest (`coverSrc`); under D22 Android follows the record's
 * request rule instead, so a 36 dp avatar at xxxhdpi (144 px) gets a rendition that covers it, and
 * a cover gets the rendition that covers its cropped box. Reversal: return the smallest (avatars)
 * or the largest (cover) rendition alone, without the other candidates.
 */
public object ProfileMediaChoice {
    /**
     * Every rendition (ascending by width, then height, one per width) offered to the slot picker,
     * the widest being the anchor; without renditions, the original alone. Profile renditions never
     * list the original. One rendition, or a source with whitespace or a comma (the Web's `srcset`
     * limit, kept by the picker), gives that anchor.
     */
    public fun bySlot(media: ProfileMedia): ResponsiveMedia {
        val candidates = media.renditions.orEmpty()
            .map { RenditionCandidate(it.src, it.width, it.height) }
            .sortedWith(compareBy<RenditionCandidate> { it.width }.thenBy { it.height })
            .distinctBy { it.width }
        val widest = candidates.lastOrNull()
            ?: return ResponsiveMedia(media.src, media.width.toLong(), media.height.toLong(), null)
        return ResponsiveMedia(widest.src, widest.width.toLong(), widest.height.toLong(), candidates)
    }

    /** `avatarImage(media, 80)`: the header avatar (the Web's `srcset` with `sizes="80px"`), by slot. */
    public fun header(media: ProfileMedia): ResponsiveMedia = bySlot(media)

    /**
     * The cover's one source for the photo, the compact cover and the frost, by slot: its demand is
     * [SlotDemand.cover] of the cover's box in physical pixels (the photo is top-anchored and covers
     * it), so the smallest listed rendition covering it is fetched without upscaling, else the
     * widest; without renditions, the original. The Web's `coverSrc` always takes the largest
     * (record section 6, kept by D21); a slot the smaller rendition covers never fetches the larger,
     * while a window-tall portrait cover box still selects the largest.
     */
    public fun cover(media: ProfileMedia): ResponsiveMedia = bySlot(media)
}

/** The text rules of a 书法模式 profile card (`ProfileReadingCard`). */
public object ReadingCardText {
    /** A title split for display: [suffix] (an edition note) takes the secondary color. */
    public data class TitleParts(public val primary: String, public val suffix: String)

    private val trailingNote = Regex("^(.*?)(（[^（）]{1,10}）)$")

    /**
     * `desktopCardTitleParts`: the text after the last 》 (when it is neither first nor last), else
     * a trailing （…） of 1 to 10 characters, becomes the suffix.
     */
    public fun titleParts(title: String): TitleParts {
        val bookEnd = title.lastIndexOf('》')
        if (bookEnd > 0 && bookEnd < title.length - 1) return TitleParts(title.substring(0, bookEnd + 1), title.substring(bookEnd + 1))
        val match = trailingNote.matchEntire(title) ?: return TitleParts(title, "")
        return TitleParts(match.groupValues[1], match.groupValues[2])
    }

    /** On a phone the caption is vertical when its copy contains Han script; a Latin title keeps a horizontal line. */
    public fun vertical(copy: String): Boolean {
        var index = 0
        while (index < copy.length) {
            val codePoint = copy.codePointAt(index)
            if (Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN) return true
            index += Character.charCount(codePoint)
        }
        return false
    }

    /** The real image total (`mediaCount`, else the gallery's size, else 1 with media); the badge shows above 1. */
    public fun imageCount(card: ContentCard): Long = card.mediaCount ?: card.gallery?.size?.toLong() ?: if (card.media == null) 0L else 1L
}
