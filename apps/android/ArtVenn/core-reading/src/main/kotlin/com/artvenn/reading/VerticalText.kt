package com.artvenn.reading

import java.text.BreakIterator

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
    // Hyphenated dates and codes (2026-12-09, A-12) are a single sideways run.
    private val shortDigits = Regex(
        "(?<![\\p{IsLatin}\\p{N}_.,:/])(?<![\\p{IsLatin}\\p{N}]-)" +
            "([0-9]{1,2})(?![\\p{IsLatin}\\p{N}_.,:/\\p{M}])(?!-[\\p{IsLatin}\\p{N}])",
    )

    /** `verticalQuotes`: curly quotes become corner brackets. */
    public fun quotes(text: String): String = quotes.replace(text) { match -> quoteMap[match.value[0]]?.toString() ?: match.value }

    /** The short digit runs set upright side by side (tate-chu-yoko), in order. */
    public fun uprightRuns(text: String): List<IntRange> = shortDigits.findAll(text).map { it.range }.toList()
}

/** A shaped run. Offsets are UTF-16, advances are in the same units as the column height. */
public data class VerticalCell(
    public val start: Int,
    public val end: Int,
    public val advance: Float,
    public val sideways: Boolean,
)

/** A blank line has no cells. Neither the display nor accessibility text needs artificial newlines. */
public class VerticalColumn(
    public val start: Int,
    public val end: Int,
    public val cells: List<VerticalCell>,
) {
    public val height: Float = cells.fold(0f) { y, cell -> y + cell.advance }

    /** Hit test the actual ink slot, including any variable-width words before the target. */
    public fun indexAt(y: Float): Int? {
        if (y < 0f) return null
        var bottom = 0f
        for (cell in cells) {
            bottom += cell.advance
            if (y < bottom) return cell.start
        }
        return null
    }
}

/**
 * The same mixed writing mode for the reading strip, profile captions and colophons.
 * Standalone one- and two-digit groups are upright. Latin, longer numbers and their punctuation
 * are shaped left to right and turned clockwise as a unit. No layout change edits the source.
 */
public class VerticalBlock(public val text: String, uprightRuns: List<IntRange> = VerticalText.uprightRuns(text)) {
    private val combined = uprightRuns.associate { it.first to it.last + 1 }

    public fun isCombined(start: Int): Boolean = start in combined

    /**
     * [measure] measures exactly the horizontal substring to draw, in its own style. Keep words
     * together when possible. For oversized runs, probe successively larger prefixes then bisect
     * at grapheme boundaries. Never shape the entire remaining tail of a huge unbroken word.
     */
    public fun columns(
        height: Float,
        cellHeight: Float,
        styleBreaks: Set<Int> = emptySet(),
        maxColumns: Int = Int.MAX_VALUE,
        keepTogether: Map<Int, Int> = emptyMap(),
        measure: (start: Int, end: Int) -> Float,
    ): List<VerticalColumn> {
        require(cellHeight > 0 && maxColumns > 0)
        val limit = maxOf(cellHeight, height)
        val boundaries = graphemes()
        val columns = ArrayList<VerticalColumn>()
        var line = ArrayList<VerticalCell>()
        var top = 0f
        var start = 0

        fun finish(end: Int) {
            columns += VerticalColumn(start, end, line)
            start = end
            line = ArrayList()
            top = 0f
        }

        var i = 0
        var wordEnd = 0
        while (i < boundaries.lastIndex && columns.size < maxColumns) {
            val offset = boundaries[i]
            if (text[offset] == '\n' || text[offset] == '\r') {
                finish(offset)
                start = boundaries[++i]
                continue
            }
            // Source links are short upright labels. Wrap the entire tap target when it fits.
            val end = keepTogether[offset]
            if (end != null && line.isNotEmpty()) {
                val size = (boundaries.binarySearch(end) - i) * cellHeight
                if (size in 0f..limit && top + size > limit) finish(offset)
            }
            val group = combined[offset]
            var next = i + 1
            var advance = cellHeight
            val turned = group == null && sideways(offset)
            if (group != null) {
                while (boundaries[next] < group) next++
            } else if (turned) {
                if (i >= wordEnd) {
                    wordEnd = next
                    if (!text[offset].isWhitespace()) {
                        while (wordEnd < boundaries.lastIndex) {
                            val at = boundaries[wordEnd]
                            if (text[at].isWhitespace() || at in styleBreaks || isCombined(at) || !sideways(at)) break
                            wordEnd++
                        }
                    }
                }
                next = minOf(i + 16, wordEnd)
                advance = measure(offset, boundaries[next])
                while (next < wordEnd && advance <= limit) {
                    next = minOf(wordEnd, next + (next - i))
                    advance = measure(offset, boundaries[next])
                }
                if (advance > limit) {
                    var low = i + 1
                    var high = next
                    while (low < high) {
                        val middle = (low + high + 1) / 2
                        if (measure(offset, boundaries[middle]) <= limit) low = middle else high = middle - 1
                    }
                    next = low
                    advance = measure(offset, boundaries[next])
                }
            }
            if (line.isNotEmpty() && top + advance > limit) {
                // Keep a closing mark with its previous cell, or move an opening bracket along
                // with its word. An entire word may be much taller than a single ideograph.
                val last = line.last()
                val move = line.size > 1 && last.advance + advance <= limit &&
                    (text[offset] in NO_START || text[last.start] in NO_END)
                if (move) line.removeAt(line.lastIndex)
                finish(if (move) last.start else offset)
                if (move) {
                    line.add(last)
                    top = last.advance
                }
            }
            line += VerticalCell(offset, boundaries[next], advance, turned)
            top += advance
            i = next
        }
        if (columns.size < maxColumns && (start < text.length || columns.isEmpty())) finish(text.length)
        return columns
    }

    private fun sideways(offset: Int): Boolean {
        val code = text.codePointAt(offset)
        // Fullwidth forms and emoji (including digit keycaps) stay upright.
        if (code in 0xff01..0xff60 || text.getOrNull(offset + 1) == '\ufe0f' || text.getOrNull(offset + 1) == '\u20e3') return false
        if (code in 0x20..0x7e || code in 0x2010..0x2015 || code == 0x2019) return true
        return code < 0x2e80 && (Character.isDigit(code) || Character.UnicodeScript.of(code) == Character.UnicodeScript.LATIN)
    }

    // Android's character iterator is backed by ICU. Older desktop JDKs may report extra
    // boundaries around emoji modifiers or a zero-width joiner.
    private fun graphemes(): IntArray {
        val iterator = BreakIterator.getCharacterInstance().also { it.setText(text) }
        val offsets = IntArray(text.length + 1)
        var size = 1
        var end = iterator.next()
        while (end != BreakIterator.DONE) {
            if (end == text.length || !joinedEmoji(end)) offsets[size++] = end
            end = iterator.next()
        }
        return offsets.copyOf(size)
    }

    private fun joinedEmoji(end: Int): Boolean {
        fun emoji(code: Int) = code in 0x1f000..0x1faff || code in 0x2600..0x27ff
        val next = text.codePointAt(end)
        if (next in 0x1f3fb..0x1f3ff) return emoji(text.codePointBefore(end))
        val join = when {
            next == 0x200d -> end
            text[end - 1] == '\u200d' -> end - 1
            else -> return false
        }
        var left = join
        while (left > 0 && text[left - 1] == '\ufe0f') left--
        return left > 0 && join + 1 < text.length && emoji(text.codePointBefore(left)) && emoji(text.codePointAt(join + 1))
    }

    private companion object {
        // `line-break: strict` (CSS Text 3): no break before closing punctuation, small kana,
        // iteration marks, the prolonged sound mark or the middle dot; none after opening punctuation.
        const val NO_START: String = ")、。，．,.：；:;？！?!）」』】〕〉》〗〙〛｝]}…‥ーぁぃぅぇぉっゃゅょゎゕゖァィゥェォッャュョヮヵヶ々〻ゝゞヽヾ・"
        const val NO_END: String = "(（「『【〔〈《〖〘〚｛[{"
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
