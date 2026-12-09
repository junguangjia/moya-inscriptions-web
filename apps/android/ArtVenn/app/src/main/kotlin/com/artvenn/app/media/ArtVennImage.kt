package com.artvenn.app.media

import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.Image as CoilImage
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.asPainter
import coil3.decode.DataSource
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.designsystem.MediaSlotSurface
import com.artvenn.designsystem.parsePlaceholderColor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay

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
 * [wholeOnSurface] draws a contained image on background-surface instead of [surface]: a card
 * cover kept whole by its author's framing (`.feedMedia[data-fit="contain"]`).
 */
@Composable
internal fun ArtVennImage(
    media: ImageMedia?,
    demandPx: Double,
    framing: ImageFraming,
    label: String,
    modifier: Modifier = Modifier,
    surface: MediaSlotSurface = MediaSlotSurface.CARD,
    wholeOnSurface: Boolean = false,
    reusePreview: Boolean = false,
    onStateChange: ((ImageSlotState) -> Unit)? = null,
    frame: InlineImageFrame? = null,
) {
    if (media == null) {
        if (onStateChange != null) LaunchedEffect(Unit) { onStateChange(ImageSlotState.MISSING) }
        MediaFallback(ImageSlotState.MISSING, label, modifier)
        return
    }
    val pipeline = LocalImagePipeline.current?.value
    val owner = LocalOwnerWorkImageReader.current?.takeIf { media.id in it.mediaIds }
    val knownFrame = frame?.takeIf { it.width > 0 && it.height > 0 }
    val regularSource = remember(pipeline, media, demandPx, owner, knownFrame) {
        pipeline?.inlineSource(
            if (owner == null) media else media.copy(owner = owner),
            knownFrame?.demandPx(media.responsive) ?: demandPx,
        )
    }
    val coordinated = LocalCoordinatedInlineImages.current && LocalDiscoverPrefetchEnabled.current && knownFrame != null
    val home = LocalHomeImageProgressive.current
    val preview = remember(pipeline, home, regularSource, knownFrame, owner) {
        if (home == null || regularSource == null || knownFrame == null || owner != null) null
        else pipeline?.homePreviewSource(media, regularSource)
    }
    var regularShown by remember(pipeline, regularSource, knownFrame) {
        mutableStateOf(regularSource != null && pipeline?.inlineMemoryReady(regularSource) == true)
    }
    var previewChosen by remember(preview, knownFrame) { mutableStateOf(false) }
    var previewFailed by remember(preview) { mutableStateOf(false) }
    val source = preview?.takeIf {
        !regularShown && !previewFailed && (previewChosen ||
            (coordinated && home != null &&
                (home.slow || home.expectsPreview(it, knownFrame) || pipeline?.inlineMemoryReady(it) == true)))
    } ?: regularSource
    if (source != regularSource && !previewChosen) SideEffect { previewChosen = true }
    val outsideHomeCachedPreview = remember(reusePreview, pipeline, source, media, home) {
        if (reusePreview && home == null && source != null) pipeline?.cachedInlinePreview(media, source) else null
    }
    var state by remember(pipeline, source?.cacheIdentity) {
        mutableStateOf(if (pipeline != null && source == null) ImageSlotState.FAILED else ImageSlotState.PLACEHOLDER)
    }
    val presented = if (state == ImageSlotState.PLACEHOLDER && outsideHomeCachedPreview != null) ImageSlotState.SHOWN else state
    if (onStateChange != null) LaunchedEffect(presented) { onStateChange(presented) }
    if (state == ImageSlotState.FAILED) {
        MediaFallback(ImageSlotState.FAILED, label, modifier)
        return
    }
    val usePreview = source != regularSource
    val primaryHomeStage = coordinated && LocalHomeImageUpgradeAllowed.current
    var upgraded by remember(pipeline, source, knownFrame) { mutableStateOf<CoilImage?>(null) }
    var stageVisible by remember(pipeline, source, knownFrame, primaryHomeStage) { mutableStateOf(false) }
    val trackVisibility = primaryHomeStage && home != null &&
        ((usePreview && upgraded == null) || (!usePreview && !home.slow && !regularShown))
    val visibility = if (trackVisibility) Modifier.onGloballyPositioned { coordinates ->
        val bounds = coordinates.boundsInWindow()
        stageVisible = bounds.width > 0f && bounds.height >= coordinates.size.height / 2f
    } else Modifier
    if (usePreview && primaryHomeStage && stageVisible && state == ImageSlotState.SHOWN && upgraded == null &&
        pipeline != null && regularSource != null && knownFrame != null) {
        LaunchedEffect(pipeline, regularSource, knownFrame) {
            delay(HOME_IMAGE_UPGRADE_SETTLE_MS)
            upgraded = pipeline.upgradeHomeImage(regularSource, knownFrame)
        }
    }
    var waitForPrefetch by remember(pipeline, source, knownFrame) {
        mutableStateOf(coordinated && state != ImageSlotState.SHOWN && source != null &&
            pipeline?.isLookingAhead(source, knownFrame) == true)
    }
    val loaded = remember(coordinated, pipeline, source, knownFrame) { if (coordinated) CompletableDeferred<Unit>() else null }
    if (coordinated && pipeline != null && source != null) {
        LaunchedEffect(pipeline, source, knownFrame) {
            val visible = pipeline.showInlineImage(source, knownFrame)
            try {
                // Adopt the identical speculative request rather than starting a second transfer.
                if (waitForPrefetch) visible.ready?.await()
                waitForPrefetch = false
                if (state != ImageSlotState.SHOWN) loaded?.await()
            } finally {
                visible.finish()
            }
        }
    }
    val colors = ArtVennDesign.colors
    val covers = framing is ImageFraming.Cover
    val base = when {
        wholeOnSurface && !covers -> colors.getValue("background-surface")
        surface == MediaSlotSurface.CARD -> colors.getValue("background-muted")
        else -> colors.getValue("background-page")
    }
    val fill = parsePlaceholderColor(media.placeholderColor)?.takeIf { covers } ?: base
    val current = presented
    val imageScale = if (covers) ContentScale.Crop else ContentScale.Fit
    val imageAlignment = when (framing) {
        ImageFraming.Contain -> Alignment.Center
        is ImageFraming.Cover -> BiasAlignment(0f, framing.y * 2f - 1f)
    }
    Box(
        modifier
            .then(visibility)
            .background(fill)
            .semantics {
                imageSlotState = current
                contentDescription = label
                role = Role.Image
            },
    ) {
        val decoded = upgraded
        if (decoded != null) {
            val context = LocalContext.current
            Image(
                painter = remember(decoded, context) { decoded.asPainter(context) },
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                alignment = imageAlignment,
                contentScale = imageScale,
            )
        } else if ((!coordinated || !waitForPrefetch) && pipeline != null && source != null) {
            val request = remember(pipeline, source, knownFrame, outsideHomeCachedPreview) {
                if (knownFrame == null) pipeline.request(source, preview = outsideHomeCachedPreview)
                else pipeline.inlineRequest(source, knownFrame, preview = outsideHomeCachedPreview)
            }
            var requestStart by remember(request) { mutableLongStateOf(-1L) }
            AsyncImage(
                model = request,
                contentDescription = null,
                imageLoader = pipeline.imageLoader,
                contentScale = imageScale,
                alignment = imageAlignment,
                onState = { painterState ->
                    if (painterState is AsyncImagePainter.State.Loading && home != null) requestStart = SystemClock.elapsedRealtime()
                    if (painterState is AsyncImagePainter.State.Success && home != null && !usePreview) regularShown = true
                    // A partially visible neighbor can finish sooner than the primary display.
                    if (painterState is AsyncImagePainter.State.Success && painterState.result.dataSource == DataSource.NETWORK &&
                        primaryHomeStage && stageVisible && home?.slow == false && !usePreview && source.publishedInline && requestStart >= 0) {
                        home.recordNetworkLoad(SystemClock.elapsedRealtime() - requestStart)
                        if (home.slow) pipeline.refreshHomeLookAhead()
                    }
                    if (painterState is AsyncImagePainter.State.Success || painterState is AsyncImagePainter.State.Error) {
                        loaded?.complete(Unit)
                    }
                    state = when (painterState) {
                        is AsyncImagePainter.State.Success -> ImageSlotState.SHOWN
                        is AsyncImagePainter.State.Error -> if (usePreview) {
                            previewFailed = true
                            ImageSlotState.PLACEHOLDER
                        } else if (outsideHomeCachedPreview != null) ImageSlotState.SHOWN else ImageSlotState.FAILED
                        else -> ImageSlotState.PLACEHOLDER
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        } else if (outsideHomeCachedPreview != null) {
            val context = LocalContext.current
            Image(
                painter = remember(outsideHomeCachedPreview, context) { outsideHomeCachedPreview.asPainter(context) },
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = imageScale,
                alignment = imageAlignment,
            )
        }
    }
}

/**
 * The truthful missing or failed image box (apps/web/features/home/card-media-parts.tsx
 * MediaFallback): background-muted, centred caption text in text-secondary (error when failed),
 * gap --yoyi-space-3, padding --yoyi-space-4; an image role whose accessible name is
 * `暂无公开图像：label` or `图像无法加载：label`. The Web's 28 px `image` (missing) or `error`
 * (failed) icon sits above the text in the same color (`.mediaFallback .yoyi-icon`).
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
        val tint = colors.getValue(if (failed) "error" else "text-secondary")
        Icon(
            imageVector = if (failed) ArtVennIcons.Error else ArtVennIcons.Image,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(FallbackIconSize),
        )
        Text(
            text = stringResource(if (failed) R.string.media_failed else R.string.media_missing),
            color = tint,
            style = ArtVennDesign.type("caption"),
            textAlign = TextAlign.Center,
        )
    }
}

// home-screen.module.css `.mediaFallback .yoyi-icon`: 28 px.
private val FallbackIconSize = 28.dp
