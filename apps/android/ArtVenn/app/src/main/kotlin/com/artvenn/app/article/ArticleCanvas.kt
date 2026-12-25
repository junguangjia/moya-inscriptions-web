package com.artvenn.app.article

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.app.publishing.PublishingRule
import com.artvenn.designsystem.ArtVennDesign

/** Only the active paragraph owns a cursor. Neither selections nor IME composition enter a draft. */
internal class ArticleSelection {
    var range by mutableStateOf(TextRange.Zero)
    var typing by mutableStateOf<Ink?>(null)
    var cropping by mutableStateOf(false)
    var focus by mutableStateOf<Pair<String, Int>?>(null)
    var reveal by mutableStateOf<String?>(null)
    var titleFocused by mutableStateOf(false)
    var paragraphs by mutableStateOf<Set<String>>(emptySet())

    fun beginSelection(row: ArticleBlock) {
        typing = null
        focus = null
        range = TextRange.Zero
        paragraphs = setOf(row.id)
    }

    fun toggleParagraph(model: ArticleWritingModel, row: ArticleBlock) {
        paragraphs = if (row.id in paragraphs) paragraphs - row.id else paragraphs + row.id
        if (paragraphs.isNotEmpty() && model.selected !in paragraphs) model.selected = paragraphs.first()
    }

    fun select(model: ArticleWritingModel, row: ArticleBlock, cursor: TextRange = TextRange.Zero) {
        if (model.selected != row.id || range != cursor) typing = null
        if (model.selected != row.id) {
            cropping = false
            focus = null
        }
        model.selected = row.id
        range = cursor
    }

    fun goTo(model: ArticleWritingModel, row: ArticleBlock, cursor: Int? = null) {
        select(model, row, TextRange(cursor ?: 0))
        reveal = row.id
        focus = cursor?.let { row.id to it }
        typing = null
        cropping = false
    }
}

// A child starts its own sequence, and never advances or resets its parent's counter.
private fun listNumbers(rows: List<ArticleBlock>): List<Int> {
    val counters = IntArray(3)
    return rows.map { row ->
        val depth = row.depth
        for (child in depth + 1..counters.lastIndex) counters[child] = 0
        counters[depth] = if (row.kind == "numberedListItem") {
            row.prop("start")?.toIntOrNull() ?: counters[depth] + 1
        } else 0
        counters[depth]
    }
}

@Composable
internal fun ArticleCanvas(
    model: ArticleWritingModel, preview: Boolean, editable: Boolean, insert: (ArticleInsert) -> Unit,
) {
    val page = model.copy
    val rows = remember(page.document) { page.flat }
    val numbers = remember(rows) { listNumbers(rows) }
    val active = rows.firstOrNull { it.id == model.selected } ?: rows.first()
    val selection = remember(model) { ArticleSelection() }
    val editingList = rememberLazyListState()
    val previewList = rememberLazyListState()
    val list = if (preview) previewList else editingList
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val focus = LocalFocusManager.current
    val red = colors.getValue("seal-red")
    val tools = editable && !preview
    val selecting = tools && selection.paragraphs.isNotEmpty()
    val writable = tools && !selecting
    BackHandler(enabled = selecting) { selection.paragraphs = emptySet() }
    val open: (ArticleInsert) -> Unit = {
        if (writable) {
            focus.clearFocus()
            model.selected = active.id
            insert(it)
        }
    }

    LaunchedEffect(tools) {
        if (!tools) selection.paragraphs = emptySet()
    }
    LaunchedEffect(preview) {
        if (preview) {
            selection.cropping = false
            selection.focus = null
            previewList.scrollToItem(0)
        }
    }
    LaunchedEffect(Unit) {
        // The media picker leaves composition. Return to the block it inserted or extended.
        if (!preview && !active.textual) selection.reveal = active.id
    }
    LaunchedEffect(selection.reveal) {
        val id = selection.reveal ?: return@LaunchedEffect
        val index = rows.indexOfFirst { it.id == id }
        if (index >= 0 && list.layoutInfo.visibleItemsInfo.none { it.key == id }) list.scrollToItem(index + 1)
        selection.reveal = null
    }
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = list, verticalArrangement = Arrangement.spacedBy(space.getValue(2)),
            ) {
                item(key = "article/title") {
                    val titleStyle = ArtVennDesign.type("page-title").copy(color = colors.getValue("text-primary"))
                    Column(Modifier.padding(horizontal = space.getValue(5)).padding(top = space.getValue(4))) {
                        val label = stringResource(R.string.article_title)
                        if (preview) {
                            Text(page.title.ifBlank { stringResource(R.string.article_untitled) },
                                Modifier.semantics { heading() }, style = titleStyle)
                        } else {
                            BasicTextField(
                                page.title, { if (writable) model.edit(model.copy.copy(title = it)) },
                                Modifier.fillMaxWidth().testTag("article-title").semantics { contentDescription = label }
                                    .onFocusChanged { selection.titleFocused = it.isFocused },
                                singleLine = true, enabled = writable, textStyle = titleStyle, cursorBrush = SolidColor(red),
                                decorationBox = { inner ->
                                    Box(Modifier.fillMaxWidth().heightIn(min = 54.dp), contentAlignment = Alignment.CenterStart) {
                                        if (page.title.isEmpty()) Text(label, style = titleStyle, color = colors.getValue("text-tertiary"))
                                        inner()
                                    }
                                },
                            )
                            PublishingRule()
                        }
                    }
                }
                itemsIndexed(rows, key = { _, row -> row.id }) { index, row ->
                    val chosen = active.id == row.id && writable && !selection.titleFocused
                    val select: () -> Unit = {
                        focus.clearFocus()
                        selection.select(model, row)
                    }
                    val touch = if (writable) Modifier.clickable(onClick = select) else Modifier
                    val marked = row.id in selection.paragraphs
                    val tint = if (selecting && marked) Modifier.background(colors.getValue("seal-red-muted")) else Modifier
                    Box(Modifier.fillMaxWidth().then(tint).padding(
                        start = if (tools && rows.size > 1) 36.dp else space.getValue(5), end = space.getValue(5),
                    )) {
                        when {
                            row.textual -> ArticleParagraph(model, row, index, rows.size, numbers[index], selection, preview, writable)
                            row.kind == "divider" -> Box(
                                Modifier.fillMaxWidth().height(48.dp).then(touch), contentAlignment = Alignment.Center,
                            ) {
                                Box(Modifier.fillMaxWidth(.65f).height(if (chosen) 2.dp else 1.dp)
                                    .background(if (chosen) red else colors.getValue("border-subtle")))
                            }
                            row.kind == "imageGallery" -> ArticleGallery(model, row, chosen, writable, select, open)
                            row.kind == "catalogReference" -> row.catalogId?.let { id ->
                                val surface = if (chosen) "seal-red-muted" else "background-muted"
                                ArticleCatalogEntry(model, id, Modifier.fillMaxWidth().then(touch)
                                    .background(colors.getValue(surface)).padding(space.getValue(3)))
                            }
                            row.kind == "managedImage" -> ArticleFigure(model, row, chosen, selection, touch)
                        }
                        if (selecting && row.textual) {
                            val name = stringResource(R.string.canvas_select_item, index + 1)
                            Box(Modifier.matchParentSize().testTag("article-select-$index")
                                .clickable { selection.toggleParagraph(model, row) }
                                .semantics { contentDescription = name; selected = marked })
                        }
                    }
                }
                item { Box(Modifier.height(68.dp)) }
            }
            if (writable && !selection.titleFocused && !selection.cropping) {
                ArticleBlockGrip(model, active, selection, list) {
                    focus.clearFocus()
                    selection.beginSelection(active)
                }
            }
        }
        if (!preview && model.writable) {
            PublishingRule()
            ArticleToolbar(model, active, selection, tools, open)
        }
    }
}
