package com.artvenn.reading

import com.artvenn.model.PublishedArticleBlockKind
import com.artvenn.model.PublishedArticleBlockProps
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ArticlePresentationGeometryTest {
    @Test
    fun cropAndWidthPreserveTheSourceAspectAndSelectAppropriateInlineDemand() {
        val props = PublishedArticleBlockProps(displayWidth = .5, cropX = .25, cropY = .125, cropWidth = .5, cropHeight = .5)
        assertEquals(.5f, ArticlePresentationGeometry.imageShare(props))
        assertEquals(2f, ArticlePresentationGeometry.imageAspect(1200, 600, props))
        val crop = checkNotNull(ArticlePresentationGeometry.placement(1200, 600, 300.0, 150.0, props))
        assertEquals(2.0, crop.scale)
        assertEquals(-150.0, crop.translationX)
        assertEquals(-37.5, crop.translationY)
        assertEquals(600.0, crop.sourceDemandWidth)
        assertEquals(300.0, crop.visibleWidth)
        assertEquals(150.0, crop.visibleHeight)
    }

    @Test
    fun aBoundedFigureLetterboxesInsteadOfStretchingItsCrop() {
        val props = PublishedArticleBlockProps(cropX = .25, cropY = 0.0, cropWidth = .5, cropHeight = 1.0)
        val crop = checkNotNull(ArticlePresentationGeometry.placement(1200, 600, 300.0, 100.0, props))
        assertEquals(100.0, crop.visibleLeft)
        assertEquals(100.0, crop.visibleWidth)
        assertEquals(100.0, crop.visibleHeight)
        assertEquals(200.0, crop.sourceDemandWidth)
    }

    @Test
    fun publishedHeadingLevelsUseTheSameRelativeTokensAsTheWeb() {
        assertEquals("section-title", ArticlePresentationGeometry.typeName(PublishedArticleBlockKind.HEADING, 2))
        assertEquals("card-title", ArticlePresentationGeometry.typeName(PublishedArticleBlockKind.HEADING, 3))
        assertEquals("body", ArticlePresentationGeometry.typeName(PublishedArticleBlockKind.QUOTE, null))
        assertNull(ArticlePresentationGeometry.placement(100, 100, 20.0, 20.0, PublishedArticleBlockProps(cropX = 0.1)))
    }
}
