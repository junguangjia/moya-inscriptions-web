package com.artvenn.reading

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Calligraphy Detail's vertical strip (M23, P2): `VerticalText` ported from
 * apps/web/features/authors/vertical-text.test.ts and calligraphy-detail-layout.test.tsx
 * (quotes, upright digit runs), the strict column breaking of the strip, and the chunks of the
 * Hero reading flow.
 */
class VerticalTextTest {
    // Baseline tests use one unit per em. Proportional-width tests below inject measured pixels.
    private fun VerticalBlock.columns(capacity: Int) =
        columns(capacity.toFloat(), 1f) { start, end -> (end - start).toFloat() }

    private fun upright(text: String) = VerticalText.uprightRuns(text).map { text.substring(it) }

    @Test
    fun setsShortDigitRunsUprightAndLeavesLongerOnesAsWritten() {
        assertEquals(listOf("10", "9", "3"), upright("10月9日临了2026年第3遍"))
        assertEquals(listOf("12"), upright("题名“山川”12"))
    }

    @Test
    fun leavesDigitsInsideNumbersTimesAndLatinWordsAlone() {
        assertEquals(emptyList(), upright("9:30 A4 3.5 v2 1/2"))
    }

    @Test
    fun showsCurlyQuotesAsCornerBracketsApostrophesKept() {
        assertEquals("「醴」字『泉』", VerticalText.quotes("“醴”字‘泉’"))
        assertEquals("don’t", VerticalText.quotes("don’t"))
        assertEquals("题名「山川」12", VerticalText.quotes("题名“山川”12"))
    }

    @Test
    fun columnsHoldTheirCapacityAndStartAgainAtEachLineBreak() {
        val block = VerticalBlock("一二三四五六七\n八\n\n九")
        val columns = block.columns(3)
        assertEquals(listOf("一二三", "四五六", "七", "八", "", "九"), columns.map { block.text.substring(it.start, it.end) })
    }

    @Test
    fun aColumnNeverStartsWithClosingPunctuationNorEndsWithOpeningPunctuation() {
        val closing = VerticalBlock("一二三。四五")
        assertEquals(listOf("一二", "三。四", "五"), closing.columns(3).map { closing.text.substring(it.start, it.end) })
        val opening = VerticalBlock("一二「三」四")
        assertEquals(listOf("一二", "「三」", "四"), opening.columns(3).map { opening.text.substring(it.start, it.end) })
        // With room for one cell only, every cell is its own column.
        val single = VerticalBlock("一。")
        assertEquals(listOf("一", "。"), single.columns(1).map { single.text.substring(it.start, it.end) })
    }

    @Test
    fun anUprightDigitRunAndASurrogatePairAreOneCell() {
        val text = "第12遍𠀋字"
        val block = VerticalBlock(text, VerticalText.uprightRuns(text))
        val column = block.columns(10).single()
        assertEquals(listOf("第", "12", "遍", "𠀋", "字"), column.cells.map { text.substring(it.start, it.end) })
        assertTrue(block.isCombined(1))
        assertEquals(listOf("第12", "遍𠀋", "字"), block.columns(2).map { text.substring(it.start, it.end) })
    }

    @Test
    fun aLongTextBreaksIntoBoundedColumnsWithoutLosingText() {
        val text = "永和九年岁在癸丑暮春之初会于会稽山阴之兰亭。".repeat(4_000).take(100_000)
        val block = VerticalBlock(text)
        val columns = block.columns(17)
        assertTrue(columns.all { it.end - it.start in 1..17 })
        assertEquals(text, columns.joinToString("") { text.substring(it.start, it.end) })
    }

    @Test
    fun mixedWritingTurnsWholeWordsNumbersAndPunctuationButLeavesMonthAndDayUpright() {
        val text = "第12幅2026年10月9日，ArtVenn’s A4 v2.5 9:30 1/2 2026-12-09 1,000.25「café」"
        val block = VerticalBlock(text)
        val cells = block.columns(100).single().cells
        assertEquals(listOf("12", "10", "9"), upright(text))
        assertEquals(
            listOf("2026", "ArtVenn’s", "A4", "v2.5", "9:30", "1/2", "2026-12-09", "1,000.25", "café"),
            cells.filter { it.sideways }.map { text.substring(it.start, it.end) }.filter { it.isNotBlank() },
        )
        assertEquals(text, cells.joinToString("") { text.substring(it.start, it.end) })
    }

    @Test
    fun measuredWordsWrapWholeAndTheFollowingLinkUsesTheirRealAdvance() {
        val block = VerticalBlock("甲乙ArtVenn查看来源")
        val columns = block.columns(50f, 10f) { _, _ -> 32.5f }
        assertEquals(listOf("甲乙", "ArtVenn查", "看来源"), columns.map { block.text.substring(it.start, it.end) })
        val word = columns[1]
        assertEquals(2, word.indexAt(32f))
        assertEquals(9, word.indexAt(32.5f))
        assertEquals(null, word.indexAt(42.5f))
        assertEquals(42.5f, word.height)
    }

    @Test
    fun longRunsSplitOnlyAtGraphemeBoundariesAndResumeWithTheSameOrientation() {
        val accent = "e\u0301"
        val family = "👨‍👩‍👧‍👦"
        val text = "𠀋$family" + accent.repeat(5000) + "甲\uFE00"
        val block = VerticalBlock(text)
        val cells = block.columns(17f, 10f) { start, end ->
            assertTrue(end - start <= 32, "A long tail must never be measured all at once")
            (end - start) * 2f
        }.flatMap { it.cells }
        assertEquals(family, text.substring(cells[1].start, cells[1].end))
        assertEquals("甲\uFE00", text.substring(cells.last().start, cells.last().end))
        assertTrue(cells.drop(2).dropLast(1).all { it.sideways && it.advance <= 17 && (it.end - it.start) % 2 == 0 })
        assertEquals(text, cells.joinToString("") { text.substring(it.start, it.end) })
    }

    @Test
    fun profilePreviewsStopAtTwoColumnsAndNeverMergeAnEmphasisIntoTheNextWord() {
        val block = VerticalBlock("ArtVenn甲乙丙丁戊")
        val columns = block.columns(20f, 10f, styleBreaks = setOf(3), maxColumns = 2) { _, _ -> 8f }
        assertEquals(2, columns.size)
        assertEquals(listOf("Art", "Venn"), columns.first().cells.map { block.text.substring(it.start, it.end) })
        assertEquals(9, columns.last().end)
    }

    @Test
    fun publicationAndParagraphDatesUseUprightMonthAndDayBesideASidewaysYear() {
        for (text in listOf("编辑于2026年12月1日", "2026年12月1日")) {
            val block = VerticalBlock(text)
            val cells = block.columns(40).single().cells
            assertEquals(listOf("2026"), cells.filter { it.sideways }.map { text.substring(it.start, it.end) })
            assertEquals(listOf("12", "1"), cells.filter { block.isCombined(it.start) }.map { text.substring(it.start, it.end) })
        }
    }

    @Test
    fun aJoinerDoesNotHideANewlineOrMergeOrdinaryCharacters() {
        val columns = VerticalBlock("甲\u200d\n乙").columns(4)
        assertEquals(2, columns.size)
        assertEquals(3, columns.last().start)
        val plain = VerticalBlock("甲\u200d乙").columns(4).single()
        assertTrue(plain.cells.none { it.start == 0 && it.end == 3 })
    }

    @Test
    fun aSourceLinkMovesIntactToTheNextColumnInsteadOfSplittingTheTapTarget() {
        val text = "甲".repeat(15) + "查看来源"
        val columns = VerticalBlock(text).columns(17f, 1f, keepTogether = mapOf(15 to 19)) { _, _ -> 1f }
        assertEquals(listOf(0, 15), columns.map { it.start })
        assertEquals(4, columns.last().cells.size)
    }

    @Test
    fun longParagraphsSplitIntoChunksAtSentenceEnds() {
        assertEquals(listOf("第一段", "", "第二段"), ReadingChunks.split("第一段\n\n第二段"))
        val sentence = "一二三四五六七八九。"
        val chunks = ReadingChunks.split(sentence.repeat(30), max = 25)
        assertTrue(chunks.all { it.length <= 25 && it.endsWith("。") })
        assertEquals(sentence.repeat(30), chunks.joinToString(""))
        // Without a sentence end the chunk is cut at the bound, never inside a surrogate pair.
        val wide = "𠀋".repeat(10)
        val parts = ReadingChunks.split(wide, max = 5)
        assertTrue(parts.all { it.length <= 5 && !Character.isHighSurrogate(it.last()) })
        assertEquals(wide, parts.joinToString(""))
        val long = "字".repeat(100_000)
        assertTrue(ReadingChunks.split(long).all { it.length <= ReadingChunks.MAX_CHUNK })
    }
}
