package com.artvenn.reading.media

import com.artvenn.reading.media.PngFixtures.chunk
import com.artvenn.reading.media.PngFixtures.png
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The profile PNG normalization, ported from "strips Safari ancillary metadata without changing
 * compressed pixels or retained chunk CRCs" (apps/web/features/authors/avatar-image.test.ts) and
 * the eXIf case of apps/web/features/authors/profile-cover.test.ts, plus the remaining branches
 * of profile-png.ts.
 */
class ProfilePngTest {
    private val ihdr = chunk("IHDR", byteArrayOf(8, 6), crc = 0x11111111)
    private val srgb = chunk("sRGB", byteArrayOf(0), crc = 0x22222222)
    private val exif = chunk("eXIf", byteArrayOf(1, 2, 3), crc = 0x33333333)
    private val idat = chunk("IDAT", byteArrayOf(42, 99), crc = 0x44444444)
    private val iend = chunk("IEND", crc = 0x55555555)
    private val synthetic = png(ihdr, srgb, exif, idat, iend)

    private fun failure(bytes: ByteArray) = assertFailsWith<ProfilePngException> { ProfilePng.normalize(bytes) }.failure

    @Test
    fun stripsAncillaryMetadataKeepingCompressedPixelsAndRetainedCrcs() {
        val expected = png(ihdr, srgb, idat, iend)
        assertContentEquals(expected, ProfilePng.normalize(synthetic))
        assertContentEquals(expected, ProfilePng.normalize(expected))
        assertEquals(ProfilePngFailure.MALFORMED, failure(synthetic.copyOf(synthetic.size - 1)))
        assertEquals(ProfilePngFailure.UNSUPPORTED, failure(png(chunk("IHDR"), chunk("PLTE"), chunk("IEND"))))
    }

    @Test
    fun keepsEveryAcceptedChunkAndDropsOtherAncillaryOnes() {
        val kept = listOf("IHDR", "sRGB", "gAMA", "pHYs", "cHRM", "IDAT", "IEND").map { chunk(it, byteArrayOf(7)) }
        val dropped = listOf("tEXt", "iCCP", "zTXt", "eXIf", "tIME").map { chunk(it, byteArrayOf(9, 9)) }
        val input = png(kept[0], dropped[0], kept[1], dropped[1], kept[2], kept[3], dropped[2], kept[4], kept[5], dropped[3], dropped[4], kept[6])
        assertContentEquals(png(*kept.toTypedArray()), ProfilePng.normalize(input))
        assertEquals(setOf("IHDR", "IDAT", "IEND", "sRGB", "gAMA", "pHYs", "cHRM"), ProfilePng.KEPT_CHUNKS)
    }

    @Test
    fun refusesOtherCriticalChunksAsTheWebDoes() {
        // A first character that upper-cases to itself counts as critical, digits included.
        assertEquals(ProfilePngFailure.UNSUPPORTED, failure(png(ihdr, chunk("1abc"), idat, iend)))
        assertEquals(ProfilePngFailure.UNSUPPORTED, failure(png(ihdr, chunk("IDOT"), idat, iend)))
    }

    @Test
    fun refusesMalformedOrOversizedInput() {
        assertEquals(ProfilePngFailure.MALFORMED, failure(ByteArray(0)))
        assertEquals(ProfilePngFailure.MALFORMED, failure(synthetic.copyOf().also { it[1] = 0 }))
        // Bytes after IEND, no IEND, a length past the end.
        assertEquals(ProfilePngFailure.MALFORMED, failure(synthetic + byteArrayOf(0)))
        assertEquals(ProfilePngFailure.MALFORMED, failure(png(ihdr, idat)))
        val overlong = png(ihdr, idat, iend).also { it[8 + 3] = 100 }
        assertEquals(ProfilePngFailure.MALFORMED, failure(overlong))
        val huge = png(ihdr, idat, iend).also { it[8] = 0xFF.toByte() }
        assertEquals(ProfilePngFailure.MALFORMED, failure(huge))
        // The 4 MiB bound applies to the input.
        val atBound = PngFixtures.withExif(ProfilePng.MAX_BYTES)
        assertEquals(ProfilePng.MAX_BYTES - 16, ProfilePng.normalize(atBound).size)
        assertEquals(ProfilePngFailure.MALFORMED, failure(PngFixtures.withExif(ProfilePng.MAX_BYTES + 1)))
    }

    @Test
    fun recognizesTheSignature() {
        assertTrue(ProfilePng.hasSignature(synthetic))
        assertFalse(ProfilePng.hasSignature(byteArrayOf(-1, -40, -1)))
        assertFalse(ProfilePngException(ProfilePngFailure.MALFORMED).message.orEmpty().contains("IHDR"))
    }
}
