package com.artvenn.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

public const val PUBLISHING_DIRECT_SMALL_PART_BYTES: Long = 1024L * 1024
public const val PUBLISHING_DIRECT_PART_BYTES: Long = 8L * 1024 * 1024
public const val PUBLISHING_DIRECT_MAX_PARTS: Int = 512
public const val PUBLISHING_DIRECT_MAX_BYTES: Long = PUBLISHING_DIRECT_PART_BYTES * PUBLISHING_DIRECT_MAX_PARTS

private val DIRECT_UPLOAD_ID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")
private fun requireDirectUploadId(value: String) = require(DIRECT_UPLOAD_ID.matches(value))

@Serializable
public enum class OriginalStillType(public val wire: String) {
    @SerialName("image/jpeg") JPEG("image/jpeg"),
    @SerialName("image/png") PNG("image/png"),
    @SerialName("image/webp") WEBP("image/webp"),
    @SerialName("image/heic") HEIC("image/heic"),
    @SerialName("image/heif") HEIF("image/heif"),
}

public data class RegisterOriginalImage(
    public val requestId: String,
    public val holder: PublishingHolder,
    public val byteSize: Long,
    public val contentType: OriginalStillType,
    public val fromClipboard: Boolean = false,
) {
    init {
        requireRequestIdentity(requestId)
        require(byteSize in 1..PUBLISHING_DIRECT_MAX_BYTES)
    }
}

public data class RegisterOriginalMotionPhoto(
    public val requestId: String,
    public val holder: PublishingHolder,
    public val byteSize: Long,
    public val contentType: OriginalStillType,
    public val stillTimeMs: Int?,
) {
    init {
        requireRequestIdentity(requestId)
        require(byteSize in 1..PUBLISHING_DIRECT_MAX_BYTES)
        require(contentType in setOf(OriginalStillType.JPEG, OriginalStillType.HEIC, OriginalStillType.HEIF))
        require(stillTimeMs == null || stillTimeMs in 0..60_000)
    }
}

@Serializable
public enum class OriginalMotionType(public val wire: String) {
    @SerialName("video/mp4") MP4("video/mp4"),
    @SerialName("video/quicktime") QUICKTIME("video/quicktime"),
}

public data class RegisterOriginalAppleLivePhoto(
    public val requestId: String,
    public val holder: PublishingHolder,
    public val stillBytes: Long,
    public val stillType: OriginalStillType,
    public val motionBytes: Long,
    public val motionType: OriginalMotionType,
    public val identifierSha256: String,
    public val stillTimeMs: Int? = null,
) {
    init {
        requireRequestIdentity(requestId)
        require(stillBytes in 1..PUBLISHING_DIRECT_MAX_BYTES)
        require(motionBytes in 1..(PUBLISHING_DIRECT_MAX_BYTES - stillBytes))
        require(stillType in setOf(OriginalStillType.JPEG, OriginalStillType.HEIC, OriginalStillType.HEIF))
        require(identifierSha256.matches(Regex("^[0-9a-f]{64}$")))
        require(stillTimeMs == null || stillTimeMs in 0..60_000)
    }
}

@Serializable
internal data class WireRegisterOriginal(
    val requestId: String,
    val holder: PublishingHolder,
    val kind: PublishingItemKind,
    val qualityMode: PublishingQuality,
    val components: List<WireOriginalComponent>,
    val metadata: WireClipboardMetadata? = null,
    val clientPairing: WireMotionPhotoPairing? = null,
)

@Serializable
internal data class WireMotionPhotoPairing(
    val method: String,
    val stillTimeMs: Int? = null,
    val identifierSha256: String? = null,
)

@Serializable
internal data class WireOriginalComponent(val role: String, val byteSize: Long, val contentType: String)

@Serializable
public data class PublishingDirectCapabilities(
    public val available: Boolean,
    public val preferredPartBytes: Long? = null,
) {
    // Omit the preference for older services, unfamiliar plans and files that need more than 512 small parts.
    public fun preferredPartBytesFor(byteSize: Long): Long? = preferredPartBytes?.takeIf {
        available && it == PUBLISHING_DIRECT_SMALL_PART_BYTES && byteSize in 1..(it * PUBLISHING_DIRECT_MAX_PARTS)
    }
}

@Serializable
public data class StartPublishingDirectUpload(
    public val requestId: String,
    public val byteSize: Long,
    public val sha256: String,
    public val preferredPartBytes: Long? = null,
) {
    init {
        requireDirectUploadId(requestId)
        require(byteSize in 1..PUBLISHING_DIRECT_MAX_BYTES)
        require(sha256.matches(Regex("^[0-9a-f]{64}$")))
        require(preferredPartBytes == null || preferredPartBytes == PUBLISHING_DIRECT_SMALL_PART_BYTES)
    }
}

@Serializable
public data class SignPublishingDirectPart(public val taskId: String, public val partNumber: Int) {
    init {
        requireDirectUploadId(taskId)
        require(partNumber in 1..PUBLISHING_DIRECT_MAX_PARTS)
    }
}

@Serializable
public data class CompletePublishingDirectUpload(public val taskId: String) {
    init { requireDirectUploadId(taskId) }
}

@Serializable
public data class PublishingSignedPart(public val url: String, public val expiresAt: String) {
    init {
        require(url.length in 1..8192)
        requirePublishedOffsetDateTime(expiresAt)
    }

    override fun toString(): String = "PublishingSignedPart"
}

public sealed interface PublishingDirectStatus {
    @Serializable
    public data class Open(
        public val taskId: String,
        public val partBytes: Long,
        public val partCount: Int,
        public val receivedParts: List<Int>,
    ) : PublishingDirectStatus {
        init {
            requireDirectUploadId(taskId)
            require(partBytes == PUBLISHING_DIRECT_PART_BYTES || partBytes == PUBLISHING_DIRECT_SMALL_PART_BYTES)
            require(partCount in 1..PUBLISHING_DIRECT_MAX_PARTS)
            require(receivedParts.size <= partCount && receivedParts.toSet().size == receivedParts.size)
            require(receivedParts.all { it in 1..partCount })
        }
    }

    @Serializable
    public data class Finalizing(public val taskId: String) : PublishingDirectStatus {
        init { requireDirectUploadId(taskId) }
    }

    @Serializable
    public data class Committed(public val result: PublishingUploadReceipt) : PublishingDirectStatus
}
