package com.artvenn.app.publishing

import android.media.ExifInterface
import com.artvenn.model.OriginalStillType
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.serialization.Serializable
import org.w3c.dom.Element
import org.xml.sax.InputSource

private const val CONTAINER = "http://ns.google.com/photos/1.0/container/"
private const val ITEM = "http://ns.google.com/photos/1.0/container/item/"
private const val CAMERA = "http://ns.google.com/photos/1.0/camera/"
private const val MAX_XMP_BYTES = 1024 * 1024
private const val MAX_VIDEO_BOXES = 10_000
private val decimalValue = Regex("[0-9]{1,15}")

@Serializable
internal data class PreparedMotionPhoto(
    val stillTimeMs: Int?,
    val primaryLength: Long? = null,
    val videoOffset: Long? = null,
    val videoLength: Long? = null,
)

internal fun hasPublishingMotionPhotoMetadata(packet: ByteArray): Boolean {
    val header = packet.decodeToString(endIndex = minOf(packet.size, MAX_XMP_BYTES))
    return CONTAINER in header && "MotionPhoto" in header
}

internal fun readPublishingMotionPhoto(file: File, type: OriginalStillType): PreparedMotionPhoto? {
    if (type !in setOf(OriginalStillType.JPEG, OriginalStillType.HEIC, OriginalStillType.HEIF)) return null
    val packet = try {
        ExifInterface(file.absolutePath).getAttributeBytes(ExifInterface.TAG_XMP)
    } catch (_: IOException) {
        null // The normal still decoder has already checked this image.
    } ?: return null
    return validatePublishingMotionPhoto(file, type, packet)
}

internal fun validatePublishingMotionPhoto(
    file: File,
    type: OriginalStillType,
    packet: ByteArray,
): PreparedMotionPhoto? {
    if (!hasPublishingMotionPhotoMetadata(packet)) return null
    require(packet.size <= MAX_XMP_BYTES)
    val xml = packet.decodeToString(throwOnInvalidSequence = true).trimEnd('\u0000')
    // DTD declarations are forbidden. Parse decoded UTF-8 through a reader so an XML
    // encoding declaration cannot change the byte interpretation after this check.
    require("<!DOCTYPE" !in xml && "<!ENTITY" !in xml)
    val document = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        .newDocumentBuilder().parse(InputSource(StringReader(xml)))
    val directories = document.getElementsByTagNameNS(CONTAINER, "Directory")
    if (directories.length == 0) return null
    require(directories.length == 1)
    val fields = (directories.item(0) as Element).getElementsByTagNameNS(CONTAINER, "Item")
    require(fields.length in 2..16)
    val items = List(fields.length) { index -> (fields.item(index) as Element).readMotionItem() }
    val first = items.first()
    val last = items.last()
    val jpeg = type == OriginalStillType.JPEG
    require(first.semantic == "Primary" && last.semantic == "MotionPhoto")
    require(items.count { it.semantic == "Primary" } == 1 && items.count { it.semantic == "MotionPhoto" } == 1)
    require(if (jpeg) first.mime == "image/jpeg" else first.mime in setOf("image/heic", "image/heif"))
    require(last.mime in setOf("video/mp4", "video/quicktime") && last.padding == 0L)
    require(jpeg || first.padding == 8L)
    val trailingBytes = first.padding + items.drop(1).sumOf {
        val length = requireNotNull(it.length)
        require(length > 0)
        length + it.padding
    }
    val primaryLength = file.length() - trailingBytes
    require(primaryLength >= 2 && (first.length == null || first.length == 0L || first.length == primaryLength))
    val videoLength = requireNotNull(last.length)
    require(videoLength >= 24)
    val videoOffset = file.length() - videoLength
    RandomAccessFile(file, "r").use { bytes ->
        if (jpeg) {
            bytes.seek(primaryLength - 2)
            require(bytes.readUnsignedShort() == 0xffd9)
        } else {
            bytes.seek(videoOffset - 8)
            require(bytes.readInt().toUInt().toLong() == videoLength + 8)
            require(bytes.readInt() == 0x6d707664) // mpvd
        }
        bytes.validateMotionVideo(videoOffset)
    }

    val descriptions = document.getElementsByTagName("*")
    var stillTimeMs: Int? = null
    for (index in 0 until descriptions.length) {
        val timestamp = (descriptions.item(index) as Element)
            .getAttributeNS(CAMERA, "MotionPhotoPresentationTimestampUs")
        val us = timestamp.takeIf(decimalValue::matches)?.toLong()
        if (us != null && us <= 60_000_000) {
            stillTimeMs = ((us + 500) / 1_000).toInt()
            break
        }
    }
    return PreparedMotionPhoto(stillTimeMs, primaryLength, videoOffset, videoLength)
}

private data class MotionItem(val semantic: String, val mime: String, val length: Long?, val padding: Long)

private fun Element.readMotionItem(): MotionItem {
    fun field(name: String): String = getAttributeNS(ITEM, name).ifEmpty {
        val elements = getElementsByTagNameNS(ITEM, name)
        require(elements.length <= 1)
        elements.item(0)?.textContent.orEmpty()
    }.trim()

    fun decimal(name: String): Long? {
        val value = field(name)
        if (value.isEmpty()) return null
        require(decimalValue.matches(value))
        return value.toLong()
    }

    val semantic = field("Semantic")
    val mime = field("Mime")
    require(semantic.isNotEmpty() && mime.isNotEmpty())
    return MotionItem(semantic, mime, decimal("Length"), decimal("Padding") ?: 0)
}

private fun RandomAccessFile.validateMotionVideo(start: Long) {
    val end = length()
    var offset = start
    var boxes = 0
    var hasMovieMetadata = false
    while (offset < end) {
        val remaining = end - offset
        require(++boxes <= MAX_VIDEO_BOXES && remaining >= 8)
        seek(offset)
        val shortSize = readInt().toUInt().toLong()
        val boxType = readInt()
        if (offset == start) require(boxType == 0x66747970 && shortSize >= 16) // ftyp
        if (boxType == 0x6d6f6f76) hasMovieMetadata = true // moov
        val size = when (shortSize) {
            0L -> remaining
            1L -> {
                require(remaining >= 16)
                readLong().also { require(it >= 16) }
            }
            else -> shortSize
        }
        require(size in 8..remaining)
        offset += size
    }
    require(hasMovieMetadata)
}
