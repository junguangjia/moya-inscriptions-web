package com.artvenn.app.discussion

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.CommentImage
import com.artvenn.model.DiscussionImageIdentity
import com.artvenn.model.DiscussionImageVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Inline pictures are placed using the published UTF-16 offsets in their server order. */
@Composable
internal fun DiscussionBodyWithPhotos(
    commentId: String,
    body: String,
    photos: List<CommentImage>,
    reader: DiscussionReader,
    active: Boolean,
    tapThumbnail: Boolean = false,
    bodyText: @Composable (String) -> Unit,
) {
    if (photos.isEmpty()) {
        bodyText(body)
        return
    }
    val sources = LocalDiscussionSources.current?.value
    if (sources == null) {
        bodyText(body)
        return
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2))) {
        var start = 0
        for ((index, photo) in photos.sortedBy(CommentImage::offset).withIndex()) {
            var offset = photo.offset.coerceIn(start, body.length)
            if (offset > start && offset < body.length && body[offset].isLowSurrogate() && body[offset - 1].isHighSurrogate()) offset--
            if (offset > start) bodyText(body.substring(start, offset))
            // Covering the discussion must not collapse a tall row underneath the saved scroll offset.
            androidx.compose.runtime.key(sources, reader, commentId, photo.id, index) {
                DiscussionPicture(commentId, photo, reader, sources, tapThumbnail, active)
            }
            start = offset
        }
        if (start < body.length) bodyText(body.substring(start))
    }
}

@Composable
private fun DiscussionPicture(
    commentId: String, photo: CommentImage, reader: DiscussionReader, sources: DiscussionSources,
    tapThumbnail: Boolean, active: Boolean,
) {
    var opened by remember(active) { mutableStateOf(false) }
    val label = stringResource(R.string.discussion_view_photo)
    val zoom: () -> Unit = { if (active && reader == sources.identity.value.discussionReader()) opened = true }
    DiscussionBitmap(commentId, photo, reader, sources, DiscussionImageVariant.THUMB, active, zoom.takeIf { tapThumbnail })
    TextButton(enabled = active, onClick = zoom) { Text(label) }
    if (opened && active) {
        AlertDialog(
            onDismissRequest = { opened = false },
            title = { Text(label) },
            text = { DiscussionBitmap(commentId, photo, reader, sources, DiscussionImageVariant.DISPLAY, active) },
            confirmButton = { TextButton(onClick = { opened = false }) { Text(stringResource(R.string.dialog_cancel)) } },
        )
    }
}

@Composable
private fun DiscussionBitmap(
    commentId: String,
    photo: CommentImage,
    reader: DiscussionReader,
    sources: DiscussionSources,
    variant: DiscussionImageVariant,
    active: Boolean,
    onOpen: (() -> Unit)? = null,
) {
    var bitmap by remember(reader, commentId, photo.id, variant) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(reader, commentId, photo.id, variant) { mutableStateOf(false) }
    var attempt by remember(reader, commentId, photo.id, variant) { mutableStateOf(0) }
    LaunchedEffect(reader, commentId, photo.id, variant, attempt, active) {
        if (!active || bitmap != null || failed || reader != sources.identity.value.discussionReader()) return@LaunchedEffect
        try {
            val image = DiscussionImageIdentity(commentId, photo.id, variant)
            val bytes = sources.readPhoto(reader, image)
            bitmap = try {
                boundedBitmap(bytes, if (variant == DiscussionImageVariant.THUMB) 360 else 1400)
            } finally {
                bytes.fill(0)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }
    val current = bitmap
    when {
        current != null -> Box(Modifier.fillMaxWidth().heightIn(max = if (variant == DiscussionImageVariant.THUMB) 130.dp else 480.dp)) {
            val shown = remember(current) { current.asImageBitmap() }
            val tap = if (!active || onOpen == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onOpen)
            Image(shown, stringResource(R.string.discussion_view_photo), Modifier.align(Alignment.Center).then(tap),
                contentScale = ContentScale.Fit)
        }
        failed -> TextButton(enabled = active, onClick = { failed = false; attempt++ }) {
            Text(stringResource(R.string.discussion_photo_retry))
        }
        else -> Text(stringResource(R.string.loading), Modifier.padding(ArtVennDesign.spacing.getValue(2)))
    }
}

private suspend fun boundedBitmap(bytes: ByteArray, maxSide: Int): Bitmap = withContext(Dispatchers.Default) {
    val sizes = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, sizes)
    require(sizes.outWidth in 1..8192 && sizes.outHeight in 1..8192)
    var sample = 1
    while ((maxOf(sizes.outWidth, sizes.outHeight) + sample - 1) / sample > maxSide) sample *= 2
    requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
        inSampleSize = sample
    }))
}
