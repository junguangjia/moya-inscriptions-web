package com.artvenn.app.editorial

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import com.artvenn.app.R
import com.artvenn.app.media.ArtVennImage
import com.artvenn.app.media.ImageFraming
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.media.ImageSlotState
import com.artvenn.app.media.LivePhotoStage
import com.artvenn.app.media.livePhotoImageFrame
import com.artvenn.model.PublishedArticleBlockProps
import com.artvenn.model.PublishedLivePhoto
import com.artvenn.reading.ArticlePresentationGeometry
import kotlin.math.roundToInt

/** The document crop clips both the still and motion, while the Viewer opens the whole image. */
@Composable
internal fun PublishedArticlePicture(
    media: ImageMedia,
    label: String,
    props: PublishedArticleBlockProps?,
    active: Boolean,
    livePhoto: PublishedLivePhoto?,
    onOpen: () -> Unit,
) {
    val width = media.responsive.width
    val height = media.responsive.height
    val ratio = ArticlePresentationGeometry.imageAspect(width, height, props).coerceIn(.33f, 4f)
    val share = ArticlePresentationGeometry.imageShare(props)
    val density = LocalDensity.current
    val openLabel = stringResource(R.string.post_view_image, label)
    val opener = if (active) Modifier.clickable(role = Role.Button, onClick = onOpen).clearAndSetSemantics {
        contentDescription = openLabel
        role = Role.Button
        onClick { onOpen(); true }
    } else Modifier
    BoxWithConstraints(Modifier.fillMaxWidth(share).aspectRatio(ratio), contentAlignment = Alignment.Center) {
        val boxWidth = with(density) { maxWidth.toPx().toDouble() }
        val boxHeight = with(density) { maxHeight.toPx().toDouble() }
        val fit = ArticlePresentationGeometry.placement(width, height, boxWidth, boxHeight, props)
        val viewportWidth = (fit?.visibleWidth ?: boxWidth).roundToInt().coerceAtLeast(1)
        val viewportHeight = (fit?.visibleHeight ?: boxHeight).roundToInt().coerceAtLeast(1)
        val crop = ArticlePresentationGeometry.placement(width, height, viewportWidth.toDouble(), viewportHeight.toDouble(), props)
        val slot = with(density) { Modifier.size(viewportWidth.toDp(), viewportHeight.toDp()) }
        var imageState by remember(media, props) { mutableStateOf(ImageSlotState.PLACEHOLDER) }
        LivePhotoStage(
            photo = livePhoto,
            active = active,
            stillReady = imageState == ImageSlotState.SHOWN,
            videoFrame = { size ->
                val frame = livePhotoImageFrame(size, width, height, ImageFraming.Contain)
                if (crop == null) frame else {
                    val scale = crop.scale.toFloat()
                    val x = crop.translationX.toFloat()
                    val y = crop.translationY.toFloat()
                    Rect(frame.left * scale + x, frame.top * scale + y, frame.right * scale + x, frame.bottom * scale + y)
                }
            },
            modifier = slot,
        ) {
            // Keep the image's opener and the stage's playback buttons as separate touch targets.
            Box(Modifier.fillMaxSize().then(opener)) {
                ArtVennImage(
                    media, crop?.sourceDemandWidth ?: boxWidth, ImageFraming.Contain, label,
                    Modifier.fillMaxSize().drawWithContent {
                        if (imageState != ImageSlotState.SHOWN || crop == null) {
                            drawContent()
                        } else {
                            clipRect(
                                left = crop.visibleLeft.toFloat(),
                                top = crop.visibleTop.toFloat(),
                                right = (crop.visibleLeft + crop.visibleWidth).toFloat(),
                                bottom = (crop.visibleTop + crop.visibleHeight).toFloat(),
                            ) {
                                withTransform({
                                    translate(crop.translationX.toFloat(), crop.translationY.toFloat())
                                    scale(crop.scale.toFloat(), crop.scale.toFloat(), pivot = Offset.Zero)
                                }) { this@drawWithContent.drawContent() }
                            }
                        }
                    },
                    onStateChange = { imageState = it },
                )
            }
        }
    }
}
