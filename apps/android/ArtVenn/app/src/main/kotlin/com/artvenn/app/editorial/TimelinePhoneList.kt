package com.artvenn.app.editorial

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.app.media.ArtVennImage
import com.artvenn.app.media.ImageFraming
import com.artvenn.app.media.ImageMedia
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennSettingsIcons
import com.artvenn.model.TimelineEntry
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import androidx.compose.runtime.snapshotFlow
import kotlin.math.abs
import kotlin.math.floor

private val TimeAxisGutter = 44.dp
private val TimeAxisTrack = 18.dp
private val TimeAxisRail = 36.dp

@Composable
internal fun TimelinePhoneSurface(
    index: TimelineIndex,
    counts: Map<String, Long>,
    active: Boolean,
    linkedYear: Int?,
    padding: PaddingValues,
    list: LazyListState,
    opening: TimelineRowOpen.Probe?,
    onCancel: (TimelineRowOpen.Probe?) -> Unit,
    onOpen: (TimelineEntry) -> Unit,
) {
    val spacing = ArtVennDesign.spacing
    val scope = rememberCoroutineScope()
    var expanded by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val entries = index.timeline.entries
    val rows = remember(index, expanded) { expandTimelineGroups(index.folded, expanded.toSet()) }
    val rail = remember(index, expanded) { if (rows === index.folded) index.rail else timelineRailCells(rows) }
    val entryCounts = index.entryCounts
    var sheetOpen by rememberSaveable { mutableStateOf(false) }
    var linkedApplied by rememberSaveable(linkedYear) { mutableStateOf(false) }
    var scrub by remember { mutableStateOf<Pair<Int, Int?>?>(null) }
    var mediaHeld by remember { mutableStateOf(false) }
    val topRow by remember { derivedStateOf { list.firstVisibleItemIndex } }
    val position = remember(rows, topRow, scrub) { timelinePositionAt(rows, scrub?.second ?: topRow) }
    val selected = scrub?.first ?: rail.indexOfFirst { cell -> cell.chapters.any { it.id == position?.chapterId } }

    fun jump(index: Int?) {
        if (index == null) return
        scope.launch { list.scrollToItem(index.coerceIn(rows.indices)) }
    }

    LaunchedEffect(index, linkedYear, active) {
        if (active && entries.isNotEmpty() && linkedYear != null && !linkedApplied) {
            timelineNearestRow(rows, linkedYear)?.let { list.scrollToItem(it) }
            linkedApplied = true
        }
    }
    LaunchedEffect(list, active) {
        // Conflate fast rail motion. A scroll is cancelled when a newer target
        // arrives instead of queueing one coroutine or decoding images per move.
        if (active) snapshotFlow { scrub?.second }.collectLatest { index ->
            if (index != null && index != list.firstVisibleItemIndex) list.scrollToItem(index)
        }
    }
    LaunchedEffect(scrub != null) {
        if (scrub != null) mediaHeld = true
        else if (mediaHeld) {
            delay(120)
            mediaHeld = false
        }
    }

    Column(Modifier.fillMaxSize().testTag("timeline-feed")) {
        TimelinePositionBar(position?.label.orEmpty()) {
            onCancel(opening)
            sheetOpen = true
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val room = maxHeight - padding.calculateBottomPadding() - 15.dp
            val railCellHeight = (room / rail.size.coerceAtLeast(1)).coerceIn(18.dp, 32.dp)
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = list,
                contentPadding = PaddingValues(bottom = padding.calculateBottomPadding()),
            ) {
                items(rows, key = TimelineRow::key, contentType = { it.javaClass }) { row ->
                    val busy = opening?.takeIf { row is TimelineRow.Entry && row.entry.id == it.entry.id }
                    if (busy != null) DisposableEffect(busy) {
                        // A folded group or a scrolled-off row must not open a late sheet.
                        onDispose { onCancel(busy) }
                    }
                    TimelineListRow(
                        row, counts, !mediaHeld && active, opening = busy != null,
                        onOpen = onOpen,
                        onToggle = { group ->
                            expanded = if (group.key in expanded) expanded - group.key else expanded + group.key
                        },
                    )
                }
            }
            TimelineChapterRail(
                rail, railCellHeight, selected, scrub != null,
                position.takeIf { scrub != null },
                onPick = { cell ->
                    val first = cell.chapters.firstOrNull { entryCounts.getOrDefault(it.id, 0) > 0 }
                    jump(first?.let { chapter -> rows.indexOfFirst { it.chapter == chapter }.takeIf { it >= 0 } })
                },
                onScrub = { cellIndex, fraction ->
                    val destination = timelineRowAtFraction(rail[cellIndex], fraction) ?: scrub?.second
                    scrub = cellIndex to destination
                },
                onReleased = { index ->
                    scrub = null
                    val first = index?.let { rail[it].chapters.firstOrNull { chapter -> entryCounts.getOrDefault(chapter.id, 0) > 0 } }
                    jump(first?.let { chapter -> rows.indexOfFirst { it.chapter == chapter }.takeIf { it >= 0 } })
                },
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 15.dp),
            )
        }
    }
    if (active && sheetOpen) TimelineEraSheet(
        entries, entryCounts, position,
        onClose = { sheetOpen = false },
        onYear = { year, chapter -> sheetOpen = false; jump(timelineNearestRow(rows, year, chapter)) },
        onChapter = { chapter -> sheetOpen = false; jump(rows.indexOfFirst { it.chapter == chapter }.takeIf { it >= 0 }) },
    )
}

@Composable
internal fun TimelinePositionBar(label: String, onOpen: (() -> Unit)?) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    Column(Modifier.fillMaxWidth().background(colors.getValue("background-page"))) {
        Row(
            Modifier.fillMaxWidth().height(35.dp)
                .then(if (onOpen == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onOpen))
                .padding(horizontal = spacing.getValue(5)),
            horizontalArrangement = Arrangement.spacedBy(spacing.getValue(2)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = colors.getValue("text-primary"), style = ArtVennDesign.type("label"), maxLines = 1)
            if (onOpen != null) Icon(ArtVennSettingsIcons.ChevronRight, null, Modifier.rotate(90f).size(14.dp),
                tint = colors.getValue("text-secondary"))
        }
        HorizontalDivider(color = colors.getValue("border-subtle"))
    }
}

@Composable
private fun TimelineChapterRail(
    rail: List<TimelineRailCell>,
    height: Dp,
    selected: Int,
    scrubbing: Boolean,
    bubble: TimelinePosition?,
    onPick: (TimelineRailCell) -> Unit,
    onScrub: (Int, Float) -> Unit,
    onReleased: (Int?) -> Unit,
    modifier: Modifier,
) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val label = stringResource(R.string.web_timeline_rail)
    val scrubNow by rememberUpdatedState(onScrub)
    val releaseNow by rememberUpdatedState(onReleased)
    Box(modifier) {
        Column(
            Modifier.width(TimeAxisRail).testTag("timeline-era-rail").semantics { contentDescription = label }
                .pointerInput(height, rail.size) {
                    val rowHeight = height.toPx()
                    val slop = 6.dp.toPx()
                    fun position(y: Float): Pair<Int, Float> {
                        val offset = (y / rowHeight).coerceIn(0f, rail.size - .001f)
                        val chapter = floor(offset).toInt()
                        return chapter to (offset - chapter)
                    }
                    awaitEachGesture {
                        val start = awaitFirstDown(requireUnconsumed = false)
                        val interrupted = withTimeoutOrNull(150L) {
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == start.id }
                                if (change == null || !change.pressed || (change.position - start.position).getDistance() > slop) {
                                    return@withTimeoutOrNull true
                                }
                            }
                        }
                        if (interrupted == true) return@awaitEachGesture
                        val (initial, fraction) = position(start.position.y)
                        var travelled = false
                        scrubNow(initial, fraction)
                        try {
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == start.id } ?: break
                                if (abs(change.position.y - start.position.y) > slop) travelled = true
                                change.consume()
                                if (!change.pressed) break
                                if (travelled) position(change.position.y).let { scrubNow(it.first, it.second) }
                            }
                        } finally {
                            releaseNow(initial.takeUnless { travelled })
                        }
                    }
                },
        ) {
            rail.forEachIndexed { index, cell ->
                val current = index == selected
                val enabled = cell.rowIndices.isNotEmpty()
                val selectedShape = RoundedCornerShape(topStart = ArtVennDesign.radii.getValue("md"), bottomStart = ArtVennDesign.radii.getValue("md"))
                Box(
                    Modifier.fillMaxWidth().height(height)
                        .then(if (current && scrubbing) Modifier.background(colors.getValue("seal-red-muted"), selectedShape) else Modifier)
                        .clickable(enabled = enabled, role = Role.Button) { onPick(cell) }
                        .semantics(mergeDescendants = true) { contentDescription = cell.label; this.selected = current },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(cell.glyph, style = ArtVennDesign.type("label", editorial = true), color = when {
                        current -> colors.getValue(if (scrubbing) "text-primary" else "seal-red")
                        enabled -> colors.getValue("text-secondary")
                        else -> colors.getValue("text-disabled")
                    })
                }
            }
        }
        if (bubble != null && selected >= 0) {
            Column(
                Modifier.align(Alignment.TopEnd)
                    .offset(x = -(TimeAxisRail + spacing.getValue(3)), y = (height * (selected + .5f) - 28.dp).coerceAtLeast(0.dp))
                    .height(56.dp).width(84.dp)
                    .background(colors.getValue("background-inverse"), RoundedCornerShape(ArtVennDesign.radii.getValue("lg"))),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(bubble.name, style = ArtVennDesign.type("card-title", editorial = true), color = colors.getValue("text-inverse"),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                bubble.yearLabel?.let { Text(it, style = ArtVennDesign.type("label"), color = colors.getValue("text-inverse")) }
            }
        }
    }
}

@Composable
private fun TimelineListRow(
    row: TimelineRow,
    counts: Map<String, Long>,
    allowImages: Boolean,
    opening: Boolean,
    onOpen: (TimelineEntry) -> Unit,
    onToggle: (TimelineRow.Group) -> Unit,
) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val start = spacing.getValue(5)
    val end = spacing.getValue(3) + TimeAxisRail
    val chapter = row.chapter
    val lines = when (row) {
        is TimelineRow.Entry -> row.years
        is TimelineRow.Group -> row.years
        is TimelineRow.Today -> listOf(row.year.toString())
        is TimelineRow.Chapter -> if (row.count == 0) listOf(timelineYearText(chapter.firstYear)) else emptyList()
        else -> emptyList()
    }
    val mark = when (row) {
        is TimelineRow.Entry -> row.mark
        is TimelineRow.Group -> row.mark
        is TimelineRow.Today -> TimelineAxisMark.YEAR
        else -> TimelineAxisMark.NONE
    }
    val dotted = when (row) {
        is TimelineRow.Undated -> true
        is TimelineRow.Chapter -> row.count == 0
        is TimelineRow.Entry -> !row.entry.onAxis
        is TimelineRow.Group -> !row.members.first().onAxis
        else -> false
    }
    val grouped = row is TimelineRow.Entry && row.inGroup
    val spine = colors.getValue("border-default")
    Row(
        Modifier.fillMaxWidth().heightIn(min = 40.dp)
            .drawBehind {
                val track = (start + TimeAxisGutter + TimeAxisTrack / 2).toPx()
                drawLine(spine, Offset(track, 0f), Offset(track, size.height), strokeWidth = 1.dp.toPx(),
                    pathEffect = if (dotted) PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 4.dp.toPx())) else null)
            }
            .padding(start = start, end = end),
    ) {
        Column(Modifier.width(TimeAxisGutter).padding(top = 13.dp), horizontalAlignment = Alignment.End) {
            lines.forEach { line ->
                Text(line, style = ArtVennDesign.type("caption"), color = colors.getValue("text-tertiary"), textAlign = TextAlign.End)
            }
        }
        Box(Modifier.width(TimeAxisTrack).padding(top = 18.dp), contentAlignment = Alignment.TopCenter) {
            TimelineMark(mark)
        }
        Column(Modifier.weight(1f)) {
            when (row) {
                is TimelineRow.Chapter -> TimelineChapterRow(chapter, row.count)
                is TimelineRow.Today -> Text(stringResource(R.string.web_timeline_now), Modifier.padding(top = 12.dp, bottom = 14.dp),
                    color = colors.getValue("text-primary"), style = ArtVennDesign.type("card-title", editorial = true))
                is TimelineRow.Gap -> Text(stringResource(R.string.web_timeline_gap, row.elapsed), Modifier.padding(vertical = 7.dp),
                    color = colors.getValue("text-tertiary"), style = ArtVennDesign.type("caption"))
                is TimelineRow.Undated -> Text(stringResource(R.string.a5_timeline_undated), Modifier.padding(vertical = 9.dp),
                    color = colors.getValue("text-tertiary"), style = ArtVennDesign.type("label"))
                is TimelineRow.Group -> TimelineGroupCard(row, onClick = { onToggle(row) })
                is TimelineRow.Entry -> {
                    val modifier = if (opening) {
                        val label = stringResource(R.string.web_timeline_loading_posts)
                        Modifier.background(colors.getValue("background-muted")).semantics { stateDescription = label }
                    } else Modifier
                    if (grouped) TimelineGroupMember(row.entry, modifier) { onOpen(row.entry) }
                    else TimelineEntryRow(row.entry, row.projectedPortrait, counts.getOrDefault(row.entry.id, 0L), allowImages, modifier) { onOpen(row.entry) }
                }
            }
        }
    }
}

@Composable
private fun TimelineChapterRow(chapter: TimelineChapter, count: Int) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    Column(
        Modifier.fillMaxWidth().padding(top = if (count > 0) 12.dp else 9.dp, bottom = if (count > 0) 8.dp else 10.dp),
        verticalArrangement = Arrangement.spacedBy(spacing.getValue(1)),
    ) {
        Text(chapter.title, style = ArtVennDesign.type("section-title", editorial = true),
            color = colors.getValue(if (count > 0) "text-primary" else "text-tertiary"),
            modifier = Modifier.semantics { heading() })
        if (count > 0) Text(
            timelineYearRange(chapter.firstYear, chapter.lastYear),
            style = ArtVennDesign.type("caption"), color = colors.getValue("text-tertiary"),
        )
        if (count == 0) Text(stringResource(R.string.web_timeline_chapter_empty), style = ArtVennDesign.type("caption"),
            color = colors.getValue("text-tertiary"))
        chapter.note?.let { Text(it, style = ArtVennDesign.type("caption"), color = colors.getValue("text-tertiary")) }
    }
}

@Composable
private fun TimelineGroupCard(row: TimelineRow.Group, onClick: () -> Unit) {
    val first = row.members.first()
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("lg"))
    val label = stringResource(if (row.open) R.string.a5_group_close else R.string.a5_group_open, first.groupTitle ?: first.title, row.members.size)
    val names = remember(row.members) {
        val parts = ArrayList<String>()
        var total = 0
        for (entry in row.members) {
            if (parts.isNotEmpty() && total + entry.title.length > 40) break
            parts += entry.title
            total += entry.title.length + 1
        }
        parts.joinToString("、") + if (parts.size < row.members.size) "……" else ""
    }
    Column(
        Modifier.fillMaxWidth().padding(vertical = spacing.getValue(2)).clip(shape)
            .background(colors.getValue("background-surface")).border(1.dp, colors.getValue("border-subtle"), shape)
            .clickable(role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = label }
            .padding(spacing.getValue(3)),
        verticalArrangement = Arrangement.spacedBy(spacing.getValue(1)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.getValue(2))) {
            Text(first.groupTitle ?: first.title, style = ArtVennDesign.type("button", editorial = true),
                color = colors.getValue("text-primary"), modifier = Modifier.weight(1f))
            Text(stringResource(R.string.web_timeline_group_count, row.members.size), style = ArtVennDesign.type("caption"),
                color = colors.getValue("text-tertiary"))
            Icon(ArtVennSettingsIcons.ChevronRight, null, Modifier.rotate(if (row.open) -90f else 90f).size(16.dp),
                tint = colors.getValue("text-secondary"))
        }
        if (!row.open) Text(names, style = ArtVennDesign.type("caption"), color = colors.getValue("text-tertiary"),
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TimelineGroupMember(entry: TimelineEntry, modifier: Modifier, onClick: () -> Unit) {
    val colors = ArtVennDesign.colors
    Box(
        modifier.fillMaxWidth().heightIn(min = 42.dp).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = ArtVennDesign.spacing.getValue(4), vertical = ArtVennDesign.spacing.getValue(2)),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(entry.title, style = ArtVennDesign.type("list-title", editorial = true), color = colors.getValue("text-primary"),
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    HorizontalDivider(color = colors.getValue("border-subtle"))
}

@Composable
private fun TimelineEntryRow(
    entry: TimelineEntry,
    projectedPortrait: Boolean?,
    posts: Long,
    newMedia: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val postLabel = if (posts > 0) stringResource(R.string.a5_timeline_post_count, posts) else entry.holder
    val meta = listOfNotNull(entry.dateLabel, entry.province, postLabel).joinToString(" · ")
    val tag = when {
        entry.disputed -> stringResource(R.string.web_timeline_disputed)
        entry.precision == "multi" -> stringResource(R.string.web_timeline_multi)
        else -> null
    }
    Column(
        modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(spacing.getValue(1))) {
            Text(entry.title, style = ArtVennDesign.type("list-title", editorial = true), color = colors.getValue("text-primary"),
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            // Counts arrive separately and can replace a holder, wrap or fill an empty caption.
            // Reserve the same space for the local preview and the confirmed row.
            val captionLines = if (tag == null) 1 else 2
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (tag != null) Text(tag, style = ArtVennDesign.type("metadata"),
                    color = colors.getValue(if (entry.disputed) "seal-red" else "text-secondary"))
                Text(meta, style = ArtVennDesign.type("metadata"), color = colors.getValue("text-tertiary"),
                    minLines = captionLines, maxLines = captionLines, overflow = TextOverflow.Ellipsis)
            }
        }
        val media = entry.media
        val portrait = media?.let { it.height > it.width } ?: projectedPortrait
        if (portrait != null) {
            val imageShape = RoundedCornerShape(ArtVennDesign.radii.getValue("lg"))
            var armed by remember(entry.id) { mutableStateOf(newMedia) }
            LaunchedEffect(newMedia) { if (newMedia) armed = true }
            BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(if (portrait) 268f / 357 else 268f / 179)
                .clip(imageShape).background(colors.getValue("background-surface"))) {
                if (armed && media != null) {
                    val demand = with(LocalDensity.current) { maxWidth.toPx().toDouble() }
                    ArtVennImage(ImageMedia.of(media), demand, ImageFraming.Cover(), media.alt, Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable
internal fun TimelineMark(mark: TimelineAxisMark, modifier: Modifier = Modifier) {
    val colors = ArtVennDesign.colors
    val ink = colors.getValue("text-primary")
    val red = colors.getValue("seal-red")
    val paper = colors.getValue("background-page")
    Canvas(modifier.size(8.dp)) {
        val radius = size.minDimension / 2
        when (mark) {
            TimelineAxisMark.YEAR -> drawCircle(ink, 3.dp.toPx())
            TimelineAxisMark.RANGE -> drawRect(ink, Offset(center.x - 1.5.dp.toPx(), -1.dp.toPx()), Size(3.dp.toPx(), 10.dp.toPx()))
            TimelineAxisMark.MULTI -> for (point in 0..2) drawRect(ink.copy(alpha = 0.8f - point * .25f),
                Offset(center.x - 1.5.dp.toPx(), (point * 4 - 1).dp.toPx()), Size(3.dp.toPx(), 2.dp.toPx()))
            TimelineAxisMark.DISPUTE -> {
                drawCircle(paper, radius)
                drawCircle(red, radius - .7.dp.toPx(), style = Stroke(1.5.dp.toPx()))
            }
            TimelineAxisMark.NONE -> Unit
        }
    }
}
