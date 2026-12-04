package com.artvenn.reading

import kotlin.math.max

// The vertical reading strip of the Calligraphy Detail (M23): apps/web/features/authors/
// vertical-text.tsx (verticalQuotes, the upright short digit runs of VerticalText) and the
// strip's `writing-mode: vertical-rl; line-break: strict` (catalog-detail-reading-strip.module.css)
// as a column breaker: the app draws each column top to bottom, columns right to left.

/** `VerticalText`'s text rules. The stored text never changes; these apply to display only. */
public object VerticalText {
    private val quoteMap = mapOf('“' to '「', '”' to '」', '‘' to '『', '’' to '』')

    // A single quote between Latin letters is an apostrophe and stays.
    private val quotes = Regex("(?<![A-Za-z])[‘’](?![A-Za-z])|[“”]")

    // SHORT_DIGITS: a run of one or two digits standing alone (not inside a number, a time or a
    // Latin word). JavaScript's `\d` is ASCII only; \p{IsLatin} is `\p{Script=Latin}`.
    private val shortDigits = Regex("(?<![\\p{IsLatin}\\p{N}_.,:/])([0-9]{1,2})(?![\\p{IsLatin}\\p{N}_.,:/])")

    /** `verticalQuotes`: curly quotes become corner brackets. */
    public fun quotes(text: String): String = quotes.replace(text) { match -> quoteMap[match.value[0]]?.toString() ?: match.value }

    /** The short digit runs set upright side by side (tate-chu-yoko), in order. */
    public fun uprightRuns(text: String): List<IntRange> = shortDigits.findAll(text).map { it.range }.toList()
}

/** One column of a block: the text range `[start, end)`, without the line break that ended it. */
public data class VerticalColumn(public val start: Int, public val end: Int)

/**
 * One block of the strip (a heading, a paragraph, a 基本资料 value...). Each cell is one code
 * point standing upright, except an upright digit run ([uprightRuns]), which is one cell. A line
 * break starts a new column (`white-space: pre-wrap`), so an empty line is an empty column.
 */
public class VerticalBlock(public val text: String, uprightRuns: List<IntRange> = emptyList()) {
    private val combined: Map<Int, Int> = uprightRuns.associate { it.first to it.last + 1 }

    /** Whether the cell starting at [start] is an upright digit run. */
    public fun isCombined(start: Int): Boolean = start in combined

    private fun cellEnd(index: Int): Int = combined[index] ?: (index + Character.charCount(text.codePointAt(index)))

    /**
     * The columns for [capacity] cells per column, breaking anywhere (`overflow-wrap: anywhere`)
     * under the strict line-break rules: a column never starts with closing punctuation, a small
     * kana or an iteration mark, and never ends with opening punctuation; the cell before such a
     * break moves to the next column instead.
     */
    public fun columns(capacity: Int): List<VerticalColumn> {
        val limit = max(1, capacity)
        val out = ArrayList<VerticalColumn>()
        var start = 0
        var count = 0
        var last = -1
        var index = 0
        while (index < text.length) {
            if (text[index] == '\n') {
                out += VerticalColumn(start, index)
                index += 1
                start = index
                count = 0
                last = -1
                continue
            }
            val end = cellEnd(index)
            if (count == limit) {
                val moveLast = count > 1 && (text[index] in NO_START || text[last] in NO_END)
                val cut = if (moveLast) last else index
                out += VerticalColumn(start, cut)
                start = cut
                count = if (moveLast) 1 else 0
            }
            count += 1
            last = index
            index = end
        }
        if (start < text.length || out.isEmpty()) out += VerticalColumn(start, text.length)
        return out
    }

    /** The cells of [column], each a range of [text]. */
    public fun cells(column: VerticalColumn): List<IntRange> {
        val out = ArrayList<IntRange>()
        var index = column.start
        while (index < column.end) {
            val end = minOf(cellEnd(index), column.end)
            out += index until end
            index = end
        }
        return out
    }

    private companion object {
        // `line-break: strict` (CSS Text 3): no break before closing punctuation, small kana,
        // iteration marks, the prolonged sound mark or the middle dot; none after opening punctuation.
        const val NO_START: String = "、。，．,.：；:;？！?!）」』】〕〉》〗〙〛｝]}…‥ーぁぃぅぇぉっゃゅょゎゕゖァィゥェォッャュョヮヵヶ々〻ゝゞヽヾ・"
        const val NO_END: String = "（「『【〔〈《〖〘〚｛[{"
    }
}

/**
 * Long text in a vertically scrolling page (the Hero reading flow, M23 with P2): split into
 * paragraphs at line breaks, and a paragraph longer than [MAX_CHUNK] into chunks ending at a
 * sentence end where one exists in the chunk's second half, so a lazy list lays out only what is
 * near the screen instead of one Text of up to 100,000 characters.
 */
public object ReadingChunks {
    public const val MAX_CHUNK: Int = 1000

    private const val SENTENCE_ENDS = "。！？；!?;"

    public fun split(text: String, max: Int = MAX_CHUNK): List<String> {
        require(max >= 2)
        val out = ArrayList<String>()
        for (paragraph in text.split('\n')) {
            var rest = paragraph
            while (rest.length > max) {
                var cut = (max downTo max / 2 + 1).firstOrNull { rest[it - 1] in SENTENCE_ENDS } ?: max
                // Never split a surrogate pair.
                if (Character.isHighSurrogate(rest[cut - 1])) cut -= 1
                out += rest.substring(0, cut)
                rest = rest.substring(cut)
            }
            out += rest
        }
        return out
    }
}
