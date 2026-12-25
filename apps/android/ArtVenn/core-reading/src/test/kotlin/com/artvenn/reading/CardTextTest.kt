package com.artvenn.reading

import com.artvenn.model.CardMedia
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentKind
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The text and badge cases of apps/web/features/authors/content-card.test.tsx for the
 * two-column card: live badge, text-only works, untitled works, province and title.
 */
class CardTextTest {
    private val cover = CardMedia(id = "media-cover", src = "https://media.example.test/cover.webp", width = 600, height = 800)

    private fun work(title: String = "春日临帖", media: CardMedia? = cover, excerpt: String? = null, live: Boolean? = null) = ContentCard(
        target = ContentTarget(ContentTargetType.WORK, "work-1"),
        title = title,
        aliases = emptyList(),
        authorId = "author-1",
        firstPublishedAt = null,
        kind = ContentKind.CALLIGRAPHY,
        media = media,
        excerpt = excerpt,
        live = live,
    )

    @Test
    fun theLiveBadgeNeedsALiveCover() {
        assertTrue(CardText.showsLive(work(live = true)))
        assertFalse(CardText.showsLive(work(live = false)))
        assertFalse(CardText.showsLive(work(live = null)))
        assertFalse(CardText.showsLive(work(live = true, media = null)))
    }

    @Test
    fun aWorkWithoutMediaIsItsText() {
        val card = work(media = null, excerpt = "第一行正文\n第二行正文")
        assertTrue(CardText.textOnly(card))
        assertEquals(CardText.Body.TextOnly("春日临帖", "第一行正文\n第二行正文"), CardText.body(card))
    }

    @Test
    fun anUntitledTextOnlyWorkShowsItsExcerptAndIsLabelledUntitled() {
        val card = work(title = "", media = null, excerpt = "无题正文")
        assertEquals(CardText.Body.TextOnly(null, "无题正文"), CardText.body(card))
        assertNull(CardText.label(card))
    }

    @Test
    fun anUntitledWorkWithMediaShowsItsExcerptAsTheBodyLine() {
        val card = work(title = "", excerpt = "  正文开头做标题行 ")
        assertFalse(CardText.textOnly(card))
        assertEquals(CardText.Body.Excerpt("正文开头做标题行"), CardText.body(card))
    }

    @Test
    fun aMediaOnlyUntitledWorkHasNoBody() {
        assertEquals(CardText.Body.None, CardText.body(work(title = "")))
        // A work with no media, title or excerpt is not text-only: it shows the missing box.
        val bare = work(title = "", media = null, excerpt = " ")
        assertFalse(CardText.textOnly(bare))
        assertEquals(CardText.Body.None, CardText.body(bare))
    }

    @Test
    fun aTitledCardShowsItsTitleNotItsExcerpt() {
        assertEquals(CardText.Body.Title("春日临帖"), CardText.body(work(excerpt = "正文")))
        assertEquals("春日临帖", CardText.label(work()))
    }

    @Test
    fun onlyCatalogTargetsShowTheProvince() {
        val catalog = catalogCard("catalog-1").copy(province = "山东省")
        assertTrue(CardText.showsProvince(catalog))
        assertFalse(CardText.showsProvince(work()))
        // An untitled Catalog record keeps its (empty) title as the label.
        assertEquals("", CardText.label(catalog.copy(title = "")))
    }
}
