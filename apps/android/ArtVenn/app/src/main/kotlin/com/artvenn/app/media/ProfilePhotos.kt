package com.artvenn.app.media

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import androidx.core.net.toUri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.artvenn.reading.media.AvatarCrop
import com.artvenn.reading.media.CoverErrorCode
import com.artvenn.reading.media.CoverExport
import com.artvenn.reading.media.CoverExportException
import com.artvenn.reading.media.CoverExportResult
import com.artvenn.reading.media.CoverRungEncoder
import com.artvenn.reading.media.CropArea
import com.artvenn.reading.media.ProfilePng
import com.artvenn.reading.media.ProfilePngException
import com.artvenn.reading.media.ProfilePngFailure
import com.artvenn.reading.media.SourceRect
import java.io.ByteArrayOutputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

// The photo source and the exports of the profile editors (A2b rulings 21 and 22, B31, B32),
// ported from apps/web/features/authors/profile-cover.ts (`readProfileCoverImage`: the 256 Mi px
// guard, one decode with EXIF orientation bounded to 16 Mi px, the 2048 px display copy and the
// aspect check; `exportProfileCover`: the draw, the blank check and RGB when opaque) and
// apps/web/features/authors/avatar-image.ts (the 512 × 512 sRGB canvas). The rung choice, the
// square check and the PNG chunk normalization are core-reading's. Everything runs off the main
// thread; nothing logs a URI or image bytes.

/** A size in pixels. */
data class PhotoSize(val width: Int, val height: Int)

/** The source bounds (pure, so they are tested on the JVM). */
object PhotoBounds {
    /** CROP_SOURCE_GUARD_PIXELS: more oriented pixels than this are refused before decoding. */
    const val GUARD_PIXELS: Long = 256L * 1024 * 1024

    /** EXPORT_SOURCE_PIXELS: the decode is bounded to this many pixels. */
    const val DECODE_PIXELS: Long = 16L * 1024 * 1024

    /** CROP_IMAGE_EDGE: the display copy's longest edge. */
    const val DISPLAY_EDGE: Int = 2048

    /** The decoded shape may drift this much from the measured one (rounding), else it is a decode error. */
    const val ASPECT_TOLERANCE: Double = 0.02

    fun exceedsGuard(width: Int, height: Int): Boolean = width.toLong() * height.toLong() > GUARD_PIXELS

    /**
     * The decode's target size, or null to decode at full size: the width is
     * floor(w · sqrt(16 Mi / (w · h))) (the Web's `resizeWidth`), the height follows the shape.
     */
    fun decodeSize(width: Int, height: Int): PhotoSize? {
        val scale = sqrt(DECODE_PIXELS.toDouble() / (width.toDouble() * height.toDouble()))
        if (scale >= 1) return null
        val targetWidth = max(1, floor(width * scale).toInt())
        val targetHeight = max(1, (height.toDouble() * targetWidth / width).roundToInt())
        return PhotoSize(targetWidth, targetHeight)
    }

    /** The cropper's display copy: the longest edge at most [DISPLAY_EDGE], never upscaled. */
    fun displaySize(width: Int, height: Int): PhotoSize {
        val scale = min(1.0, DISPLAY_EDGE.toDouble() / max(width, height))
        return PhotoSize(max(1, (width * scale).roundToInt()), max(1, (height * scale).roundToInt()))
    }

    /** Whether the decoded shape left the measured one (a decoder that resized before rotating). */
    fun aspectDrifted(measuredWidth: Int, measuredHeight: Int, width: Int, height: Int): Boolean =
        abs(width.toDouble() / height - measuredWidth.toDouble() / measuredHeight) > ASPECT_TOLERANCE

    private val HEIC_NAME = Regex("\\.(heic|heif)$", RegexOption.IGNORE_CASE)

    /** `looksHeic`: only used to word a refusal. */
    fun looksHeic(type: String?, name: String?): Boolean =
        type == "image/heic" || type == "image/heif" || (name != null && HEIC_NAME.containsMatchIn(name))

    /** `opaque`: a JPEG has no transparency (the Web reads `file.type === "image/jpeg"`). */
    fun opaque(type: String?): Boolean = type == "image/jpeg"
}

/**
 * Pixel checks of an export (`canvasIsEmpty`, `canvasLooksBlank`, `canvasHasTransparency`), over
 * rows of ARGB ints read by [row] (`row(y, into)` fills one row).
 */
object PhotoPixels {
    private const val BLANK_SAMPLE_ROWS = 5

    /** No pixel was drawn at all: every alpha is 0. */
    fun isEmpty(width: Int, height: Int, row: (Int, IntArray) -> Unit): Boolean {
        val line = IntArray(width)
        for (y in 0 until height) {
            row(y, line)
            if (line.any { alpha(it) != 0 }) return false
        }
        return true
    }

    /** An opaque picture still fully transparent in five evenly spaced rows. */
    fun looksBlank(width: Int, height: Int, row: (Int, IntArray) -> Unit): Boolean {
        val line = IntArray(width)
        for (sample in 0 until BLANK_SAMPLE_ROWS) {
            val y = min(height - 1, floor((sample + 0.5) * height / BLANK_SAMPLE_ROWS).toInt())
            row(y, line)
            if (line.any { alpha(it) != 0 }) return false
        }
        return true
    }

    /** Some pixel is not fully opaque. */
    fun hasTransparency(width: Int, height: Int, row: (Int, IntArray) -> Unit): Boolean {
        val line = IntArray(width)
        for (y in 0 until height) {
            row(y, line)
            if (line.any { alpha(it) != OPAQUE }) return true
        }
        return false
    }

    private const val OPAQUE = 255

    private fun alpha(argb: Int): Int = (argb ushr 24) and 0xFF
}

/**
 * A chosen photo: [width] × [height] bounded, oriented pixels that the exports draw from, the
 * cropper's [display] copy of the same shape, and whether the source is [opaque] (a JPEG).
 */
interface ProfilePhoto {
    val width: Int
    val height: Int
    val display: ImageBitmap
    val opaque: Boolean

    /** Lets the pixels go (the editor closed or chose another photo). */
    fun release()
}

/** Why the avatar export failed (avatar-image.ts). */
enum class AvatarExportFailure {
    /** 裁剪区域尚未就绪，请重试 */
    CROP_NOT_READY,

    /** 当前设备无法导出图像 (r7 ruling 28) */
    NO_CANVAS,

    /** 图像导出失败，请重试 */
    EXPORT_FAILED,

    /** 当前设备导出的图像格式不支持 (r7 ruling 28) */
    UNSUPPORTED,
}

class AvatarExportException(val failure: AvatarExportFailure) : Exception("Avatar export failed: $failure")

/** The photo source and the two exports; tests supply their own. */
interface ProfilePhotoTools {
    /** Reads the photo at [uri]; a refusal throws [CoverExportException] with its code. */
    suspend fun read(uri: String): ProfilePhoto

    /** The 512 × 512 sRGB PNG of [area], normalized; failures throw [AvatarExportException]. */
    suspend fun exportAvatar(photo: ProfilePhoto, area: CropArea): ByteArray

    /** The 4:3 cover PNG of [area] at the first rung that fits; failures throw [CoverExportException]. */
    suspend fun exportCover(photo: ProfilePhoto, area: CropArea): CoverExportResult
}

/** The platform photo source: `ImageDecoder` (EXIF orientation applied), software pixels in sRGB. */
class PlatformPhotoTools(context: Context, private val io: CoroutineDispatcher) : ProfilePhotoTools {
    private val resolver: ContentResolver = context.applicationContext.contentResolver

    override suspend fun read(uri: String): ProfilePhoto = withContext(io) {
        val parsed = uri.toUri()
        val type = try {
            resolver.getType(parsed)
        } catch (_: Exception) {
            null
        }
        val (name, size) = describe(parsed)
        val unreadable = CoverErrorCode.HEIC.takeIf { PhotoBounds.looksHeic(type, name) } ?: CoverErrorCode.DECODE
        if (size == 0L) throw CoverExportException(unreadable)
        var measured: PhotoSize? = null
        var tooLarge = false
        val bitmap = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, parsed)) { decoder, info, _ ->
                val width = info.size.width
                val height = info.size.height
                if (width <= 0 || height <= 0) throw IllegalStateException("unsized")
                if (PhotoBounds.exceedsGuard(width, height)) {
                    tooLarge = true
                    throw IllegalStateException("guard")
                }
                measured = PhotoSize(width, height)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                PhotoBounds.decodeSize(width, height)?.let { decoder.setTargetSize(it.width, it.height) }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            throw CoverExportException(if (tooLarge) CoverErrorCode.PIXELS else unreadable)
        } catch (_: OutOfMemoryError) {
            throw CoverExportException(unreadable)
        }
        val shape = measured
        if (shape == null || PhotoBounds.aspectDrifted(shape.width, shape.height, bitmap.width, bitmap.height)) {
            bitmap.recycle()
            throw CoverExportException(CoverErrorCode.DECODE)
        }
        val shown = PhotoBounds.displaySize(bitmap.width, bitmap.height)
        val display = try {
            if (shown.width == bitmap.width && shown.height == bitmap.height) bitmap
            else bitmap.scale(shown.width, shown.height, filter = true)
        } catch (_: OutOfMemoryError) {
            bitmap.recycle()
            throw CoverExportException(CoverErrorCode.DECODE)
        }
        PlatformPhoto(bitmap, display, PhotoBounds.opaque(type))
    }

    override suspend fun exportAvatar(photo: ProfilePhoto, area: CropArea): ByteArray = withContext(io) {
        val pixels = (photo as? PlatformPhoto)?.pixels ?: throw AvatarExportException(AvatarExportFailure.NO_CANVAS)
        val rect = AvatarCrop.sourceRect(area, pixels.width.toDouble(), pixels.height.toDouble())
            ?: throw AvatarExportException(AvatarExportFailure.CROP_NOT_READY)
        val size = AvatarCrop.EXPORT_SIZE
        val canvas = newCanvas(size, size) ?: throw AvatarExportException(AvatarExportFailure.NO_CANVAS)
        try {
            draw(pixels, rect, canvas)
            val png = encodePng(canvas) ?: throw AvatarExportException(AvatarExportFailure.EXPORT_FAILED)
            if (png.size > ProfilePng.MAX_BYTES) throw AvatarExportException(AvatarExportFailure.EXPORT_FAILED)
            try {
                ProfilePng.normalize(png)
            } catch (refused: ProfilePngException) {
                throw AvatarExportException(
                    if (refused.failure == ProfilePngFailure.UNSUPPORTED) AvatarExportFailure.UNSUPPORTED else AvatarExportFailure.EXPORT_FAILED,
                )
            }
        } finally {
            canvas.recycle()
        }
    }

    override suspend fun exportCover(photo: ProfilePhoto, area: CropArea): CoverExportResult = withContext(io) {
        val platform = photo as? PlatformPhoto ?: throw CoverExportException(CoverErrorCode.EXPORT)
        CoverExport.export(area, platform.pixels.width, platform.pixels.height, BitmapCoverEncoder(platform.pixels, platform.opaque))
    }

    /** The display name and byte size the provider reports, when it does. */
    private fun describe(uri: Uri): Pair<String?, Long?> = try {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null to null
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
            val name = if (nameIndex >= 0 && !cursor.isNull(nameIndex)) cursor.getString(nameIndex) else null
            val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex) else null
            name to size
        } ?: (null to null)
    } catch (_: Exception) {
        null to null
    }
}

/** The bounded pixels and the display copy (the same bitmap when it already fits). */
private class PlatformPhoto(val pixels: Bitmap, displayBitmap: Bitmap, override val opaque: Boolean) : ProfilePhoto {
    private val shown = displayBitmap
    override val width: Int = pixels.width
    override val height: Int = pixels.height
    override val display: ImageBitmap = displayBitmap.asImageBitmap()

    override fun release() {
        if (shown !== pixels) shown.recycle()
        pixels.recycle()
    }

    override fun toString(): String = "ProfilePhoto(${width}x$height)"
}

/** One rung of the cover export: the draw, the blank check, RGB when opaque, the PNG. Internal for its test. */
internal class BitmapCoverEncoder(private val pixels: Bitmap, private val opaque: Boolean) : CoverRungEncoder {
    override fun encode(source: SourceRect, width: Int, height: Int): ByteArray {
        val canvas = newCanvas(width, height) ?: throw CoverExportException(CoverErrorCode.EXPORT)
        try {
            draw(pixels, source, canvas)
            val row = { y: Int, into: IntArray -> canvas.getPixels(into, 0, width, 0, y, width, 1) }
            val blank = if (opaque) PhotoPixels.looksBlank(width, height, row) else PhotoPixels.isEmpty(width, height, row)
            if (blank) throw CoverExportException(CoverErrorCode.BLANK)
            // An opaque picture encodes as RGB: about an eighth smaller.
            if (opaque || !PhotoPixels.hasTransparency(width, height, row)) canvas.setHasAlpha(false)
            return encodePng(canvas) ?: throw CoverExportException(CoverErrorCode.EXPORT)
        } finally {
            canvas.recycle()
        }
    }
}

/** An sRGB ARGB canvas, or null when the device cannot allocate it. */
private fun newCanvas(width: Int, height: Int): Bitmap? = try {
    createBitmap(width, height, Bitmap.Config.ARGB_8888, hasAlpha = true, colorSpace = ColorSpace.get(ColorSpace.Named.SRGB))
} catch (_: OutOfMemoryError) {
    null
} catch (_: IllegalArgumentException) {
    null
}

/** Draws [rect] of [source] over the whole of [target] with high-quality filtering. */
private fun draw(source: Bitmap, rect: SourceRect, target: Bitmap) {
    val matrix = Matrix().apply {
        setTranslate(-rect.x.toFloat(), -rect.y.toFloat())
        postScale((target.width / rect.width).toFloat(), (target.height / rect.height).toFloat())
    }
    Canvas(target).drawBitmap(source, matrix, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG))
}

private fun encodePng(bitmap: Bitmap): ByteArray? = try {
    val out = ByteArrayOutputStream()
    if (bitmap.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, out)) out.toByteArray() else null
} catch (_: OutOfMemoryError) {
    null
}

// PNG ignores the quality; 100 documents that nothing is lost.
private const val PNG_QUALITY = 100
