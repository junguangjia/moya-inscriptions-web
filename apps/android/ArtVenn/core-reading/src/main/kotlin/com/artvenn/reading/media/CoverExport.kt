package com.artvenn.reading.media

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// The background export and its failure copy (B32, A2b ruling 22), ported from
// apps/web/features/authors/profile-cover.ts: COVER_EXPORT_WIDTHS, COVER_SOFT_BYTES,
// COVER_HARD_BYTES, `exportProfileCover` and `finalize` (the rung choice over an injected encoder),
// and `coverErrorMessage` / `needsFreshIntent` (profile-cover.ts:207-235) with the source copy
// of the same file and of avatar-image.ts.

/** `CoverErrorCode`: a refused source or export. */
public enum class CoverErrorCode { HEIC, PIXELS, DECODE, BLANK, EXPORT }

/** `CoverError`. The message names only the code. */
public class CoverExportException(public val code: CoverErrorCode) : Exception("Cover image refused: $code")

/** One export size. */
public data class CoverRung(public val width: Int, public val height: Int)

/**
 * Draws [source] (bounded source pixels) into a [width] × [height] sRGB canvas and encodes it as a
 * PNG (RGB when the picture is opaque). It runs off the main thread. It throws
 * [CoverExportException] with [CoverErrorCode.BLANK] when nothing was drawn (an opaque source that
 * looks blank, or a transparent one that is fully empty) and [CoverErrorCode.EXPORT] when it cannot
 * draw or encode.
 */
public fun interface CoverRungEncoder {
    public fun encode(source: SourceRect, width: Int, height: Int): ByteArray
}

/** The normalized PNG to upload and its size. */
public class CoverExportResult(
    public val png: ByteArray,
    public val width: Int,
    public val height: Int,
) {
    override fun toString(): String = "CoverExportResult(${width}x$height, ${png.size} bytes)"
}

public object CoverExport {
    /** COVER_EXPORT_WIDTHS, largest first. */
    public val WIDTHS: List<Int> = listOf(1600, 1440, 1280, 1024)

    /** COVER_SOFT_BYTES: the preferred upload size. */
    public const val SOFT_BYTES: Int = 3 * 1024 * 1024

    /** COVER_HARD_BYTES: the Backend's PNG limit. */
    public const val HARD_BYTES: Int = 4 * 1024 * 1024

    /** The 4:3 height of a rung [width] wide: round(w × 3/4), at least 1. */
    public fun heightFor(width: Int): Int = max(1, (width * 3.0 / 4.0).roundToInt())

    /**
     * The rungs for a crop [sourceWidth] source pixels wide: each width capped at the crop's own
     * pixels (rounded, since the cropper reports a full-width crop as 99.99…%), de-duplicated,
     * largest first.
     */
    public fun rungs(sourceWidth: Double): List<CoverRung> {
        val available = max(1, sourceWidth.roundToInt())
        return WIDTHS.map { min(it, available) }.distinct().map { CoverRung(it, heightFor(it)) }
    }

    /**
     * `exportProfileCover`: the first rung whose PNG is ≤ [SOFT_BYTES], else the first ≤
     * [HARD_BYTES], else [CoverErrorCode.EXPORT]; then the chunk normalization, whose refusal is
     * also [CoverErrorCode.EXPORT]. Encoder failures propagate. Throws [CoverExportException].
     */
    public fun export(
        area: CropArea,
        sourceWidth: Int,
        sourceHeight: Int,
        encoder: CoverRungEncoder,
    ): CoverExportResult {
        val source = CoverGeometry.sourceRect(area, sourceWidth.toDouble(), sourceHeight.toDouble())
            ?: throw CoverExportException(CoverErrorCode.EXPORT)
        var fallback: CoverExportResult? = null
        for (rung in rungs(source.width)) {
            val png = encoder.encode(source, rung.width, rung.height)
            if (!ProfilePng.hasSignature(png)) throw CoverExportException(CoverErrorCode.EXPORT)
            if (png.size <= SOFT_BYTES) return finalize(CoverExportResult(png, rung.width, rung.height))
            if (png.size <= HARD_BYTES && fallback == null) fallback = CoverExportResult(png, rung.width, rung.height)
        }
        return finalize(fallback ?: throw CoverExportException(CoverErrorCode.EXPORT))
    }

    private fun finalize(result: CoverExportResult): CoverExportResult {
        val png = try {
            ProfilePng.normalize(result.png)
        } catch (_: ProfilePngException) {
            throw CoverExportException(CoverErrorCode.EXPORT)
        }
        return CoverExportResult(png, result.width, result.height)
    }
}

/** `CoverSavePhase`: the request that failed. */
public enum class CoverSavePhase { UPLOAD, BIND }

/** A failure of the background save, as the app classifies it. */
public sealed interface CoverSaveFailure {
    /** A refused source or export. */
    public data class Source(public val code: CoverErrorCode) : CoverSaveFailure

    /** The Backend answered with a failure [status]. */
    public data class Http(public val status: Int) : CoverSaveFailure

    /** The 15 s client timeout of a community request. */
    public data object Timeout : CoverSaveFailure

    /** Any other thrown request (no answer). */
    public data object Network : CoverSaveFailure
}

/** The background editor's failure copy (the app shows each through its string resource). */
public enum class CoverFailureMessage {
    /** 当前设备无法打开这张 HEIC 照片，请在相册中导出为 JPG 后再选择 (A2b ruling 28) */
    HEIC,

    /** 照片像素超出当前设备可处理的范围，请换一张 */
    PIXELS,

    /** 当前设备无法打开这张照片，请换一张 (A2b ruling 28) */
    DECODE,

    /** 当前设备无法处理这张照片，请换一张 */
    BLANK,

    /** 图像处理失败，背景尚未更改，请重试 */
    EXPORT,

    /** 暂时无法确认账户，照片和裁剪已保留 */
    ACCOUNT_UNCONFIRMED,

    /** 登录状态已失效，背景尚未更改，请重新登录后再试 */
    SESSION_EXPIRED,

    /** 保存状态已变化，背景尚未更改，请重试 */
    STATE_CHANGED,

    /** 服务器未接受这张图片，背景尚未更改，请换一张 */
    NOT_ACCEPTED,

    /** 服务暂时不可用，背景尚未更改，请稍后重试 */
    SERVICE_UNAVAILABLE,

    /** 无法确认是否已保存，请重试（不会重复保存） */
    BIND_UNCERTAIN,

    /** 上传超时，背景尚未更改，请检查网络后重试 */
    UPLOAD_TIMEOUT,

    /** 网络连接失败，背景尚未更改，请重试 */
    NETWORK,
}

/** The avatar editor's source copy (`avatar-image.ts` SOURCE_MESSAGES): an export failure reads as a decode one. */
public enum class AvatarSourceMessage {
    /** 当前设备无法打开这张 HEIC 照片，请在相册中导出为 JPG 后再选择 */
    HEIC,

    /** 照片像素超出当前设备可处理的范围，请换一张 */
    PIXELS,

    /** 当前设备无法打开这张照片，请换一张 */
    DECODE,

    /** 当前设备无法处理这张照片，请换一张 */
    BLANK,
}

public object CoverSaveFailures {
    /**
     * `coverErrorMessage`: raw platform or server text is never shown. [accountConfirmed] is
     * whether an account is confirmed (`authorClient.account() !== null`), which words a 401.
     */
    public fun message(failure: CoverSaveFailure, phase: CoverSavePhase?, accountConfirmed: Boolean): CoverFailureMessage {
        val bind = phase == CoverSavePhase.BIND
        return when (failure) {
            is CoverSaveFailure.Source -> when (failure.code) {
                CoverErrorCode.HEIC -> CoverFailureMessage.HEIC
                CoverErrorCode.PIXELS -> CoverFailureMessage.PIXELS
                CoverErrorCode.DECODE -> CoverFailureMessage.DECODE
                CoverErrorCode.BLANK -> CoverFailureMessage.BLANK
                CoverErrorCode.EXPORT -> CoverFailureMessage.EXPORT
            }
            is CoverSaveFailure.Http -> when (failure.status) {
                401 -> if (accountConfirmed) CoverFailureMessage.SESSION_EXPIRED else CoverFailureMessage.ACCOUNT_UNCONFIRMED
                409, 404 -> CoverFailureMessage.STATE_CHANGED
                413, 422 -> CoverFailureMessage.NOT_ACCEPTED
                else -> if (bind) CoverFailureMessage.BIND_UNCERTAIN else CoverFailureMessage.SERVICE_UNAVAILABLE
            }
            CoverSaveFailure.Timeout -> if (bind) CoverFailureMessage.BIND_UNCERTAIN else CoverFailureMessage.UPLOAD_TIMEOUT
            CoverSaveFailure.Network -> if (bind) CoverFailureMessage.BIND_UNCERTAIN else CoverFailureMessage.NETWORK
        }
    }

    /** `needsFreshIntent`: after 409 or 404 the same ids would be refused, so the retry takes new ones. */
    public fun needsFreshIntent(failure: CoverSaveFailure): Boolean =
        failure is CoverSaveFailure.Http && (failure.status == 409 || failure.status == 404)

    /** The avatar editor's wording of a refused source. */
    public fun avatarSourceMessage(code: CoverErrorCode): AvatarSourceMessage = when (code) {
        CoverErrorCode.HEIC -> AvatarSourceMessage.HEIC
        CoverErrorCode.PIXELS -> AvatarSourceMessage.PIXELS
        CoverErrorCode.DECODE, CoverErrorCode.EXPORT -> AvatarSourceMessage.DECODE
        CoverErrorCode.BLANK -> AvatarSourceMessage.BLANK
    }
}
