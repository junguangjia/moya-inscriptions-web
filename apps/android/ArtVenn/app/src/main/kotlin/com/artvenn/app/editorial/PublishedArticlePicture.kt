package com.artvenn.app.editorial

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import com.artvenn.app.media.ArtVennImage
import com.artvenn.app.media.ImageFraming
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.media.ImageSlotState
import com.artvenn.model.PublishedArticleBlockProps
import com.artvenn.reading.ArticlePresentationGeometry

/** The Web's normalized figure crop, using the app's existing anonymous inline image request. */
@Composable
internal fun PublishedArticlePicture(media: ImageMedia, label: String, props: PublishedArticleBlockProps?) {
    val width = media.responsive.width
    val height = media.responsive.height
    val ratio = ArticlePresentationGeometry.imageAspect(width, height, props).coerceIn(.33f, 4f)
    val share = ArticlePresentationGeometry.imageShare(props)
    BoxWithConstraints(Modifier.fillMaxWidth(share).aspectRatio(ratio)) {
        val boxWidth = with(LocalDensity.current) { maxWidth.toPx().toDouble() }
        val boxHeight = with(LocalDensity.current) { maxHeight.toPx().toDouble() }
        val placement = ArticlePresentationGeometry.placement(width, height, boxWidth, boxHeight, props)
        var imageState by remember(media.id, props) { mutableStateOf(ImageSlotState.PLACEHOLDER) }
        ArtVennImage(
            media, placement?.sourceDemandWidth ?: boxWidth, ImageFraming.Contain, label,
            Modifier.fillMaxSize().drawWithContent {
                // Leave the accessible error/loading surface undistorted. ArtVennImage's request
                // does not change when the load reaches SHOWN, and only inline candidates are used.
                val crop = placement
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
