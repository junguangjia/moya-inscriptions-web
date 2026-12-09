package com.artvenn.reading

import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTargetType

/**
 * What a two-column card shows as text (M12), from apps/web/features/authors/content-card.tsx
 * (`contentLabel`, the excerpt, `textOnly`, the body line and the badges).
 */
public object CardText {
    /** The kind of a card's text block. */
    public sealed interface Body {
        /** No body: a media-only untitled card shows its image only. */
        public data object None : Body

        /** The title (h3, two lines). */
        public data class Title(public val title: String) : Body

        /** The opening of an untitled work under its image (two lines, secondary). */
        public data class Excerpt(public val excerpt: String) : Body

        /** A work without media is its text: the title, if any, then the excerpt, if any. */
        public data class TextOnly(public val title: String?, public val excerpt: String?) : Body
    }

    /**
     * `contentLabel`: the title, or null for an untitled work, which the app labels with its
     * 未命名作品 string. Used only for labels, never shown as a title.
     */
    public fun label(card: ContentCard): String? =
        if (card.target.type == ContentTargetType.WORK && card.title.isEmpty()) null else card.title

    /** `item.excerpt?.trim() ?? ""`, with ECMAScript whitespace. */
    public fun excerpt(card: ContentCard): String = card.excerpt?.let(JsText::trim).orEmpty()

    /** `textOnly`: a work without media whose title or excerpt is not empty. No cover is invented. */
    public fun textOnly(card: ContentCard): Boolean =
        card.target.type == ContentTargetType.WORK && card.media == null && (card.title.isNotEmpty() || excerpt(card).isNotEmpty())

    /** The text block of the two-column card (variant feed). */
    public fun body(card: ContentCard): Body {
        val excerpt = excerpt(card)
        return when {
            textOnly(card) -> Body.TextOnly(card.title.ifEmpty { null }, excerpt.ifEmpty { null })
            card.title.isNotEmpty() -> Body.Title(card.title)
            excerpt.isNotEmpty() -> Body.Excerpt(excerpt)
            else -> Body.None
        }
    }

    /** The province badge belongs to Catalog targets only. */
    public fun showsProvince(card: ContentCard): Boolean = card.target.type == ContentTargetType.CATALOG

    /** The LIVE badge shows on a live card with a cover; the cover stays a still. */
    public fun showsLive(card: ContentCard): Boolean = card.live == true && card.media != null
}
