package com.artvenn.app.feedback

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.app.messages.MessageStatus
import com.artvenn.app.settings.SettingsAction
import com.artvenn.app.settings.SettingsGroup
import com.artvenn.designsystem.ArtVennDesign

@Composable
internal fun FeedbackPhotoPanel(state: FeedbackPhotoState, model: FeedbackPhotos, enabled: Boolean) {
    val spacing = ArtVennDesign.spacing
    var picking by remember { mutableStateOf(false) }
    var pickerFailed by remember { mutableStateOf(false) }
    val canEdit = enabled && !state.busy && !picking
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        val allowed = picking && enabled
        picking = false
        if (allowed && uri != null) model.add(uri)
    }
    val isComment = model.use == StandardAttachmentUse.COMMENT
    SettingsGroup(stringResource(if (isComment) R.string.discussion_images else R.string.feedback_images)) {
        MessageStatus(stringResource(if (isComment) R.string.discussion_image_limits else R.string.feedback_image_limits))
        state.items.forEachIndexed { index, photo ->
            key(photo.local.key) {
                val title = stringResource(R.string.feedback_image_position, index + 1)
                val thumbnail by produceState<Bitmap?>(null, photo.local.key) { value = model.thumbnail(photo) }
                val label = when {
                    photo.cancel != null -> R.string.feedback_image_removal_pending
                    photo.stage == FeedbackPhotoStage.READY -> R.string.feedback_image_ready
                    photo.stage == FeedbackPhotoStage.RETRY -> R.string.feedback_image_retry_status
                    else -> R.string.feedback_image_preparing
                }
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3)), verticalAlignment = Alignment.CenterVertically) {
                    thumbnail?.let { Image(it.asImageBitmap(), title, Modifier.size(48.dp), contentScale = ContentScale.Crop) }
                    Column {
                        MessageStatus(title)
                        MessageStatus(stringResource(label))
                        Row(horizontalArrangement = Arrangement.spacedBy(spacing.getValue(2))) {
                            if (photo.cancel == null && photo.stage in listOf(FeedbackPhotoStage.WAITING, FeedbackPhotoStage.RETRY)) {
                                SettingsAction(stringResource(R.string.retry), canEdit, { model.retry(photo.local.key) })
                            }
                            SettingsAction(stringResource(R.string.feedback_image_remove), canEdit, { model.remove(photo.local.key) })
                        }
                    }
                }
            }
        }
        if (state.items.size < model.use.limit) {
            SettingsAction(stringResource(R.string.feedback_image_pick), canEdit, {
                picking = true
                pickerFailed = false
                try {
                    picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
                } catch (_: Exception) {
                    picking = false
                    pickerFailed = true
                }
            })
        }
        if (state.leaseProblem && state.items.isNotEmpty()) {
            SettingsAction(stringResource(R.string.feedback_image_reconnect), canEdit, model::renew)
        }
        if (state.failed || pickerFailed) MessageStatus(stringResource(R.string.feedback_image_failed))
    }
}
