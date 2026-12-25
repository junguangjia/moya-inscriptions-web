package com.artvenn.app.article

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.app.publishing.PublishingCaption
import com.artvenn.app.publishing.PublishingConfirmation
import com.artvenn.app.publishing.PublishingGlyph
import com.artvenn.app.publishing.PublishingTool
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.PublishingCrop
import kotlinx.coroutines.launch

@Composable
internal fun ArticleReference(
    model: ArticleWritingModel, ref: String, modifier: Modifier, alt: String? = null,
    crop: PublishingCrop? = null, onCrop: ((PublishingCrop) -> Unit)? = null, cover: Boolean = false,
) {
    val page = model.copy
    val item = page.image(ref)
    val catalog = page.catalog(ref)
    val media = page.media(ref)
    val label = alt?.takeIf { it.isNotBlank() }
    when {
        item != null -> ArticlePhoto(model.source.actor, item, modifier, crop = crop, onCrop = onCrop, alt = label, cover = cover)
        catalog != null && media != null -> ArticleCatalogPhoto(model, catalog, media, modifier, crop, onCrop, label, cover)
        else -> PublishingCaption(stringResource(R.string.article_image_failed), modifier)
    }
}

@Composable
internal fun ArticleFigure(
    model: ArticleWritingModel, row: ArticleBlock, chosen: Boolean, selection: ArticleSelection, touch: Modifier,
) {
    val ref = row.ref ?: return
    val width = row.prop("displayWidth")?.toFloatOrNull()?.coerceIn(.15f, 1f) ?: 1f
    val crop = chosen && selection.cropping
    val colors = ArtVennDesign.colors
    val red = colors.getValue("seal-red")
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("sm"))
    fun update(change: (ArticleBlock) -> ArticleBlock) {
        val page = model.copy
        val current = page.row(row.id) ?: return
        if (chosen && current.ref == ref) model.edit(page.update(change(current)))
    }
    Column(Modifier.fillMaxWidth()) {
        val frame = Modifier.fillMaxWidth(if (crop) 1f else width).height(if (crop) 300.dp else 240.dp * width)
            .then(if (chosen) Modifier.border(1.dp, red, shape) else Modifier)
            .clip(shape).then(if (crop) Modifier else touch)
        ArticleReference(model, ref, frame, alt = row.prop("alt"), crop = row.crop,
            onCrop = if (crop) ({ next -> update { it.withCrop(next) } }) else null)
        if (!chosen) {
            row.prop("caption")?.takeIf(String::isNotBlank)?.let { PublishingCaption(it, Modifier.fillMaxWidth(width)) }
            return@Column
        }
        if (!crop) {
            val widthLabel = stringResource(R.string.article_width)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Slider(width, { share -> update { it.number("displayWidth", share.toDouble()) } },
                    Modifier.weight(1f).semantics { contentDescription = widthLabel }, valueRange = .15f..1f)
                PublishingCaption(stringResource(R.string.canvas_percentage, (100 * width).toInt()))
            }
        }
        for ((key, resource) in listOf("caption" to R.string.article_image_caption, "alt" to R.string.article_image_alt)) {
            val value = row.prop(key).orEmpty()
            val label = stringResource(resource)
            BasicTextField(value, { text ->
                if (text.codePointCount(0, text.length) <= 200) update { it.withProp(key, text) }
                else model.message = R.string.article_limit
            }, modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
                textStyle = ArtVennDesign.type("body-small").copy(color = colors.getValue("text-primary")),
                cursorBrush = SolidColor(red), decorationBox = { inner ->
                    Box(Modifier.fillMaxWidth().heightIn(min = 44.dp), contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) PublishingCaption(label)
                        inner()
                    }
                })
        }
    }
}

/** Page keys follow the reference through moves. Compose only the visible photo and its neighbours. */
@Composable
internal fun ArticleGallery(
    model: ArticleWritingModel, row: ArticleBlock, chosen: Boolean, editable: Boolean,
    select: () -> Unit, insert: (ArticleInsert) -> Unit,
) {
    val page = model.copy
    val refs = page.members(row)
    if (refs.isEmpty()) {
        PublishingCaption(stringResource(R.string.article_image_failed))
        return
    }
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("sm"))
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState { refs.size }
    val index = pager.currentPage.coerceIn(refs.indices)
    val ref = refs[index]
    val idle = !pager.isScrollInProgress
    var removing by remember(ref, chosen) { mutableStateOf(false) }
    fun move(delta: Int) {
        val next = page.moveMember(row, ref, delta)
        if (next.document == page.document) model.message = R.string.article_limit
        else {
            model.edit(next)
            if (model.copy.document == next.document) pager.requestScrollToPage(index + delta)
        }
    }
    Column(Modifier.fillMaxWidth().testTag("article-gallery"), horizontalAlignment = Alignment.CenterHorizontally) {
        HorizontalPager(state = pager, key = { refs[it] }, modifier = Modifier.fillMaxWidth()
            .then(if (chosen) Modifier.border(1.dp, colors.getValue("seal-red"), shape) else Modifier).clip(shape)) { slot ->
            val label = stringResource(R.string.canvas_photo_number, slot + 1)
            val touch = if (editable) Modifier.clickable(onClick = select) else Modifier
            ArticleReference(model, refs[slot], Modifier.fillMaxWidth().height(224.dp).then(touch), alt = label)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            if (refs.size > 1) PublishingTool(PublishingGlyph.LEFT, stringResource(R.string.canvas_previous), {
                if (editable) select()
                scope.launch { pager.scrollToPage(index - 1) }
            }, enabled = idle && index > 0)
            val label = stringResource(R.string.canvas_gallery_position, index + 1, refs.size)
            Box(Modifier.heightIn(min = 44.dp).then(if (editable) Modifier.clickable(onClick = select) else Modifier),
                contentAlignment = Alignment.Center) { PublishingCaption(label) }
            if (refs.size > 1) PublishingTool(PublishingGlyph.RIGHT, stringResource(R.string.canvas_next), {
                if (editable) select()
                scope.launch { pager.scrollToPage(index + 1) }
            }, enabled = idle && index < refs.lastIndex)
        }
        if (chosen) {
            Row(Modifier.fillMaxWidth().background(colors.getValue("background-muted"), shape),
                horizontalArrangement = Arrangement.SpaceEvenly) {
                PublishingTool(PublishingGlyph.PLUS, stringResource(R.string.canvas_gallery_add),
                    { insert(ArticleInsert.GALLERY_ADD) }, enabled = idle && refs.size < 20)
                PublishingTool(PublishingGlyph.UP, stringResource(R.string.canvas_member_up, index + 1),
                    { move(-1) }, enabled = idle && index > 0)
                PublishingTool(PublishingGlyph.DOWN, stringResource(R.string.canvas_member_down, index + 1),
                    { move(1) }, enabled = idle && index < refs.lastIndex)
                PublishingTool(PublishingGlyph.COVER, stringResource(R.string.article_cover), {
                    model.edit(page.copy(cover = ref.takeUnless { it == page.cover }))
                }, enabled = idle, selected = ref == page.cover)
                PublishingTool(PublishingGlyph.TRASH, stringResource(R.string.canvas_member_delete, index + 1),
                    { removing = true }, enabled = idle)
            }
            if (removing) PublishingConfirmation(
                if (refs.size == 1) R.string.canvas_delete_last else R.string.canvas_delete_member,
                { removing = false },
            ) {
                removing = false
                val next = page.removeMember(row, ref)
                if (next.document == page.document) model.message = R.string.article_limit
                else {
                    model.edit(next)
                    if (model.copy.row(row.id) == null) {
                        val position = page.flat.indexOf(row).coerceIn(model.copy.flat.indices)
                        model.selected = model.copy.flat[position].id
                    }
                }
            }
        }
    }
}

@Composable
internal fun ArticleCoverDialog(model: ArticleWritingModel, dismiss: () -> Unit) {
    val page = model.copy
    val refs = page.refs.keys.toList()
    val space = ArtVennDesign.spacing
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("sm"))
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.canvas_settings), style = ArtVennDesign.type("section-title")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(space.getValue(2))) {
                Text(stringResource(R.string.canvas_cover), style = ArtVennDesign.type("card-title"))
                LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(space.getValue(2))) {
                    itemsIndexed(refs, key = { _, id -> id }) { index, ref ->
                        val chosen = page.cover == ref
                        val label = stringResource(R.string.canvas_photo_number, index + 1)
                        val modifier = Modifier.size(60.dp).clip(shape).clickable(role = Role.Button) {
                            model.edit(page.copy(cover = ref))
                        }.semantics { selected = chosen }
                            .then(if (chosen) Modifier.border(3.dp, colors.getValue("seal-red"), shape) else Modifier)
                        ArticleReference(model, ref, modifier, alt = label, cover = true)
                    }
                }
                TextButton(onClick = { model.edit(page.copy(cover = null)) }, enabled = page.cover != null) {
                    Text(stringResource(R.string.canvas_cover_none))
                }
                page.cover?.let { ref ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(space.getValue(2))) {
                        for ((ratio, caption) in listOf(1f to R.string.canvas_square, 1.6f to R.string.canvas_large)) {
                            Column(Modifier.weight(ratio), horizontalAlignment = Alignment.CenterHorizontally) {
                                val label = stringResource(caption)
                                ArticleReference(model, ref, Modifier.fillMaxWidth().aspectRatio(ratio).clip(shape),
                                    alt = label, cover = true)
                                PublishingCaption(label)
                            }
                        }
                    }
                    PublishingCaption(stringResource(R.string.canvas_cover_note))
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.canvas_done)) } },
    )
}
