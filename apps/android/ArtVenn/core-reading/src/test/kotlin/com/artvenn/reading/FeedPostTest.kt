package com.artvenn.reading

import com.artvenn.model.CardGalleryItem
import com.artvenn.model.CardMedia
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentKind
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.FeedFit
import com.artvenn.model.FeedFrame
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The 书法模式 post (M12): ported from apps/web/features/authors/feed-post-strip-geometry.test.ts
 * (stripProgress, stripIndex; the stage geometry cases live in CardCoverTest),
 * feed-post-media.test.ts, feed-post-dots.test.tsx (the dot window, sizes and weights; the seal
 * cases do not apply without colophons), feed-post-body.test.tsx (the accessible opening) and
 * content-card-post.test.tsx and feed-post.tsx (the date and the parts under the A2a rules).
 */
class FeedPostTest {
    private fun work(
        title: String = "春日临帖",
        excerpt: String? = null,
        media: CardMedia? = cover(),
        gallery: List<CardGalleryItem>? = null,
        published: String? = null,
    ) = ContentCard(
        target = ContentTarget(ContentTargetType.WORK, "work-1"),
        title = title,
        aliases = emptyList(),
        authorId = "author-1",
        firstPublishedAt = published,
        kind = null,
        media = media,
        excerpt = excerpt,
        gallery = gallery,
    )

    private fun catalog(media: CardMedia? = cover(), gallery: List<CardGalleryItem>? = null, title: String = "九成宫醴泉铭") = ContentCard(
        target = ContentTarget(ContentTargetType.CATALOG, "stele-1"),
        title = title,
        aliases = emptyList(),
        authorId = null,
        firstPublishedAt = null,
        kind = ContentKind.INSCRIPTION,
        media = media,
        gallery = gallery,
        province = "陕西",
    )

    private fun cover(feed: FeedFrame? = null) = CardMedia("cover", "https://media.example.test/cover.webp", 600, 1800, feed = feed)

    private fun item(id: String, feed: FeedFrame? = null) =
        CardGalleryItem(id, "https://media.example.test/$id.webp", 600, 1800, feed = feed)

    // feed-post-media.test.ts

    @Test
    fun keepsEachWorkImagesFeedFraming() {
        val images = FeedPostMedia.images(
            work(gallery = listOf(item("a", FeedFrame(FeedFit.COVER, 0.0)), item("b"), item("c", FeedFrame(FeedFit.CONTAIN)))),
        )
        assertEquals(listOf("a", "b", "c"), images.map { it.id })
        assertEquals(listOf(FeedFrame(FeedFit.COVER, 0.0), null, FeedFrame(FeedFit.CONTAIN)), images.map { it.feed })
        assertEquals(600, images[0].responsive.width)
        assertEquals(1800, images[0].responsive.height)
        assertNull(images[0].placeholderColor)
    }

    @Test
    fun keepsTheCardImagesFramingWithoutAGallery() {
        assertEquals(listOf(FeedFrame(FeedFit.CONTAIN)), FeedPostMedia.images(work(media = cover(FeedFrame(FeedFit.CONTAIN)))).map { it.feed })
        assertEquals(listOf<FeedFrame?>(null), FeedPostMedia.images(work()).map { it.feed })
        assertTrue(FeedPostMedia.images(work(media = null)).isEmpty())
    }

    @Test
    fun neverFramesCatalogImages() {
        val images = FeedPostMedia.images(catalog(gallery = listOf(item("a", FeedFrame(FeedFit.CONTAIN)))))
        assertEquals(listOf<FeedFrame?>(null), images.map { it.feed })
    }

    @Test
    fun aGalleryShowsAtMostTenImages() {
        val gallery = List(12) { item("g$it") }
        assertEquals(10, FeedPostMedia.images(work(gallery = gallery)).size)
    }

    // feed-post-strip-geometry.test.ts: stripProgress and stripIndex.

    @Test
    fun measuresStripProgressInImageWidths() {
        assertEquals(0.0, PostStrip.progress(0.0, 300.0))
        assertEquals(1.5, PostStrip.progress(450.0, 300.0))
        assertEquals(3.0, PostStrip.progress(900.0, 300.0))
        assertEquals(0.0, PostStrip.progress(450.0, 0.0))
        assertEquals(0.0, PostStrip.progress(450.0, -10.0))
    }

    @Test
    fun settlesOnTheNearestImageWithinTheStrip() {
        assertEquals(0, PostStrip.index(0.49, 3))
        assertEquals(1, PostStrip.index(0.5, 3))
        assertEquals(1, PostStrip.index(1.4, 3))
        assertEquals(0, PostStrip.index(-0.8, 3))
        assertEquals(2, PostStrip.index(3.0, 3))
        assertEquals(2, PostStrip.index(10.0, 3))
        assertEquals(0, PostStrip.index(2.0, 1))
        assertEquals(0, PostStrip.index(2.0, 0))
    }

    // feed-post-dots.test.tsx

    @Test
    fun showsDotsFromTwoImagesOnly() {
        assertFalse(PostDots.shown(0))
        assertFalse(PostDots.shown(1))
        assertTrue(PostDots.shown(2))
        assertTrue(PostDots.shown(10))
    }

    @Test
    fun listsEveryDotOfAShortPostInImageOrder() {
        assertEquals(listOf(PostDot(0, false), PostDot(1, false), PostDot(2, false)), PostDots.window(3, 0))
    }

    @Test
    fun weighsAndSizesTheDotsWithTheSwipeProgress() {
        // progress 1: dot 1 at 100 % and 8 px, the others at 0 % and 6 px.
        assertEquals(1.0, PostDots.nearness(1.0, 1))
        assertEquals(8.0, PostDots.size(false, PostDots.nearness(1.0, 1)))
        assertEquals(0.0, PostDots.nearness(1.0, 0))
        assertEquals(6.0, PostDots.size(false, PostDots.nearness(1.0, 0)))
        assertEquals(0.0, PostDots.nearness(1.0, 2))
        assertEquals(1, PostDots.indicated(1.0, 3))
        // progress 0.5: dots 0 and 1 at 50 %, dot 0 at 7 px.
        assertEquals(0.5, PostDots.nearness(0.5, 0))
        assertEquals(0.5, PostDots.nearness(0.5, 1))
        assertEquals(7.0, PostDots.size(false, PostDots.nearness(0.5, 0)))
        assertEquals(0.0, PostDots.nearness(0.5, 2))
        // Past the last image the last dot stays the indicated one.
        assertEquals(2, PostDots.indicated(4.6, 3))
        assertEquals(1, PostDots.indicated(1.25, 3))
    }

    @Test
    fun windowsALongPostToFiveDotsWithSmallerEdges() {
        // 8 images at 0: indices 0..4, only the last is an edge, 4 px.
        val first = PostDots.window(8, 0)
        assertEquals(listOf(0, 1, 2, 3, 4), first.map { it.index })
        assertEquals(listOf(false, false, false, false, true), first.map { it.edge })
        assertEquals(4.0, PostDots.size(true, PostDots.nearness(0.0, 4)))
        // At 4: indices 2..6 with edges at both ends; the middle one is full and 8 px.
        val middle = PostDots.window(8, 4)
        assertEquals(listOf(2, 3, 4, 5, 6), middle.map { it.index })
        assertEquals(listOf(true, false, false, false, true), middle.map { it.edge })
        assertEquals(8.0, PostDots.size(false, PostDots.nearness(4.0, 4)))
        // The fifth visible dot at 4 is image 6.
        assertEquals(6, middle[4].index)
        // At 7: indices 3..7, only the first is an edge.
        val last = PostDots.window(8, 7)
        assertEquals(listOf(3, 4, 5, 6, 7), last.map { it.index })
        assertEquals(listOf(true, false, false, false, false), last.map { it.edge })
    }

    // feed-post-body.test.tsx: the accessible opening.

    @Test
    fun boundsTheOpeningToWholeCodePointsAndTheVisibleLines() {
        val emoji = "😀".repeat(170) + "全文结尾"
        assertEquals("😀".repeat(160) + "…", PostBody.collapsedOpening(emoji, fittingLength = emoji.length))
        assertEquals("😀".repeat(160) + "…", PostBody.collapsedOpening(emoji))
        // Unmeasured: 160 code points.
        assertEquals("正文".repeat(80) + "…", PostBody.collapsedOpening("正文".repeat(100)))
        // Three lines end after 丙 and its line break: the break is trimmed.
        assertEquals("甲\n乙\n丙…", PostBody.collapsedOpening("甲\n乙\n丙\n丁", fittingLength = 6))
        // Never the whole text.
        assertEquals("短…", PostBody.collapsedOpening("短文"))
        assertEquals("", PostBody.collapsedOpening(""))
    }

    // content-card-post.test.tsx and feed-post.tsx under the A2a rules.

    @Test
    fun aCatalogOrWorkTitleOpensItsDetail() {
        assertEquals(PostHeading.Title("九成宫醴泉铭", opensDetail = true), FeedPostParts.heading(catalog()))
        assertEquals(PostHeading.Title("春日临帖", opensDetail = true), FeedPostParts.heading(work()))
        // An untitled work: its body serves as the line.
        assertEquals(PostHeading.None, FeedPostParts.heading(work(title = "", excerpt = "正文开头")))
        assertEquals(PostHeading.None, FeedPostParts.heading(catalog(title = "").copy(excerpt = " 开头 ")))
    }

    @Test
    fun theTrailingActionExpandsAnOverflowingBodyOrOpensTheDetail() {
        assertEquals(PostTrailing.EXPAND, FeedPostParts.trailing(work(excerpt = "长正文"), bodyOverflows = true))
        // A body that fits opens the Detail itself: no trailing action.
        assertEquals(PostTrailing.NONE, FeedPostParts.trailing(work(excerpt = "短正文"), bodyOverflows = false))
        // A work without body text ends in 查看详情, which opens its Detail.
        assertEquals(PostTrailing.DETAIL, FeedPostParts.trailing(work(title = "", excerpt = null), bodyOverflows = false))
        assertEquals(PostTrailing.DETAIL, FeedPostParts.trailing(work(excerpt = "  "), bodyOverflows = true))
        assertEquals(PostTrailing.DETAIL, FeedPostParts.trailing(catalog(), bodyOverflows = false))
        assertTrue(FeedPostParts.hasBody(work(excerpt = " 正文 ")))
        assertFalse(FeedPostParts.hasBody(work(excerpt = "  ")))
        val catalogWithExcerpt = catalog().copy(excerpt = "正文")
        assertTrue(FeedPostParts.hasBody(catalogWithExcerpt))
        assertEquals(PostTrailing.DETAIL, FeedPostParts.trailing(catalogWithExcerpt, bodyOverflows = false))
        assertEquals(PostTrailing.EXPAND, FeedPostParts.trailing(catalogWithExcerpt, bodyOverflows = true))
    }

    @Test
    fun theStageIsTheImagesTheMissingBoxOrNothingForATextOnlyWork() {
        assertEquals(PostStage.IMAGES, FeedPostParts.stage(work()))
        assertEquals(PostStage.NONE, FeedPostParts.stage(work(media = null, excerpt = "第一行正文")))
        assertEquals(PostStage.MISSING, FeedPostParts.stage(work(media = null, title = "", excerpt = null)))
        assertEquals(PostStage.MISSING, FeedPostParts.stage(catalog(media = null)))
        assertTrue(FeedPostParts.showsProvince(catalog()))
        assertFalse(FeedPostParts.showsProvince(work()))
    }

    @Test
    fun showsTheYearOnlyOutsideTheCurrentYear() {
        val zone = ZoneId.of("Asia/Shanghai")
        val now = Instant.parse("2026-12-02T08:00:00Z")
        assertEquals(PublicationDay(null, 9, 13), PublicationDate.day("2026-09-13T12:00:00Z", now, zone))
        assertEquals(PublicationDay(2025, 9, 13), PublicationDate.day("2025-09-13T12:00:00Z", now, zone))
        assertNull(PublicationDate.day(null, now, zone))
        assertNull(PublicationDate.day("not a date", now, zone))
    }

    @Test
    fun readsTheDayInTheDeviceTimeZone() {
        val now = Instant.parse("2026-06-01T00:00:00Z")
        // 2025-12-31T20:00Z is already 2026-01-01 in Shanghai, the current year there.
        assertEquals(PublicationDay(null, 1, 1), PublicationDate.day("2025-12-31T20:00:00Z", now, ZoneId.of("Asia/Shanghai")))
        assertEquals(PublicationDay(2025, 12, 31), PublicationDate.day("2025-12-31T20:00:00Z", now, ZoneOffset.UTC))
        assertEquals(PublicationDay(null, 3, 4), PublicationDate.day("2026-03-04T23:30:00+08:00", now, ZoneId.of("Asia/Shanghai")))
    }
}
