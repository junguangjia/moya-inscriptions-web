package com.artvenn.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private val MEDIA_ITEM_ID = Regex("^media-item-[0-9a-f]{32}$")
private val MEDIA_COMPONENT_ID = Regex("^media-component-[0-9a-f]{32}$")
private val HEX_SHA256 = Regex("^[0-9a-f]{64}$")
private const val SAFE_BYTES = 9_007_199_254_740_991L

public fun isPublishingMediaItemId(value: String): Boolean = MEDIA_ITEM_ID.matches(value)

public fun isPublishingMediaComponentId(value: String): Boolean = MEDIA_COMPONENT_ID.matches(value)

@Serializable
public enum class PublishingMediaPurpose {
    @SerialName("content") CONTENT,
    @SerialName("comment") COMMENT,
    @SerialName("feedback") FEEDBACK,
}

@Serializable
public enum class StandardStillType(public val wire: String) {
    @SerialName("image/jpeg") JPEG("image/jpeg"),
    @SerialName("image/png") PNG("image/png"),
    @SerialName("image/webp") WEBP("image/webp"),
}

@Serializable
public enum class StandardStillOutcome {
    @SerialName("retained") RETAINED,
    @SerialName("optimized") OPTIMIZED,
}

@Serializable
public enum class PublishingComponentRole(public val wire: String?) {
    @SerialName("still") STILL("still"),
    @SerialName("motion") MOTION("motion"),
    @SerialName("package") PACKAGE("package"),
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN(null),
}

@Serializable
public enum class PublishingComponentState {
    @SerialName("awaiting") AWAITING,
    @SerialName("receiving") RECEIVING,
    @SerialName("received") RECEIVED,
    @SerialName("verified") VERIFIED,
    @SerialName("rejected") REJECTED,
    @SerialName("cancelled") CANCELLED,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class PublishingMediaComponent(
    public val id: String,
    public val role: PublishingComponentRole,
    public val state: PublishingComponentState,
    public val byteSize: Long,
    public val receivedBytes: Long,
) {
    init {
        require(isPublishingMediaComponentId(id))
        require(byteSize in 1..SAFE_BYTES && receivedBytes in 0..SAFE_BYTES)
    }
}

@Serializable
public enum class PublishingMediaState {
    @SerialName("awaiting_upload") AWAITING_UPLOAD,
    @SerialName("processing") PROCESSING,
    @SerialName("ready") READY,
    @SerialName("failed") FAILED,
    @SerialName("cancelled") CANCELLED,
    @SerialName("purged") PURGED,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

/** Still paths already returned to the owner of a publishing item. */
@Serializable
public data class PublishingStillSources(
    public val thumbSrc: String,
    public val displaySrc: String,
) {
    override fun toString(): String = "PublishingStillSources"
}

@Serializable
public data class PublishingStillPresentation(public val width: Int, public val height: Int) {
    init { require(width > 0 && height > 0) }
}

@Serializable
public data class PublishingMediaItem(
    public val id: String,
    public val kind: PublishingItemKind,
    public val qualityMode: PublishingQuality,
    public val state: PublishingMediaState,
    public val failureCode: String?,
    public val components: List<PublishingMediaComponent>,
    public val media: PublishingStillSources? = null,
    public val presentation: PublishingStillPresentation? = null,
) {
    init {
        require(isPublishingMediaItemId(id) && components.size <= 2)
        require(components.map { it.role }.distinct().size == components.size)
    }

    override fun toString(): String = "PublishingMediaItem"
}

@Serializable
public enum class PublishingProcessingPhase {
    @SerialName("waiting") WAITING,
    @SerialName("queued") QUEUED,
    @SerialName("processing") PROCESSING,
    @SerialName("ready") READY,
    @SerialName("failed") FAILED,
    @SerialName("not_required") NOT_REQUIRED,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class PublishingProcessing(
    public val previewStatus: PublishingProcessingPhase,
    public val highResolutionStatus: PublishingProcessingPhase,
    public val completedRenditions: Long,
) {
    init { require(completedRenditions in 0..SAFE_BYTES) }
}

@Serializable
public data class PublishingMediaProgress(public val item: PublishingMediaItem, public val processing: PublishingProcessing)

@Serializable
public data class PublishingUploadReceipt(
    public val componentId: String,
    public val receivedBytes: Long,
    public val sha256: String,
    public val item: PublishingMediaItem,
) {
    init {
        require(isPublishingMediaComponentId(componentId) && receivedBytes in 1..SAFE_BYTES && HEX_SHA256.matches(sha256))
    }
}

/** A single static Standard component. Motion import and Original are separate product scopes. */
@Serializable
public data class RegisterStandardImage(
    public val requestId: String,
    public val holder: PublishingHolder,
    public val byteSize: Long,
    public val contentType: StandardStillType,
    public val standardOutcome: StandardStillOutcome,
    public val purpose: PublishingMediaPurpose = PublishingMediaPurpose.CONTENT,
    public val fromClipboard: Boolean = false,
) {
    init {
        requireRequestIdentity(requestId)
        require(byteSize in 1..SAFE_BYTES)
        require(purpose == PublishingMediaPurpose.CONTENT || holder.sessionId != null)
        require(!fromClipboard || purpose == PublishingMediaPurpose.CONTENT)
    }
}

@Serializable
internal data class WireStandardComponent(
    val byteSize: Long,
    val contentType: StandardStillType,
    val standardOutcome: StandardStillOutcome,
    val role: String,
)

@Serializable
internal data class WireRegisterStandard(
    val requestId: String,
    val holder: PublishingHolder,
    val kind: PublishingItemKind,
    val qualityMode: PublishingQuality,
    val processingProfile: String,
    val purpose: PublishingMediaPurpose,
    val components: List<WireStandardComponent>,
    val metadata: WireClipboardMetadata? = null,
)

public data class RegisterStandardLivePhoto(
    public val requestId: String,
    public val holder: PublishingHolder,
    public val stillBytes: Long,
    public val stillType: StandardStillType,
    public val stillOutcome: StandardStillOutcome,
    public val motionBytes: Long,
    public val identifierSha256: String?,
    public val stillTimeMs: Int?,
) {
    init {
        requireRequestIdentity(requestId)
        require(stillBytes in 1..SAFE_BYTES && motionBytes in 1..SAFE_BYTES)
        require(identifierSha256 == null || HEX_SHA256.matches(identifierSha256))
        require(stillTimeMs == null || stillTimeMs in 0..60_000)
    }
}

@Serializable
internal data class WireRegisterStandardLivePhoto(
    val requestId: String,
    val holder: PublishingHolder,
    val kind: PublishingItemKind,
    val qualityMode: PublishingQuality,
    val processingProfile: String,
    val components: List<WireStandardLiveComponent>,
    val clientPairing: WireMotionPhotoPairing,
)

@Serializable
internal data class WireStandardLiveComponent(
    val role: String,
    val byteSize: Long,
    val contentType: String,
    val standardOutcome: StandardStillOutcome,
)

@Serializable
internal data class WireClipboardMetadata(
    val provenance: WireClipboardProvenance,
    val values: Map<String, String>,
)

@Serializable
internal data class WireClipboardProvenance(
    val source: String,
    val parser: String,
    val status: String,
    val clientSource: String,
)

@Serializable
public data class ResetPublishingComponent(public val requestId: String, public val expectedAttempt: String) {
    init {
        requireRequestIdentity(requestId)
        requireRequestIdentity(expectedAttempt)
    }

    override fun toString(): String = "ResetPublishingComponent"
}
