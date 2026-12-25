package com.artvenn.app.publishing

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import com.artvenn.model.OriginalStillType
import com.artvenn.model.OriginalMotionType
import com.artvenn.model.PUBLISHING_DIRECT_MAX_BYTES
import com.artvenn.model.RequestIdentity
import com.artvenn.model.StandardStillOutcome
import com.artvenn.model.StandardStillType
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlin.math.floor
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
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
    val contentType: StandardStillType? = null,
    val outcome: StandardStillOutcome? = null,
    val digest: String,
    val originalType: OriginalStillType? = null,
    val motionPhoto: PreparedMotionPhoto? = null,
    val liveMotion: PreparedLiveMotion? = null,
) {
    init {
        require(RequestIdentity.isValid(key))
        require(width > 0 && height > 0 && length > 0)
        require(
            if (originalType == null) contentType != null && outcome != null
            else contentType == null && outcome == null && length <= PUBLISHING_DIRECT_MAX_BYTES,
        )
        require(digest.matches(Regex("^[0-9a-f]{64}$")))
        require(motionPhoto == null || originalType != null && liveMotion == null)
        require(liveMotion == null || liveMotion.length <= PUBLISHING_DIRECT_MAX_BYTES - length)
        require(liveMotion == null || if (originalType != null) liveMotion.identifierSha256 != null
            else liveMotion.type == OriginalMotionType.MP4)
    }

    override fun toString(): String = "PreparedPublishingPhoto"
}

@Serializable
internal data class PreparedLiveMotion(
    val length: Long,
    val type: OriginalMotionType,
    val digest: String,
    val identifierSha256: String?,
    val stillTimeMs: Int? = null,
) {
    init {
        require(length in 1..PUBLISHING_DIRECT_MAX_BYTES)
        val sha256 = Regex("^[0-9a-f]{64}$")
        require(digest.matches(sha256) && (identifierSha256 == null || identifierSha256.matches(sha256)))
        require(stillTimeMs == null || stillTimeMs in 0..60_000)
    }
}

internal interface PublishingPhotoStore {
    suspend fun importPeak(uris: List<Uri>, original: Boolean, maximum: Long): ImportPeak? = null
    suspend fun availableForImport(): Long = Long.MAX_VALUE
    suspend fun prepare(account: String, uri: Uri, maximumBytes: Long): PreparedPublishingPhoto
    suspend fun prepareOriginal(account: String, uri: Uri, maximumBytes: Long): PreparedPublishingPhoto =
        error("Original preparation is unavailable")
    suspend fun prepareOriginalPairs(
        account: String, uris: List<Uri>, maximumBytes: Long, capacity: Int,
    ): PreparedPublishingSelection? = null
    suspend fun prepareStandardSelection(
        account: String, uris: List<Uri>, maximumBytes: Long, capacity: Int,
    ): PreparedPublishingSelection? = null
    suspend fun prepareStandardPublishingPhoto(
        account: String, uri: Uri, maximumBytes: Long,
    ): PreparedPublishingPhoto = prepare(account, uri, maximumBytes)

    suspend fun preparePrivate(account: String, uri: Uri, maximumBytes: Long): PreparedPublishingPhoto =
        error("Private Standard preparation is unavailable")

    fun file(account: String, key: String): File
    fun motionFile(account: String, key: String): File = file(account, key).resolveSibling("$key.motion")
    suspend fun remove(account: String, key: String)
}

internal data class PreparedPublishingSelection(
    val photos: List<PreparedPublishingPhoto>,
    val rejected: Boolean,
    val missingCounterpart: Boolean = false,
    val unsupportedMotion: Boolean = false,
)
internal class PublishingLiveCounterpartMissing : IOException()
internal class StandardMotionUnavailable : IOException()

internal class PlatformPublishingPhotoStore(
    context: Context,
    private val io: CoroutineDispatcher,
    private val temporary: Boolean = false,
) : PublishingPhotoStore {
    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver
    private val root = if (temporary) File(appContext.cacheDir, "temporary-publishing-photos") else
        File(appContext.noBackupFilesDir, "standard-photo-cache")
    private val stagingRoot = File(appContext.cacheDir, if (temporary) "temporary-publishing-staging" else "publishing-staging")
    private val accountPattern = Regex("^user-[0-9a-f]{32}$")
    private val removedAccounts = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val setup = kotlinx.coroutines.sync.Mutex()
    private var started = false
    private val standardMotion by lazy { StandardLiveMotionProcessor(Media3StandardLiveMotionCodec(appContext)) }

    override suspend fun importPeak(uris: List<Uri>, original: Boolean, maximum: Long): ImportPeak = withContext(io) {
        startCache()
        appContext.importPeak(uris, original, maximum)
    }

    override suspend fun availableForImport(): Long = withContext(io) { appContext.importFreeSpace() }

    override fun file(account: String, key: String): File {
        require(accountPattern.matches(account) && RequestIdentity.isValid(key))
        return File(File(root, account), "$key.image")
    }

    override suspend fun remove(account: String, key: String) = withContext(io) { deletePhotoFiles(account, key) }

    private fun stagingDirectory(account: String): File {
        require(accountPattern.matches(account))
        return File(stagingRoot, account).also(File::ensurePhotoDirectory)
    }

    private fun originalFile(account: String, key: String, staged: Boolean): File =
        if (staged) File(stagingDirectory(account), "$key.image") else file(account, key)

    private fun originalMotionFile(account: String, key: String, staged: Boolean): File =
        if (staged) File(stagingDirectory(account), "$key.motion") else motionFile(account, key)

    private fun deletePhotoFiles(account: String, key: String) {
        file(account, key).delete()
        motionFile(account, key).delete()
        File(File(stagingRoot, account), "$key.image").delete()
        File(File(stagingRoot, account), "$key.motion").delete()
    }

    suspend fun eraseAccount(account: String) = withContext(io) {
        require(accountPattern.matches(account))
        removedAccounts += account
        val locations = listOfNotNull(
            File(root, account), File(stagingRoot, account),
            if (!temporary) File(appContext.cacheDir, "publishing-camera/$account") else null,
        )
        val results = locations.map { !it.exists() || it.deleteRecursively() }
        if (!results.all { it }) throw IOException("Unable to clear the photo cache")
    }

    override suspend fun prepare(account: String, uri: Uri, maximumBytes: Long): PreparedPublishingPhoto =
        prepareStill(account, uri, maximumBytes, retainSource = true)

    override suspend fun preparePrivate(account: String, uri: Uri, maximumBytes: Long): PreparedPublishingPhoto =
        prepareStill(account, uri, maximumBytes, retainSource = false)

    override suspend fun prepareOriginal(account: String, uri: Uri, maximumBytes: Long): PreparedPublishingPhoto =
        prepareOriginalStill(account, uri, maximumBytes, allowUnpaired = false)

    private suspend fun prepareOriginalStill(
        account: String, uri: Uri, maximumBytes: Long, allowUnpaired: Boolean, staged: Boolean = false,
    ): PreparedPublishingPhoto =
        withContext(io) {
            require(uri.scheme == "content" && maximumBytes in 1..PUBLISHING_DIRECT_MAX_BYTES)
            check(account !in removedAccounts)
            startCache()
            val key = RequestIdentity.next()
            val chosen = originalFile(account, key, staged)
            requireNotNull(chosen.parentFile).ensurePhotoDirectory()
            val staging = File(stagingDirectory(account), "$key.raw")
            var installed = false
            try {
                val coroutine = currentCoroutineContext()
                val digest = copyOriginalSource(uri, staging, maximumBytes)
                var size: StandardPhotoSize? = null
                var type: OriginalStillType? = null
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(staging)) { decoder, info, _ ->
                    val measured = StandardPhotoSize(info.size.width, info.size.height)
                    if (info.isAnimated || measured.pixels > 120_000_000L) throw IOException("Unsupported Original photo")
                    size = measured
                    type = when (info.mimeType) {
                        "image/jpeg" -> OriginalStillType.JPEG
                        "image/png" -> OriginalStillType.PNG
                        "image/webp" -> OriginalStillType.WEBP
                        "image/heic" -> OriginalStillType.HEIC
                        "image/heif" -> OriginalStillType.HEIF
                        else -> throw IOException("Unsupported Original photo format")
                    }
                    // Decode only a tiny preview to validate the container; the stored bytes are untouched.
                    decoder.setTargetSize(1, 1)
                }.recycle()
                val dimensions = requireNotNull(size)
                val originalType = requireNotNull(type)
                val motionPhoto = readPublishingMotionPhoto(staging, originalType)
                if (!allowUnpaired && motionPhoto == null && appleLivePhotoStillDigest(staging) != null) {
                    throw PublishingLiveCounterpartMissing()
                }
                val prepared = PreparedPublishingPhoto(
                    key, dimensions.width, dimensions.height, staging.length(),
                    digest = digest, originalType = originalType,
                    motionPhoto = motionPhoto,
                )
                coroutine.ensureActive()
                if (!staging.renameTo(chosen)) throw IOException("Could not store Original photo")
                coroutine.ensureActive()
                check(account !in removedAccounts)
                installed = true
                prepared
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: PublishingLiveCounterpartMissing) {
                throw failure
            } catch (failure: ImportSpaceLost) {
                throw failure
            } catch (_: OutOfMemoryError) {
                throw IOException("Original photo exceeded available memory")
            } catch (_: Exception) {
                throw IOException("Unable to prepare a supported Original photo")
            } finally {
                staging.delete()
                if (!installed) chosen.delete()
            }
        }

    override suspend fun prepareOriginalPairs(
        account: String, uris: List<Uri>, maximumBytes: Long, capacity: Int,
    ): PreparedPublishingSelection? {
        val acceptedKeys = mutableSetOf<String>()
        try {
            return withContext(io) {
                val selection = uris.distinct()
                val (videos, stills) = selection.partition { isMotionSelection(it) }
                if (videos.isEmpty()) return@withContext null
                if (capacity == 0) return@withContext PreparedPublishingSelection(emptyList(), rejected = true)
                stageOriginalPairs(account, stills, videos, maximumBytes, capacity, acceptedKeys)
            }
        } catch (failure: Exception) {
            // A successful I/O block can be cancelled while dispatching its result to the caller.
            withContext(NonCancellable + io) { for (key in acceptedKeys) remove(account, key) }
            throw failure
        }
    }

    private suspend fun stageOriginalPairs(
        account: String, stills: List<Uri>, videos: List<Uri>, maximumBytes: Long, capacity: Int,
        acceptedKeys: MutableSet<String>,
        standardMaximumBytes: Long? = null,
    ): PreparedPublishingSelection {
        require(maximumBytes in 1..PUBLISHING_DIRECT_MAX_BYTES)
        check(account !in removedAccounts)
        startCache()
        val directory = stagingDirectory(account)
        val staged = standardMaximumBytes != null
        val stagedVideos = mutableListOf<File>()
        val stagedStills = mutableListOf<PreparedPublishingPhoto>()
        try {
            val photos = stills.take(capacity).mapNotNull { uri ->
                importOrNull {
                    val still = if (standardMaximumBytes != null && !hasMotionMetadata(uri)) {
                        prepare(account, uri, standardMaximumBytes)
                    } else {
                        prepareOriginalStill(account, uri, maximumBytes, allowUnpaired = true, staged = staged)
                    }
                    stagedStills += still
                    val digest = if (still.originalType == null || still.motionPhoto != null) null
                    else appleLivePhotoStillDigest(originalFile(account, still.key, staged))
                    still to digest
                }
            }
            val matchingStills = photos.filter { it.second != null }.groupBy { requireNotNull(it.second) }
            val motionsById = mutableMapOf<String, Pair<File, PreparedLiveMotion>>()
            val ambiguous = mutableSetOf<String>()
            var rejected = photos.size != stills.size
            for (uri in videos) {
                val movie = File.createTempFile("live-", ".motion", directory)
                stagedVideos += movie
                val pair = importOrNull {
                    val digest = copyOriginalSource(uri, movie, maximumBytes)
                    val facts = appleLivePhotoMotionFacts(movie) ?: return@importOrNull null
                    val candidate = matchingStills[facts.identifierSha256]?.singleOrNull()?.first ?: return@importOrNull null
                    if (standardMaximumBytes == null && movie.length() > maximumBytes - candidate.length) return@importOrNull null
                    PreparedLiveMotion(
                        movie.length(), if (facts.quickTime) OriginalMotionType.QUICKTIME else OriginalMotionType.MP4,
                        digest, facts.identifierSha256, facts.stillTimeMs,
                    )
                }
                if (pair == null) {
                    movie.delete()
                    rejected = true
                    continue
                }
                val id = requireNotNull(pair.identifierSha256)
                if (id in ambiguous) {
                    movie.delete()
                    rejected = true
                    continue
                }
                val previous = motionsById.put(id, movie to pair)
                if (previous != null) {
                    ambiguous += id
                    motionsById.remove(id)
                    previous.first.delete()
                    movie.delete()
                    rejected = true
                }
            }
            var missingCounterpart = false
            val result = photos.mapNotNull { (still, digest) ->
                val motion = digest?.let(motionsById::get)
                if (digest != null && motion == null) {
                    missingCounterpart = true
                    return@mapNotNull null
                }
                val complete = if (motion == null) still else {
                    val (source, metadata) = motion
                    if (!source.renameTo(originalMotionFile(account, still.key, staged))) {
                        throw IOException("Unable to store Live Photo motion")
                    }
                    still.copy(liveMotion = metadata)
                }
                acceptedKeys += still.key
                complete
            }
            currentCoroutineContext().ensureActive()
            check(account !in removedAccounts)
            return PreparedPublishingSelection(result, rejected, missingCounterpart)
        } finally {
            for (photo in stagedStills) {
                if (photo.key !in acceptedKeys) deletePhotoFiles(account, photo.key)
            }
            stagedVideos.forEach(File::delete)
        }
    }

    override suspend fun prepareStandardSelection(
        account: String, uris: List<Uri>, maximumBytes: Long, capacity: Int,
    ): PreparedPublishingSelection? {
        val produced = mutableListOf<PreparedPublishingPhoto>()
        try {
            return withContext(io) {
                val (videos, stills) = uris.distinct().partition { isMotionSelection(it) }
                if (videos.isEmpty()) return@withContext null
                if (capacity == 0) return@withContext PreparedPublishingSelection(emptyList(), uris.isNotEmpty())
                val stagedKeys = mutableSetOf<String>()
                try {
                    val batch = stageOriginalPairs(
                        account, stills, videos, PUBLISHING_DIRECT_MAX_BYTES, capacity, stagedKeys, standardMaximumBytes = maximumBytes,
                    )
                    var unsupported = false
                    var failed = batch.rejected
                    for (original in batch.photos) {
                        if (original.originalType == null) {
                            produced += original
                            stagedKeys.remove(original.key)
                            continue
                        }
                        val prepared = importOrNull {
                            try {
                                prepareStandardSource(account, original, maximumBytes)
                            } catch (_: StandardMotionUnavailable) {
                                unsupported = true
                                null
                            }
                        }
                        // Once converted, the staged original pair has no journal or upload owner.
                        remove(account, original.key)
                        stagedKeys.remove(original.key)
                        if (prepared != null) produced += prepared
                        else failed = true
                    }
                    PreparedPublishingSelection(produced.toList(), failed, batch.missingCounterpart, unsupported)
                } finally {
                    withContext(NonCancellable) { for (key in stagedKeys) remove(account, key) }
                }
            }
        } catch (failure: Exception) {
            withContext(NonCancellable + io) { for (photo in produced) remove(account, photo.key) }
            throw failure
        }
    }

    override suspend fun prepareStandardPublishingPhoto(
        account: String, uri: Uri, maximumBytes: Long,
    ): PreparedPublishingPhoto {
        var installed: PreparedPublishingPhoto? = null
        try {
            return withContext(io) {
                if (!hasMotionMetadata(uri)) return@withContext prepare(account, uri, maximumBytes).also { installed = it }
                val original = prepareOriginalStill(account, uri, PUBLISHING_DIRECT_MAX_BYTES, allowUnpaired = false, staged = true)
                try {
                    prepareStandardSource(account, original, maximumBytes).also { installed = it }
                } finally {
                    withContext(NonCancellable) { remove(account, original.key) }
                }
            }
        } catch (failure: Exception) {
            installed?.let { withContext(NonCancellable + io) { remove(account, it.key) } }
            throw failure
        }
    }

    private suspend fun hasMotionMetadata(uri: Uri): Boolean = importOrNull {
        open(uri).use { data ->
            val exif = ExifInterface(data)
            exif.getAttributeBytes(ExifInterface.TAG_XMP)?.let(::hasPublishingMotionPhotoMetadata) == true ||
                exif.getAttributeBytes(ExifInterface.TAG_MAKER_NOTE)?.let(::hasAppleLivePhotoMakerNote) == true
        }
    } == true

    private suspend fun prepareStandardSource(account: String, original: PreparedPublishingPhoto, maximumBytes: Long): PreparedPublishingPhoto {
        val source = originalFile(account, original.key, staged = true)
        val container = original.motionPhoto
        val paired = original.liveMotion
        if (container == null && paired == null) return prepareLocalStill(account, source, maximumBytes)
        val directory = requireNotNull(source.parentFile)
        val still = if (container == null) source else File(directory, "${original.key}.source-still")
        val video = if (container == null) originalMotionFile(account, original.key, staged = true)
        else File(directory, "${original.key}.source-motion")
        val output = File(directory, "${original.key}.transcoded")
        var prepared: PreparedPublishingPhoto? = null
        var installed = false
        try {
            if (container != null) {
                copyRange(source, still, 0, requireNotNull(container.primaryLength))
                copyRange(source, video, requireNotNull(container.videoOffset), requireNotNull(container.videoLength))
            }
            prepared = prepareLocalStill(account, still, maximumBytes)
            checkImportSpace(directory, minOf(maximumBytes, video.length()))
            val converted = standardMotion.preprocess(video, output)
            if (converted !is StandardLiveMotionProcessor.Result.Optimized || output.length() !in 1..maximumBytes) {
                throw StandardMotionUnavailable()
            }
            val motion = PreparedLiveMotion(
                output.length(), OriginalMotionType.MP4, digest(output), paired?.identifierSha256,
                (container?.stillTimeMs ?: paired?.stillTimeMs)?.coerceAtMost(converted.facts.durationMs.toInt()),
            )
            currentCoroutineContext().ensureActive()
            if (!output.renameTo(motionFile(account, prepared.key))) throw IOException("Could not store Standard motion")
            currentCoroutineContext().ensureActive()
            check(account !in removedAccounts)
            installed = true
            return prepared.copy(liveMotion = motion)
        } finally {
            if (container != null) {
                still.delete()
                video.delete()
            }
            output.delete()
            if (!installed && prepared != null) withContext(NonCancellable) { remove(account, prepared.key) }
        }
    }

    private suspend fun copyRange(input: File, output: File, start: Long, length: Long) {
        require(start >= 0 && length > 0 && start <= input.length() - length)
        val scope = currentCoroutineContext()
        RandomAccessFile(input, "r").use { source ->
            source.seek(start)
            output.outputStream().buffered().use { target ->
                val buffer = ByteArray(64 * 1024)
                var remaining = length
                while (remaining > 0) {
                    scope.ensureActive()
                    val bytes = minOf(remaining, buffer.size.toLong()).toInt()
                    if ((length - remaining) % (1024 * 1024L) == 0L) checkImportSpace(input, minOf(remaining, 1_048_576L))
                    source.readFully(buffer, 0, bytes)
                    target.write(buffer, 0, bytes)
                    remaining -= bytes
                }
            }
        }
    }

    private suspend fun isMotionSelection(uri: Uri): Boolean {
        if (uri.scheme != "content") return false
        return importOrNull {
            if (resolver.getType(uri)?.startsWith("video/") == true) return@importOrNull true
            open(uri).use { input ->
                val header = ByteArray(512)
                var length = 0
                while (length < header.size) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(header, length, header.size - length)
                    if (count <= 0) break
                    length += count
                }
                isLiveMotionVideoHeader(header.copyOf(length))
            }
        } == true
    }

    private suspend fun <T> importOrNull(read: suspend () -> T?): T? = try {
        read()
    } catch (failure: CancellationException) {
        throw failure
    } catch (failure: ImportSpaceLost) {
        throw failure
    } catch (_: Exception) {
        null
    }

    private suspend fun copyOriginalSource(uri: Uri, target: File, maximumBytes: Long): String {
        require(uri.scheme == "content")
        val coroutine = currentCoroutineContext()
        val hash = MessageDigest.getInstance("SHA-256")
        open(uri).use { input ->
            LimitedOutput(target.outputStream().buffered(), maximumBytes).use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    coroutine.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count == 0) throw IOException("Original media source stalled")
                    output.write(buffer, 0, count)
                    hash.update(buffer, 0, count)
                }
            }
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }

    private suspend fun startCache() {
        setup.lock()
        try {
            if (!started) {
                if (temporary && root.exists() && !root.deleteRecursively()) throw IOException("Unable to clear temporary photo cache")
                if (stagingRoot.exists() && !stagingRoot.deleteRecursively()) throw IOException("Unable to clear publishing staging")
                started = true
            }
        } finally {
            setup.unlock()
        }
    }

    private suspend fun prepareStill(
        account: String,
        uri: Uri,
        maximumBytes: Long,
        retainSource: Boolean,
    ): PreparedPublishingPhoto = withContext(io) {
        require(uri.scheme == "content" && maximumBytes > 0)
        if (!retainSource) requirePrivateInputSize(uri, maximumBytes)
        storeStandardStill(account, ImageDecoder.createSource(resolver, uri), { open(uri) }, maximumBytes, retainSource)
    }

    private suspend fun prepareLocalStill(account: String, source: File, maximumBytes: Long): PreparedPublishingPhoto =
        storeStandardStill(account, ImageDecoder.createSource(source), source::inputStream, maximumBytes, retainSource = true)

    private suspend fun storeStandardStill(
        account: String,
        imageSource: ImageDecoder.Source,
        openSource: () -> InputStream,
        maximumBytes: Long,
        retainSource: Boolean,
    ): PreparedPublishingPhoto {
        require(maximumBytes > 0)
        check(account !in removedAccounts)
        startCache()
        val key = RequestIdentity.next()
        val chosen = file(account, key)
        requireNotNull(chosen.parentFile).ensurePhotoDirectory()
        val scratch = stagingDirectory(account)
        val optimized = File(scratch, "$key.optimized")
        val raw = File(scratch, "$key.raw")
        var bitmap: Bitmap? = null
        var installed = false
        return try {
            var measured: StandardPhotoSize? = null
            var target: StandardPhotoSize? = null
            var mime: String? = null
            val constrained = appContext.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true
            val decoded = ImageDecoder.decodeBitmap(imageSource) { decoder, info, _ ->
                val source = StandardPhotoSize(info.size.width, info.size.height)
                if (source.pixels > 120_000_000L || info.isAnimated) throw IOException("Unsupported still")
                val type = info.mimeType
                if (type !in INPUT_TYPES) throw IOException("Unsupported still format")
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
            } catch (failure: ImportSpaceLost) {
                throw failure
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
                    openSource().use { input ->
                        LimitedOutput(raw.outputStream().buffered(), maximumBytes).use { output -> input.copyTo(output) }
                    }
                } catch (failure: ImportSpaceLost) {
                    throw failure
                } catch (_: IOException) {
                    null
                }
            } else {
                null
            }
            val retain = rawBytes != null && rawBytes > 0 &&
                (!encoded || optimized.length().toDouble() > rawBytes * 0.95)

            if (!retain && !encoded) throw IOException("Standard encoding unavailable")
            if (!retain && rawType == null && retainSource) {
                // A HEIF source may never be retained or quietly grown as a Standard image.
                val needed = kotlin.math.ceil(optimized.length() / 0.95).toLong()
                if (openSource().use { countUntil(it, needed) } < needed) throw IOException("Standard image would not save enough")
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
        } catch (failure: ImportSpaceLost) {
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

    private inner class LimitedOutput(out: OutputStream, private val limit: Long) : FilterOutputStream(out) {
        private var size = 0L
        private var checked = 0L

        private fun reserve(length: Int) {
            if (size + length <= checked) return
            val chunk = maxOf(length.toLong(), minOf(limit - size, 1_048_576L))
            checkImportSpace(appContext.cacheDir, chunk)
            checked = size + chunk
        }

        override fun write(value: Int) {
            if (size == limit) throw IOException("Encoded photo exceeded its limit")
            reserve(1)
            out.write(value)
            size++
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            if (length > limit - size) throw IOException("Encoded photo exceeded its limit")
            reserve(length)
            out.write(bytes, offset, length)
            size += length
        }
    }

    private companion object {
        val INPUT_TYPES = setOf("image/jpeg", "image/png", "image/webp", "image/heic", "image/heif")
    }
}

private fun File.ensurePhotoDirectory() {
    if (!isDirectory && !mkdirs() && !isDirectory) throw IOException("Photo cache unavailable")
}
