package com.artvenn.reading

import com.artvenn.model.CardMedia
import com.artvenn.model.CardRendition
import com.artvenn.model.CatalogRenditionType
import com.artvenn.model.ContentTargetType
import com.artvenn.model.FeedFit
import com.artvenn.model.FeedFrame
import com.artvenn.model.UserWork
import com.artvenn.model.WorkCoverSource
import com.artvenn.model.WorkMedia
import com.artvenn.model.WorkMediaKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * `workCard` and `workCardExcerpt`, ported from the pure cases of
 * apps/web/features/authors/profile-list.test.tsx (N03). Synthetic fixtures only.
 */
class WorkCardsTest {
    private val owner = "user-" + "1".repeat(32)

    private fun work(n: Int, media: List<WorkMedia> = emptyList(), text: String = "", title: String = "作品$n") = UserWork(
        id = "work-" + n.toString().padStart(32, '0'),
        authorId = owner,
        authorName = "作者",
        title = title,
        text = text,
        media = media,
        firstPublishedAt = "2026-09-01T00:00:00.000Z",
        version = 1,
        canEdit = false,
        available = true,
    )

    private fun itemId(n: Int) = "media-item-" + n.toString().padStart(32, '0')

    private fun still(n: Int) = WorkMedia(
        id = itemId(n),
        src = "/api/community/publishing/media/${itemId(n)}/display/base",
        width = 800 + n,
        height = 600,
        kind = WorkMediaKind.STATIC,
    )

    private fun live(n: Int) = WorkMedia(
        id = itemId(n),
        src = "/api/community/publishing/media/${itemId(n)}/display/base",
        width = 900,
        height = 1200,
        kind = WorkMediaKind.LIVE,
        motionSrc = "/api/community/publishing/media/${itemId(n)}/motion/base",
    )

    private fun cropped(n: Int) = "/api/community/publishing/media/${itemId(n)}/cover/synthetic"

    private fun rendition(src: String, width: Int, height: Int) = CardRendition(src, width, height, CatalogRenditionType.WEBP)

    @Test
    fun usesTheRevisionsChosenCoverAndMarksALiveCover() {
        val card = WorkCards.card(
            work(1, listOf(still(1), live(2))).copy(coverMediaId = itemId(2), coverSrc = WorkCoverSource.Source(cropped(2))),
        )
        assertEquals(CardMedia(itemId(2), cropped(2), 900, 1200), card.media)
        assertEquals(true, card.live)
        assertEquals(ContentTargetType.WORK, card.target.type)
        assertEquals(owner, card.authorId)
        assertNull(card.kind)
        assertEquals(emptyList(), card.aliases)
    }

    @Test
    fun listsTheWorksImagesAsTheCardGallery() {
        val thumb = rendition("/thumb", 480, 360)
        val display = rendition("/display", 801, 600)
        val full = rendition("/full", 1602, 1200)
        val first = still(1).copy(renditions = listOf(thumb, display, full), placeholderColor = "#4a4038")
        val card = WorkCards.card(work(1, listOf(first, live(2))))
        assertEquals(2L, card.mediaCount)
        val gallery = card.gallery.orEmpty()
        assertEquals(listOf(thumb, display), gallery[0].renditions)
        assertEquals("#4a4038", gallery[0].placeholderColor)
        assertNull(gallery[0].live)
        assertEquals(true, gallery[1].live)
        assertNull(gallery[1].renditions)

        val twelve = WorkCards.card(work(2, (1..12).map(::still)))
        assertEquals(10, twelve.gallery?.size)
        assertEquals(12L, twelve.mediaCount)

        val textOnly = WorkCards.card(work(3, text = "正文"))
        assertNull(textOnly.gallery)
        assertNull(textOnly.mediaCount)
    }

    @Test
    fun carriesTheAuthorsFeedFraming() {
        val media = listOf(
            still(1).copy(feed = FeedFrame(FeedFit.COVER, 0.2)),
            still(2),
            still(3).copy(feed = FeedFrame(FeedFit.CONTAIN)),
        )
        val framed = WorkCards.card(work(1, media).copy(coverFeed = FeedFrame(FeedFit.COVER, 0.2)))
        assertEquals(listOf(FeedFrame(FeedFit.COVER, 0.2), null, FeedFrame(FeedFit.CONTAIN)), framed.gallery?.map { it.feed })
        assertEquals(FeedFrame(FeedFit.COVER, 0.2), framed.media?.feed)

        val composed = WorkCards.card(work(2, listOf(still(1).copy(feed = FeedFrame(FeedFit.CONTAIN)))))
        assertNull(composed.media?.feed)
        assertEquals(FeedFrame(FeedFit.CONTAIN), composed.gallery?.first()?.feed)
    }

    @Test
    fun takesTheCardStillFromTheRevisionsCoverCrop() {
        val media = listOf(still(1), still(2))
        val withCrop = WorkCards.card(work(1, media).copy(coverMediaId = itemId(2), coverSrc = WorkCoverSource.Source(cropped(2))))
        assertEquals(CardMedia(itemId(2), cropped(2), 802, 600), withCrop.media)
        val withoutField = WorkCards.card(work(1, media).copy(coverMediaId = itemId(2)))
        assertEquals(CardMedia(itemId(2), still(2).src, 802, 600), withoutField.media)
    }

    @Test
    fun reservesTheCoverCropsOwnSizeFromItsCandidates() {
        val candidates = listOf(rendition("/thumb-crop", 480, 480), rendition(cropped(2), 1080, 1080))
        val base = work(1, listOf(still(1), still(2).copy(placeholderColor = "#223344")))
            .copy(coverMediaId = itemId(2), coverRenditions = candidates)
        val anchored = WorkCards.card(base.copy(coverSrc = WorkCoverSource.Source(cropped(2))))
        assertEquals(CardMedia(itemId(2), cropped(2), 1080, 1080, "#223344", candidates), anchored.media)
        val unmatched = WorkCards.card(base.copy(coverSrc = WorkCoverSource.Source("/elsewhere")))
        assertEquals(CardMedia(itemId(2), "/elsewhere", 802, 600, "#223344"), unmatched.media)
    }

    @Test
    fun showsTheWorksTextWhenTheAccountReportsNoPresentableCover() {
        val card = WorkCards.card(work(1, listOf(live(2)), text = "只有正文可展示", title = "").copy(coverSrc = WorkCoverSource.None))
        assertNull(card.media)
        assertEquals(false, card.live)
        assertEquals("只有正文可展示", card.excerpt)
        assertNull(card.gallery)
    }

    @Test
    fun givesAnUntitledWorkWithMediaTheBodyOpening() {
        val card = WorkCards.card(work(1, listOf(still(1)), text = "  正文开头，卡片用它做文字行  ", title = ""))
        assertEquals("", card.title)
        assertEquals("正文开头，卡片用它做文字行", card.excerpt)
        assertEquals(still(1).src, card.media?.src)
    }

    @Test
    fun fallsBackToTheFirstMediaWithoutAKnownCover() {
        for (coverId in listOf(null, itemId(9))) {
            val card = WorkCards.card(work(1, listOf(still(1), live(2))).copy(coverMediaId = coverId))
            assertEquals(itemId(1), card.media?.id)
            assertEquals(false, card.live)
        }
    }

    @Test
    fun givesATextOnlyWorkItsBodyOpening() {
        val card = WorkCards.card(work(1, text = "  \r\n第一行\r\n第二行  \n"))
        assertNull(card.media)
        assertEquals(false, card.live)
        assertEquals("第一行\n第二行", card.excerpt)
        assertNull(WorkCards.card(work(2, text = " \n ")).excerpt)
        // A lone CR is a line break too.
        assertEquals("甲\n乙", WorkCards.excerpt("甲\r乙"))
    }

    @Test
    fun cutsTheExcerptAt160CodePoints() {
        val astral = "𠀀".repeat(159) + " 后面的文字"
        assertEquals("𠀀".repeat(159), WorkCards.excerpt(astral))
        val long = WorkCards.excerpt("字".repeat(200))
        assertEquals(160, long.codePointCount(0, long.length))
        assertEquals("短正文", WorkCards.excerpt("短正文"))
        // ECMAScript whitespace (U+3000, U+FEFF) is trimmed as the Web's trim() does.
        assertEquals("正文", WorkCards.excerpt("　﻿正文 "))
    }

    @Test
    fun aCardWithoutShownCoverListsNoGallery() {
        val card = WorkCards.card(work(1, listOf(still(1))).copy(coverSrc = WorkCoverSource.None))
        assertNull(card.media)
        assertNull(card.gallery)
        assertNull(card.mediaCount)
        assertFalse(card.live == true)
        assertTrue(card.excerpt == null)
    }
}
