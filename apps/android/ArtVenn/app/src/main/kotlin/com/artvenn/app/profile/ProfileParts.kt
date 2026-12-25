package com.artvenn.app.profile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.media.LocalImagePipeline

/**
 * A profile image drawn through the shared pipeline. [fallback] is drawn when the image cannot
 * load. [demandPx] is the slot's physical width. [onSettled] reports a completed or failed load,
 * including when there is no usable source.
 */
@Composable
internal fun ProfilePipelineImage(
    media: ImageMedia,
    demandPx: Double,
    contentScale: ContentScale,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
    onSettled: (() -> Unit)? = null,
    fallback: @Composable () -> Unit = {},
) {
    val settled by rememberUpdatedState(onSettled)
    val pipeline = LocalImagePipeline.current?.value
    val source = remember(pipeline, media, demandPx) { pipeline?.inlineSource(media, demandPx) }
    if (pipeline == null || source == null) {
        LaunchedEffect(pipeline, media) { settled?.invoke() }
        fallback()
        return
    }
    var failed by remember(pipeline, source) { mutableStateOf(false) }
    if (failed) {
        fallback()
        return
    }
    val request = remember(pipeline, source) { pipeline.request(source) }
    AsyncImage(
        model = request,
        contentDescription = null,
        imageLoader = pipeline.imageLoader,
        contentScale = contentScale,
        alignment = alignment,
        onState = { state ->
            when (state) {
                is AsyncImagePainter.State.Error -> {
                    failed = true
                    settled?.invoke()
                }
                is AsyncImagePainter.State.Success -> settled?.invoke()
                else -> Unit
            }
        },
        modifier = modifier,
    )
}

/**
 * A round avatar of [size]: the image covering it, else [letter] (the name's first code point) in
 * [letterStyle] on [background]. Its accessible name is set by the caller.
 */
@Composable
internal fun AvatarCircle(
    media: ImageMedia?,
    letter: String,
    size: Dp,
    background: Color,
    letterStyle: TextStyle,
    modifier: Modifier = Modifier,
    renditionSize: Dp = size,
) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        val fallback: @Composable () -> Unit = {
            if (letter.isNotEmpty()) Text(text = letter, style = letterStyle)
        }
        if (media == null) {
            fallback()
        } else {
            val demand = with(LocalDensity.current) { renditionSize.toPx().toDouble() }
            ProfilePipelineImage(media, demand, ContentScale.Crop, Modifier.fillMaxSize(), fallback = fallback)
        }
    }
}

/** The first code point of [name] (the Web slices one UTF-16 unit; a surrogate pair stays whole here). */
internal fun firstLetter(name: String): String = if (name.isEmpty()) "" else name.substring(0, name.offsetByCodePoints(0, 1))

/**
 * A chevron drawn from the Web's 24-unit SVG paths: down `M6 9.5l6 6 6-6`, up `m6 14 6-6 6 6`,
 * stroked in [color] with round caps and joins.
 */
@Composable
internal fun Chevron(down: Boolean, color: Color, size: Dp, strokeUnits: Float, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val unit = this.size.width / 24f
        val path = Path().apply {
            if (down) {
                moveTo(6f * unit, 9.5f * unit)
                lineTo(12f * unit, 15.5f * unit)
                lineTo(18f * unit, 9.5f * unit)
            } else {
                moveTo(6f * unit, 14f * unit)
                lineTo(12f * unit, 8f * unit)
                lineTo(18f * unit, 14f * unit)
            }
        }
        drawPath(path, color, style = Stroke(width = strokeUnits * unit, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
