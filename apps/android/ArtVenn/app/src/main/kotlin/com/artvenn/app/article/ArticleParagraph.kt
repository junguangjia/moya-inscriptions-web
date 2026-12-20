package com.artvenn.app.article

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign

internal fun Map<String, Color>.articleTint(value: String, background: Boolean): Color = when (value) {
    "gray" -> getValue(if (background) "background-muted" else "text-secondary")
    "red" -> getValue(if (background) "seal-red-muted" else "seal-red")
    "brown" -> getValue(if (background) "border-default" else "ink-gray")
    else -> Color.Unspecified
}

private fun ArticleBlock.render(colors: Map<String, Color>, preview: Boolean) = buildAnnotatedString {
    for (run in runs) {
        val link = run.href?.takeIf(::safeArticleLink)
        val tint = colors.articleTint(run.color("textColor"), false)
        withStyle(SpanStyle(
            color = if (link != null && tint == Color.Unspecified) colors.getValue("seal-red") else tint,
            background = colors.articleTint(run.color("backgroundColor"), true),
            fontWeight = if (run.has("bold")) FontWeight.Bold else null,
            fontStyle = if (run.has("italic")) FontStyle.Italic else null,
            textDecoration = if (run.has("underline") || link != null) TextDecoration.Underline else null,
        )) {
            if (preview && link != null) {
                withLink(LinkAnnotation.Url(link, TextLinkStyles(style = SpanStyle(textDecoration = TextDecoration.Underline)))) {
                    append(run.text)
                }
            } else append(run.text)
        }
    }
}

@Composable
internal fun ArticleParagraph(
    model: ArticleWritingModel, row: ArticleBlock, index: Int, count: Int, number: Int,
    selection: ArticleSelection, preview: Boolean, editable: Boolean,
) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val heading = row.kind == "heading"
    val style = ArtVennDesign.type(when {
        heading && row.prop("level") == "3" -> "card-title"
        heading -> "section-title"
        else -> "body"
    }, editorial = heading || row.kind == "quote")
    val body = style.copy(
        color = colors.getValue("text-primary"),
        textAlign = when (row.prop("textAlignment")) {
            "center" -> TextAlign.Center
            "right" -> TextAlign.End
            "justify" -> TextAlign.Justify
            else -> TextAlign.Start
        },
        lineHeight = ArtVennDesign.articleLineHeight.getValue(row.prop("lineSpacing") ?: "normal").em,
    )
    val styled = remember(row, colors, preview) { row.render(colors, preview) }
    val border = colors.getValue("border-strong")
    val decoration = when {
        heading -> Modifier.semantics { heading() }
        row.kind == "quote" -> Modifier.drawBehind {
            val x = 1.dp.toPx()
            drawLine(border, Offset(x, 0f), Offset(x, size.height), x * 2)
        }.padding(start = space.getValue(4))
        else -> Modifier
    }
    Row(Modifier.fillMaxWidth().padding(vertical = space.getValue(1))
        .padding(start = space.getValue(5) * row.depth).then(decoration)) {
        if (row.isList) Text(if (number > 0) "$number.  " else "•  ", style = body.copy(textAlign = TextAlign.Start))
        if (preview) {
            Text(styled, Modifier.weight(1f), style = body)
            return@Row
        }
        val requester = remember { FocusRequester() }
        var state by remember {
            val cursor = if (model.selected == row.id) selection.range else TextRange.Zero
            mutableStateOf(TextFieldValue(row.text, cursor))
        }
        val value = if (state.text == row.text) state else TextFieldValue(row.text, TextRange(state.selection.end.coerceAtMost(row.text.length)))
        val label = stringResource(R.string.article_paragraph)
        val target = selection.focus
        LaunchedEffect(target, editable) {
            if (target?.first == row.id && editable) {
                state = TextFieldValue(row.text, TextRange(target.second.coerceIn(0, row.text.length)))
                requester.requestFocus()
                selection.select(model, row, state.selection)
                selection.focus = null
            }
        }
        BasicTextField(
            value = value, enabled = editable, textStyle = body, cursorBrush = SolidColor(colors.getValue("seal-red")),
            visualTransformation = VisualTransformation { input ->
                TransformedText(if (input.text == styled.text) styled else input, OffsetMapping.Identity)
            },
            onValueChange = change@{ next ->
                if (!editable) return@change
                val page = model.copy
                val current = page.flat.firstOrNull { it.id == row.id } ?: return@change
                val cursor = next.selection.end
                val at = cursor - 1
                if (next.text == current.text) {
                    state = next
                    selection.select(model, current, next.selection)
                } else if (cursor > 0 && next.text.getOrNull(at) == '\n' && next.text.length == current.text.length + 1 &&
                    next.text.removeRange(at, cursor) == current.text && next.composition == null) {
                    when {
                        current.text.isEmpty() && current.depth > 0 -> model.edit(page.outdent(current.id))
                        current.text.isEmpty() && current.kind != "paragraph" && page.canStyle(current.id, "paragraph") ->
                            model.edit(page.update(current.style("paragraph")))
                        else -> {
                            val split = page.split(current, at)
                            val old = page.flat.mapTo(mutableSetOf()) { it.id }
                            val following = split.flat.firstOrNull { it.id !in old }
                            if (following == null) model.message = R.string.article_limit
                            else {
                                model.edit(split)
                                if (model.copy.document == split.document) selection.goTo(model, following, 0)
                            }
                        }
                    }
                } else if (next.text.length <= 80000) {
                    if (model.selected != row.id) selection.select(model, current)
                    val change = page.update(current.replace(next.text, cursor, selection.typing))
                    model.edit(change)
                    if (model.copy.document == change.document) {
                        state = next
                        selection.range = next.selection
                    }
                } else model.message = R.string.article_limit
            },
            modifier = Modifier.weight(1f).testTag("article-block-$index").semantics { contentDescription = label }
                .focusRequester(requester).onFocusChanged {
                    if (it.isFocused) selection.select(model, row, value.selection)
                }.onPreviewKeyEvent {
                    if (!editable || it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val page = model.copy
                    when {
                        row.isList && it.key == Key.Tab -> {
                            model.edit(if (it.isShiftPressed) page.outdent(row.id) else page.indent(row.id))
                            true
                        }
                        it.isAltPressed && (it.key == Key.DirectionUp || it.key == Key.DirectionDown) -> {
                            model.edit(page.move(row.id, if (it.key == Key.DirectionUp) -1 else 1))
                            selection.reveal = row.id
                            true
                        }
                        it.key == Key.Backspace && value.selection == TextRange.Zero -> {
                            val previous = page.flat.getOrNull(index - 1) ?: return@onPreviewKeyEvent false
                            val merged = page.mergePrevious(row)
                            if (merged.document == page.document) return@onPreviewKeyEvent false
                            model.edit(merged)
                            if (model.copy.document == merged.document) selection.goTo(model, previous, previous.text.length)
                            true
                        }
                        else -> false
                    }
                },
            decorationBox = { inner ->
                Box(Modifier.fillMaxWidth().heightIn(min = if (index == count - 1) 130.dp else 36.dp)) {
                    if (value.text.isEmpty() && count == 1) Text(stringResource(R.string.article_body),
                        style = body, color = colors.getValue("text-tertiary"))
                    inner()
                }
            },
        )
    }
}
