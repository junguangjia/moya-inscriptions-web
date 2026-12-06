package com.artvenn.app.feedback

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.app.settings.SettingsAction
import com.artvenn.app.settings.SettingsError
import com.artvenn.app.settings.SettingsHelp
import com.artvenn.designsystem.ArtVennDesign

@Composable
internal fun FeedbackPhotoPanel(state: FeedbackPhotoState, model: FeedbackPhotos, enabled: Boolean) {
    val spacing = ArtVennDesign.spacing
    val colors = ArtVennDesign.colors
    var picking by remember { mutableStateOf(false) }
    var pickerFailed by remember { mutableStateOf(false) }
    val canEdit = enabled && !state.busy && !picking
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(model.use.limit)) { uris ->
        val allowed = picking && enabled
        picking = false
        if (allowed && uris.isNotEmpty()) model.add(uris)
    }
    val isComment = model.use == StandardAttachmentUse.COMMENT
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.getValue(3))) {
        Text(
            stringResource(if (isComment) R.string.discussion_images else R.string.feedback_optional_images),
            Modifier.semantics { heading() }, style = ArtVennDesign.type("body").copy(fontWeight = FontWeight.SemiBold),
            color = colors.getValue("text-primary"),
        )
        SettingsHelp(stringResource(if (isComment) R.string.discussion_image_limits else R.string.feedback_private_image_limits))
        SettingsAction(
            stringResource(if (picking) R.string.feedback_picking_images else R.string.feedback_image_pick),
            canEdit && state.items.size < model.use.limit,
            onClick = {
                picking = true
                pickerFailed = false
                try {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                } catch (_: Exception) {
                    picking = false
                    pickerFailed = true
                }
            },
        )
        if (state.leaseProblem && state.items.isNotEmpty()) {
            SettingsHelp(stringResource(R.string.feedback_resume_image_help))
            SettingsAction(stringResource(R.string.feedback_image_reconnect), canEdit, model::renew)
        }
        for ((rowIndex, items) in state.items.chunked(3).withIndex()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3))) {
                items.forEachIndexed { columnIndex, photo ->
                    key(photo.local.key) {
                        FeedbackPhotoTile(photo, rowIndex * 3 + columnIndex + 1, model, canEdit, Modifier.weight(1f))
                    }
                }
                repeat(3 - items.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        if (state.failed || pickerFailed) SettingsError(stringResource(R.string.feedback_image_failed))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FeedbackPhotoTile(photo: FeedbackPhoto, number: Int, model: FeedbackPhotos, enabled: Boolean, modifier: Modifier) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val title = stringResource(R.string.feedback_image_position, number)
    val thumbnail by produceState<Bitmap?>(null, photo.local.key) { value = model.thumbnail(photo) }
    val label = when {
        photo.cancel != null -> R.string.feedback_image_removal_pending
        photo.stage == FeedbackPhotoStage.READY -> R.string.feedback_image_ready
        photo.stage == FeedbackPhotoStage.RETRY -> R.string.feedback_image_retry_status
        else -> R.string.feedback_image_preparing
    }
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("md"))
    Column(modifier, verticalArrangement = Arrangement.spacedBy(space.getValue(2))) {
        Box(
            Modifier.fillMaxWidth().height(100.dp).clip(shape).background(colors.getValue("background-surface"))
                .border(1.dp, colors.getValue("border-subtle"), shape),
            contentAlignment = Alignment.Center,
        ) {
            thumbnail?.let { Image(it.asImageBitmap(), title, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                ?: Text(title, style = ArtVennDesign.type("body-small"), textAlign = TextAlign.Center,
                    color = colors.getValue("text-secondary"))
        }
        Text(stringResource(label), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = ArtVennDesign.type("caption"), color = colors.getValue("text-secondary"))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(space.getValue(1))) {
            if (photo.cancel == null && photo.stage in listOf(FeedbackPhotoStage.WAITING, FeedbackPhotoStage.RETRY)) {
                SettingsAction(
                    stringResource(R.string.retry), enabled, { model.retry(photo.local.key) },
                    description = stringResource(R.string.feedback_retry_image_position, number),
                )
            }
            SettingsAction(
                stringResource(R.string.feedback_image_remove), enabled && photo.cancel == null, { model.remove(photo.local.key) },
                description = stringResource(R.string.feedback_remove_image_position, number),
            )
        }
    }
}
