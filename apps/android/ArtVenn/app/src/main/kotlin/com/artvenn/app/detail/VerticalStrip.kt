package com.artvenn.app.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.app.discussion.CalligraphyColophonPresentation
import com.artvenn.app.reading.VerticalInkColumn
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.reading.CatalogDetailPresenter

const val READING_STRIP_TAG: String = "detail-reading-strip"

/**
 * Prose and the live folio share the same lazy row. Give the folded directory's space to the
 * folio only. Holding prose height fixed keeps every anchor stable during a jump, including
 * the first comment after a 100,000 character transcription. Only visible columns paint.
 */
@Composable
internal fun VerticalReadingStrip(
    blocks: List<StripBlock>,
    state: LazyListState,
    modifier: Modifier = Modifier,
    colophon: CalligraphyColophonPresentation? = null,
    onColophonAnchor: (Int) -> Unit = {},
    onColophonApproached: () -> Unit = {},
    navigation: CalligraphyReadingNavigation? = null,
) {
    val base = (windowHeight() * 0.55f).coerceIn(320.dp, 560.dp)
    val height = base + (navigation?.motion?.freed ?: 0.dp)
    val gutter = ArtVennDesign.spacing.getValue(6)
    val inset = ArtVennDesign.spacing.getValue(5)
    val inner = base - inset * 2
    val density = LocalDensity.current
    val colors = ArtVennDesign.colors
    val resolver = LocalFontFamilyResolver.current
    val measured = remember(blocks, inner, colors, density, resolver) {
        MeasuredStrip(blocks, inner, density, resolver, colors)
    }
    val label = stringResource(R.string.detail_reading_strip)
    val motion = navigation?.let { it.motion.stripModifier(it.directory) } ?: Modifier
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        BoxWithConstraints(modifier.fillMaxWidth().height(height).then(motion)) {
            val viewportWidth = maxWidth
            // Keep at least one viewport of information before the first comment. The item
            // remains present even for an image-only work without any visible text.
            val filler = if (colophon != null) (viewportWidth - gutter - measured.width).coerceAtLeast(gutter) else 0.dp
            val anchor = measured.columns.size + if (filler > 0.dp) 1 else 0
            SideEffect {
                navigation?.directory?.anchors = measured.anchors
                onColophonAnchor(anchor.takeIf { colophon != null } ?: -1)
            }
            if (colophon != null) {
                val approached by remember(state, anchor) {
                    derivedStateOf { state.layoutInfo.visibleItemsInfo.any { it.index >= anchor } }
                }
                LaunchedEffect(approached) { if (approached) onColophonApproached() }
            }
            LazyRow(
                state = state,
                contentPadding = PaddingValues(horizontal = gutter, vertical = inset),
                modifier = Modifier.fillMaxSize().testTag(READING_STRIP_TAG).semantics {
                    contentDescription = label
                    isTraversalGroup = true
                },
            ) {
                items(
                    count = measured.columns.size,
                    key = { measured.columns[it].let { ref -> "${ref.block.key}:${ref.index}" } },
                    contentType = { measured.columns[it].block.style },
                ) { position ->
                    StripColumn(measured.columns[position], Modifier.height(inner))
                }
                if (filler > 0.dp) item(key = "prose:end") { Box(Modifier.width(filler)) }
                colophon?.rows?.invoke(this, viewportWidth, height)
            }
            val folioActive by remember(state, anchor) { derivedStateOf { state.firstVisibleItemIndex >= anchor } }
            if (colophon != null && folioActive) {
                Box(Modifier.matchParentSize()) { colophon.writer() }
            }
        }
    }
}

@Composable
private fun StripColumn(ref: StripColumnRef, modifier: Modifier) {
    val block = ref.block
    val style = block.style
    val measured = ref.measured
    val column = measured.columns[ref.index]
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("xs"))
    val seal = colors.getValue("seal-red")
    val subtle = colors.getValue("border-subtle")
    val stamp = style == StripStyle.KIND
    val spoken = remember(block, column) {
        val body = block.original.substring(column.start, column.end)
        val text = if (stamp && ref.index == 0) {
            listOfNotNull(block.label, body.takeIf { it.isNotEmpty() }).joinToString(CatalogDetailPresenter.JOINER)
        } else body
        AnnotatedString(text)
    }
    Box(
        modifier.padding(end = ref.gapAfter).width(ref.width)
            .drawBehind { stripFrame(ref, colors) }
            .padding(start = ref.start, end = ref.end),
        contentAlignment = Alignment.TopCenter,
    ) {
        val label = measured.label
        if (label != null && ref.index == 0) {
            val badge = when (style) {
                StripStyle.KIND -> Modifier.border(1.dp, seal, shape).padding(horizontal = 2.dp, vertical = 5.dp)
                StripStyle.ALIASES -> Modifier.border(1.dp, subtle, shape).padding(horizontal = 2.dp, vertical = 3.dp)
                else -> Modifier
            }
            val term = Modifier.semantics {
                text = if (stamp) spoken else AnnotatedString(block.label.orEmpty())
            }
            VerticalInkColumn(label.layout, label.column, Modifier.padding(top = label.top).width(measured.pitch).then(term).then(badge))
        }
        val decoration = when (style) {
            StripStyle.AUTHORSHIP -> Modifier.border(1.dp, seal, shape).padding(horizontal = 3.dp, vertical = 6.dp)
            StripStyle.SCOPE -> Modifier.background(colors.getValue("seal-red-muted"), shape).padding(horizontal = 3.dp, vertical = 5.dp)
            else -> Modifier
        }
        val opener = block.link?.let { url ->
            val handler = LocalUriHandler.current
            Modifier.clickable(onClickLabel = stringResource(R.string.detail_source_link), role = Role.Button) { handler.openUri(url) }
        } ?: Modifier
        VerticalInkColumn(
            measured.layout, column,
            Modifier.padding(top = measured.top).width(measured.pitch).then(opener).semantics {
                if (!stamp || ref.index > 0) text = spoken
                if (ref.index == 0 && (style == StripStyle.TITLE || style == StripStyle.HEADING || style == StripStyle.FACT_HEADING)) {
                    heading()
                }
            }.then(decoration),
        )
    }
}
