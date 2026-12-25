package com.artvenn.model

import java.util.Base64
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

public const val MAX_REPORT_EVIDENCE_BYTES: Int = 8 * 1024 * 1024
private const val MAX_BASE64_LENGTH = 11_184_812
private const val MAX_REPORT_TEXT = 10_000
/** Use the same request identity for an unchanged retry after an uncertain result. */
@Serializable
public class CreateCommunityReportRequest private constructor(
    public val kind: CommunityReportKind,
    public val target: CommunityReportTarget,
    public val requestId: String,
    private val reason: CommunityReportReason? = null,
    private val description: String? = null,
    private val sourceCaseId: String? = null,
    private val claimantName: String? = null,
    private val contact: String? = null,
    private val rightsBasis: String? = null,
) {
    init {
        requireRequestIdentity(requestId)
        require(target.type != CommunityReportTargetType.UNKNOWN)
        when (kind) {
            CommunityReportKind.STANDARD -> {
                require(target.type != CommunityReportTargetType.COMMENT)
                require(reason != null && reason != CommunityReportReason.UNKNOWN)
                require(description == null || description.isReportInput(MAX_REPORT_TEXT))
                require(sourceCaseId == null && claimantName == null && contact == null && rightsBasis == null)
            }
            CommunityReportKind.QUICK_COMMENT -> {
                require(target.type == CommunityReportTargetType.COMMENT)
                require(reason == null && description == null && sourceCaseId == null)
                require(claimantName == null && contact == null && rightsBasis == null)
            }
            CommunityReportKind.RIGHTS_NOTICE -> {
                require(reason == CommunityReportReason.COPYRIGHT)
                require(sourceCaseId == null || isReportCaseId(sourceCaseId))
                require(description?.isReportInput(MAX_REPORT_TEXT) == true)
                require(claimantName?.isReportInput(200) == true && contact?.isReportInput(500) == true)
                require(rightsBasis?.isReportInput(MAX_REPORT_TEXT) == true)
            }
            CommunityReportKind.MODERATION, CommunityReportKind.UNKNOWN -> throw IllegalArgumentException("Unsupported reporting command")
        }
    }

    override fun toString(): String = "CreateCommunityReportRequest"

    public companion object {
        public fun standard(
            target: CommunityReportTarget,
            reason: CommunityReportReason,
            requestId: String,
            description: String? = null,
        ): CreateCommunityReportRequest = CreateCommunityReportRequest(
            CommunityReportKind.STANDARD, target, requestId, reason, description?.trimReportInput(),
        )

        public fun quickComment(commentId: String, requestId: String): CreateCommunityReportRequest =
            CreateCommunityReportRequest(
                CommunityReportKind.QUICK_COMMENT,
                CommunityReportTarget(CommunityReportTargetType.COMMENT, commentId),
                requestId,
            )

        public fun rightsNotice(
            target: CommunityReportTarget,
            description: String,
            claimantName: String,
            contact: String,
            rightsBasis: String,
            requestId: String,
            sourceCaseId: String? = null,
        ): CreateCommunityReportRequest = CreateCommunityReportRequest(
            CommunityReportKind.RIGHTS_NOTICE, target, requestId, CommunityReportReason.COPYRIGHT,
            description.trimReportInput(), sourceCaseId, claimantName.trimReportInput(),
            contact.trimReportInput(), rightsBasis.trimReportInput(),
        )
    }
}

/** Reporter supplement and affected-account rights statement share the published body. */
@Serializable
public class CommunityReportMaterialRequest private constructor(
    public val text: String,
    public val requestId: String,
) {
    init {
        requireRequestIdentity(requestId)
        require(text.isReportInput(MAX_REPORT_TEXT))
    }

    override fun toString(): String = "CommunityReportMaterialRequest"

    public companion object {
        public fun create(text: String, requestId: String): CommunityReportMaterialRequest =
            CommunityReportMaterialRequest(text.trimReportInput(), requestId)
    }
}

@Serializable
public enum class CommunityReportEvidenceMimeType(public val wire: String) {
    @SerialName("image/jpeg") JPEG("image/jpeg"),
    @SerialName("image/png") PNG("image/png"),
    @SerialName("image/webp") WEBP("image/webp"),
    @SerialName("application/pdf") PDF("application/pdf"),
    ;

    /** The same simple signature checks used by the Backend. This does not parse or render bytes. */
    public fun accepts(bytes: ByteArray): Boolean {
        if (bytes.size !in 4..MAX_REPORT_EVIDENCE_BYTES) return false
        return when (this) {
            JPEG -> bytes.hasSignature(0, 0xff, 0xd8, 0xff)
            PNG -> bytes.hasSignature(0, 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
            WEBP -> bytes.hasSignature(0, 0x52, 0x49, 0x46, 0x46) && bytes.hasSignature(8, 0x57, 0x45, 0x42, 0x50)
            PDF -> bytes.hasSignature(0, 0x25, 0x50, 0x44, 0x46, 0x2d)
        }
    }

    public companion object {
        public fun fromWire(value: String): CommunityReportEvidenceMimeType? =
            entries.firstOrNull { it.wire == value }
    }
}

/** Only an in-memory source. There is no URI, storage key, or persistent representation. */
public class CommunityReportEvidenceUploadRequest private constructor(
    public val fileName: String,
    public val mimeType: CommunityReportEvidenceMimeType,
    public val requestId: String,
    public val size: Int,
    private val contentBase64: String,
) {
    internal fun wire(): ReportEvidenceUploadWire =
        ReportEvidenceUploadWire(fileName, mimeType, contentBase64, requestId)

    override fun toString(): String = "CommunityReportEvidenceUploadRequest"

    public companion object {
        public fun fromBytes(
            fileName: String,
            mimeType: CommunityReportEvidenceMimeType,
            bytes: ByteArray,
            requestId: String,
        ): CommunityReportEvidenceUploadRequest {
            requireRequestIdentity(requestId)
            val name = fileName.trimReportInput()
            require(name.length in 1..200)
            require(mimeType.accepts(bytes))
            val encoded = Base64.getEncoder().encodeToString(bytes)
            require(encoded.length in 4..MAX_BASE64_LENGTH)
            return CommunityReportEvidenceUploadRequest(name, mimeType, requestId, bytes.size, encoded)
        }
    }
}

@Serializable
internal class ReportEvidenceUploadWire(
    val fileName: String,
    val mimeType: CommunityReportEvidenceMimeType,
    private val contentBase64: String,
    val requestId: String,
    val sensitive: Boolean = true,
) {
    override fun toString(): String = "ReportEvidenceUploadWire"
}

private fun ByteArray.hasSignature(start: Int, vararg signature: Int): Boolean =
    size >= start + signature.size && signature.indices.all { (this[start + it].toInt() and 0xff) == signature[it] }

private fun String.isReportInput(maximum: Int): Boolean =
    length in 1..maximum && this == trimReportInput()

private fun String.trimReportInput(): String = trim {
    it in '\t'..'\r' || it.category == CharCategory.SPACE_SEPARATOR || it in '\u2028'..'\u2029' || it == '\ufeff'
}
