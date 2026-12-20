package com.artvenn.app.article

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.app.publishing.PublishingCaption
import com.artvenn.app.publishing.PublishingGlyph
import com.artvenn.app.publishing.PublishingGlyphView
import com.artvenn.designsystem.ArtVennDesign

internal class ArticleChoices(private val close: () -> Unit) {
    @Composable
    fun TextHint(label: Int) {
        PublishingCaption(stringResource(label))
    }

    @Composable
    fun Choice(
        label: Int, checked: Boolean = false, allowed: Boolean = true, icon: PublishingGlyph? = null,
        detail: String? = null, swatch: String? = null, background: Boolean = false, action: () -> Unit,
    ) {
        val colors = ArtVennDesign.colors
        val space = ArtVennDesign.spacing
        val ink = colors.getValue(when {
            !allowed -> "text-disabled"
            checked -> "seal-red"
            else -> "text-primary"
        })
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(enabled = allowed, role = Role.Button) { close(); action() }
            .semantics { selected = checked },
            horizontalArrangement = Arrangement.spacedBy(space.getValue(3)), verticalAlignment = Alignment.CenterVertically) {
            icon?.let { PublishingGlyphView(it, Modifier.size(22.dp), ink) }
            if (swatch != null) {
                val tint = colors.articleTint(swatch, background)
                val fill = if (background && tint != Color.Unspecified) tint else colors.getValue("background-page")
                Box(Modifier.size(32.dp).background(fill, RoundedCornerShape(ArtVennDesign.radii.getValue("sm"))),
                    contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.canvas_sample), style = ArtVennDesign.type("card-title"),
                        color = if (!background && tint != Color.Unspecified) tint else colors.getValue("text-primary"))
                }
            }
            Text(stringResource(label), Modifier.weight(1f), style = ArtVennDesign.type("body"), color = ink)
            if (detail != null) PublishingCaption(detail)
            if (checked) PublishingGlyphView(PublishingGlyph.CHECK, Modifier.size(20.dp), ink)
        }
    }
}

@Composable
internal fun ArticleChoiceDialog(menu: ArticleMenu, close: () -> Unit, content: @Composable ArticleChoices.() -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(menu.title), style = ArtVennDesign.type("section-title")) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { ArticleChoices(close).content() } },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}

@Composable
internal fun ArticleNumberDialog(model: ArticleWritingModel, row: ArticleBlock, close: () -> Unit) {
    var value by remember { mutableStateOf(row.prop("start").orEmpty()) }
    val valid = value.isEmpty() || (value.toIntOrNull() ?: 0) in 1..1_000_000
    AlertDialog(
        onDismissRequest = close,
        text = {
            OutlinedTextField(value, { if (it.length <= 7 && it.all(Char::isDigit)) value = it },
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                label = { Text(stringResource(R.string.canvas_start)) },
                supportingText = { Text(stringResource(R.string.canvas_number_hint)) }, isError = !valid)
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                val start = value.toIntOrNull()
                model.edit(model.copy.update(if (start == null) row.withoutProp("start") else row.number("start", start)))
                close()
            }) { Text(stringResource(R.string.dialog_confirm)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}

/** A link can span multiple text styles. A caret inside one edits that entire link. */
private fun ArticleBlock.linkRange(range: TextRange, href: String?): TextRange {
    if (!range.collapsed || href == null) return range
    var end = 0
    var start = 0
    for (part in runs) {
        if (part.href != href && start < end && range.start in start..end) return TextRange(start, end)
        end += part.text.length
        if (part.href != href) start = end
    }
    return if (start < end && range.start in start..end) TextRange(start, end) else range
}

@Composable
internal fun ArticleLinkDialog(
    model: ArticleWritingModel, row: ArticleBlock, selection: ArticleSelection, close: () -> Unit,
) {
    val pen = remember { selection.pen(row) }
    val range = remember { row.linkRange(selection.selectionIn(row), pen.href) }
    var url by remember { mutableStateOf(pen.href.orEmpty()) }
    var label by remember { mutableStateOf("") }
    val valid = safeArticleLink(url.trim())
    fun save(href: String?) {
        val page = model.copy
        if (page.row(row.id) != row) {
            model.message = R.string.canvas_selection_changed
            close()
            return
        }
        val text = label.trim()
        val next = if (range.collapsed) {
            if (row.text.getOrNull(range.start)?.isLowSurrogate() == true) return
            row.withRuns(row.runs.portion(0, range.start) + pen.copy(text = text, href = href) +
                row.runs.portion(range.end, row.text.length))
        } else row.format(range.min, range.max) { it.copy(href = href) }
        model.edit(page.update(next))
        if (model.copy.row(row.id) == next) {
            selection.goTo(model, next, if (range.collapsed) range.start + text.length else range.max)
            close()
        }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(if (pen.href == null) R.string.canvas_new_link else R.string.canvas_edit_link)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2))) {
                if (range.collapsed) {
                    OutlinedTextField(label, { if (it.codePointCount(0, it.length) <= 200) label = it },
                        label = { Text(stringResource(R.string.article_link_text)) })
                } else {
                    Text(row.text.substring(range.min, range.max), maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                OutlinedTextField(url, { if (it.length <= 2048) url = it }, singleLine = true,
                    label = { Text(stringResource(R.string.canvas_url)) }, isError = url.isNotBlank() && !valid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                if (url.isNotBlank() && !valid) PublishingCaption(stringResource(R.string.canvas_invalid_url))
                if (pen.href != null && !range.collapsed) {
                    TextButton(onClick = { save(null) }) { Text(stringResource(R.string.canvas_unlink)) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { save(url.trim()) }, enabled = valid && (!range.collapsed || label.isNotBlank())) {
                Text(stringResource(R.string.dialog_confirm))
            }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}
