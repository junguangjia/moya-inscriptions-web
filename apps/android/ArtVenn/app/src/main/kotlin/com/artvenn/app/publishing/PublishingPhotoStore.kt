package com.artvenn.app.publishing

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import com.artvenn.model.RequestIdentity
import com.artvenn.model.StandardStillOutcome
import com.artvenn.model.StandardStillType
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlin.math.floor
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

internal data class StandardPhotoSize(val width: Int, val height: Int) {
    val pixels: Long get() = width.toLong() * height

    init { require(width > 0 && height > 0) }
}

internal fun standardPhotoTarget(source: StandardPhotoSize, constrained: Boolean): StandardPhotoSize {
    val long = maxOf(source.width, source.height)
    val short = minOf(source.width, source.height)
    val tall = long.toDouble() / short > 2.5
    val pixelCeiling = if (constrained) 16_777_216.0 else 25_000_000.0
    val scale = minOf(
        1.0,
        (if (tall) 16_384.0 else 8_192.0) / long,
        sqrt(pixelCeiling / source.pixels),
        if (tall) 2_048.0 / short else 1.0,
    )
    return StandardPhotoSize(
        floor(source.width * scale).toInt().coerceAtLeast(1),
        floor(source.height * scale).toInt().coerceAtLeast(1),
    )
}

@Serializable
internal data class PreparedPublishingPhoto(
    val key: String,
    val width: Int,
    val height: Int,
    val length: Long,
    val contentType: StandardStillType,
    val outcome: StandardStillOutcome,
    val digest: String,
) {
    init {
        require(RequestIdentity.isValid(key))
        require(width > 0 && height > 0 && length > 0)
        require(digest.matches(Regex("^[0-9a-f]{64}$")))
    }

    override fun toString(): String = "PreparedPublishingPhoto"
}

internal interface PublishingPhotoStore {
    suspend fun prepare(account: String, uri: Uri, maximumBytes: Long): PreparedPublishingPhoto
    suspend fun preparePrivate(account: String, uri: Uri, maximumBytes: Long): PreparedPublishingPhoto =
        error("Private Standard preparation is unavailable")

    fun file(account: String, key: String): File
    suspend fun remove(account: String, key: String)
}

internal class PlatformPublishingPhotoStore(
    context: Context,
    private val io: CoroutineDispatcher,
    private val temporary: Boolean = false,
) : PublishingPhotoStore {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver
    private val root = if (temporary) File(appContext.cacheDir, "temporary-publishing-photos") else
        File(appContext.noBackupFilesDir, "standard-photo-cache")
    private val accountPattern = Regex("^user-[0-9a-f]{32}$")
    private val removedAccounts = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val setup = kotlinx.coroutines.sync.Mutex()
    private var started = !temporary

    override fun file(account: String, key: String): File {
        require(accountPattern.matches(account) && RequestIdentity.isValid(key))
        return File(File(root, account), "$key.image")
    }

    override suspend fun remove(account: String, key: String) {
        withContext(io) { file(account, key).delete() }
    }

    suspend fun eraseAccount(account: String) = withContext(io) {
        require(accountPattern.matches(account))
        removedAccounts += account
        val directory = File(root, account)
        if (directory.exists() && !directory.deleteRecursively()) throw IOException("Unable to clear the photo cache")
    }

    override suspend fun prepare(account: String, uri: Uri, maximumBytes: Long): PreparedPublishingPhoto =
        prepareStill(account, uri, maximumBytes, retainSource = true)

    override suspend fun preparePrivate(account: String, uri: Uri, maximumBytes: Long): PreparedPublishingPhoto =
        prepareStill(account, uri, maximumBytes, retainSource = false)

    private suspend fun prepareStill(
        account: String,
        uri: Uri,
        maximumBytes: Long,
        retainSource: Boolean,
    ): PreparedPublishingPhoto = withContext(io) {
        require(uri.scheme == "content" && maximumBytes > 0)
        check(account !in removedAccounts)
        if (!retainSource) requirePrivateInputSize(uri, maximumBytes)
        setup.lock()
        try {
            if (!started) {
                if (root.exists() && !root.deleteRecursively()) throw IOException("Unable to clear temporary photo cache")
                started = true
            }
        } finally {
            setup.unlock()
        }
        val key = RequestIdentity.next()
        val chosen = file(account, key)
        val directory = requireNotNull(chosen.parentFile)
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) throw IOException("Photo cache unavailable")
        val optimized = File(directory, "$key.optimized")
        val raw = File(directory, "$key.raw")
        var bitmap: Bitmap? = null
        var installed = false
        try {
            var measured: StandardPhotoSize? = null
            var target: StandardPhotoSize? = null
            var mime: String? = null
            val constrained = appContext.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true
            val decoded = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
                val source = StandardPhotoSize(info.size.width, info.size.height)
                if (source.pixels > 120_000_000L || info.isAnimated) throw IOException("Unsupported still")
                val type = info.mimeType
                val allowed = if (retainSource) INPUT_TYPES else PRIVATE_INPUT_TYPES
                if (type !in allowed) throw IOException("Unsupported still format")
                val desired = standardPhotoTarget(source, constrained)
                measured = source
                target = desired
                mime = type
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                decoder.setTargetSize(desired.width, desired.height)
            }
            bitmap = decoded
            val source = requireNotNull(measured)
            val expected = requireNotNull(target)
            if (decoded.width != expected.width || decoded.height != expected.height) throw IOException("Unexpected prepared photo dimensions")
            val alpha = actualAlpha(decoded)
            val webp = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
            val format = when {
                alpha && webp -> Bitmap.CompressFormat.WEBP_LOSSLESS
                alpha -> Bitmap.CompressFormat.PNG
                webp -> Bitmap.CompressFormat.WEBP_LOSSY
                else -> Bitmap.CompressFormat.JPEG
            }
            val optimizedType = when (format) {
                Bitmap.CompressFormat.JPEG -> StandardStillType.JPEG
                Bitmap.CompressFormat.PNG -> StandardStillType.PNG
                else -> StandardStillType.WEBP
            }
            val encoded = try {
                LimitedOutput(optimized.outputStream().buffered(), maximumBytes).use {
                    decoded.compress(format, if (alpha) 100 else 92, it)
                } && optimized.length() in 1..maximumBytes
            } catch (_: IOException) {
                false
            }
            val rawType = when (mime) {
                "image/jpeg" -> StandardStillType.JPEG
                "image/png" -> StandardStillType.PNG
                "image/webp" -> StandardStillType.WEBP
                else -> null
            }
            val canRetain = retainSource && rawType != null && source == expected
            val rawBytes = if (canRetain) {
                try {
                    open(uri).use { input ->
                        LimitedOutput(raw.outputStream().buffered(), maximumBytes).use { output -> input.copyTo(output) }
                    }
                } catch (_: IOException) {
                    null
                }
            } else {
                null
            }
            val retain = rawBytes != null && rawBytes > 0 &&
                (!encoded || optimized.length().toDouble() > rawBytes * 0.95)

            if (!retain && !encoded) throw IOException("Standard encoding unavailable")
            if (!retain && rawType == null) {
                // A HEIF source may never be retained or quietly grown as a Standard image.
                val needed = kotlin.math.ceil(optimized.length() / 0.95).toLong()
                if (open(uri).use { countUntil(it, needed) } < needed) throw IOException("Standard image would not save enough")
            }
            val selected = if (retain) raw else optimized
            val kind = if (retain) requireNotNull(rawType) else optimizedType
            val hash = digest(selected)
            currentCoroutineContext().ensureActive()
            if (!selected.renameTo(chosen)) throw IOException("Could not store prepared photo")
            currentCoroutineContext().ensureActive()
            check(account !in removedAccounts)
            installed = true
            PreparedPublishingPhoto(
                key, expected.width, expected.height, chosen.length(), kind,
                if (retain) StandardStillOutcome.RETAINED else StandardStillOutcome.OPTIMIZED, hash,
            )
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: OutOfMemoryError) {
            throw IOException("Standard photo exceeded available memory")
        } catch (_: Exception) {
            throw IOException("Unable to prepare a supported Standard photo")
        } finally {
            bitmap?.recycle()
            optimized.delete()
            raw.delete()
            if (!installed) chosen.delete()
        }
    }

    private fun requirePrivateInputSize(uri: Uri, maximum: Long) {
        val size = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        if (size >= 0) {
            if (size !in 1..maximum) throw IOException("Photo exceeds its input limit")
            return
        }
        open(uri).use { bytes ->
            val buffer = ByteArray(16_384)
            try {
                var total = 0L
                while (true) {
                    var count = bytes.read(buffer)
                    if (count < 0) break
                    if (count == 0) {
                        if (bytes.read() < 0) break
                        count = 1
                    }
                    total += count
                    if (total > maximum) throw IOException("Photo exceeds its input limit")
                }
                if (total == 0L) throw IOException("Empty photo")
            } finally {
                buffer.fill(0)
            }
        }
    }

    private fun open(uri: Uri): InputStream = resolver.openInputStream(uri) ?: throw IOException("Photo not readable")

    private fun countUntil(source: InputStream, limit: Long): Long {
        val buffer = ByteArray(16 * 1024)
        var seen = 0L
        while (seen < limit) {
            val read = source.read(buffer, 0, minOf(buffer.size.toLong(), limit - seen).toInt())
            if (read <= 0) break
            seen += read
        }
        return seen
    }

    private fun digest(path: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        path.inputStream().use { input ->
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                hash.update(buffer, 0, count)
            }
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }

    private fun actualAlpha(bitmap: Bitmap): Boolean {
        if (!bitmap.hasAlpha()) return false
        val row = IntArray(bitmap.width)
        for (y in 0 until bitmap.height) {
            bitmap.getPixels(row, 0, row.size, 0, y, row.size, 1)
            if (row.any { it ushr 24 < 255 }) return true
        }
        return false
    }

    private class LimitedOutput(out: OutputStream, private val limit: Long) : FilterOutputStream(out) {
        private var size = 0L

        override fun write(value: Int) {
            if (size == limit) throw IOException("Encoded photo exceeded its limit")
            out.write(value)
            size++
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            if (length > limit - size) throw IOException("Encoded photo exceeded its limit")
            out.write(bytes, offset, length)
            size += length
        }
    }

    private companion object {
        val PRIVATE_INPUT_TYPES = setOf("image/jpeg", "image/png", "image/webp")
        val INPUT_TYPES = setOf("image/jpeg", "image/png", "image/webp", "image/heic", "image/heif")
    }
}
