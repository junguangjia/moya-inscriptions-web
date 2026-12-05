package com.artvenn.app.publishing

import com.artvenn.model.PublishingComponentRole
import com.artvenn.model.PublishingComponentState
import com.artvenn.model.PublishingContentItem
import com.artvenn.model.PublishingEdit
import com.artvenn.model.PublishingItemKind
import com.artvenn.model.PublishingMediaComponent
import com.artvenn.model.PublishingMediaItem
import com.artvenn.model.PublishingMediaState
import com.artvenn.model.PublishingQuality
import kotlinx.serialization.Serializable

@Serializable
internal enum class PublishingPhotoPhase { PREPARED, UNCONFIRMED, PROCESSING, READY, FAILED }

@Serializable
internal data class LocalPublishingPhoto(
    val prepared: PreparedPublishingPhoto,
    val registerId: String,
    val itemId: String? = null,
    val componentId: String? = null,
    val attemptId: String? = null,
    val resetId: String? = null,
    val cancelId: String? = null,
    val phase: PublishingPhotoPhase = PublishingPhotoPhase.PREPARED,
    val edit: PublishingEdit = PublishingEdit(rotation = 0, crop = null),
) {
    val key: String get() = prepared.key

    fun component(item: PublishingMediaItem): PublishingMediaComponent {
        check(itemId == null || item.id == itemId)
        val component = item.components.single()
        check(item.kind == PublishingItemKind.STATIC && item.qualityMode == PublishingQuality.STANDARD)
        check(component.role == PublishingComponentRole.STILL && component.byteSize == prepared.length)
        check(componentId == null || component.id == componentId)
        return component
    }

    fun observe(item: PublishingMediaItem): LocalPublishingPhoto {
        val component = component(item)
        val hasBytes = component.state == PublishingComponentState.RECEIVED || component.state == PublishingComponentState.VERIFIED
        val phase = when {
            item.state == PublishingMediaState.READY && hasBytes -> PublishingPhotoPhase.READY
            item.state == PublishingMediaState.FAILED || item.state == PublishingMediaState.PURGED ||
                item.state == PublishingMediaState.CANCELLED -> PublishingPhotoPhase.FAILED
            hasBytes || item.state == PublishingMediaState.PROCESSING -> PublishingPhotoPhase.PROCESSING
            component.state == PublishingComponentState.AWAITING -> PublishingPhotoPhase.PREPARED
            else -> PublishingPhotoPhase.UNCONFIRMED
        }
        val confirmedBoundary = component.state == PublishingComponentState.AWAITING || hasBytes
        return copy(
            itemId = item.id, componentId = component.id, phase = phase,
            attemptId = attemptId.takeUnless { confirmedBoundary },
            resetId = resetId.takeUnless { confirmedBoundary },
        )
    }

    fun contentItem(): PublishingContentItem {
        check(phase == PublishingPhotoPhase.READY)
        return PublishingContentItem(
            key, requireNotNull(itemId), PublishingItemKind.STATIC, PublishingQuality.STANDARD, edit,
        )
    }

    override fun toString(): String = "LocalPublishingPhoto"
}
