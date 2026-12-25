package com.artvenn.app.editorial

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.TimelineEntry
import java.time.Year

@Composable
internal fun TimelinePaperSheet(onClose: () -> Unit, content: @Composable () -> Unit) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val reduced = ArtVennDesign.reducedMotion
    val label = stringResource(R.string.web_timeline_close)
    val density = LocalDensity.current
    var shown by remember { mutableStateOf(false) }
    var drag by remember { mutableFloatStateOf(0f) }
    val sheetOffset by animateDpAsState(with(density) { drag.toDp() },
        animationSpec = tween(if (drag > 0f || reduced) 0 else ArtVennDesign.durationMs.getValue("fast")))
    LaunchedEffect(Unit) { shown = true }
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
            val maxSheetHeight = (maxHeight - spacing.getValue(10)).coerceAtLeast(128.dp)
            Box(
                Modifier.fillMaxSize().background(colors.getValue("overlay"))
                    .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClose)
                    .semantics { contentDescription = label },
            )
            AnimatedVisibility(
                visible = shown,
                modifier = Modifier.align(Alignment.BottomCenter).offset(y = sheetOffset),
                enter = if (reduced) fadeIn(tween(0)) else slideInVertically(
                    tween(ArtVennDesign.durationMs.getValue("normal"), easing = ArtVennDesign.easing.getValue("emphasized")),
                    initialOffsetY = { it },
                ),
            ) {
                val corner = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
                Column(
                    Modifier.fillMaxWidth().heightIn(max = maxSheetHeight).clip(corner)
                        .background(colors.getValue("background-elevated")).navigationBarsPadding(),
                ) {
                    Box(
                        Modifier.fillMaxWidth().height(24.dp)
                            .draggable(
                                state = rememberDraggableState { delta -> drag = (drag + delta).coerceAtLeast(0f) },
                                orientation = Orientation.Vertical,
                                onDragStopped = { speed ->
                                    if (drag > with(density) { 70.dp.toPx() } || speed > 800f && drag > 0f) onClose()
                                    drag = 0f
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(36.dp, 4.dp).background(colors.getValue("border-default"),
                            RoundedCornerShape(ArtVennDesign.radii.getValue("full"))))
                    }
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { content() }
                }
            }
        }
    }
}

@Composable
internal fun TimelineEraSheet(
    entries: List<TimelineEntry>,
    counts: Map<String, Int>,
    position: TimelinePosition?,
    onClose: () -> Unit,
    onYear: (Int, String?) -> Unit,
    onChapter: (TimelineChapter) -> Unit,
) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    var legend by rememberSaveable { mutableStateOf(false) }
    var bce by rememberSaveable { mutableStateOf(false) }
    var year by rememberSaveable { mutableStateOf("") }
    var reign by rememberSaveable { mutableStateOf("") }
    var submittedReign by rememberSaveable { mutableStateOf<String?>(null) }
    val matches = remember(entries, submittedReign) { timelineReignMatches(entries, submittedReign.orEmpty()) }
    fun submitYear() {
        val value = timelineRequestedYear(year) ?: return
        onYear(if (bce) -kotlin.math.abs(value) else value, null)
    }
    fun submitReign() {
        val value = reign.trim()
        if (value.isEmpty()) return
        val found = timelineReignMatches(entries, value)
        if (found.size == 1) onYear(found.single().startYear, found.single().chapter)
        else submittedReign = value
    }
    TimelinePaperSheet(onClose = { if (legend) legend = false else onClose() }) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = spacing.getValue(6)).padding(bottom = spacing.getValue(6)),
            verticalArrangement = Arrangement.spacedBy(spacing.getValue(4)),
        ) {
            if (legend) {
                TimelineLegend { legend = false }
            } else {
                Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.web_timeline_era), style = ArtVennDesign.type("section-title", editorial = true),
                        color = colors.getValue("text-primary"), modifier = Modifier.weight(1f).semantics { heading() })
                    SheetAction(stringResource(R.string.web_timeline_legend), onClick = { legend = true })
                }
                TimelineScale(entries, counts, position?.year)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3))) {
                    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("lg"))
                    Box(
                        Modifier.height(40.dp).clip(shape).background(colors.getValue(if (bce) "seal-red-muted" else "background-surface"))
                            .clickable(role = Role.Button) { bce = !bce }.semantics { selected = bce }
                            .padding(horizontal = spacing.getValue(4)), contentAlignment = Alignment.Center,
                    ) {
                        Text(stringResource(R.string.web_timeline_bce), style = ArtVennDesign.type("label"),
                            color = colors.getValue("text-primary"), maxLines = 1)
                    }
                    EraInput(R.string.web_timeline_year_input, year, KeyboardType.Number, { if (it.length <= 6) year = it }, ::submitYear)
                    EraInput(R.string.web_timeline_reign_input, reign, KeyboardType.Text, {
                        if (it.length <= 30) reign = it
                        submittedReign = null
                    }, ::submitReign)
                }
                val query = submittedReign
                if (query != null && matches.isEmpty()) {
                    Text(stringResource(R.string.web_timeline_reign_empty, query), color = colors.getValue("seal-red"),
                        style = ArtVennDesign.type("label"))
                }
                for (entry in matches) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 44.dp)
                            .background(colors.getValue("background-surface"), RoundedCornerShape(ArtVennDesign.radii.getValue("lg")))
                            .clickable(role = Role.Button) { onYear(entry.startYear, entry.chapter) }
                            .padding(horizontal = spacing.getValue(4)),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(entry.dateLabel.orEmpty(), style = ArtVennDesign.type("label"), color = colors.getValue("text-primary"))
                        Text(listOfNotNull(timelineYearText(entry.startYear), entry.polity).joinToString(" · "),
                            style = ArtVennDesign.type("metadata"), color = colors.getValue("text-tertiary"))
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (row in timelineChapters.chunked(3)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { chapter ->
                                EraCell(chapter, counts.getOrDefault(chapter.id, 0), position?.chapterId == chapter.id) { onChapter(chapter) }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.EraInput(
    label: Int,
    value: String,
    keyboard: KeyboardType,
    onValue: (String) -> Unit,
    onGo: () -> Unit,
) {
    val colors = ArtVennDesign.colors
    val hint = stringResource(label)
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("lg"))
    BasicTextField(
        value = value,
        onValueChange = onValue,
        modifier = Modifier.weight(1f).height(40.dp).clip(shape).background(colors.getValue("background-surface"))
            .border(1.dp, colors.getValue("border-subtle"), shape).semantics { contentDescription = hint },
        textStyle = ArtVennDesign.type("input").copy(color = colors.getValue("text-primary")),
        cursorBrush = SolidColor(colors.getValue("seal-red")),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onGo() }),
        decorationBox = { inner ->
            Box(Modifier.fillMaxSize().padding(horizontal = ArtVennDesign.spacing.getValue(3)), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(hint, style = ArtVennDesign.type("label"), color = colors.getValue("text-tertiary"),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                inner()
            }
        },
    )
}

@Composable
private fun RowScope.EraCell(chapter: TimelineChapter, total: Int, current: Boolean, onClick: () -> Unit) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("md"))
    Row(
        Modifier.weight(1f).height(40.dp).clip(shape)
            .background(colors.getValue(if (current) "seal-red-muted" else "background-surface"))
            .clickable(enabled = total > 0, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { selected = current }.padding(start = 8.dp, end = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(chapter.shortTitle, style = ArtVennDesign.type("label", editorial = true),
            color = colors.getValue(if (total > 0) "text-primary" else "text-tertiary"),
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(total.toString(), style = ArtVennDesign.type("caption"), color = colors.getValue("text-tertiary"))
    }
}

@Composable
private fun TimelineScale(entries: List<TimelineEntry>, counts: Map<String, Int>, selectedYear: Int?) {
    val colors = ArtVennDesign.colors
    val ink = colors.getValue("text-primary")
    val baseline = colors.getValue("border-default")
    val division = colors.getValue("background-muted")
    val marker = colors.getValue("seal-red")
    val beginning = timelineChapters.first().firstYear
    val now = remember { Year.now().value }
    val buckets = remember(entries, beginning) {
        entries.asSequence().filter { it.onAxis && it.startYear >= beginning }
            .groupingBy { (it.startYear - beginning) / 25 }.eachCount()
    }
    val maximum = remember(buckets) { buckets.values.maxOrNull()?.coerceAtLeast(1) ?: 1 }
    val span = (now - beginning).coerceAtLeast(1)
    Column(Modifier.fillMaxWidth().height(62.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(42.dp)) {
            val base = 34.dp.toPx()
            fun x(year: Int): Float = ((year - beginning).toFloat() / span).coerceIn(0f, 1f) * size.width
            for ((bucket, count) in buckets) {
                val at = x(beginning + bucket * 25)
                val h = ((count.toFloat() / maximum) * 32.dp.toPx()).coerceAtLeast(2.dp.toPx())
                drawRect(ink, Offset(at, base - h), Size((25f / span) * size.width * .78f, h))
            }
            drawLine(baseline, Offset(0f, base), Offset(size.width, base), strokeWidth = 1.dp.toPx())
            for (chapter in timelineChapters) {
                if (counts.getOrDefault(chapter.id, 0) == 0) continue
                val start = x(chapter.firstYear)
                val end = x(chapter.lastYear ?: now)
                drawRect(division, Offset(start, base + 1.dp.toPx()), Size((end - start - 1.dp.toPx()).coerceAtLeast(0f), 6.dp.toPx()))
            }
            if (selectedYear != null) drawLine(marker, Offset(x(selectedYear), 0f), Offset(x(selectedYear), size.height), 1.5.dp.toPx())
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(timelineYearText(beginning), style = ArtVennDesign.type("caption"), color = colors.getValue("text-tertiary"))
            Text(now.toString(), style = ArtVennDesign.type("caption"), color = colors.getValue("text-tertiary"))
        }
    }
}

@Composable
private fun TimelineLegend(onBack: () -> Unit) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val entries = remember {
        listOf(
            Triple(TimelineAxisMark.YEAR, R.string.web_timeline_dot, R.string.web_timeline_dot_detail),
            Triple(TimelineAxisMark.RANGE, R.string.web_timeline_bar, R.string.web_timeline_bar_detail),
            Triple(TimelineAxisMark.MULTI, R.string.web_timeline_fork, R.string.web_timeline_fork_detail),
            Triple(TimelineAxisMark.DISPUTE, R.string.web_timeline_ring, R.string.web_timeline_ring_detail),
        )
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.web_timeline_legend), style = ArtVennDesign.type("section-title", editorial = true),
            color = colors.getValue("text-primary"), modifier = Modifier.weight(1f).semantics { heading() })
        SheetAction(stringResource(R.string.web_timeline_era), onBack)
    }
    Column {
        for ((mark, label, detail) in entries) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = spacing.getValue(3)),
                horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) { TimelineMark(mark) }
                Column(verticalArrangement = Arrangement.spacedBy(spacing.getValue(1))) {
                    Text(stringResource(label), style = ArtVennDesign.type("label"), color = colors.getValue("text-primary"))
                    Text(stringResource(detail), style = ArtVennDesign.type("body-small"), color = colors.getValue("text-secondary"))
                }
            }
            HorizontalDivider(color = colors.getValue("border-subtle"))
        }
    }
    Text(stringResource(R.string.web_timeline_legend_note), style = ArtVennDesign.type("body-small"), color = colors.getValue("text-tertiary"))
}

@Composable
internal fun SheetAction(label: String, onClick: () -> Unit, enabled: Boolean = true) {
    val colors = ArtVennDesign.colors
    Box(
        Modifier.heightIn(min = 40.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = ArtVennDesign.spacing.getValue(3)),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = ArtVennDesign.type("label"), color = colors.getValue(if (enabled) "seal-red" else "text-disabled"))
    }
}
