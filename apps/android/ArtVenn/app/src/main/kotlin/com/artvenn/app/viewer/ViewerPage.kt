package com.artvenn.app.viewer

import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.Image
import coil3.asDrawable
import coil3.request.ErrorResult
import coil3.request.SuccessResult
import coil3.size.Precision
import com.artvenn.app.R
import com.artvenn.app.detail.windowHeight
import com.artvenn.app.discussion.discussionReader
import com.artvenn.app.editorial.LocalEditorialSources
import com.artvenn.model.CatalogZoomBlocks
import com.artvenn.app.media.ImageSource
import com.artvenn.app.media.LivePhotoStage
import com.artvenn.app.media.LocalImagePipeline
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.reading.CatalogZoomGeometry
import com.artvenn.reading.HeldRendition
import com.artvenn.reading.RenditionCandidate
import com.artvenn.reading.RenditionSelection
import com.artvenn.reading.ViewerGeometry
import com.artvenn.reading.ViewerProgression
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import me.saket.telephoto.zoomable.DoubleClickToZoomListener
import me.saket.telephoto.zoomable.DynamicZoomSpec
import me.saket.telephoto.zoomable.DynamicZoomSpecInputs
import me.saket.telephoto.zoomable.DynamicZoomSpecScope
import me.saket.telephoto.zoomable.OverzoomEffect
import me.saket.telephoto.zoomable.ZoomLimit
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.ZoomableState
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableImageState
import me.saket.telephoto.zoomable.rememberZoomableState

// The failure box (catalog-detail.module.css .viewerMediaError): width min(100%, 680 px), min-height
// 50dvh, centred, text-secondary.
private val FailureMaxWidth = 680.dp
private const val FAILURE_MIN_HEIGHT_SHARE = 0.5f

/** Test-only semantics of the current page: whether it is zoomed (scale above 1.05). */
val ViewerZoomedKey = SemanticsPropertyKey<Boolean>("ArtVennViewerZoomed")
private var SemanticsPropertyReceiver.viewerZoomed by ViewerZoomedKey

/** Test-only semantics of a page: whether its image is drawn (not only its placeholder). */
val ViewerDisplayedKey = SemanticsPropertyKey<Boolean>("ArtVennViewerDisplayed")
private var SemanticsPropertyReceiver.viewerDisplayed by ViewerDisplayedKey

/** Test-only semantics of a page: the width of the rendition it shows. */
val ViewerShownWidthKey = SemanticsPropertyKey<Int>("ArtVennViewerShownWidth")
private var SemanticsPropertyReceiver.viewerShownWidth by ViewerShownWidthKey

/**
 * One image of the Viewer (M25, M27): the whole image fitted in the stage of [stageWidthPx] x
 * [stageHeightPx], pinch zoom up to the Web's ceiling (the widest candidate over the fitted width,
 * 4x to 8x) and pan, through telephoto on the app's single Coil loader (large images are
 * sub-sampled locally). A single unmoved tap calls [onClose]; there is no double-tap zoom.
 *
 * Progressive display as the Web: the image opens on its fit candidate (within the 4096² bound);
 * while it is [current], each time the transform rests for 120 ms a wider candidate loads when the
 * zoom demand exceeds the held width by 1.15x, off screen, and replaces the shown one only once
 * decoded (the old one stays as the placeholder, so there is no blank frame). The held rendition
 * never shrinks while current; a failed upgrade is refused silently and never requested again.
 * Leaving current returns the image to its fit candidate and its zoom to fit. A failed fit
 * candidate shows 图像无法加载.
 */
@Composable
internal fun ViewerPage(
    image: ViewerImage,
    current: Boolean,
    stageWidthPx: Int,
    stageHeightPx: Int,
    session: ViewerSession,
    onClose: () -> Unit,
    liveActive: Boolean = current,
    modifier: Modifier = Modifier,
) {
    val pipeline = LocalImagePipeline.current?.value
    val media = image.media
    val responsive = media.responsive
    val fitDemand = ViewerProgression.fitDemand(responsive, stageWidthPx.toDouble(), stageHeightPx.toDouble())
    val fitHeld = remember(responsive, fitDemand) { ViewerProgression.initial(responsive, fitDemand) }
    val privatePage = media.takeIf { it.owner != null }
    var held by remember(media.id, privatePage) { mutableStateOf(fitHeld) }
    var ownerUpgrade by remember(privatePage) { mutableStateOf<DecodedOwnerRendition?>(null) }
    val shown = if (current) held else fitHeld
    val failed = !shown.upgraded && session.hasFailed(media.id, shown.candidate.src)
    val source = remember(pipeline, media, shown.candidate) { pipeline?.viewerSource(media, shown.candidate) }

    if (pipeline == null) {
        Box(modifier.fillMaxSize().closeOnUnmovedTap(onClose))
        return
    }
    if (failed || source == null) {
        if (source == null) LaunchedEffect(media.id, shown.candidate.src) { session.fail(media.id, shown.candidate.src) }
        ViewerFailure(modifier.closeOnUnmovedTap(onClose))
        return
    }
    val density = LocalDensity.current.density.toDouble()

    // The last source this page showed, as the placeholder of the next (an upgrade swaps in place).
    val previous = remember(media.id, privatePage) { ShownSource() }
    val onShownError by rememberUpdatedState { failedHeld: HeldRendition ->
        val reverted = ViewerProgression.onShownFailure(failedHeld, responsive, fitDemand)
        if (reverted == null) {
            session.fail(media.id, failedHeld.candidate.src)
        } else {
            session.refuse(failedHeld.candidate.src)
            held = reverted
        }
    }
    val decoded = ownerUpgrade?.takeIf { it.candidate == shown.candidate }
    val resources = LocalContext.current.resources
    val request = remember(pipeline, source, shown, decoded, resources) {
        val previousKey = previous.identity?.takeIf { it != source.cacheIdentity }
        previous.identity = source.cacheIdentity
        pipeline.request(source).newBuilder()
            .apply {
                if (privatePage == null) placeholderMemoryCacheKey(previousKey)
                else {
                    previous.ownerImage?.let { placeholder(it) }
                    // Drawable uses the decoded pixels already held by this page. It cannot fetch again.
                    decoded?.let { data(it.image.asDrawable(resources)) }
                }
            }
            .listener(
                onSuccess = { _, result -> if (privatePage != null) previous.ownerImage = result.image },
                onError = { _, _ -> onShownError(shown) },
            )
            .build()
    }

    // Rotation, process death and a stage resize show the image fitted again: the zoom is neither
    // saved nor kept across a new stage.
    CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
        key(stageWidthPx, stageHeightPx) {
            // The ceiling compares rendition pixels with the fitted size in CSS pixels (dp), as the Web.
            val baseCeiling = ViewerGeometry.fit(
                responsive.width.toDouble(),
                responsive.height.toDouble(),
                stageWidthPx / density,
                stageHeightPx / density,
                ViewerGeometry.detailWidth(responsive),
            ).maxScale
            val deepFrame = image.catalogZoom
            val deepSources = LocalEditorialSources.current?.takeIf { current && deepFrame != null }?.value
            val reader = deepSources?.identity?.collectAsStateWithLifecycle()?.value?.discussionReader()
            var blocks by remember(image.media.id, reader) { mutableStateOf<CatalogZoomBlocks?>(null) }
            var blockFallback by remember(image.media.id, reader) { mutableStateOf(false) }
            val ceiling = if (deepFrame != null && deepSources != null && !blockFallback && fitDemand > 0) {
                (deepFrame.width / fitDemand).coerceIn(baseCeiling, CatalogZoomGeometry.SCALE_CAP)
            } else baseCeiling
            val zoom = rememberZoomableState(zoomSpec = remember(ceiling) { WebZoomCeiling(ceiling.toFloat()) })
            val baseWidth = remember(responsive) {
                RenditionSelection.viewerRenditions(responsive).maxOfOrNull { it.width } ?: responsive.anchor.width
            }
            val wantsBlocks by remember(zoom, baseWidth) {
                derivedStateOf { zoom.transformedContentBounds.width > baseWidth * CatalogZoomGeometry.MOUNT_RATIO }
            }
            LaunchedEffect(current, wantsBlocks, deepSources, deepFrame, media.id, reader) {
                if (current && wantsBlocks && blocks == null && !blockFallback && deepSources != null && deepFrame != null && reader != null) {
                    delay(RenditionSelection.VIEWER_UPGRADE_SETTLE_MS)
                    try {
                        val descriptor = deepSources.read(reader) { api, credential ->
                            api.getCatalogMediaZoomBlocks(deepFrame.catalogId, media.id, credential)
                        }
                        if (descriptor.width == deepFrame.width && descriptor.height == deepFrame.height) blocks = descriptor
                        else blockFallback = true
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        blockFallback = true
                    }
                }
            }
            val state = rememberZoomableImageState(zoom)
            val scale by remember(zoom, ceiling) { derivedStateOf { zoom.webScale(ceiling) ?: 1.0 } }
            val zoomed = ViewerGeometry.isZoomed(scale)

            LaunchedEffect(current) {
                if (!current) {
                    zoom.resetZoom(animationSpec = snap())
                    held = fitHeld
                    ownerUpgrade = null
                    previous.ownerImage = null
                }
            }
            if (current && ViewerProgression.isProgressive(responsive)) {
                key(privatePage) {
                    UpgradeOnRest(
                        image = image,
                        held = held,
                        demand = { zoom.webScale(ceiling)?.let { it * fitDemand } ?: 0.0 },
                        displayed = { state.isImageDisplayed },
                        stageWidthPx = stageWidthPx,
                        stageHeightPx = stageHeightPx,
                        session = session,
                        onUpgraded = { candidate, decodedImage ->
                            if (decodedImage != null) ownerUpgrade = DecodedOwnerRendition(candidate, decodedImage)
                            held = ViewerProgression.accept(held, candidate)
                        },
                    )
                }
            }
            Box(modifier.fillMaxSize().clipToBounds()) {
                LivePhotoStage(
                    photo = image.livePhoto,
                    active = liveActive,
                    stillReady = state.isImageDisplayed,
                    videoFrame = { zoom.transformedContentBounds },
                ) {
                    ZoomableAsyncImage(
                        model = request,
                        contentDescription = image.alt,
                        state = state,
                        imageLoader = pipeline.imageLoader,
                        onDoubleClick = NoDoubleClickZoom,
                        modifier = Modifier
                            .fillMaxSize()
                            .closeOnUnmovedTap(onClose)
                            .semantics {
                                viewerShownWidth = shown.candidate.width
                                viewerZoomed = zoomed
                                viewerDisplayed = state.isImageDisplayed
                            },
                    )
                }
                val descriptor = blocks
                if (current && wantsBlocks && descriptor != null && !blockFallback) {
                    CatalogDeepZoom(image, descriptor, pipeline, zoom, stageWidthPx, stageHeightPx, baseWidth) { blockFallback = true }
                }
            }
        }
    }
}

/**
 * The Web scale (zoom over the fitted size, 1 to [ceiling]) from telephoto's zoom fraction, which
 * runs linearly from fit (0) to the ceiling (1) under [WebZoomCeiling]; null before the image is
 * placed.
 */
private fun ZoomableState.webScale(ceiling: Double): Double? =
    zoomFraction?.let { fraction -> 1.0 + fraction.toDouble().coerceIn(0.0, 1.0) * (ceiling - 1.0) }

/** The Web has no double-tap zoom (pinch is the zoom); a double tap does nothing here either. */
private object NoDoubleClickZoom : DoubleClickToZoomListener {
    override suspend fun onDoubleClick(state: ZoomableState, centroid: Offset) = Unit
}

/**
 * A single unmoved tap anywhere on the stage (image or letterbox) closes the Viewer at once, as the
 * Web's pointerup without movement: one pointer that never travels [ViewerGeometry.AXIS_LOCK_PX]
 * from where it went down. A pinch, a pan or a page swipe never closes. The gesture is observed
 * without being consumed, so zoom, pan and paging keep their input.
 */
private fun Modifier.closeOnUnmovedTap(onClose: () -> Unit): Modifier = pointerInput(onClose) {
    val slop = ViewerGeometry.AXIS_LOCK_PX.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var displacement = Offset.Zero
        var moved = false
        var several = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Final)
            if (event.changes.count { it.pressed } > 1) several = true
            val change = event.changes.firstOrNull { it.id == down.id }
            if (change != null && !moved) {
                // The page moves with the finger. Both coordinates in a single event are
                // expressed in the same position of the page, unlike the original down point.
                val delta = change.position - change.previousPosition
                displacement += delta
                val consumedMove = change.pressed && change.previousPressed && delta != Offset.Zero && change.isConsumed
                moved = consumedMove || displacement.getDistance() > slop
            }
            if (event.changes.none { it.pressed }) break
        }
        if (!moved && !several) onClose()
    }
}

private class ShownSource {
    var identity: String? = null
    var ownerImage: Image? = null
}

private data class DecodedOwnerRendition(val candidate: RenditionCandidate, val image: Image)

/**
 * The rest-then-upgrade loop of the current image. One upgrade runs at a time and is not
 * interrupted by further gestures; leaving composition (the image stops being current, the Viewer
 * closes) cancels it.
 */
@Composable
private fun UpgradeOnRest(
    image: ViewerImage,
    held: HeldRendition,
    demand: () -> Double,
    displayed: () -> Boolean,
    stageWidthPx: Int,
    stageHeightPx: Int,
    session: ViewerSession,
    onUpgraded: (RenditionCandidate, Image?) -> Unit,
) {
    val pipeline = LocalImagePipeline.current?.value ?: return
    val scope = rememberCoroutineScope()
    val upgrade = remember { UpgradeSlot() }
    val accept by rememberUpdatedState(onUpgraded)
    val refusedSources by remember(session) { derivedStateOf { session.refused } }
    LaunchedEffect(image.media, held, session) {
        // A bad source can fail before running changes, and a fast load may start and
        // finish in one snapshot. Observe the refusal itself so either failure schedules
        // the next candidate even when the zoom stays still.
        snapshotFlow {
            if (!displayed() || upgrade.running) null else demand() to refusedSources
        }.collectLatest { request ->
            val (demandPx, refused) = request ?: return@collectLatest
            if (demandPx <= 0.0) return@collectLatest
            delay(RenditionSelection.VIEWER_UPGRADE_SETTLE_MS)
            val next = ViewerProgression.dueUpgrade(image.media.responsive, held, demandPx, refused) ?: return@collectLatest
            val source: ImageSource = pipeline.viewerSource(image.media, next) ?: run {
                session.refuse(next.src)
                return@collectLatest
            }
            upgrade.running = true
            scope.launch {
                try {
                    // Decoded off screen at the stage size, into the caches the swap then reads.
                    val result = pipeline.imageLoader.execute(
                        pipeline.request(source).newBuilder()
                            .size(stageWidthPx.coerceAtLeast(1), stageHeightPx.coerceAtLeast(1))
                            .precision(Precision.INEXACT)
                            .build(),
                    )
                    currentCoroutineContext().ensureActive()
                    when (result) {
                        is SuccessResult -> accept(next, result.image.takeIf { image.media.owner != null })
                        is ErrorResult -> session.refuse(next.src)
                    }
                } finally {
                    upgrade.running = false
                }
            }
        }
    }
}

private class UpgradeSlot {
    var running by mutableStateOf(false)
}

/**
 * The Web's zoom ceiling relative to the fitted image. telephoto's limit is relative to the
 * content's own pixel size, which changes as wider renditions replace narrower ones, so the
 * ceiling is recomputed from the current base (fitted) scale; the image never zooms below fit.
 */
private class WebZoomCeiling(private val ceiling: Float) : DynamicZoomSpec {
    override fun DynamicZoomSpecScope.compute(inputs: DynamicZoomSpecInputs): ZoomSpec {
        val unscaled = inputs.unscaledContentSize.width
        val base = if (unscaled > 0f) inputs.scaledContentBounds.width / unscaled else 1f
        return ZoomSpec(
            maximum = ZoomLimit(ceiling * base, OverzoomEffect.Disabled),
            minimum = ZoomLimit(1f, OverzoomEffect.Disabled),
        )
    }
}

/** 图像无法加载 (role status), centred in the stage. */
@Composable
private fun ViewerFailure(modifier: Modifier) {
    val height = windowHeight()
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .widthIn(max = FailureMaxWidth)
                .fillMaxWidth()
                .heightIn(min = height * FAILURE_MIN_HEIGHT_SHARE)
                .semantics { liveRegion = LiveRegionMode.Polite },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.viewer_failed),
                color = ArtVennDesign.colors.getValue("text-secondary"),
                style = ArtVennDesign.type("body"),
                textAlign = TextAlign.Center,
            )
        }
    }
}
