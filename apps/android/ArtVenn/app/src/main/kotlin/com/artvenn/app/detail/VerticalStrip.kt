package com.artvenn.app.detail

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.artvenn.app.R
import com.artvenn.app.discussion.CalligraphyColophonPresentation
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.reading.CatalogDetailPresentation
import com.artvenn.reading.VerticalBlock
import com.artvenn.reading.VerticalColumn
import com.artvenn.reading.VerticalText
import kotlin.math.floor
import kotlin.math.max

// The reading strip of the Calligraphy Detail (M23): apps/web/features/detail/
// catalog-detail-reading-strip.tsx with catalog-detail-reading-strip.module.css (phone): height
// clamp(320 px, 55svh, 560 px), horizontal scroll that starts at the right edge, padding
// --yoyi-space-6, the editorial font, `writing-mode: vertical-rl`. Every block's columns run right
// to left; block-end margins become gaps to the left: sections, paragraphs and lists
// --yoyi-space-6, headings and 基本资料 rows --yoyi-space-3. The identity and reading flow content
// is DetailIdentity and DetailReadingFlow of catalog-detail-screen.tsx (vertical), reader text
// through VerticalText; headings, 基本资料 labels, 又名, 查看来源 and 适用于 are not.
private val StripMinHeight = 320.dp
private val StripMaxHeight = 560.dp
private const val STRIP_HEIGHT_SHARE = 0.55f
private val LinkTarget = 48.dp

const val READING_STRIP_TAG: String = "detail-reading-strip"

/**
 * A block's look. [size] is its type token's size, [pitch] the column width in ems (the Web's
 * line height, which spaces vertical columns). From catalog-detail.module.css: the title 22 px /
 * 600 / 1.35; the kind line --yoyi-type-metadata-size / 1.5, secondary; the summary 1.7; 又名 and
 * the headings 16 px / 650 / 1.45; `dt` secondary on the inherited line height; `p`, `dd`, `li`
 * line height 1.9 (the strip's override).
 */
internal enum class StripStyle(val token: String, val pitch: Float, val weight: FontWeight?, val secondary: Boolean) {
    TITLE("section-title", 1.35f, null, false),
    KIND("metadata", 1.5f, null, true),
    SUMMARY("body", 1.7f, null, false),
    HEADING("card-title", 1.45f, FontWeight(650), false),
    TERM("body", 1.75f, null, true),
    PARAGRAPH("body", 1.9f, null, false),
}

/** An inline emphasis inside a block: `strong`, the 查看来源 link, the 适用于 scope span. */
internal sealed interface StripSpan {
    val start: Int
    val end: Int

    data class Strong(override val start: Int, override val end: Int) : StripSpan

    data class Link(override val start: Int, override val end: Int, val url: String) : StripSpan

    data class Scope(override val start: Int, override val end: Int) : StripSpan
}

/** One block of the strip: its display text and cells, its look, its emphases and its gap to the left. */
@Immutable
internal class StripBlock(
    val key: String,
    val style: StripStyle,
    val text: VerticalBlock,
    val spans: List<StripSpan>,
    val gapAfter: Dp,
)

/** One column of the strip, for the lazy row. */
@Immutable
internal data class StripColumnRef(val block: Int, val index: Int, val column: VerticalColumn, val gapAfter: Dp)

/** Collects a block from runs, each passed through VerticalText or kept as written. */
internal class BlockBuilder {
    private val text = StringBuilder()
    private val upright = ArrayList<IntRange>()
    val spans = ArrayList<StripSpan>()

    fun run(value: String, vertical: Boolean, span: ((Int, Int) -> StripSpan)? = null) {
        val start = text.length
        val shown = if (vertical) VerticalText.quotes(value) else value
        if (vertical) VerticalText.uprightRuns(shown).forEach { upright += (it.first + start)..(it.last + start) }
        text.append(shown)
        if (span != null) spans += span(start, text.length)
    }

    fun build(key: String, style: StripStyle, gap: Dp) = StripBlock(key, style, VerticalBlock(text.toString(), upright), spans.toList(), gap)
}

/** The blocks of DetailIdentity then DetailReadingFlow, in the Web's order, absent parts omitted. */
@Composable
private fun stripBlocks(detail: CatalogDetailPresentation): List<StripBlock> {
    val paragraphGap = ArtVennDesign.spacing.getValue(6)
    val headingGap = ArtVennDesign.spacing.getValue(3)
    val kind = kindLine(detail)
    val aliases = stringResource(R.string.detail_aliases)
    val factsTitle = stringResource(R.string.detail_facts)
    val sourcesTitle = stringResource(R.string.detail_sources)
    val sourceLink = stringResource(R.string.detail_source_link)
    val facts = detail.facts.map { factLabel(it.label) to factValue(it) }
    val sections = detail.sections.map { Triple(it.key.name, sectionTitle(it.key), it.text) }
    val sources = detail.sourceCitations.map { it to scopeLine(it) }
    return remember(detail, kind, facts, sections, sources) {
        buildList {
            fun block(key: String, style: StripStyle, gap: Dp, build: BlockBuilder.() -> Unit) {
                add(BlockBuilder().apply(build).build(key, style, gap))
            }
            block("title", StripStyle.TITLE, headingGap) { run(detail.title, vertical = true) }
            block("kind", StripStyle.KIND, paragraphGap) { run(kind, vertical = true) }
            detail.summary?.let { block("summary", StripStyle.SUMMARY, paragraphGap) { run(it, vertical = true) } }
            detail.aliasesText?.let {
                // `又名` is an inline span before the paragraph: no gap between them.
                block("aliases-label", StripStyle.HEADING, 0.dp) { run(aliases, vertical = false) }
                block("aliases", StripStyle.PARAGRAPH, paragraphGap) { run(it, vertical = true) }
            }
            if (facts.isNotEmpty()) {
                block("facts", StripStyle.HEADING, headingGap) { run(factsTitle, vertical = false) }
                facts.forEachIndexed { index, (label, value) ->
                    block("fact-$index-label", StripStyle.TERM, 0.dp) { run(label, vertical = false) }
                    block("fact-$index", StripStyle.PARAGRAPH, if (index == facts.lastIndex) paragraphGap else headingGap) {
                        run(value, vertical = true)
                    }
                }
            }
            for ((key, title, text) in sections) {
                block("section-$key-title", StripStyle.HEADING, headingGap) { run(title, vertical = false) }
                block("section-$key", StripStyle.PARAGRAPH, paragraphGap) { run(text, vertical = true) }
            }
            if (sources.isNotEmpty()) {
                block("sources", StripStyle.HEADING, headingGap) { run(sourcesTitle, vertical = false) }
                // Each entry is one block of inline runs: label, citation, 查看来源, 适用于.
                sources.forEachIndexed { index, (citation, scope) ->
                    block("source-$index", StripStyle.PARAGRAPH, if (index == sources.lastIndex) paragraphGap else 0.dp) {
                        run(citation.label, vertical = true) { s, e -> StripSpan.Strong(s, e) }
                        citation.citation?.let { run(it, vertical = true) }
                        citation.openableUrl?.let { url -> run(sourceLink, vertical = false) { s, e -> StripSpan.Link(s, e, url) } }
                        scope?.let { run(it, vertical = false) { s, e -> StripSpan.Scope(s, e) } }
                    }
                }
            }
        }
    }
}

/** The strip's height: clamp(320 dp, 55 % of the window height, 560 dp). */
@Composable
internal fun stripHeight(): Dp = (windowHeight() * STRIP_HEIGHT_SHARE).coerceIn(StripMinHeight, StripMaxHeight)

/**
 * The strip (`正文与题跋`): a lazy row of vertical columns that starts at the right edge, so only
 * the columns near the screen are composed and measured; a transcription of 100,000 characters is
 * a few thousand short columns, never one Text (P2). [state] is saved with the layer.
 */
@Composable
internal fun VerticalReadingStrip(
    detail: CatalogDetailPresentation,
    state: LazyListState,
    modifier: Modifier = Modifier,
    colophon: CalligraphyColophonPresentation? = null,
    onColophonAnchor: (Int) -> Unit = {},
    onColophonApproached: () -> Unit = {},
) {
    VerticalReadingStrip(stripBlocks(detail), state, modifier, colophon, onColophonAnchor, onColophonApproached)
}

/** The strip of [blocks] (a Catalog record's or a work's), in the reading order. */
@Composable
internal fun VerticalReadingStrip(
    blocks: List<StripBlock>,
    state: LazyListState,
    modifier: Modifier = Modifier,
    colophon: CalligraphyColophonPresentation? = null,
    onColophonAnchor: (Int) -> Unit = {},
    onColophonApproached: () -> Unit = {},
) {
    val height = stripHeight()
    val padding = ArtVennDesign.spacing.getValue(6)
    val density = LocalDensity.current
    val inner = with(density) { (height - padding * 2).toPx() }
    val columns = remember(blocks, inner, density) {
        blocks.flatMapIndexed { blockIndex, block ->
            val cell = with(density) { ArtVennDesign.type(block.style.token).fontSize.toPx() }
            val capacity = max(1, floor(inner / cell).toInt())
            val list = block.text.columns(capacity)
            list.mapIndexed { index, column ->
                StripColumnRef(blockIndex, index, column, if (index == list.lastIndex) block.gapAfter else 0.dp)
            }
        }
    }
    val colors = ArtVennDesign.colors
    val label = stringResource(R.string.detail_reading_strip)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        BoxWithConstraints(
            modifier.fillMaxWidth().height(height),
        ) {
            val viewportWidth = maxWidth
            val slotWidths = StripStyle.entries.associateWith { style ->
                with(density) { (ArtVennDesign.type(style.token).fontSize.toPx() * style.pitch).toDp() }
            }
            val proseWidth = remember(columns, blocks, slotWidths) {
                columns.fold(0.dp) { total, ref ->
                    val block = blocks[ref.block]
                    val columnWidth = slotWidths.getValue(block.style)
                    val mayHaveLink = block.spans.any { it is StripSpan.Link && it.start < ref.column.end && it.end > ref.column.start }
                    total + if (mayHaveLink) maxOf(columnWidth, LinkTarget) + ref.gapAfter else columnWidth + ref.gapAfter
                }
            }
            // Only the leading gutter is ahead of the prose. Reserve a full first viewport
            // so the next heading cannot peek into the trailing gutter on initial display.
            val filler = if (colophon != null) (viewportWidth - padding - proseWidth).coerceAtLeast(0.dp) else 0.dp
            val anchor = columns.size + if (filler > 0.dp) 1 else 0
            SideEffect { onColophonAnchor(anchor.takeIf { colophon != null } ?: -1) }
            if (colophon != null) {
                val approached by remember(state, anchor) {
                    derivedStateOf { state.layoutInfo.visibleItemsInfo.any { it.index >= anchor } }
                }
                LaunchedEffect(approached) { if (approached) onColophonApproached() }
            }
            LazyRow(
                state = state,
                contentPadding = PaddingValues(padding),
                modifier = Modifier.fillMaxSize().testTag(READING_STRIP_TAG).semantics {
                    contentDescription = label
                    isTraversalGroup = true
                },
            ) {
                items(
                    count = columns.size,
                    key = { "${blocks[columns[it].block].key}:${columns[it].index}" },
                    contentType = { blocks[columns[it].block].style },
                ) { position ->
                    val ref = columns[position]
                    StripColumn(blocks[ref.block], ref, colors)
                }
                if (filler > 0.dp) item(key = "prose:end") { Box(Modifier.width(filler)) }
                colophon?.rows?.invoke(this, viewportWidth, height)
            }
            val folioActive by remember(state, anchor) { derivedStateOf { state.firstVisibleItemIndex >= anchor } }
            if (colophon != null && folioActive) {
                Box(Modifier.align(Alignment.CenterEnd)) { colophon.writer() }
            }
        }
    }
}

@Composable
private fun StripColumn(block: StripBlock, ref: StripColumnRef, colors: Map<String, Color>) {
    val style = block.style
    val typeStyle = ArtVennDesign.type(style.token, editorial = true)
    val primary = colors.getValue("text-primary")
    val secondary = colors.getValue("text-secondary")
    val seal = colors.getValue("seal-red")
    val scopeSize = ArtVennDesign.type("metadata").fontSize
    val cells = remember(block, ref.column) { block.text.cells(ref.column) }
    val text = remember(block, cells, secondary, seal) { columnText(block, cells, secondary, seal, scopeSize) }
    // 查看来源 in this column: the cell indices it covers, and its URL.
    val link = remember(block, cells) {
        block.spans.filterIsInstance<StripSpan.Link>().firstNotNullOfOrNull { span ->
            val covered = cells.indices.filter { cells[it].first >= span.start && cells[it].first < span.end }
            if (covered.isEmpty()) null else covered to span.url
        }
    }
    val density = LocalDensity.current
    val cell = with(density) { typeStyle.fontSize.toPx() }
    val width = with(density) { (cell * style.pitch).toDp() }
    val uriHandler = LocalUriHandler.current
    val linkLabel = stringResource(R.string.detail_source_link)
    // A column holding the link is a 48 dp target (M30): a tap on one of its cells opens the source
    // in the browser.
    val opener = if (link == null) {
        Modifier
    } else {
        val (covered, url) = link
        Modifier
            .pointerInput(covered, url, cell) {
                detectTapGestures { offset -> if (floor(offset.y / cell).toInt() in covered) uriHandler.openUri(url) }
            }
            .semantics { onClick(label = linkLabel) { uriHandler.openUri(url); true } }
    }
    val columnWidth = if (link == null) width else maxOf(width, LinkTarget)
    Box(Modifier.padding(end = ref.gapAfter).width(columnWidth).then(opener).fillMaxHeight()) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Text(
                text = text,
                style = TextStyle(
                    fontFamily = typeStyle.fontFamily,
                    fontSize = typeStyle.fontSize,
                    fontWeight = style.weight ?: typeStyle.fontWeight,
                    color = if (style.secondary) secondary else primary,
                    // One upright cell per line: each line is one em tall.
                    lineHeight = 1.em,
                    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
                    textAlign = TextAlign.Center,
                    // Vertical forms of punctuation and brackets (OpenType `vert`).
                    fontFeatureSettings = "vert",
                ),
                softWrap = false,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** The column's cells, one per line, with the block's emphases. */
private fun columnText(block: StripBlock, cells: List<IntRange>, secondary: Color, seal: Color, scopeSize: TextUnit): AnnotatedString =
    buildAnnotatedString {
        val source = block.text.text
        cells.forEachIndexed { index, cell ->
            if (index > 0) append('\n')
            val style = when (block.spans.firstOrNull { cell.first >= it.start && cell.first < it.end }) {
                is StripSpan.Strong -> SpanStyle(fontWeight = FontWeight.Bold)
                is StripSpan.Link -> SpanStyle(color = seal)
                is StripSpan.Scope -> SpanStyle(color = secondary, fontSize = scopeSize)
                null -> null
            }
            if (style != null) pushStyle(style)
            append(source, cell.first, cell.last + 1)
            if (style != null) pop()
        }
    }
