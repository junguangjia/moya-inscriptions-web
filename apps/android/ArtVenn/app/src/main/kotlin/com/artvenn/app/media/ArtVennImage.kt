package com.artvenn.app.media

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.MediaSlotSurface
import com.artvenn.designsystem.parsePlaceholderColor

/**
 * The image pipeline for the composition: a lazy handle, so that no image stack is built until
 * the first image actually loads (P5). Null (previews, tests without network) draws placeholders.
 */
val LocalImagePipeline = staticCompositionLocalOf<Lazy<ImagePipeline>?> { null }

/** What an image slot currently presents. */
enum class ImageSlotState {
    /** The placeholder (color or surface) while the rendition loads. */
    PLACEHOLDER,

    /** The image is drawn. */
    SHOWN,

    /** 图像无法加载: the fetch or decode failed, or the source is unusable. */
    FAILED,

    /** 暂无公开图像: there is no media. */
    MISSING,
}

/** The slot's state in the semantics tree, for tests only (not exposed to accessibility services). */
val ImageSlotStateKey = SemanticsPropertyKey<ImageSlotState>("ArtVennImageSlotState")
private var SemanticsPropertyReceiver.imageSlotState by ImageSlotStateKey

/**
 * An image slot (M12, M24, M27). It fills the box [modifier] gives it, picks the smallest inline
 * rendition covering [demandPx] (physical pixels), paints the API placeholder color first (behind
 * a covering image; a contained image shows [surface], never tinted, as on the Web), then the
 * image. With no media it shows 暂无公开图像; on a failed load or an unusable source, 图像无法加载.
 * [label] is the alt text or title, used for the image and in the fallback's accessible name.
 */
@Composable
fun ArtVennImage(
    media: ImageMedia?,
    demandPx: Double,
    framing: ImageFraming,
    label: String,
    modifier: Modifier = Modifier,
    surface: MediaSlotSurface = MediaSlotSurface.CARD,
    onStateChange: ((ImageSlotState) -> Unit)? = null,
) {
    if (media == null) {
        if (onStateChange != null) LaunchedEffect(Unit) { onStateChange(ImageSlotState.MISSING) }
        MediaFallback(ImageSlotState.MISSING, label, modifier)
        return
    }
    val pipeline = LocalImagePipeline.current?.value
    val source = remember(pipeline, media, demandPx) { pipeline?.inlineSource(media, demandPx) }
    var state by remember(pipeline, source?.cacheIdentity) {
        mutableStateOf(if (pipeline != null && source == null) ImageSlotState.FAILED else ImageSlotState.PLACEHOLDER)
    }
    if (onStateChange != null) LaunchedEffect(state) { onStateChange(state) }
    if (state == ImageSlotState.FAILED) {
        MediaFallback(ImageSlotState.FAILED, label, modifier)
        return
    }
    val colors = ArtVennDesign.colors
    val base = when (surface) {
        MediaSlotSurface.CARD -> colors.getValue("background-muted")
        MediaSlotSurface.STAGE -> colors.getValue("background-page")
    }
    val covers = framing is ImageFraming.Cover
    val fill = parsePlaceholderColor(media.placeholderColor)?.takeIf { covers } ?: base
    val current = state
    Box(
        modifier
            .background(fill)
            .semantics {
                imageSlotState = current
                contentDescription = label
                role = Role.Image
            },
    ) {
        if (pipeline != null && source != null) {
            val request = remember(pipeline, source) { pipeline.request(source) }
            AsyncImage(
                model = request,
                contentDescription = null,
                imageLoader = pipeline.imageLoader,
                contentScale = if (covers) ContentScale.Crop else ContentScale.Fit,
                alignment = when (framing) {
                    ImageFraming.Contain -> Alignment.Center
                    is ImageFraming.Cover -> BiasAlignment(0f, framing.y * 2f - 1f)
                },
                onState = { painterState ->
                    state = when (painterState) {
                        is AsyncImagePainter.State.Success -> ImageSlotState.SHOWN
                        is AsyncImagePainter.State.Error -> ImageSlotState.FAILED
                        else -> ImageSlotState.PLACEHOLDER
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * The truthful missing or failed image box (apps/web/features/home/card-media-parts.tsx
 * MediaFallback): background-muted, centred caption text in text-secondary (error when failed),
 * gap --yoyi-space-3, padding --yoyi-space-4; an image role whose accessible name is
 * `暂无公开图像：label` or `图像无法加载：label`. The Web's 28 dp image and error icons are not
 * yet generated in the design system, so only the text shows.
 */
@Composable
fun MediaFallback(state: ImageSlotState, label: String, modifier: Modifier = Modifier) {
    require(state == ImageSlotState.FAILED || state == ImageSlotState.MISSING)
    val failed = state == ImageSlotState.FAILED
    val colors = ArtVennDesign.colors
    val name = stringResource(if (failed) R.string.media_failed_label else R.string.media_missing_label, label)
    Column(
        modifier = modifier
            .background(colors.getValue("background-muted"))
            .clearAndSetSemantics {
                imageSlotState = state
                contentDescription = name
                role = Role.Image
            }
            .padding(ArtVennDesign.spacing.getValue(4)),
        verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3), Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(if (failed) R.string.media_failed else R.string.media_missing),
            color = colors.getValue(if (failed) "error" else "text-secondary"),
            style = ArtVennDesign.type("caption"),
            textAlign = TextAlign.Center,
        )
    }
}
