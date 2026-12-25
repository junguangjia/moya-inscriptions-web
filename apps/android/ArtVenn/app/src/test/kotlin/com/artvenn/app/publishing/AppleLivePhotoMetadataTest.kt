package com.artvenn.app.publishing

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppleLivePhotoMetadataTest {
    @get:Rule val folder = TemporaryFolder()

    private val identifier = "c46bee3b-351f-449f-8d4d-4deca782f4d0"
    private val otherIdentifier = "ce7e8dee-7668-42e4-9189-756a447a4e5c"
    private val expected = MessageDigest.getInstance("SHA-256")
        .digest("C46BEE3B-351F-449F-8D4D-4DECA782F4D0".toByteArray()).toHexString()

    @Test
    fun jpegAndHeifFindTheSameMakerNoteIdentifier() {
        val jpeg = file("still.jpg", jpeg(identifier, ByteOrder.LITTLE_ENDIAN))
        val heif = file("still.heic", heif(identifier, ByteOrder.BIG_ENDIAN))
        assertEquals(expected, appleLivePhotoStillDigest(jpeg))
        assertEquals(expected, appleLivePhotoStillDigest(heif))
    }

    @Test
    fun quickTimePlainAndFullBoxMetadataMatchCanonicalStillDigest() {
        val still = file("still.jpg", jpeg(identifier, ByteOrder.BIG_ENDIAN))
        val direct = file("camera.mov", movie(" $identifier ", false))
        val remuxed = file("remux.mp4", movie(identifier, true))
        assertEquals(expected, appleLivePhotoStillDigest(still))
        assertEquals(expected, appleLivePhotoMotionDigest(direct))
        assertEquals(expected, appleLivePhotoMotionDigest(remuxed))
        assertEquals(AppleLivePhotoMotionFacts(expected, true), appleLivePhotoMotionFacts(direct))
        assertEquals(AppleLivePhotoMotionFacts(expected, false), appleLivePhotoMotionFacts(remuxed))
        assertNotEquals(
            appleLivePhotoStillDigest(still),
            appleLivePhotoMotionDigest(file("other.mov", movie(otherIdentifier, false))),
        )
    }

    @Test
    fun scansPastLargeMediaDataAndOnlyReadsBoundedMovieMetadata() {
        val recording = folder.newFile("recording.mov")
        val mediaDataSize = 32 * 1024 * 1024
        val signature = fileType("qt  ")
        RandomAccessFile(recording, "rw").use {
            it.write(signature)
            it.write(u32(mediaDataSize) + ascii("mdat"))
            it.seek(signature.size + mediaDataSize.toLong())
            it.write(movieBox(identifier, false, 1))
        }
        assertEquals(expected, appleLivePhotoMotionDigest(recording))
    }

    @Test
    fun rejectsInvalidContentIdentifierAndUnsupportedValueType() {
        val badStill = file("bad.jpg", jpeg("ordinary image", ByteOrder.BIG_ENDIAN))
        val badMovie = file("bad.mov", movie(identifier, false, dataType = 2))
        val badValue = file("badvalue.mov", movie("ordinary movie", false))
        val malformedUtf8 = file(
            "badtext.mov",
            movie(identifier, false).also { bytes ->
                val valueAt = bytes.toString(Charsets.ISO_8859_1).indexOf(identifier)
                bytes[valueAt] = 0xff.toByte()
            },
        )
        assertNull(appleLivePhotoStillDigest(badStill))
        assertNull(appleLivePhotoMotionDigest(badMovie))
        assertNull(appleLivePhotoMotionDigest(badValue))
        assertNull(appleLivePhotoMotionDigest(malformedUtf8))
    }

    @Test
    fun rejectsTruncatedContainersAndOutOfBoundsMakerNote() {
        val truncatedJpeg = file("truncated.jpg", jpeg(identifier, ByteOrder.BIG_ENDIAN).dropLast(2).toByteArray())
        val truncatedMovie = file("broken.mov", movie(identifier, false).dropLast(1).toByteArray())
        val note = tiff(identifier, ByteOrder.BIG_ENDIAN)
        // First Exif field points outside of the embedded Apple MakerNote.
        note[36] = 0x7f.toByte()
        val brokenNote = file("broken.jpg", jpegExif(note))
        assertNull(appleLivePhotoStillDigest(truncatedJpeg))
        assertNull(appleLivePhotoStillDigest(brokenNote))
        assertNull(appleLivePhotoMotionDigest(truncatedMovie))
    }

    @Test
    fun findsTheFirstNonemptyTimedSampleAfterLeadingEmptySamples() {
        val media = file("timed.mov", timedMovie(timingTrack(sampleTime = 275)))
        val uniform = file("uniform.mov", timedMovie(timingTrack(sampleTime = 0)))
        assertEquals(AppleLivePhotoMotionFacts(expected, true, 275), appleLivePhotoMotionFacts(media))
        assertEquals(0, appleLivePhotoMotionFacts(uniform)?.stillTimeMs)
    }

    @Test
    fun mapsAnEmptyEditAndNonzeroMediaStartOntoTheMovieTimeline() {
        val edits = box(
            "elst",
            u32(0) + u32(2) +
                u32(120) + u32(-1) + u32(0x00010000) +
                u32(1_880) + u32(300) + u32(0x00010000),
        )
        val media = file("edited.mov", timedMovie(timingTrack(sampleTime = 500, edits = edits)))
        assertEquals(320, appleLivePhotoMotionFacts(media)?.stillTimeMs)
    }

    @Test
    fun mapsWideTimingAndAnOpenEndedFinalEdit() {
        val edits = box(
            "elst",
            u32(1 shl 24) + u32(2) +
                u64(200) + u64(-1) + u32(0x00010000) +
                u64(0) + u64(150) + u32(0x00010000),
        )
        val track = timingTrack(sampleTime = 500, edits = edits, wide = true)
        val media = file("wide.mov", timedMovie(track, wide = true))
        assertEquals(550, appleLivePhotoMotionFacts(media)?.stillTimeMs)
    }

    @Test
    fun ignoresAmbiguousUnmappedAndOutOfBoundsTimesButPreservesPairing() {
        val single = timingTrack(sampleTime = 275)
        val wrongRate = box("elst", u32(0) + u32(1) + u32(2_000) + u32(0) + u32(0x00020000))
        val examples = listOf(
            timedMovie(single + single),
            timedMovie(timingTrack(sampleTime = 275, extraKey = true)),
            timedMovie(timingTrack(sampleTime = 275, compositionOffset = true)),
            timedMovie(timingTrack(sampleTime = 275, edits = wrongRate)),
            timedMovie(single, movieDuration = 200),
            timedMovie(timingTrack(sampleTime = 61_001), movieDuration = 70_000),
        )
        examples.forEachIndexed { index, bytes ->
            val media = file("ambiguous-$index.mov", bytes)
            assertEquals(AppleLivePhotoMotionFacts(expected, true), appleLivePhotoMotionFacts(media))
        }
    }

    @Test
    fun keepsTheIdentifierWhenAnOptionalTimingTableIsMalformedOrTooLarge() {
        val tooManyTimingEntries = box("stts", u32(0) + u32(16_385))
        val truncatedSampleSizes = box("stsz", u32(0) + u32(0) + u32(2) + u32(8))
        val tooManyEdits = box("elst", u32(0) + u32(65))
        val examples = listOf(
            timedMovie(timingTrack(sampleTime = 0, overrideTimes = tooManyTimingEntries)),
            timedMovie(timingTrack(sampleTime = 0, overrideSizes = truncatedSampleSizes)),
            timedMovie(timingTrack(sampleTime = 0, edits = tooManyEdits)),
        )
        examples.forEachIndexed { index, bytes ->
            val media = file("malformed-$index.mov", bytes)
            assertEquals(AppleLivePhotoMotionFacts(expected, true), appleLivePhotoMotionFacts(media))
        }
    }

    private fun file(name: String, bytes: ByteArray): File =
        folder.newFile(name).apply { writeBytes(bytes) }

    private fun ascii(value: String) = value.toByteArray(Charsets.ISO_8859_1)

    private fun u16(value: Int, order: ByteOrder = ByteOrder.BIG_ENDIAN): ByteArray =
        ByteBuffer.allocate(2).order(order).putShort(value.toShort()).array()

    private fun u32(value: Int, order: ByteOrder = ByteOrder.BIG_ENDIAN): ByteArray =
        ByteBuffer.allocate(4).order(order).putInt(value).array()

    private fun u64(value: Long): ByteArray = ByteBuffer.allocate(8).putLong(value).array()

    private fun box(type: String, body: ByteArray): ByteArray =
        u32(body.size + 8) + ascii(type) + body

    private fun byteOrder(order: ByteOrder): String =
        if (order == ByteOrder.BIG_ENDIAN) "MM" else "II"

    private fun tiff(id: String, order: ByteOrder): ByteArray {
        val value = ascii(id + "\u0000")
        val note = ascii("Apple iOS\u0000") + byteArrayOf(0, 1) + ascii(byteOrder(order)) +
            u16(1, order) + u16(0x0011, order) + u16(2, order) + u32(value.size, order) +
            u32(32, order) + u32(0, order) + value
        return ascii(byteOrder(order)) + u16(42, order) + u32(8, order) +
            u16(1, order) + u16(0x8769, order) + u16(4, order) + u32(1, order) + u32(26, order) + u32(0, order) +
            u16(1, order) + u16(0x927c, order) + u16(7, order) + u32(note.size, order) + u32(44, order) + u32(0, order) +
            note
    }

    private fun jpeg(id: String, order: ByteOrder): ByteArray = jpegExif(tiff(id, order))

    private fun jpegExif(tiff: ByteArray): ByteArray {
        val exif = ascii("Exif\u0000\u0000") + tiff
        return byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe1.toByte()) +
            u16(exif.size + 2) + exif + byteArrayOf(0xff.toByte(), 0xd9.toByte())
    }

    private fun heif(id: String, order: ByteOrder): ByteArray {
        val exif = u32(0) + tiff(id, order)
        val primary = box("pitm", u32(0) + u16(1))
        val info = box("iinf", u32(0) + u16(1) + box("infe", u32(2 shl 24) + u16(2) + u16(0) + ascii("Exif\u0000")))
        val locations = box(
            "iloc",
            u32(1 shl 24) + u16(0x4400) + u16(1) + u16(2) + u16(1) +
                u16(0) + u16(1) + u32(0) + u32(exif.size),
        )
        return box("ftyp", ascii("heic") + u32(0) + ascii("mif1")) +
            box("meta", u32(0) + primary + info + locations + box("idat", exif))
    }

    private fun fileType(brand: String): ByteArray = box("ftyp", ascii(brand) + u32(0))

    private fun movie(id: String, remuxed: Boolean, dataType: Int = 1): ByteArray =
        fileType(if (remuxed) "mp42" else "qt  ") + movieBox(id, remuxed, dataType)

    private fun movieBox(id: String, remuxed: Boolean, dataType: Int, timing: ByteArray = byteArrayOf()): ByteArray {
        val keys = box(
            "keys",
            u32(0) + u32(2) + box("mdta", ascii("unused.key")) +
                box("mdta", ascii("com.apple.quicktime.content.identifier")),
        )
        val data = box("data", u32(dataType) + u32(0) + id.toByteArray(Charsets.UTF_8))
        val values = box("ilst", u32(data.size + 8) + u32(2) + data)
        val meta = box("meta", (if (remuxed) u32(0) else byteArrayOf()) + keys + values)
        val track = box("trak", box("mdia", box("hdlr", u32(0) + u32(0) + ascii("vide"))))
        return box("moov", (if (remuxed) box("udta", meta) else meta) + track + timing)
    }

    private fun timedMovie(tracks: ByteArray, movieDuration: Int = 2_000, wide: Boolean = false): ByteArray =
        fileType("qt  ") + movieBox(identifier, false, 1, timingHeader("mvhd", movieDuration, wide) + tracks)

    private fun timingHeader(name: String, duration: Int, wide: Boolean): ByteArray = if (wide) {
        box(name, u32(1 shl 24) + u64(0) + u64(0) + u32(1_000) + u64(duration.toLong()))
    } else {
        box(name, u32(0) + u32(0) + u32(0) + u32(1_000) + u32(duration))
    }

    private fun timingTrack(
        sampleTime: Int,
        edits: ByteArray? = null,
        wide: Boolean = false,
        extraKey: Boolean = false,
        compositionOffset: Boolean = false,
        overrideTimes: ByteArray? = null,
        overrideSizes: ByteArray? = null,
    ): ByteArray {
        val key = box("\u0000\u0000\u0000\u0001", box("keyd", ascii("mdtacom.apple.quicktime.still-image-time")))
        val optionalKey = if (extraKey) box("more", box("keyd", ascii("mdtaother"))) else byteArrayOf()
        val entry = box("mebx", ByteArray(6) + u16(1) + box("keys", key + optionalKey))
        val descriptions = box("stsd", u32(0) + u32(1) + entry)
        val times = overrideTimes ?: if (sampleTime != 0) {
            box("stts", u32(0) + u32(2) + u32(1) + u32(sampleTime) + u32(1) + u32(10))
        } else {
            box("stts", u32(0) + u32(1) + u32(1) + u32(10))
        }
        val sizes = overrideSizes ?: if (sampleTime != 0) {
            box("stsz", u32(0) + u32(0) + u32(2) + u32(8) + u32(9))
        } else {
            box("stsz", u32(0) + u32(9) + u32(1))
        }
        val offsets = if (compositionOffset) box("ctts", u32(0)) else byteArrayOf()
        val table = box("stbl", descriptions + times + sizes + offsets)
        val handler = box("hdlr", u32(0) + u32(0) + ascii("meta"))
        val media = box("mdia", timingHeader("mdhd", 2_000, wide) + handler + box("minf", table))
        val editBox = edits?.let { box("edts", it) } ?: byteArrayOf()
        return box("trak", editBox + media)
    }
}
