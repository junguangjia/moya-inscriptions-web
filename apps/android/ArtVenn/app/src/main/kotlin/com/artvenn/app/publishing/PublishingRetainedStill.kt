package com.artvenn.app.publishing

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import com.artvenn.app.R
import com.artvenn.app.media.LocalImagePipeline
import com.artvenn.app.media.OwnerWorkImage
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.PublishingContentItem
import com.artvenn.model.PublishingCrop
import com.artvenn.model.PublishingEdit
import com.artvenn.model.PublishingFeedFit
import com.artvenn.model.PublishingMediaItem
import com.artvenn.model.PublishingMediaState
import com.artvenn.model.PublishingQuality
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val publishingStillPath = Regex("^/api/community/publishing/media/(media-item-[0-9a-f]{32})/(thumb|display)/(?:base|[0-9a-f]{32})$")
private val legacyStillPath = Regex("^/api/community/media/(user-media-[0-9a-f]{32})$")

internal fun retainedStillSource(
    actor: PublishingActor,
    entry: PublishingContentItem,
    media: PublishingMediaItem,
    thumbnail: Boolean,
): OwnerWorkImage? {
    if (entry.itemId != media.id || media.state != PublishingMediaState.READY ||
        entry.qualityMode != media.qualityMode || entry.kind != media.kind
    ) return null
    val stills = media.media ?: return null
    val role = if (thumbnail) "thumb" else "display"
    val path = if (thumbnail) stills.thumbSrc else stills.displaySrc
    val legacyId = legacyStillPath.matchEntire(path)?.groupValues?.get(1)
    val identity = if (media.qualityMode == PublishingQuality.LEGACY) {
        legacyId ?: return null
    } else {
        val match = publishingStillPath.matchEntire(path) ?: return null
        if (match.groupValues[1] != media.id || match.groupValues[2] != role) return null
        media.id
    }
    return OwnerWorkImage(path, identity, actor.id, actor.revision)
}

internal sealed interface RetainedStill {
    data object Loading : RetainedStill
    data object Unavailable : RetainedStill
    data class Ready(val image: ImageBitmap, val sourceSize: StandardPhotoSize) : RetainedStill
}

/** Reads a still only from the existing owner relay and keeps the decoded pixels in this screen. */
@Composable
internal fun rememberPublishingRetainedStill(
    entry: PublishingContentItem,
    actor: PublishingActor,
    model: PublishingModel,
    thumbnail: Boolean = false,
): RetainedStill {
    val context = LocalContext.current
    val pipeline = LocalImagePipeline.current?.value
    val still by produceState<RetainedStill>(
        RetainedStill.Loading, actor, entry.itemId, entry.qualityMode, entry.kind, pipeline, thumbnail,
    ) {
        value = RetainedStill.Loading
        val id = entry.itemId
        if (id == null || pipeline == null) {
            value = RetainedStill.Unavailable
            return@produceState
        }
        value = try {
            val media = model.retainedMedia(actor, id)
            val authorized = media?.let { retainedStillSource(actor, entry, it, thumbnail) }
            if (authorized == null) RetainedStill.Unavailable else {
                val request = ImageRequest.Builder(context)
                    .data(authorized)
                    .size(if (thumbnail) 160 else 1_280)
                    .memoryCachePolicy(CachePolicy.DISABLED)
                    .diskCachePolicy(CachePolicy.DISABLED)
                    .build()
                val result = pipeline.imageLoader.execute(request) as? SuccessResult
                if (result == null) RetainedStill.Unavailable else {
                    val decoded = withContext(Dispatchers.Default) { result.image.toBitmap().asImageBitmap() }
                    RetainedStill.Ready(
                        decoded,
                        media.presentation?.let { StandardPhotoSize(it.width, it.height) }
                            ?: StandardPhotoSize(decoded.width, decoded.height),
                    )
                }
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            RetainedStill.Unavailable
        }
    }
    return still
}

@Composable
internal fun PublishingRetainedStill(
    entry: PublishingContentItem,
    actor: PublishingActor,
    model: PublishingModel,
    height: Dp,
    thumbnail: Boolean = false,
    stageRatio: Double? = null,
    showCaption: Boolean = true,
    darkStage: Boolean = false,
) {
    val still = rememberPublishingRetainedStill(entry, actor, model, thumbnail)
    when (val current = still) {
        is RetainedStill.Ready -> {
            val size = current.sourceSize
            PublishingCropPreview(current.image, size, entry.edit.rotation,
                retainedPreviewCrop(size, entry.edit, stageRatio), height = height, stageRatio = stageRatio)
        }
        RetainedStill.Loading, RetainedStill.Unavailable -> {
            val label = stringResource(if (still == RetainedStill.Loading) R.string.publishing_web_photo_loading
                else R.string.publishing_retained_image_unavailable)
            if (!showCaption) Box(Modifier.fillMaxSize().semantics { stateDescription = label })
            else if (darkStage) Text(label, style = ArtVennDesign.type("caption"), color = ArtVennDesign.colors.getValue("paper-light"))
            else PublishingCaption(label)
        }
    }
}

@Composable
internal fun rememberPublishingAlbumStageRatio(
    journal: PublishingJournal,
    actor: PublishingActor,
    model: PublishingModel,
): Double = when (val first = journal.album.firstOrNull()) {
    is PublishingAlbumPhoto.Local -> first.photo.editedHeightRatio.coerceIn(1.0, 1.25)
    is PublishingAlbumPhoto.Retained -> {
        val itemId = first.item.itemId
        val size by produceState<StandardPhotoSize?>(null, actor, itemId) {
            value = null
            val presentation = itemId?.let { model.retainedMedia(actor, it)?.presentation }
            value = presentation?.let { StandardPhotoSize(it.width, it.height) }
        }
        size?.let { publishingEditedHeightRatio(it, first.item.edit).coerceIn(1.0, 1.25) } ?: 1.0
    }
    null -> 1.0
}

internal fun retainedPreviewCrop(size: StandardPhotoSize, edit: PublishingEdit, stageRatio: Double?): PublishingCrop? {
    val feed = edit.effectivePublishingFeed()
    if (stageRatio == null || feed.fit != PublishingFeedFit.COVER) return edit.crop
    val ratio = publishingEditedHeightRatio(size, edit)
    if (ratio <= stageRatio + 0.001) return edit.crop
    val height = (stageRatio / ratio).coerceIn(0.0, 1.0)
    return composePublishingCrop(edit.crop, PublishingCrop(0.0, (1.0 - height) * (feed.y ?: 0.5), 1.0, height))
}
