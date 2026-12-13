package com.artvenn.app.detail

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.layout
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennMotion
import com.artvenn.designsystem.MotionDuration
import com.artvenn.designsystem.MotionEasing
import com.artvenn.reading.DetailReadingSection
import com.artvenn.reading.activeReadingSection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal const val DIRECTORY_TAG = "detail-directory"
private val DirectoryHeight = 45.dp

/** Shares the current lazy strip's anchors with its sibling sticky header. */
internal class ReadingDirectory(
    val sections: List<DetailReadingSection>,
    val strip: LazyListState,
) {
    val available = sections.size >= 2
    var anchors by mutableStateOf<Map<DetailReadingSection, Int>?>(null)
    private var pinned by mutableStateOf<DetailReadingSection?>(null)
    private var jump: Job? = null

    fun release() {
        jump?.cancel()
        jump = null
        pinned = null
    }

    fun jumpTo(
        section: DetailReadingSection,
        scope: CoroutineScope,
        reveal: suspend () -> Unit,
        scroll: suspend (Int) -> Unit,
    ) {
        release()
        pinned = section
        jump = scope.launch {
            try {
                reveal()
                val positions = snapshotFlow { anchors }.first { it != null }
                val column = positions?.get(section) ?: return@launch
                scroll(column)
                // Short sections at the end may never reach the right edge. Keep the selection
                // until the next scroll (including accessibility or keyboard) or a pointer down.
                val index = strip.firstVisibleItemIndex
                val offset = strip.firstVisibleItemScrollOffset
                snapshotFlow {
                    strip.firstVisibleItemIndex != index || strip.firstVisibleItemScrollOffset != offset ||
                        anchors != positions || strip.layoutInfo.visibleItemsInfo.none { it.index == column }
                }.first { it }
            } finally {
                if (jump === coroutineContext[Job]) pinned = null
            }
        }
    }

    fun selection(inset: Int): DetailReadingSection? {
        val info = strip.layoutInfo
        // LazyRow offsets increase from logical start, i.e. right to left, excluding the gutter.
        val edge = info.viewportStartOffset + inset
        val column = info.visibleItemsInfo.lastOrNull { it.offset <= edge }?.index ?: strip.firstVisibleItemIndex
        return activeReadingSection(anchors.orEmpty(), column, pinned)?.takeIf { it in sections }
            ?: sections.firstOrNull()
    }
}

/** Height changes once. D8 limits animation to translation and opacity, including on long records. */
internal class DirectoryMotion(val freed: Dp, val progress: State<Float>) {
    fun stripModifier(directory: ReadingDirectory): Modifier = Modifier
        .graphicsLayer { translationY = (freed - DirectoryHeight * progress.value).toPx() }
        .pointerInput(directory) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                directory.release()
            }
        }
}

@Composable
internal fun directoryMotion(folded: Boolean, reduced: Boolean = ArtVennDesign.reducedMotion): DirectoryMotion {
    val target = if (folded) 1f else 0f
    // With animations disabled even the initial layout must use the final translation.
    val progress = if (reduced) rememberUpdatedState(target) else animateFloatAsState(
        target,
        animationSpec = ArtVennMotion.spec(MotionDuration.NORMAL, MotionEasing.STANDARD, reduced),
        label = "detail directory",
    )
    return DirectoryMotion(if (folded) DirectoryHeight else 0.dp, progress)
}

@Composable
internal fun StickyReadingNavigation(navigation: CalligraphyReadingNavigation) {
    val directory = navigation.directory
    Column(Modifier.fillMaxWidth().background(ArtVennDesign.colors.getValue("background-page"))) {
        ReadingNavigation(navigation.onInformation, navigation.onComments, navigation.commentsSelected)
        if (directory.available) {
            val folded = navigation.commentsSelected
            val progress = navigation.motion.progress
            if (!folded || progress.value < 1f) {
                // Release the height immediately. The outgoing drawing has no input or semantics.
                val overlay = if (folded) Modifier.clearAndSetSemantics { }.layout { measurable, constraints ->
                    val child = measurable.measure(constraints)
                    layout(child.width, 0) { child.place(0, 0) }
                } else Modifier
                Box(overlay) { SectionRail(directory, progress, navigation.onSection, folded) }
            }
        }
    }
}

@Composable
private fun SectionRail(directory: ReadingDirectory, progress: State<Float>, onSection: (DetailReadingSection) -> Unit, folded: Boolean) {
    val colors = ArtVennDesign.colors
    val rule = colors.getValue("border-subtle")
    val label = stringResource(R.string.detail_directory)
    val rail = rememberLazyListState()
    val inset = with(LocalDensity.current) { 48.dp.roundToPx() }
    val current by remember(directory, inset) { derivedStateOf { directory.selection(inset) } }
    LaunchedEffect(current, directory) {
        val index = directory.sections.indexOf(current ?: return@LaunchedEffect)
        if (index < 0) return@LaunchedEffect
        val info = rail.layoutInfo
        val chip = info.visibleItemsInfo.firstOrNull { it.index == index }
        when {
            chip == null -> rail.scrollToItem(index)
            chip.offset < info.viewportStartOffset -> rail.scrollBy((chip.offset - info.viewportStartOffset).toFloat())
            chip.offset + chip.size > info.viewportEndOffset ->
                rail.scrollBy((chip.offset + chip.size - info.viewportEndOffset).toFloat())
        }
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        LazyRow(
            state = rail,
            userScrollEnabled = !folded,
            contentPadding = PaddingValues(horizontal = ArtVennDesign.spacing.getValue(4)),
            horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2)),
            modifier = Modifier.fillMaxWidth().height(DirectoryHeight).testTag(DIRECTORY_TAG)
                .graphicsLayer {
                    alpha = 1f - progress.value
                    translationY = -6.dp.toPx() * progress.value
                }
                .background(colors.getValue("background-surface"))
                .drawBehind {
                    val y = size.height - 0.5.dp.toPx()
                    drawLine(rule, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                }
                .semantics {
                    contentDescription = label
                    isTraversalGroup = true
                },
        ) {
            items(directory.sections, key = { it.name }) { section ->
                val active = section == current
                Box(
                    Modifier.fillMaxHeight().widthIn(min = 48.dp)
                        .then(if (folded) Modifier else Modifier.selectable(active, role = Role.Tab) { onSection(section) }),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.heightIn(min = 32.dp)
                            .background(if (active) colors.getValue("seal-red-muted") else Color.Transparent, CircleShape)
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(section.label()),
                            color = colors.getValue(if (active) "seal-red" else "text-tertiary"),
                            style = ArtVennDesign.type("label", editorial = true).copy(
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                lineHeight = 1.3.em, letterSpacing = 0.08.em,
                            ),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

private fun DetailReadingSection.label(): Int = when (this) {
    DetailReadingSection.OVERVIEW -> R.string.detail_directory_overview
    DetailReadingSection.FACTS -> R.string.detail_directory_facts
    DetailReadingSection.DESCRIPTION -> R.string.detail_section_description
    DetailReadingSection.TRANSCRIPTION -> R.string.detail_section_transcription
    DetailReadingSection.HISTORICAL_CONTEXT -> R.string.detail_directory_background
    DetailReadingSection.SCHOLARLY_RESEARCH -> R.string.detail_directory_research
    DetailReadingSection.SOURCES -> R.string.detail_directory_sources
    DetailReadingSection.BODY -> R.string.detail_directory_body
    DetailReadingSection.AUTHORSHIP -> R.string.detail_directory_authorship
}
