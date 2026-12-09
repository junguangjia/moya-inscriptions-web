package com.artvenn.app.publishing

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.roundToInt

private const val MAX_JPEG_HEADER = 4 * 1024 * 1024
private const val MAX_MOVIE_BOX = 16 * 1024 * 1024
private const val MAX_HEIF_META = 4 * 1024 * 1024
private const val MAX_HEIF_EXIF = 1024 * 1024
private const val EXIF_IFD = 0x8769
private const val MAKER_NOTE = 0x927c
private const val APPLE_CONTENT_IDENTIFIER = 0x0011
private const val CONTENT_IDENTIFIER_KEY = "com.apple.quicktime.content.identifier"
private val mp4Brands = setOf("isom", "iso2", "iso3", "iso4", "iso5", "iso6", "mp41", "mp42", "avc1", "M4V ", "MSNV", "dash")
private val heifBrands = setOf("heic", "heix", "heim", "heis", "msf1", "hevc", "hevx", "hevm", "hevs", "mif1")
private val contentIdentifierPattern = Regex("[0-9A-F]{8}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{12}")

/** Only the digest of the canonical Apple identifier leaves the metadata reader. */
internal fun appleLivePhotoStillDigest(still: File): String? = readMetadata(still) { file ->
    val head = file.readBytesAt(0, minOf(file.length(), 2L).toInt())
    val exif = if (head.contentEquals(byteArrayOf(0xff.toByte(), 0xd8.toByte()))) {
        jpegExif(file.readBytesAt(0, minOf(file.length(), MAX_JPEG_HEADER.toLong()).toInt()))
    } else {
        val brands = file.fileTypeBrands().orEmpty()
        if (brands.firstOrNull() in setOf("crx ", "qt  ") || brands.any { it == "avif" || it == "avis" } ||
            brands.none { it in heifBrands }
        ) return@readMetadata null
        heifExif(file)
    }
    exif?.let(::stillIdentifier)?.let(::contentIdentifierDigest)
}

internal data class AppleLivePhotoMotionFacts(
    val identifierSha256: String,
    val quickTime: Boolean,
    val stillTimeMs: Int? = null,
)

internal fun appleLivePhotoMotionDigest(motion: File): String? =
    appleLivePhotoMotionFacts(motion)?.identifierSha256

internal fun isLiveMotionVideoHeader(header: ByteArray): Boolean =
    header.fileTypeBrands()?.let(::quickTimeBrand) != null

internal fun appleLivePhotoMotionFacts(motion: File): AppleLivePhotoMotionFacts? = readMetadata(motion) { file ->
    val brands = file.fileTypeBrands() ?: return@readMetadata null
    val quickTime = quickTimeBrand(brands) ?: return@readMetadata null
    val movie = file.topLevel("moov", MAX_MOVIE_BOX) ?: return@readMetadata null
    val children = movie.readBox(0, 0, movie.size.toLong()).children(movie)
    val identifier = motionIdentifier(movie, children)?.let(::contentIdentifierDigest) ?: return@readMetadata null
    val stillTimeMs = try {
        stillImageTimeMs(movie, children)
    } catch (_: InvalidAppleMetadata) {
        // Optional timed metadata does not affect a valid pairing identifier.
        null
    }
    AppleLivePhotoMotionFacts(identifier, quickTime, stillTimeMs)
}

private fun quickTimeBrand(brands: List<String>): Boolean? =
    when {
        brands.first() == "crx " -> null
        brands.first() == "qt  " -> true
        brands.any { it == "avif" || it == "avis" || it in heifBrands } -> null
        brands.any { it in mp4Brands } -> false
        "qt  " in brands -> true
        else -> null
    }

private fun contentIdentifierDigest(value: String): String? {
    val canonical = value.trim().uppercase(Locale.ROOT)
    if (!contentIdentifierPattern.matches(canonical)) return null
    return MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8)).toHexString()
}

private fun <T> readMetadata(file: File, read: (RandomAccessFile) -> T?): T? = try {
    RandomAccessFile(file, "r").use(read)
} catch (_: IOException) {
    null
} catch (_: InvalidAppleMetadata) {
    null
}

private class InvalidAppleMetadata : Exception()

private fun requireStructure(valid: Boolean) {
    if (!valid) throw InvalidAppleMetadata()
}

private fun RandomAccessFile.readBytesAt(offset: Long, size: Int): ByteArray {
    requireStructure(offset >= 0L && size >= 0 && offset <= length() - size)
    seek(offset)
    return ByteArray(size).also(::readFully)
}

private fun ByteArray.u8(offset: Int): Int {
    requireStructure(offset in indices)
    return this[offset].toInt() and 0xff
}

private fun ByteArray.matches(offset: Int, value: String, end: Int = size): Boolean =
    offset >= 0 && value.length <= end - offset && value.indices.all { u8(offset + it) == value[it].code }

private fun ByteArray.fourCc(offset: Int): String {
    requireStructure(offset >= 0 && offset <= size - 4)
    return String(this, offset, 4, Charsets.ISO_8859_1)
}

private class MetadataCursor(
    private val bytes: ByteArray,
    var position: Int = 0,
    private val end: Int = bytes.size,
    private val littleEndian: Boolean = false,
) {
    fun integer(width: Int): Long {
        requireStructure((width == 0 || width == 1 || width == 2 || width == 4 || width == 8) && position >= 0 && width <= end - position)
        var value = 0L
        for (index in 0 until width) {
            val offset = if (littleEndian) width - index - 1 else index
            val digit = bytes.u8(position + offset)
            requireStructure(value <= (Long.MAX_VALUE - digit) / 256)
            value = value * 256 + digit
        }
        position += width
        return value
    }

    fun skip(count: Int) {
        requireStructure(count >= 0 && position >= 0 && count <= end - position)
        position += count
    }
}

private fun jpegExif(bytes: ByteArray): ByteArray? {
    var cursor = 2
    var exif: ByteArray? = null
    repeat(1024) {
        requireStructure(bytes.u8(cursor) == 0xff)
        var fill = 0
        while (bytes.u8(cursor + 1) == 0xff) {
            cursor++
            requireStructure(++fill <= 64)
        }
        when (val marker = bytes.u8(cursor + 1)) {
            0xda, 0xd9 -> return exif
            0x01, in 0xd0..0xd7 -> cursor += 2
            else -> {
                val length = MetadataCursor(bytes, cursor + 2).integer(2).toInt()
                val end = cursor + 2 + length
                requireStructure(length >= 2 && end <= bytes.size)
                if (exif == null && marker == 0xe1 && bytes.matches(cursor + 4, "Exif\u0000\u0000", end)) {
                    exif = bytes.copyOfRange(cursor + 10, end)
                }
                cursor = end
            }
        }
    }
    throw InvalidAppleMetadata()
}

private data class TiffField(val type: Int, val count: Long, val inlinePosition: Int, val pointer: Long) {
    fun bytes(bytes: ByteArray, unitSize: Int = 1): ByteArray {
        requireStructure(count > 0L && count <= bytes.size / unitSize)
        val byteCount = count.toInt() * unitSize
        val offset = if (byteCount <= 4) inlinePosition.toLong() else pointer
        requireStructure(offset >= 0 && offset <= bytes.size - byteCount)
        return bytes.copyOfRange(offset.toInt(), offset.toInt() + byteCount)
    }
}

private fun ByteArray.littleEndian(offset: Int): Boolean = when {
    matches(offset, "II") -> true
    matches(offset, "MM") -> false
    else -> throw InvalidAppleMetadata()
}

private fun ByteArray.tiffField(ifd: Long, little: Boolean, sought: Int): TiffField? {
    requireStructure(ifd >= 8 && ifd <= size - 2)
    val reader = MetadataCursor(this, ifd.toInt(), littleEndian = little)
    val count = reader.integer(2).toInt()
    requireStructure(count <= 1024 && count * 12 <= size - reader.position)
    repeat(count) {
        val tag = reader.integer(2).toInt()
        val type = reader.integer(2).toInt()
        val itemCount = reader.integer(4)
        val inlinePosition = reader.position
        val pointer = reader.integer(4)
        if (tag == sought) return TiffField(type, itemCount, inlinePosition, pointer)
    }
    return null
}

private fun stillIdentifier(tiff: ByteArray): String? {
    val little = tiff.littleEndian(0)
    val reader = MetadataCursor(tiff, 2, littleEndian = little)
    requireStructure(reader.integer(2) == 42L)
    val exif = tiff.tiffField(reader.integer(4), little, EXIF_IFD) ?: return null
    val width = when (exif.type) {
        3 -> 2
        4, 13 -> 4
        else -> throw InvalidAppleMetadata()
    }
    val exifOffset = MetadataCursor(exif.bytes(tiff, width), littleEndian = little).integer(width)
    val note = tiff.tiffField(exifOffset, little, MAKER_NOTE)?.takeIf { it.type == 7 || it.type == 1 }
        ?.bytes(tiff) ?: return null
    return makerNoteIdentifier(note)
}

internal fun hasAppleLivePhotoMakerNote(note: ByteArray): Boolean = try {
    makerNoteIdentifier(note)?.let(::contentIdentifierDigest) != null
} catch (_: InvalidAppleMetadata) {
    false
}

private fun makerNoteIdentifier(note: ByteArray): String? {
    if (!note.matches(0, "Apple iOS\u0000")) return null
    val identifier = note.tiffField(14, note.littleEndian(12), APPLE_CONTENT_IDENTIFIER)
        ?.takeIf { it.type == 2 && it.count <= 1024 }?.bytes(note) ?: return null
    val end = identifier.indexOf(0).takeIf { it >= 0 } ?: identifier.size
    return String(identifier, 0, end, Charsets.ISO_8859_1)
}

private data class MetadataBox(val type: String, val start: Long, val body: Long, val end: Long) {
    val size: Long get() = end - start
    val bodyIndex: Int get() = body.toInt()
    val endIndex: Int get() = end.toInt()

    fun reader(bytes: ByteArray, skip: Int = 0): MetadataCursor =
        MetadataCursor(bytes, bodyIndex, endIndex).also { it.skip(skip) }

    fun children(bytes: ByteArray, skip: Int = 0): List<MetadataBox> =
        bytes.boxes(bodyIndex + skip, endIndex)
}

private fun ByteArray.readBox(local: Int, start: Long, end: Long, allowToEnd: Boolean = false): MetadataBox {
    requireStructure(end - start >= 8L)
    val cursor = MetadataCursor(this, local)
    val shortSize = cursor.integer(4)
    val type = fourCc(cursor.position)
    cursor.skip(4)
    val size = when (shortSize) {
        0L -> {
            requireStructure(allowToEnd && type in setOf("mdat", "free", "skip", "mpvd"))
            end - start
        }
        1L -> cursor.integer(8)
        else -> shortSize
    }
    val header = cursor.position - local + if (type == "uuid") 16 else 0
    requireStructure(size >= header && size <= end - start)
    return MetadataBox(type, start, start + header, start + size)
}

private fun ByteArray.boxes(start: Int, end: Int): List<MetadataBox> {
    requireStructure(start >= 0 && end in start..size)
    val boxes = ArrayList<MetadataBox>()
    var position = start
    while (position < end) {
        requireStructure(boxes.size < 4096)
        val box = readBox(position, position.toLong(), end.toLong())
        boxes.add(box)
        position = box.endIndex
    }
    return boxes
}

private fun RandomAccessFile.fileTypeBrands(): List<String>? = readBytesAt(0, minOf(512L, length()).toInt()).fileTypeBrands()

private fun ByteArray.fileTypeBrands(): List<String>? {
    if (size < 12 || !matches(4, "ftyp")) return null
    val boxSize = MetadataCursor(this).integer(4)
    if (boxSize !in 16L..4096L || boxSize % 4 != 0L) return null
    val end = minOf(boxSize.toInt(), size)
    return listOf(fourCc(8)) + (16..(end - 4) step 4).map { fourCc(it) }
}

private fun RandomAccessFile.topLevel(type: String, maximum: Int): ByteArray? {
    val end = length()
    var position = 0L
    var found: MetadataBox? = null
    var count = 0
    while (position < end) {
        requireStructure(++count <= 1024)
        val header = readBytesAt(position, minOf(32L, end - position).toInt())
        val box = header.readBox(0, position, end, allowToEnd = true)
        if (found == null && box.type == type) found = box
        position = box.end
    }
    val box = found ?: return null
    requireStructure(box.size <= maximum)
    return readBytesAt(box.start, box.size.toInt())
}

private fun motionIdentifier(movie: ByteArray, children: List<MetadataBox>): String? {
    val containsVideo = children.asSequence().filter { it.type == "trak" }.any { track ->
        val media = track.children(movie).find { it.type == "mdia" }
        val handler = media?.children(movie)?.find { it.type == "hdlr" }
        handler != null && movie.matches(handler.bodyIndex + 8, "vide", handler.endIndex)
    }
    if (!containsVideo) return null
    val cameraMeta = children.filter { it.type == "meta" }
    val remuxedMeta = children.filter { it.type == "udta" }.flatMap { it.children(movie).filter { box -> box.type == "meta" } }
    return (cameraMeta.asSequence() + remuxedMeta.asSequence()).take(4).firstNotNullOfOrNull { keyedIdentifier(movie, it) }
}

private fun keyedIdentifier(movie: ByteArray, meta: MetadataBox): String? {
    val plain = try {
        meta.children(movie)
    } catch (_: InvalidAppleMetadata) {
        emptyList()
    }
    val children = if (plain.any { it.type == "hdlr" || it.type == "keys" }) plain else meta.children(movie, 4)
    val keys = children.find { it.type == "keys" } ?: return null
    val values = children.find { it.type == "ilst" } ?: return null
    val keyReader = keys.reader(movie, 4)
    val count = keyReader.integer(4)
    requireStructure(count <= 1024)
    var keyIndex = 0L
    for (index in 1..count) {
        val size = keyReader.integer(4)
        val position = keyReader.position
        requireStructure(size >= 8 && size - 4 <= keys.endIndex - position)
        if (keyIndex == 0L && size - 8 == CONTENT_IDENTIFIER_KEY.length.toLong() &&
            movie.matches(position, "mdta") && movie.matches(position + 4, CONTENT_IDENTIFIER_KEY)
        ) {
            keyIndex = index
        }
        keyReader.skip(size.toInt() - 4)
    }
    if (keyIndex == 0L) return null
    val entry = values.children(movie).find {
        MetadataCursor(movie, it.start.toInt() + 4).integer(4) == keyIndex
    } ?: return null
    val data = entry.children(movie).find { it.type == "data" } ?: throw InvalidAppleMetadata()
    val dataReader = data.reader(movie)
    if (dataReader.integer(4) != 1L) return null
    dataReader.skip(4)
    val length = data.endIndex - dataReader.position
    requireStructure(length in 0..256)
    return try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(movie, dataReader.position, length)).toString()
    } catch (_: CharacterCodingException) {
        null
    }
}

private const val STILL_IMAGE_TIME_KEY = "com.apple.quicktime.still-image-time"
private const val MAX_TIMING_ENTRIES = 16_384
private const val MAX_EDIT_ENTRIES = 64
private const val MAX_STILL_IMAGE_TIME_MS = 60_000
private const val QUICKTIME_UNIT_RATE = 0x0001_0000L
private const val MAX_PRECISE_BMFF_INTEGER = 9_007_199_254_740_991L

private data class MovieTiming(val timescale: Long, val duration: Long)

private fun MetadataBox.child(bytes: ByteArray, type: String): MetadataBox? =
    children(bytes).find { it.type == type }

private fun MetadataCursor.timingInteger(width: Int): Long =
    integer(width).also { requireStructure(it <= MAX_PRECISE_BMFF_INTEGER) }

private fun headerTiming(bytes: ByteArray, header: MetadataBox): MovieTiming {
    val reader = header.reader(bytes)
    val version = reader.integer(1)
    requireStructure(version == 0L || version == 1L)
    reader.skip(if (version == 1L) 19 else 11)
    val timescale = reader.integer(4)
    val duration = reader.timingInteger(if (version == 1L) 8 else 4)
    return MovieTiming(timescale, duration)
}

private fun declaresStillImageTime(bytes: ByteArray, descriptions: MetadataBox): Boolean {
    val reader = descriptions.reader(bytes, 4)
    if (reader.integer(4) == 0L) return false
    val position = reader.position
    val entry = bytes.readBox(position, position.toLong(), descriptions.end)
    if (entry.type != "mebx") return false
    // A sample entry begins with six reserved bytes and a data reference index.
    val keys = entry.children(bytes, 8).find { it.type == "keys" } ?: return false
    val onlyKey = keys.children(bytes).singleOrNull() ?: return false
    val descriptor = onlyKey.child(bytes, "keyd") ?: return false
    return descriptor.end - descriptor.body == 4L + STILL_IMAGE_TIME_KEY.length &&
        bytes.matches(descriptor.bodyIndex, "mdta", descriptor.endIndex) &&
        bytes.matches(descriptor.bodyIndex + 4, STILL_IMAGE_TIME_KEY, descriptor.endIndex)
}

private fun firstValueSampleTime(bytes: ByteArray, table: MetadataBox): Long? {
    val boxes = table.children(bytes)
    val sizes = boxes.find { it.type == "stsz" } ?: return null
    val times = boxes.find { it.type == "stts" } ?: return null
    if (boxes.any { it.type == "ctts" }) return null
    val sizeReader = sizes.reader(bytes, 4)
    val uniformSize = sizeReader.integer(4)
    val samples = minOf(sizeReader.integer(4), MAX_TIMING_ENTRIES.toLong()).toInt()
    val sampleIndex = when {
        samples == 0 -> return null
        uniformSize >= 9 -> 0
        uniformSize != 0L -> return null
        // Empty metadata samples carry only the eight-byte item header.
        else -> (0 until samples).firstOrNull { sizeReader.integer(4) >= 9 } ?: return null
    }
    val timeReader = times.reader(bytes, 4)
    val entries = timeReader.integer(4)
    requireStructure(entries <= MAX_TIMING_ENTRIES)
    var before = sampleIndex.toLong()
    var time = 0L
    repeat(entries.toInt()) {
        val count = timeReader.integer(4)
        val delta = timeReader.integer(4)
        if (before < count) return time + before * delta
        time += count * delta
        before -= count
    }
    return null
}

private fun readEditMediaStart(reader: MetadataCursor, wide: Boolean): Long {
    val high = reader.integer(4)
    if (!wide) return if (high == 0xffff_ffffL) -1 else high
    val low = reader.integer(4)
    if (high == 0xffff_ffffL && low == 0xffff_ffffL) return -1
    requireStructure(high <= 0x1f_ffffL)
    return (high shl 32) + low
}

private fun presentationSeconds(
    bytes: ByteArray,
    track: MetadataBox,
    sampleTime: Long,
    mediaScale: Long,
    movieScale: Long,
): Double? {
    val edits = track.child(bytes, "edts")?.child(bytes, "elst")
        ?: return sampleTime.toDouble() / mediaScale
    val reader = edits.reader(bytes)
    val version = reader.integer(1)
    requireStructure(version == 0L || version == 1L)
    val wide = version == 1L
    reader.skip(3)
    val entries = reader.integer(4)
    requireStructure(entries <= MAX_EDIT_ENTRIES)
    var movieCursor = 0.0
    repeat(entries.toInt()) { index ->
        val segment = reader.timingInteger(if (wide) 8 else 4)
        val start = readEditMediaStart(reader, wide)
        val rate = reader.integer(4)
        if (start != -1L) {
            if (rate != QUICKTIME_UNIT_RATE) return null
            val mediaDuration = segment.toDouble() * mediaScale / movieScale
            val lastOpenEdit = index.toLong() == entries - 1 && segment == 0L
            if (sampleTime >= start && (sampleTime < start + mediaDuration || lastOpenEdit)) {
                return movieCursor / movieScale + (sampleTime - start).toDouble() / mediaScale
            }
        }
        movieCursor += segment
    }
    return null
}

/** Reads a single unambiguous Apple metadata sample on the movie timeline. */
private fun stillImageTimeMs(bytes: ByteArray, movieBoxes: List<MetadataBox>): Int? {
    val movieHeader = movieBoxes.find { it.type == "mvhd" } ?: return null
    val movie = headerTiming(bytes, movieHeader)
    if (movie.timescale == 0L) return null
    var found: Int? = null
    for (track in movieBoxes) {
        if (track.type != "trak") continue
        val media = track.child(bytes, "mdia") ?: continue
        val handler = media.child(bytes, "hdlr") ?: continue
        if (!bytes.matches(handler.bodyIndex + 8, "meta", handler.endIndex)) continue
        val table = media.child(bytes, "minf")?.child(bytes, "stbl") ?: continue
        val descriptions = table.child(bytes, "stsd") ?: continue
        val mediaHeader = media.child(bytes, "mdhd") ?: continue
        if (!declaresStillImageTime(bytes, descriptions)) continue
        val mediaTiming = headerTiming(bytes, mediaHeader)
        if (mediaTiming.timescale == 0L) continue
        val sampleTime = firstValueSampleTime(bytes, table) ?: continue
        val seconds = presentationSeconds(bytes, track, sampleTime, mediaTiming.timescale, movie.timescale)
            ?: continue
        if (found != null) return null
        found = (seconds * 1_000).roundToInt()
    }
    val milliseconds = found ?: return null
    val movieMs = movie.duration.toDouble() * 1_000 / movie.timescale
    return milliseconds.takeIf { it in 0..MAX_STILL_IMAGE_TIME_MS && (movie.duration == 0L || it <= movieMs) }
}

private fun heifExif(file: RandomAccessFile): ByteArray? {
    val bytes = file.topLevel("meta", MAX_HEIF_META) ?: return null
    val meta = bytes.readBox(0, 0, bytes.size.toLong())
    val children = meta.children(bytes, 4)
    fun one(type: String): MetadataBox? {
        val matches = children.filter { it.type == type }
        requireStructure(matches.size <= 1)
        return matches.firstOrNull()
    }
    val primary = one("pitm")?.let { it.reader(bytes, 4).integer(if (bytes.u8(it.bodyIndex) == 0) 2 else 4) }
    val items = one("iinf") ?: return null
    val exifIds = exifItemIds(bytes, items)
    if (exifIds.isEmpty()) return null
    val descriptions = one("iref")?.let { reference ->
        val width = if (bytes.u8(reference.bodyIndex) == 0) 2 else 4
        reference.children(bytes, 4).filter { it.type == "cdsc" }.mapNotNull { description ->
            val reader = description.reader(bytes)
            val from = reader.integer(width)
            val count = reader.integer(2).toInt()
            var matches = false
            repeat(count) {
                if (reader.integer(width) == primary) matches = true
            }
            from.takeIf { matches }
        }.toSet()
    }.orEmpty()
    val identifier = exifIds.firstOrNull { it in descriptions } ?: exifIds.first()
    val locations = one("iloc") ?: throw InvalidAppleMetadata()
    val exif = readHeifExtent(file, bytes, locations, one("idat"), identifier)
    val skip = MetadataCursor(exif).integer(4)
    requireStructure(skip <= exif.size - 4L)
    return exif.copyOfRange(4 + skip.toInt(), exif.size)
}

private fun exifItemIds(bytes: ByteArray, items: MetadataBox): List<Long> {
    val countWidth = if (bytes.u8(items.bodyIndex) == 0) 2 else 4
    val count = items.reader(bytes, 4).integer(countWidth)
    val entries = items.children(bytes, 4 + countWidth).filter { it.type == "infe" }
    requireStructure(count <= 4096 && entries.size.toLong() == count)
    return entries.mapNotNull { item ->
        val version = bytes.u8(item.bodyIndex)
        if (version < 2) return@mapNotNull null
        val reader = item.reader(bytes, 4)
        val id = reader.integer(if (version == 2) 2 else 4)
        reader.skip(2)
        id.takeIf { bytes.matches(reader.position, "Exif", item.endIndex) }
    }
}

private data class HeifExtent(val offset: Long, val length: Int)

private fun readHeifExtent(
    file: RandomAccessFile,
    bytes: ByteArray,
    locations: MetadataBox,
    idat: MetadataBox?,
    exifId: Long,
): ByteArray {
    val version = bytes.u8(locations.bodyIndex)
    requireStructure(version <= 2)
    val reader = locations.reader(bytes, 4)
    val sizes = reader.integer(2).toInt()
    val offsetWidth = sizes ushr 12
    val lengthWidth = (sizes ushr 8) and 15
    val baseWidth = (sizes ushr 4) and 15
    val indexWidth = if (version == 0) 0 else sizes and 15
    requireStructure(listOf(offsetWidth, lengthWidth, baseWidth, indexWidth).all { it == 0 || it == 4 || it == 8 })
    val idWidth = if (version < 2) 2 else 4
    val count = reader.integer(idWidth)
    requireStructure(count <= 4096)
    val identifiers = mutableSetOf<Long>()
    val extents = mutableListOf<HeifExtent>()
    var exifMethod: Int? = null
    var total = 0
    repeat(count.toInt()) {
        val id = reader.integer(idWidth)
        requireStructure(identifiers.add(id))
        val method = if (version == 0) 0 else reader.integer(2).toInt() and 15
        reader.skip(2)
        val base = reader.integer(baseWidth)
        val extentCount = reader.integer(2)
        requireStructure(extentCount <= 64)
        if (id == exifId) exifMethod = method
        repeat(extentCount.toInt()) {
            reader.skip(indexWidth)
            val offset = reader.integer(offsetWidth)
            val length = reader.integer(lengthWidth)
            if (id == exifId) {
                requireStructure(length in 1..(MAX_HEIF_EXIF - total).toLong() && offset <= Long.MAX_VALUE - base)
                extents.add(HeifExtent(base + offset, length.toInt()))
                total += length.toInt()
            }
        }
    }
    requireStructure(extents.isNotEmpty())
    val output = ByteArray(total)
    var cursor = 0
    for ((offset, length) in extents) {
        when (exifMethod) {
            0 -> file.readBytesAt(offset, length).copyInto(output, cursor)
            1 -> {
                val data = idat ?: throw InvalidAppleMetadata()
                requireStructure(offset <= data.end - data.body - length)
                val start = data.bodyIndex + offset.toInt()
                bytes.copyInto(output, cursor, start, start + length)
            }
            else -> throw InvalidAppleMetadata()
        }
        cursor += length
    }
    return output
}
