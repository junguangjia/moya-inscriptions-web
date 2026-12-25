package com.artvenn.app.article

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.app.publishing.PublishingCaption
import com.artvenn.app.publishing.PublishingConfirmation
import com.artvenn.app.publishing.PublishingGlyph
import com.artvenn.app.publishing.PublishingTool
import com.artvenn.designsystem.ArtVennDesign

internal enum class ArticleMenu(val title: Int) {
    STYLE(R.string.canvas_style), ALIGN(R.string.article_align), SPACING(R.string.article_spacing),
    COLOR(R.string.canvas_text_color), BACKGROUND(R.string.canvas_background),
    INSERT(R.string.canvas_insert), BLOCK(R.string.canvas_actions), NUMBER(R.string.canvas_start),
    COVER(R.string.canvas_settings), DELETE(R.string.article_delete_block), LINK(R.string.article_link),
}

// Keep the editor's four specialized marks identical to their Web toolbar counterparts.
@Composable
private fun RowScope.ArticleTool(
    label: Int, pathData: String, enabled: Boolean, checked: Boolean = false, action: () -> Unit,
) {
    val labelText = stringResource(label)
    val colors = ArtVennDesign.colors
    val ink = colors.getValue(if (checked) "seal-red" else "text-primary")
    val tint = if (enabled) ink else ink.copy(alpha = .35f)
    val fill = if (checked) colors.getValue("seal-red-muted") else Color.Transparent
    val path = remember(pathData) { PathParser().parsePathString(pathData).toPath() }
    Box(Modifier.weight(1f).size(48.dp).clip(CircleShape)
        .clickable(enabled = enabled, role = Role.Button, onClick = action)
        .semantics { contentDescription = labelText; selected = checked }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(38.dp).background(fill, CircleShape), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(23.dp)) {
                scale(size.minDimension / 24f, pivot = Offset.Zero) {
                    drawPath(path, tint, style = Stroke(1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
        }
    }
}

internal fun ArticleSelection.selectionIn(row: ArticleBlock): TextRange =
    if (range.max <= row.text.length) range else TextRange(row.text.length)

internal fun ArticleSelection.pen(row: ArticleBlock): Ink {
    typing?.let { return it }
    val range = selectionIn(row)
    val offset = if (range.collapsed && range.min > 0) range.min - 1 else range.min
    var end = 0
    return row.runs.firstOrNull { end += it.text.length; end > offset } ?: Ink("")
}

/** Change an entire selection in one edit. Rebuild only touched paths and preserve all attachment maps. */
internal fun ArticleSelection.formatRows(
    model: ArticleWritingModel, row: ArticleBlock, change: (ArticleBlock) -> ArticleBlock,
) {
    val page = model.copy
    if (paragraphs.isEmpty()) {
        page.row(row.id)?.let { model.edit(page.update(change(it))) }
        return
    }
    fun visit(current: ArticleBlock): ArticleBlock {
        val changed = if (current.id in paragraphs && current.textual) change(current) else current
        if (current.children.isEmpty()) return changed
        val children = current.children.map(::visit)
        return if (children == current.children) changed else changed.withChildren(children)
    }
    model.edit(page.rearrange(page.blocks.map(::visit)))
}

internal fun ArticleSelection.applyInk(model: ArticleWritingModel, row: ArticleBlock, change: (Ink) -> Ink) {
    if (paragraphs.isNotEmpty()) {
        formatRows(model, row) { it.format(0, it.text.length, change) }
        return
    }
    val range = selectionIn(row)
    if (range.collapsed) typing = change(pen(row))
    else model.edit(model.copy.update(row.format(range.min, range.max, change)))
}

internal fun ArticleSelection.toggle(model: ArticleWritingModel, row: ArticleBlock, mark: String) {
    val enable = if (paragraphs.isEmpty()) !pen(row).has(mark) else model.copy.flat.any { block ->
        block.id in paragraphs && block.runs.any { !it.has(mark) }
    }
    applyInk(model, row) { it.toggle(mark, enable) }
}

internal fun ArticleSelection.history(model: ArticleWritingModel, undo: Boolean) {
    if (undo) model.undo() else model.redo()
    val row = model.copy.row(model.selected) ?: model.copy.flat.first()
    goTo(model, row, if (row.textual && !titleFocused) range.end.coerceAtMost(row.text.length) else null)
}

@Composable
internal fun ArticleToolbar(
    model: ArticleWritingModel, row: ArticleBlock, selection: ArticleSelection,
    enabled: Boolean, open: (ArticleInsert) -> Unit,
) {
    val page = model.copy
    val focus = LocalFocusManager.current
    val body = enabled && !selection.titleFocused
    val selecting = selection.paragraphs.isNotEmpty()
    val targets = if (selecting) page.flat.filter { it.id in selection.paragraphs } else listOf(row)
    fun marked(name: String): Boolean = if (!selecting) selection.pen(row).has(name) else
        targets.filter { it.text.isNotEmpty() }.let { nonblank ->
            nonblank.isNotEmpty() && nonblank.all { part -> part.runs.all { it.has(name) } }
        }
    val pen = selection.pen(row)
    var menu by remember(row.id, enabled) { mutableStateOf<ArticleMenu?>(null) }
    fun add(divider: Boolean) {
        focus.clearFocus()
        val block = ArticleBlock.blank(if (divider) "divider" else "paragraph")
        val next = page.insertAfter(row.id, block)
        if (next.row(block.id) == null) model.message = R.string.article_limit
        else {
            model.edit(next)
            if (model.copy.document == next.document) selection.goTo(model, block, if (divider) null else 0)
        }
    }
    fun move(next: ArticleCopy) {
        model.edit(next)
        selection.reveal = row.id
    }
    @Composable fun RowScope.tool(
        glyph: PublishingGlyph, label: Int, checked: Boolean = false, allowed: Boolean = body, action: () -> Unit,
    ) = PublishingTool(glyph, stringResource(label), action, Modifier.weight(1f), allowed, selected = checked)

    if (row.textual) {
        Row(Modifier.fillMaxWidth()) {
            tool(PublishingGlyph.HEADING, R.string.canvas_style, row.kind != "paragraph") { menu = ArticleMenu.STYLE }
            tool(PublishingGlyph.BOLD, R.string.article_bold, marked("bold")) { selection.toggle(model, row, "bold") }
            tool(PublishingGlyph.ITALIC, R.string.article_italic, marked("italic")) { selection.toggle(model, row, "italic") }
            tool(PublishingGlyph.UNDERLINE, R.string.article_underline, marked("underline")) {
                selection.toggle(model, row, "underline")
            }
            ArticleTool(R.string.canvas_text_color, "M7 16L12 4L17 16M9 12H15M4 21H20",
                body, pen.color("textColor") != "default") { menu = ArticleMenu.COLOR }
            tool(PublishingGlyph.LINK, R.string.article_link, pen.href != null, body && !selecting) { menu = ArticleMenu.LINK }
            ArticleTool(R.string.canvas_background, "M5 16L14 4L19 8L10 20H5ZM12 7L17 11M3 22H21",
                body, pen.color("backgroundColor") != "default") { menu = ArticleMenu.BACKGROUND }
        }
    } else {
        Row(Modifier.fillMaxWidth()) {
            row.ref?.let { ref ->
                tool(PublishingGlyph.COVER, R.string.article_cover, page.cover == ref) {
                    model.edit(page.copy(cover = ref.takeUnless { it == page.cover }))
                }
                tool(PublishingGlyph.CROP, R.string.publishing_crop_preview, selection.cropping) {
                    focus.clearFocus()
                    selection.cropping = !selection.cropping
                }
                tool(PublishingGlyph.RETRY, R.string.canvas_crop_reset, allowed = body && row.crop != null) {
                    model.edit(page.update(row.withoutCrop()))
                }
            }
            tool(PublishingGlyph.UP, R.string.article_up, allowed = body && page.canMove(row.id, -1)) {
                move(page.move(row.id, -1))
            }
            tool(PublishingGlyph.DOWN, R.string.article_down, allowed = body && page.canMove(row.id, 1)) {
                move(page.move(row.id, 1))
            }
            tool(PublishingGlyph.PLUS, R.string.article_more_paragraph) { add(false) }
            tool(PublishingGlyph.TRASH, R.string.canvas_remove) { menu = ArticleMenu.DELETE }
        }
    }
    if (selecting) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            PublishingTool(PublishingGlyph.STACK, stringResource(R.string.canvas_all), {
                selection.paragraphs = page.flat.filter { it.textual }.mapTo(mutableSetOf()) { it.id }
            }, enabled = enabled)
            PublishingCaption(stringResource(R.string.canvas_selection_count, selection.paragraphs.size), Modifier.weight(1f))
            PublishingTool(PublishingGlyph.ALIGN, stringResource(R.string.article_align),
                { menu = ArticleMenu.ALIGN }, enabled = enabled)
            PublishingTool(PublishingGlyph.SPACING, stringResource(R.string.article_spacing),
                { menu = ArticleMenu.SPACING }, enabled = enabled)
            PublishingTool(PublishingGlyph.CHECK, stringResource(R.string.canvas_done),
                { selection.paragraphs = emptySet() }, primary = true)
        }
    } else Row(Modifier.fillMaxWidth()) {
        tool(PublishingGlyph.UNDO, R.string.canvas_undo, allowed = enabled && model.canUndo) {
            selection.history(model, undo = true)
        }
        PublishingTool(PublishingGlyph.UNDO, stringResource(R.string.canvas_redo), { selection.history(model, undo = false) },
            Modifier.weight(1f).scale(-1f, 1f), enabled && model.canRedo)
        tool(PublishingGlyph.PHOTO, R.string.article_insert) { open(ArticleInsert.IMAGE) }
        tool(PublishingGlyph.PLUS, R.string.canvas_insert) { menu = ArticleMenu.INSERT }
        if (row.textual) {
            ArticleTool(R.string.canvas_actions, "M5 12H5.5M12 12H12.5M19 12H19.5", body) { menu = ArticleMenu.BLOCK }
            tool(PublishingGlyph.ALIGN, R.string.article_align, row.prop("textAlignment") !in listOf(null, "left")) {
                menu = ArticleMenu.ALIGN
            }
            tool(PublishingGlyph.SPACING, R.string.article_spacing, row.prop("lineSpacing") !in listOf(null, "normal")) {
                menu = ArticleMenu.SPACING
            }
        }
        ArticleTool(R.string.canvas_settings, "M4 6H20M4 12H20M4 18H20M9 3V9M15 9V15M9 15V21",
            enabled) { menu = ArticleMenu.COVER }
    }
    val current = menu ?: return
    val close = { menu = null }
    when (current) {
        ArticleMenu.DELETE -> PublishingConfirmation(R.string.article_delete_block, close) {
            close()
            focus.clearFocus()
            val position = page.flat.indexOf(row)
            model.edit(page.remove(row))
            val remaining = model.copy.flat
            selection.goTo(model, remaining[position.coerceIn(remaining.indices)])
        }
        ArticleMenu.LINK -> ArticleLinkDialog(model, row, selection, close)
        ArticleMenu.NUMBER -> ArticleNumberDialog(model, row, close)
        ArticleMenu.COVER -> ArticleCoverDialog(model, close)
        else -> ArticleChoiceDialog(current, close) {
            fun update(change: (ArticleBlock) -> ArticleBlock) = selection.formatRows(model, row, change)
            when (current) {
                ArticleMenu.STYLE -> {
                    if (targets.any { !it.canStyle("paragraph") }) TextHint(R.string.canvas_nested)
                    @Composable fun style(label: Int, type: String, level: Int? = null) {
                        val selected = targets.all { it.kind == type && (level == null || it.prop("level") == level.toString()) }
                        Choice(label, selected, targets.all { it.canStyle(type) }) {
                            update {
                                val next = it.style(type)
                                if (level == null) next else next.number("level", level)
                            }
                        }
                    }
                    style(R.string.canvas_paragraph, "paragraph")
                    style(R.string.canvas_section, "heading", 2)
                    style(R.string.canvas_subsection, "heading", 3)
                    style(R.string.canvas_bullets, "bulletListItem")
                    style(R.string.canvas_numbers, "numberedListItem")
                    style(R.string.article_quote, "quote")
                }
                ArticleMenu.ALIGN -> {
                    val active = targets.map { it.prop("textAlignment") ?: "left" }.distinct().singleOrNull()
                    for ((key, label) in listOf("left" to R.string.canvas_left, "center" to R.string.canvas_center,
                        "right" to R.string.canvas_right, "justify" to R.string.canvas_justify)) {
                        Choice(label, key == active) { update { it.withProp("textAlignment", key) } }
                    }
                }
                ArticleMenu.SPACING -> {
                    val active = targets.map { it.prop("lineSpacing") ?: "normal" }.distinct().singleOrNull()
                    for ((key, label) in listOf("compact" to R.string.canvas_compact, "normal" to R.string.canvas_normal,
                        "relaxed" to R.string.canvas_relaxed)) {
                        Choice(label, key == active, detail = ArtVennDesign.articleLineHeight.getValue(key).toString()) {
                            update { it.withProp("lineSpacing", key) }
                        }
                    }
                }
                ArticleMenu.COLOR, ArticleMenu.BACKGROUND -> {
                    val back = current == ArticleMenu.BACKGROUND
                    val target = if (back) "backgroundColor" else "textColor"
                    val default = if (back) R.string.canvas_none else R.string.canvas_default
                    for ((key, label) in listOf("default" to default, "gray" to R.string.canvas_gray,
                        "red" to R.string.canvas_red, "brown" to R.string.canvas_brown)) {
                        Choice(label, pen.color(target) == key, swatch = key, background = back) {
                            selection.applyInk(model, row) { it.color(target, key) }
                        }
                    }
                }
                ArticleMenu.BLOCK -> {
                    if (page.flat.count { it.textual } > 1) Choice(R.string.canvas_multiple, icon = PublishingGlyph.STACK) {
                        focus.clearFocus()
                        selection.beginSelection(row)
                    }
                    Choice(R.string.article_up, allowed = page.canMove(row.id, -1)) { move(page.move(row.id, -1)) }
                    Choice(R.string.article_down, allowed = page.canMove(row.id, 1)) { move(page.move(row.id, 1)) }
                    if (row.isList) {
                        Choice(R.string.canvas_indent, allowed = page.canIndent(row.id)) { move(page.indent(row.id)) }
                        Choice(R.string.canvas_outdent, allowed = page.canOutdent(row.id)) { move(page.outdent(row.id)) }
                    }
                    if (row.kind == "numberedListItem") Choice(R.string.canvas_start) { menu = ArticleMenu.NUMBER }
                    Choice(R.string.canvas_remove) { menu = ArticleMenu.DELETE }
                }
                ArticleMenu.INSERT -> {
                    Choice(R.string.article_insert, icon = PublishingGlyph.PHOTO) { open(ArticleInsert.IMAGE) }
                    Choice(R.string.canvas_gallery, icon = PublishingGlyph.STACK) { open(ArticleInsert.GALLERY) }
                    Choice(R.string.canvas_catalog, icon = PublishingGlyph.BOOK) { open(ArticleInsert.CATALOG) }
                    Choice(R.string.canvas_catalog_image, icon = PublishingGlyph.PHOTO) { open(ArticleInsert.CATALOG_IMAGE) }
                    Choice(R.string.article_line, icon = PublishingGlyph.DIVIDER) { add(true) }
                    Choice(R.string.article_more_paragraph, icon = PublishingGlyph.PLUS) { add(false) }
                }
            }
        }
    }
}
