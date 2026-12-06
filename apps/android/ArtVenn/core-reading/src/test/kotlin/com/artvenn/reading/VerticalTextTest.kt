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
        assertEquals(listOf("第", "12", "遍", "𠀋", "字"), block.cells(column).map { text.substring(it) })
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
