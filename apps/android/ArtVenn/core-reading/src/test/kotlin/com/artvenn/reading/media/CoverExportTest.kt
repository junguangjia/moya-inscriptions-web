package com.artvenn.reading.media

import com.artvenn.reading.media.PngFixtures.chunk
import com.artvenn.reading.media.PngFixtures.png
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The cover export rungs and the background failure table, ported from the "exportProfileCover"
 * and "coverErrorMessage" cases of apps/web/features/authors/profile-cover.test.ts. The canvas
 * cases (smoothing, the RGB re-draw, released backing stores, the blank probes) belong to the
 * app's encoder; here the encoder is injected.
 */
class CoverExportTest {
    private class Encoder(
        val sizeFor: (Int) -> Int = { 1000 },
        val output: ((Int) -> ByteArray)? = null,
        val failure: CoverErrorCode? = null,
    ) : CoverRungEncoder {
        val calls = mutableListOf<Triple<SourceRect, Int, Int>>()
        override fun encode(source: SourceRect, width: Int, height: Int): ByteArray {
            calls += Triple(source, width, height)
            failure?.let { throw CoverExportException(it) }
            return output?.invoke(width) ?: PngFixtures.withExif(sizeFor(width))
        }
    }

    private fun code(block: () -> Unit) = assertFailsWith<CoverExportException> { block() }.code

    @Test
    fun exportsTheWidestRungAndNormalizesItsChunks() {
        val encoder = Encoder()
        val result = CoverExport.export(CropArea(10.0, 20.0, 50.0, 50.0), 4000, 3000, encoder)
        assertEquals(1600 to 1200, result.width to result.height)
        assertEquals(listOf(Triple(SourceRect(400.0, 600.0, 2000.0, 1500.0), 1600, 1200)), encoder.calls)
        // Only Backend-accepted chunks remain.
        assertFalse(String(result.png, Charsets.ISO_8859_1).contains("eXIf"))
        assertTrue(ProfilePng.hasSignature(result.png))
        assertFalse(result.toString().contains("eXIf"))
    }

    @Test
    fun neverExportsWiderThanTheChosenSourcePixels() {
        val result = CoverExport.export(CropArea(12.5, 0.0, 75.0, 100.0), 1200, 900, Encoder())
        assertEquals(900 to 675, result.width to result.height)
        // A full-width crop reported as 99.99…% still uses every source pixel.
        val whole = CoverExport.export(CropArea(0.0, 0.0, 99.9993, 99.9993), 1600, 1200, Encoder())
        assertEquals(1600 to 1200, whole.width to whole.height)
    }

    @Test
    fun capsRoundsAndDeduplicatesTheRungs() {
        assertEquals(listOf(1600, 1440, 1280, 1024), CoverExport.WIDTHS)
        assertEquals(
            listOf(CoverRung(1600, 1200), CoverRung(1440, 1080), CoverRung(1280, 960), CoverRung(1024, 768)),
            CoverExport.rungs(4000.0),
        )
        assertEquals(listOf(CoverRung(1300, 975), CoverRung(1280, 960), CoverRung(1024, 768)), CoverExport.rungs(1300.4))
        assertEquals(listOf(CoverRung(900, 675)), CoverExport.rungs(899.5))
        assertEquals(listOf(CoverRung(1, 1)), CoverExport.rungs(0.2))
        assertEquals(2, CoverExport.heightFor(2))
        assertEquals(1, CoverExport.heightFor(1))
    }

    @Test
    fun stepsDownUnderTheSoftCapElseKeepsTheFirstRungUnderTheHardCap() {
        val soft = CoverExport.export(
            CropArea.FULL, 4000, 3000,
            Encoder(sizeFor = { w -> if (w > 1280) CoverExport.SOFT_BYTES + 10 else 2_000_000 }),
        )
        assertEquals(1280, soft.width)
        val hardEncoder = Encoder(sizeFor = { w -> if (w == 1600) CoverExport.HARD_BYTES + 1 else CoverExport.SOFT_BYTES + 10 })
        val hard = CoverExport.export(CropArea.FULL, 4000, 3000, hardEncoder)
        assertEquals(1440, hard.width)
        // Every rung was tried for one under the soft cap first.
        assertEquals(listOf(1600, 1440, 1280, 1024), hardEncoder.calls.map { it.second })
        assertEquals(CoverExport.SOFT_BYTES + 10 - 16, hard.png.size)
        assertEquals(
            CoverErrorCode.EXPORT,
            code { CoverExport.export(CropArea.FULL, 4000, 3000, Encoder(sizeFor = { CoverExport.HARD_BYTES + 1 })) },
        )
    }

    @Test
    fun passesTheEncodersBlankRefusalThrough() {
        assertEquals(CoverErrorCode.BLANK, code { CoverExport.export(CropArea.FULL, 4000, 3000, Encoder(failure = CoverErrorCode.BLANK)) })
        assertEquals(CoverErrorCode.EXPORT, code { CoverExport.export(CropArea.FULL, 4000, 3000, Encoder(failure = CoverErrorCode.EXPORT)) })
    }

    @Test
    fun refusesAnEncoderThatSubstitutesAnotherType() {
        val jpeg = Encoder(output = { byteArrayOf(-1, -40, -1, -32, 0, 16) })
        assertEquals(CoverErrorCode.EXPORT, code { CoverExport.export(CropArea.FULL, 4000, 3000, jpeg) })
        // A PNG the normalization refuses is an export error too.
        val palette = Encoder(output = { png(chunk("IHDR", ByteArray(13)), chunk("PLTE", ByteArray(3)), chunk("IDAT"), chunk("IEND")) })
        assertEquals(CoverErrorCode.EXPORT, code { CoverExport.export(CropArea.FULL, 4000, 3000, palette) })
        assertEquals(CoverErrorCode.EXPORT, code { CoverExport.export(CropArea(100.0, 0.0, 10.0, 10.0), 4000, 3000, Encoder()) })
    }

    private fun message(failure: CoverSaveFailure, phase: CoverSavePhase? = null, confirmed: Boolean = false) =
        CoverSaveFailures.message(failure, phase, confirmed)

    @Test
    fun mapsEachFailureToCopyThatSaysWhetherTheBackgroundChanged() {
        assertEquals(CoverFailureMessage.HEIC, message(CoverSaveFailure.Source(CoverErrorCode.HEIC)))
        assertEquals(CoverFailureMessage.UPLOAD_TIMEOUT, message(CoverSaveFailure.Timeout, CoverSavePhase.UPLOAD))
        assertEquals(CoverFailureMessage.NETWORK, message(CoverSaveFailure.Network, CoverSavePhase.UPLOAD))
        assertEquals(CoverFailureMessage.BIND_UNCERTAIN, message(CoverSaveFailure.Network, CoverSavePhase.BIND))
        assertEquals(CoverFailureMessage.NOT_ACCEPTED, message(CoverSaveFailure.Http(422), CoverSavePhase.UPLOAD))
        assertEquals(CoverFailureMessage.SERVICE_UNAVAILABLE, message(CoverSaveFailure.Http(503), CoverSavePhase.UPLOAD))
        assertEquals(CoverFailureMessage.ACCOUNT_UNCONFIRMED, message(CoverSaveFailure.Http(401), confirmed = false))
        assertEquals(CoverFailureMessage.SESSION_EXPIRED, message(CoverSaveFailure.Http(401), confirmed = true))
        val conflict = CoverSaveFailure.Http(409)
        assertEquals(CoverFailureMessage.STATE_CHANGED, message(conflict, CoverSavePhase.BIND))
        assertTrue(CoverSaveFailures.needsFreshIntent(conflict))
        assertFalse(CoverSaveFailures.needsFreshIntent(CoverSaveFailure.Http(503)))
    }

    @Test
    fun coversTheWholeFailureTable() {
        for (phase in listOf(null, CoverSavePhase.UPLOAD, CoverSavePhase.BIND)) {
            assertEquals(CoverFailureMessage.STATE_CHANGED, message(CoverSaveFailure.Http(404), phase))
            assertEquals(CoverFailureMessage.NOT_ACCEPTED, message(CoverSaveFailure.Http(413), phase))
            for (code in CoverErrorCode.entries) {
                assertEquals(CoverFailureMessage.valueOf(code.name), message(CoverSaveFailure.Source(code), phase))
            }
        }
        assertEquals(CoverFailureMessage.BIND_UNCERTAIN, message(CoverSaveFailure.Http(500), CoverSavePhase.BIND))
        assertEquals(CoverFailureMessage.BIND_UNCERTAIN, message(CoverSaveFailure.Timeout, CoverSavePhase.BIND))
        assertEquals(CoverFailureMessage.SERVICE_UNAVAILABLE, message(CoverSaveFailure.Http(500), null))
        assertEquals(CoverFailureMessage.UPLOAD_TIMEOUT, message(CoverSaveFailure.Timeout, null))
        assertTrue(CoverSaveFailures.needsFreshIntent(CoverSaveFailure.Http(404)))
        assertFalse(CoverSaveFailures.needsFreshIntent(CoverSaveFailure.Network))
        assertFalse(CoverSaveFailures.needsFreshIntent(CoverSaveFailure.Http(422)))
    }

    // avatar-image.test.ts: "words a refusal only for a photo the browser cannot open".
    @Test
    fun wordsTheAvatarSourceRefusals() {
        assertEquals(AvatarSourceMessage.HEIC, CoverSaveFailures.avatarSourceMessage(CoverErrorCode.HEIC))
        assertEquals(AvatarSourceMessage.DECODE, CoverSaveFailures.avatarSourceMessage(CoverErrorCode.DECODE))
        assertEquals(AvatarSourceMessage.PIXELS, CoverSaveFailures.avatarSourceMessage(CoverErrorCode.PIXELS))
        assertEquals(AvatarSourceMessage.DECODE, CoverSaveFailures.avatarSourceMessage(CoverErrorCode.EXPORT))
        assertEquals(AvatarSourceMessage.BLANK, CoverSaveFailures.avatarSourceMessage(CoverErrorCode.BLANK))
    }
}
