package com.artvenn.app.publishing

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign

/** Keep controls out of the crop hit area, including on a short landscape phone. */
@Composable
internal fun PublishingPhotoEditor(
    title: String,
    onBack: () -> Unit,
    onDone: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    next: Boolean = false,
    tools: (@Composable () -> Unit)? = null,
    stage: @Composable (Dp) -> Unit,
    controls: @Composable () -> Unit,
) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    Column(modifier.fillMaxSize().background(colors.getValue("background-page"))) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = space.getValue(2), vertical = space.getValue(1)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PublishingTool(PublishingGlyph.BACK, stringResource(R.string.publishing_back), onBack)
            Text(
                title, Modifier.weight(1f).semantics { heading() },
                style = ArtVennDesign.type("input"), color = colors.getValue("text-primary"),
                textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            PublishingTool(
                if (next) PublishingGlyph.NEXT else PublishingGlyph.CHECK,
                stringResource(if (next) R.string.publishing_web_next else R.string.publishing_web_done),
                onDone, enabled = enabled, primary = true,
            )
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val compact = maxHeight < 400.dp && maxWidth >= 504.dp
            val field = Modifier.background(colors.getValue("paper-dark"))
            val scroll = rememberScrollState()
            if (compact) {
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    BoxWithConstraints(
                        field.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center,
                    ) { stage(maxHeight) }
                    Column(Modifier.width(304.dp).fillMaxSize().verticalScroll(scroll)) {
                        tools?.invoke()
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = controls)
                    }
                }
            } else {
                val dockLimit = maxOf(maxHeight - 212.dp, maxHeight * .5f)
                Column(Modifier.fillMaxSize()) {
                    tools?.invoke()
                    BoxWithConstraints(
                        field.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center,
                    ) { stage(maxHeight) }
                    Column(Modifier.fillMaxWidth().heightIn(max = dockLimit).verticalScroll(scroll)) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = controls)
                    }
                }
            }
        }
    }
}

/** Original and free use the photo and crop glyphs. Numeric ratios disambiguate adjacent portrait shapes. */
@Composable
internal fun PublishingRatioBar(
    selected: PublishingCropPreset?,
    enabled: Boolean,
    supported: (PublishingCropPreset) -> Boolean,
    cover: Boolean = false,
    choose: (PublishingCropPreset?) -> Unit,
) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val radius = ArtVennDesign.radii.getValue("md")
    val shape = RoundedCornerShape(radius)
    val choices = if (cover) {
        PublishingCropPreset.entries.filterNot { it == PublishingCropPreset.PORTRAIT_FOUR_FIVE }
    } else {
        listOf(PublishingCropPreset.ORIGINAL, null) + PublishingCropPreset.entries.drop(1)
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = space.getValue(2), vertical = space.getValue(2))
            .clip(shape).background(colors.getValue("background-muted")).selectableGroup().testTag("publishing-ratios"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (item in choices) {
            val active = item == selected
            val available = enabled && (item == null || supported(item))
            val label = stringResource(item?.label ?: R.string.publishing_crop_free)
            val ink = colors.getValue(when {
                !available -> "text-tertiary"
                active -> "seal-red"
                else -> "text-secondary"
            })
            Column(
                Modifier.weight(1f).heightIn(min = 48.dp).clip(shape)
                    .then(if (active) Modifier.background(colors.getValue("background-surface")) else Modifier)
                    .selectable(active, enabled = available, role = Role.RadioButton) { choose(item) }
                    .semantics { contentDescription = label },
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (item == null || item == PublishingCropPreset.ORIGINAL) {
                    PublishingGlyphView(
                        if (item == null) PublishingGlyph.CROP else PublishingGlyph.PHOTO, Modifier.size(24.dp), ink,
                    )
                } else {
                    Canvas(Modifier.size(20.dp)) {
                        val unit = size.width * .8f / maxOf(item.width, item.height)
                        val box = Size(item.width * unit, item.height * unit)
                        drawRoundRect(
                            ink, Offset((size.width - box.width) / 2, (size.height - box.height) / 2),
                            box, CornerRadius(1.5.dp.toPx()), style = Stroke(1.6.dp.toPx()),
                        )
                    }
                    Text(
                        label, Modifier.clearAndSetSemantics {}, color = ink,
                        style = ArtVennDesign.type("caption"), maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
internal fun PublishingAlbumThumbnail(
    photo: PublishingAlbumPhoto,
    actor: PublishingActor,
    model: PublishingModel,
    height: Dp,
) {
    key(actor, photo.key) {
        when (photo) {
            is PublishingAlbumPhoto.Local -> {
                val image = rememberPublishingCropBitmap(model.photoFile(actor, photo.key), photo.key, maxEdge = 192)
                if (image != null) PublishingCropPreview(
                    image, photo.photo.sourceSize, photo.edit.rotation, photo.edit.crop, height = height,
                )
            }
            is PublishingAlbumPhoto.Retained -> PublishingRetainedStill(
                photo.item, actor, model, height, thumbnail = true, showCaption = false,
            )
        }
    }
}
