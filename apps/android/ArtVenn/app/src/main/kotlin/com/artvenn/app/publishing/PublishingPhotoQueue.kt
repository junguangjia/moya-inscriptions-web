package com.artvenn.app.publishing

import com.artvenn.model.PublishingComponentRole
import com.artvenn.model.PublishingComponentState
import com.artvenn.model.PublishingContentItem
import com.artvenn.model.PublishingEdit
import com.artvenn.model.PublishingItemKind
import com.artvenn.model.PublishingMediaComponent
import com.artvenn.model.PublishingMediaItem
import com.artvenn.model.PublishingMediaProgress
import com.artvenn.model.PublishingMediaState
import com.artvenn.model.PublishingProcessingPhase
import com.artvenn.model.PublishingQuality
import kotlinx.serialization.Serializable

@Serializable
internal enum class PublishingPhotoPhase { PREPARED, UNCONFIRMED, PROCESSING, READY, FAILED }

@Serializable
internal data class PublishingComponentTransfer(
    val componentId: String? = null,
    val attemptId: String? = null,
    val resetId: String? = null,
)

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
    val highResolutionPending: Boolean = false,
    val fromClipboard: Boolean = false,
    val directRequestId: String? = null,
    val directTaskId: String? = null,
    val motionTransfer: PublishingComponentTransfer = PublishingComponentTransfer(),
) {
    val qualityMode: PublishingQuality get() =
        if (prepared.originalType != null) PublishingQuality.ORIGINAL else PublishingQuality.STANDARD
    val kind: PublishingItemKind get() =
        if (!fromClipboard && (prepared.motionPhoto != null || prepared.liveMotion != null)) PublishingItemKind.LIVE
        else PublishingItemKind.STATIC
    val componentRole: PublishingComponentRole get() =
        if (kind == PublishingItemKind.LIVE && prepared.motionPhoto != null) PublishingComponentRole.PACKAGE
        else PublishingComponentRole.STILL
    val hasMotionComponent: Boolean get() = kind == PublishingItemKind.LIVE && prepared.liveMotion != null
    val totalLength: Long get() = prepared.length + (prepared.liveMotion?.length?.takeIf { hasMotionComponent } ?: 0)
    val key: String get() = prepared.key
    val needsProgress: Boolean get() = cancelId == null &&
        (phase == PublishingPhotoPhase.PROCESSING || phase == PublishingPhotoPhase.READY && highResolutionPending)

    fun component(item: PublishingMediaItem): PublishingMediaComponent {
        check(itemId == null || item.id == itemId)
        check(item.kind == kind && item.qualityMode == qualityMode)
        check(item.components.size == if (hasMotionComponent) 2 else 1)
        val component = checkNotNull(item.components.singleOrNull { it.role == componentRole })
        check(component.byteSize == prepared.length)
        check(componentId == null || component.id == componentId)
        return component
    }

    fun motionComponent(item: PublishingMediaItem): PublishingMediaComponent {
        check(hasMotionComponent)
        val motion = checkNotNull(item.components.singleOrNull { it.role == PublishingComponentRole.MOTION })
        check(motion.byteSize == requireNotNull(prepared.liveMotion).length)
        check(motionTransfer.componentId == null || motion.id == motionTransfer.componentId)
        return motion
    }

    fun observe(item: PublishingMediaItem): LocalPublishingPhoto {
        val component = component(item)
        val motion = if (hasMotionComponent) motionComponent(item) else null
        val hasBytes = component.hasBytes() && (motion == null || motion.hasBytes())
        val canSend = component.state == PublishingComponentState.AWAITING || motion?.state == PublishingComponentState.AWAITING
        val receiving = component.state == PublishingComponentState.RECEIVING || motion?.state == PublishingComponentState.RECEIVING
        val phase = when {
            item.state == PublishingMediaState.READY && hasBytes -> PublishingPhotoPhase.READY
            item.state == PublishingMediaState.FAILED || item.state == PublishingMediaState.PURGED ||
                item.state == PublishingMediaState.CANCELLED -> PublishingPhotoPhase.FAILED
            hasBytes || item.state == PublishingMediaState.PROCESSING -> PublishingPhotoPhase.PROCESSING
            receiving -> PublishingPhotoPhase.UNCONFIRMED
            canSend -> PublishingPhotoPhase.PREPARED
            else -> PublishingPhotoPhase.UNCONFIRMED
        }
        val confirmedBoundary = component.state == PublishingComponentState.AWAITING || component.hasBytes()
        val confirmedMotion = motion?.state == PublishingComponentState.AWAITING || motion?.hasBytes() == true
        return copy(
            itemId = item.id, componentId = component.id, phase = phase,
            attemptId = attemptId.takeUnless { confirmedBoundary },
            resetId = resetId.takeUnless { confirmedBoundary },
            directRequestId = directRequestId.takeUnless { hasBytes },
            directTaskId = directTaskId.takeUnless { hasBytes },
            motionTransfer = if (motion == null) motionTransfer else motionTransfer.copy(
                componentId = motion.id,
                attemptId = motionTransfer.attemptId.takeUnless { confirmedMotion },
                resetId = motionTransfer.resetId.takeUnless { confirmedMotion },
            ),
            highResolutionPending = phase == PublishingPhotoPhase.READY &&
                (highResolutionPending || this.phase != PublishingPhotoPhase.READY),
        )
    }

    fun observe(progress: PublishingMediaProgress): LocalPublishingPhoto = observe(progress.item).copy(
        highResolutionPending = when (progress.processing.highResolutionStatus) {
            PublishingProcessingPhase.WAITING, PublishingProcessingPhase.QUEUED,
            PublishingProcessingPhase.PROCESSING -> true
            else -> false
        },
    )

    fun contentItem(): PublishingContentItem {
        check(phase == PublishingPhotoPhase.READY)
        return PublishingContentItem(
            key, requireNotNull(itemId), kind, qualityMode, edit,
            origin = "clipboard".takeIf { fromClipboard },
        )
    }

    override fun toString(): String = "LocalPublishingPhoto"
}

internal fun PublishingMediaComponent.hasBytes(): Boolean =
    state == PublishingComponentState.RECEIVED || state == PublishingComponentState.VERIFIED
