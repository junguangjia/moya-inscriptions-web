package com.artvenn.app.article

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import com.artvenn.app.R
import com.artvenn.app.feedback.FeedbackPhoto
import com.artvenn.app.feedback.FeedbackPhotoState
import com.artvenn.app.feedback.FeedbackPhotos
import com.artvenn.app.feedback.StandardAttachmentUse
import com.artvenn.app.media.LocalImagePipeline
import com.artvenn.app.publishing.LocalPublishingSources
import com.artvenn.app.publishing.PublishingActor
import com.artvenn.app.publishing.PublishingCaption
import com.artvenn.app.publishing.PublishingCropHandles
import com.artvenn.app.publishing.PublishingCropPreview
import com.artvenn.app.publishing.PublishingGlyph
import com.artvenn.app.publishing.PublishingGlyphView
import com.artvenn.app.publishing.PublishingPhoneFrame
import com.artvenn.app.publishing.PublishingTool
import com.artvenn.app.publishing.StandardPhotoSize
import com.artvenn.app.publishing.fullPublishingCrop
import com.artvenn.app.publishing.publishingActor
import com.artvenn.app.publishing.retainedStillSource
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.ArticleOwnMediaPage
import com.artvenn.model.PublishingContentItem
import com.artvenn.model.PublishingCrop
import com.artvenn.model.PublishingEdit
import com.artvenn.model.PublishingMediaItem
import com.artvenn.model.RequestIdentity
import com.artvenn.model.isPublishingMediaItemId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The library keeps only the current page in composition. Back and insets belong to the editor. */
@Composable
internal fun ArticleMediaPicker(
    actor: PublishingActor,
    read: suspend (String?) -> ArticleOwnMediaPage,
    onSelect: (PublishingMediaItem, Boolean) -> Unit,
    onClose: () -> Unit,
    onCatalog: (() -> Unit)? = null,
    galleryLimit: Int = 1,
    uploadSlots: Int = 20,
    onBatch: ((List<PublishingMediaItem>, Boolean) -> Unit)? = null,
) {
    val limit = if (onBatch == null) 1 else galleryLimit.coerceIn(0, 20)
    val uploadLimit = minOf(limit, uploadSlots)
    val sources = LocalPublishingSources.current?.value
    // A unique visit binds the picker and its result to this insertion. The editor layer
    // keeps the temporary session alive after insertion, across rotations and until exit.
    val visit = rememberSaveable(actor.id, actor.revision) { RequestIdentity.next() }
    var selection by remember(actor, visit) { mutableStateOf(emptyList<PublishingMediaItem>()) }
    var submitted by remember(actor, visit) { mutableStateOf(false) }
    val upload = if (sources?.temporaryPhotos == null || uploadLimit == 0) null else viewModel<FeedbackPhotos>(
        key = "article-image:$visit:${actor.id}:${actor.revision}",
        factory = remember(sources, actor, uploadLimit) {
            viewModelFactory { initializer { FeedbackPhotos(sources, actor, StandardAttachmentUse.CONTENT, uploadLimit) } }
        },
    )
    val state = upload?.state?.collectAsStateWithLifecycle()?.value ?: FeedbackPhotoState()
    val confirmed = sources?.identity?.collectAsStateWithLifecycle()?.value?.publishingActor() == actor
    var pickerFailed by remember(actor) { mutableStateOf(false) }
    val picked = state.items.isNotEmpty()
    val picker = key(actor, visit) {
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            upload?.finishThreadPick(listOfNotNull(uri))
        }
    }
    val batchPicker = if (uploadLimit > 1) key(actor, visit, uploadLimit) {
        rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(uploadLimit)) { uris ->
            // The document picker fallback may ignore the requested maximum. Never truncate a selection.
            pickerFailed = uris.size > uploadLimit
            upload?.finishThreadPick(if (pickerFailed) emptyList() else uris)
        }
    } else null
    val ready = state.readyIds()?.takeIf { it.isNotEmpty() }
    if (ready != null && confirmed && !submitted) {
        LaunchedEffect(upload, ready) {
            upload?.takeContentImages()?.let { images ->
                submitted = true
                if (onBatch != null) onBatch(images, true) else onSelect(images.single(), true)
            }
        }
    }
    var cursors by remember(actor) { mutableStateOf(emptyList<String>()) }
    var retry by remember(actor) { mutableIntStateOf(0) }
    val cursor = cursors.lastOrNull()
    val space = ArtVennDesign.spacing
    key(actor, cursor, retry) {
        var page by remember { mutableStateOf<ArticleOwnMediaPage?>(null) }
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            try {
                page = read(cursor)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            }
        }
        val next = page?.nextCursor?.takeUnless { it in cursors }
        val items = page?.items.orEmpty()
        PublishingPhoneFrame(
            title = stringResource(R.string.publishing_choose_photos),
            backLabel = stringResource(R.string.publishing_back),
            onBack = onClose,
            modifier = Modifier.testTag("article-media-picker"),
            action = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!picked && upload != null && selection.isEmpty()) {
                        PublishingTool(PublishingGlyph.UPLOAD, stringResource(R.string.publishing_upload_photos), {
                            if (upload.beginThreadPick()) {
                                pickerFailed = false
                                try {
                                    val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    if (batchPicker == null) picker.launch(request) else batchPicker.launch(request)
                                } catch (_: Exception) {
                                    pickerFailed = true
                                    upload.finishThreadPick(emptyList())
                                }
                            }
                        }, enabled = confirmed && !state.busy)
                    }
                    if (!picked && (cursors.isNotEmpty() || next != null)) {
                        PublishingTool(PublishingGlyph.LEFT, stringResource(R.string.evidence_prev_page),
                            { cursors = cursors.dropLast(1) }, enabled = cursors.isNotEmpty())
                        PublishingCaption((cursors.size + 1).toString())
                        PublishingTool(PublishingGlyph.RIGHT, stringResource(R.string.evidence_next_page),
                            { if (next != null && next !in cursors) cursors = cursors + next }, enabled = next != null)
                    }
                }
            },
        ) {
            if (!picked && selection.isEmpty() && onCatalog != null) {
                TextButton(onClick = onCatalog, enabled = !state.busy && limit > 0) {
                    Text(stringResource(R.string.article_catalog_source), color = ArtVennDesign.colors.getValue("seal-red"))
                }
            }
            if (!picked && onBatch != null && !state.busy) {
                Row(Modifier.fillMaxWidth().padding(horizontal = space.getValue(4)),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    if (selection.isEmpty()) PublishingCaption(stringResource(R.string.article_batch_limit, limit))
                    else {
                        TextButton(onClick = { selection = emptyList() }) {
                            Text(stringResource(R.string.article_batch_clear))
                        }
                        TextButton(enabled = !submitted && (confirmed || sources == null), onClick = {
                            if (!submitted && selection.size in 1..limit &&
                                (sources == null || sources.identity.value.publishingActor() == actor)) {
                                submitted = true
                                onBatch(selection, false)
                            }
                        }) { Text(stringResource(R.string.article_batch_insert, selection.size)) }
                    }
                }
            }
            if ((pickerFailed || state.failed) && !picked) {
                PublishingCaption(stringResource(if (onBatch != null) R.string.article_batch_rejected
                    else R.string.publishing_photos_failed))
            }
            if (picked && upload != null) {
                if (state.items.size > 1) ArticleBatchPreview(upload, state, confirmed && !submitted)
                else ArticleUploadPreview(upload, state.items.single(), state, confirmed)
            } else if (items.isEmpty() || state.busy) {
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center) {
                    when {
                        failed && !state.busy -> {
                            PublishingCaption(stringResource(R.string.paging_failed))
                            PublishingTool(PublishingGlyph.RETRY, stringResource(R.string.retry), { retry++ })
                        }
                        page == null || state.busy -> {
                            val loading = stringResource(R.string.loading)
                            CircularProgressIndicator(Modifier.size(24.dp).semantics { contentDescription = loading },
                                color = ArtVennDesign.colors.getValue("seal-red"), strokeWidth = 2.dp)
                        }
                        else -> {
                            PublishingGlyphView(PublishingGlyph.PHOTO, Modifier.size(38.dp),
                                ArtVennDesign.colors.getValue("text-tertiary"))
                            Spacer(Modifier.height(space.getValue(2)))
                            PublishingCaption(stringResource(R.string.profile_list_empty))
                        }
                    }
                }
            } else {
                val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("md"))
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(96.dp),
                    modifier = Modifier.fillMaxSize().testTag("article-media-grid"),
                    contentPadding = PaddingValues(space.getValue(3)),
                    horizontalArrangement = Arrangement.spacedBy(space.getValue(1)),
                    verticalArrangement = Arrangement.spacedBy(space.getValue(1)),
                ) {
                    itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                        val position = selection.indexOfFirst { it.id == item.id }
                        val full = position < 0 && selection.size >= limit
                        val order = if (position < 0) null else stringResource(R.string.article_batch_position, position + 1)
                        Box(Modifier.aspectRatio(1f).clip(shape)) {
                            val marker = if (order == null) Modifier else Modifier
                                .border(2.dp, ArtVennDesign.colors.getValue("seal-red"), shape)
                                .semantics { stateDescription = order }
                            ArticleStill(actor, item.id, Modifier.fillMaxSize().then(marker), item,
                                stringResource(R.string.publishing_photo_description, index + 1), { selected ->
                                    if (!submitted && (sources == null || sources.identity.value.publishingActor() == actor)) {
                                        if (onBatch == null) onSelect(selected, false)
                                        else selection = toggleArticleSelection(selection, selected, limit)
                                    }
                                }, selectable = !full)
                            if (position >= 0) ArticleOrderMarker(position + 1, Modifier.align(Alignment.TopEnd))
                        }
                    }
                }
            }
        }
    }
}

internal fun toggleArticleSelection(
    selection: List<PublishingMediaItem>, item: PublishingMediaItem, limit: Int,
): List<PublishingMediaItem> = when {
    selection.any { it.id == item.id } -> selection.filterNot { it.id == item.id }
    selection.size >= limit -> selection
    else -> selection + item
}

@Composable
private fun ArticleOrderMarker(position: Int, modifier: Modifier) {
    val colors = ArtVennDesign.colors
    Box(modifier.padding(4.dp).size(26.dp).background(colors.getValue("seal-red"), CircleShape),
        contentAlignment = Alignment.Center) {
        Text(position.toString(), color = colors.getValue("text-inverse"), style = ArtVennDesign.type("label"))
    }
}

@Composable
private fun ArticleBatchPreview(upload: FeedbackPhotos, state: FeedbackPhotoState, confirmed: Boolean) {
    val keys = state.items.map { it.local.key }
    var retry by remember(upload) { mutableIntStateOf(0) }
    var failed by remember(upload, confirmed, retry) { mutableStateOf(false) }
    val previews by produceState<List<ImageBitmap>?>(null, upload, keys, confirmed, retry) {
        value = null
        if (confirmed) {
            try {
                value = state.items.map { photo -> checkNotNull(upload.thumbnail(photo)).asImageBitmap() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            }
        }
    }
    val space = ArtVennDesign.spacing
    val images = previews
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (images != null && confirmed) {
            LazyVerticalGrid(columns = GridCells.Adaptive(96.dp), modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(space.getValue(3)), horizontalArrangement = Arrangement.spacedBy(space.getValue(2)),
                verticalArrangement = Arrangement.spacedBy(space.getValue(2))) {
                itemsIndexed(images) { index, image ->
                    Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(ArtVennDesign.radii.getValue("md")))
                        .background(ArtVennDesign.colors.getValue("background-muted"))) {
                        Image(image, stringResource(R.string.publishing_photo_description, index + 1), Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit)
                        ArticleOrderMarker(index + 1, Modifier.align(Alignment.TopEnd))
                    }
                }
            }
        } else Spacer(Modifier.weight(1f))
        when {
            failed -> {
                PublishingCaption(stringResource(R.string.media_failed))
                PublishingTool(PublishingGlyph.RETRY, stringResource(R.string.retry), { retry++ })
            }
            state.busy || images == null -> CircularProgressIndicator(Modifier.size(28.dp))
            else -> {
                if (state.failed || state.leaseProblem) PublishingCaption(stringResource(R.string.publishing_photo_failed))
                TextButton(enabled = confirmed, onClick = upload::confirmContentUpload) {
                    Text(stringResource(R.string.article_batch_upload, images.size))
                }
            }
        }
        Spacer(Modifier.height(space.getValue(3)))
    }
}

@Composable
private fun ArticleUploadPreview(
    upload: FeedbackPhotos,
    picked: FeedbackPhoto,
    state: FeedbackPhotoState,
    confirmed: Boolean,
) {
    var unavailable by remember(upload, picked.local.key, confirmed) { mutableStateOf(false) }
    val image by produceState<ImageBitmap?>(null, upload, picked.local.key, confirmed) {
        value = if (!confirmed) null else try {
            upload.thumbnail(picked, maxEdge = 1024)?.asImageBitmap()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        unavailable = confirmed && value == null
    }
    val preview = image
    val retry = state.failed || state.leaseProblem
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f).fillMaxSize(), contentAlignment = Alignment.Center) {
            if (preview != null && confirmed) Image(preview, stringResource(R.string.publishing_photos),
                Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            else PublishingGlyphView(PublishingGlyph.PHOTO, Modifier.size(38.dp),
                ArtVennDesign.colors.getValue("text-tertiary"))
        }
        if (state.busy) {
            val label = stringResource(R.string.publishing_photo_processing)
            CircularProgressIndicator(Modifier.size(32.dp).semantics { contentDescription = label },
                color = ArtVennDesign.colors.getValue("seal-red"), strokeWidth = 2.dp)
        } else {
            if (unavailable) PublishingCaption(stringResource(R.string.media_failed))
            else if (retry) PublishingCaption(stringResource(R.string.publishing_photo_failed))
            PublishingTool(if (retry) PublishingGlyph.RETRY else PublishingGlyph.UPLOAD,
                stringResource(if (retry) R.string.retry else R.string.publishing_upload_photos),
                upload::confirmContentUpload, enabled = confirmed && preview != null, primary = true)
        }
        Spacer(Modifier.height(ArtVennDesign.spacing.getValue(3)))
    }
}

@Composable
internal fun ArticlePhoto(
    actor: PublishingActor,
    itemId: String,
    modifier: Modifier,
    known: PublishingMediaItem? = null,
    crop: PublishingCrop? = null,
    onCrop: ((PublishingCrop) -> Unit)? = null,
    alt: String? = null,
    cover: Boolean = false,
) {
    ArticleStill(actor, itemId, modifier, known, alt?.takeIf(String::isNotBlank)
        ?: stringResource(R.string.publishing_photos), null, crop, onCrop, cover)
}

/** Use the private, account-fenced owner fetcher even for a thumbnail. Never give Coil a raw URL. */
@Composable
private fun ArticleStill(
    actor: PublishingActor,
    itemId: String,
    modifier: Modifier,
    known: PublishingMediaItem?,
    label: String,
    select: ((PublishingMediaItem) -> Unit)?,
    crop: PublishingCrop? = null,
    onCrop: ((PublishingCrop) -> Unit)? = null,
    cover: Boolean = false,
    selectable: Boolean = true,
) {
    val context = LocalContext.current
    val pipeline = LocalImagePipeline.current
    val sources = LocalPublishingSources.current
    val thumbnail = select != null || cover
    // Drop previous pixels synchronously on account revision, reference change or page turn.
    key(actor, itemId, known, thumbnail, pipeline, sources) {
        var image by remember { mutableStateOf<ImageBitmap?>(null) }
        var failed by remember { mutableStateOf(false) }
        var retry by remember { mutableIntStateOf(0) }
        LaunchedEffect(retry) {
            failed = false
            try {
                require(isPublishingMediaItemId(itemId))
                val loader = requireNotNull(pipeline).value.imageLoader
                // A library page already supplies the authorized metadata. Reopening an old draft
                // fetches it only for the individual visible image.
                val media = known ?: requireNotNull(sources).value.item(actor, itemId)
                val entry = PublishingContentItem(itemId, itemId, media.kind, media.qualityMode, PublishingEdit(0, null))
                val authorized = requireNotNull(retainedStillSource(actor, entry, media, thumbnail))
                val request = ImageRequest.Builder(context)
                    .data(authorized)
                    .size(if (thumbnail) 320 else 1280)
                    .memoryCachePolicy(CachePolicy.DISABLED)
                    .diskCachePolicy(CachePolicy.DISABLED)
                    .build()
                val result = loader.execute(request) as? SuccessResult
                if (result == null) failed = true
                else image = withContext(Dispatchers.Default) { result.image.toBitmap().asImageBitmap() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            }
        }
        val pixels = image
        val choose = if (pixels != null && select != null && known != null) {
            Modifier.clickable(enabled = selectable, role = Role.Button) { select(known) }
        } else Modifier
        ArticlePixels(pixels, modifier.then(choose), label, failed, thumbnail, crop, onCrop) { retry++ }
    }
}

@Composable
internal fun ArticlePixels(
    pixels: ImageBitmap?, modifier: Modifier, label: String, failed: Boolean, thumbnail: Boolean,
    crop: PublishingCrop?, onCrop: ((PublishingCrop) -> Unit)?, retry: () -> Unit,
) {
    val colors = ArtVennDesign.colors
    Box(modifier.background(colors.getValue("background-muted")), contentAlignment = Alignment.Center) {
        when {
            pixels != null && !thumbnail && (crop != null || onCrop != null) -> BoxWithConstraints(Modifier.fillMaxSize()) {
                val stage = if (constraints.hasBoundedHeight) maxHeight else 176.dp
                val size = StandardPhotoSize(pixels.width, pixels.height)
                if (onCrop == null) {
                    PublishingCropPreview(pixels, size, 0, crop, height = stage)
                } else {
                    PublishingCropHandles(pixels, size, 0, crop ?: fullPublishingCrop, fixedRatio = false,
                        stageHeight = stage, onCropFinished = onCrop, gesturesEnabled = true)
                }
            }
            pixels != null -> Image(pixels, label, Modifier.fillMaxSize(),
                contentScale = if (thumbnail) ContentScale.Crop else ContentScale.Fit)
            failed -> PublishingTool(PublishingGlyph.RETRY, stringResource(R.string.reading_image_retry, label), retry)
            else -> {
                val loading = stringResource(R.string.publishing_web_photo_loading)
                PublishingGlyphView(PublishingGlyph.PHOTO,
                    Modifier.size(26.dp).semantics { contentDescription = "$label，$loading" },
                    colors.getValue("text-tertiary"))
            }
        }
    }
}
