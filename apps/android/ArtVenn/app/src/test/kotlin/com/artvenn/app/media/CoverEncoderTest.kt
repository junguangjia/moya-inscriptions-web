package com.artvenn.app.media

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.createBitmap
import com.artvenn.reading.media.CoverExport
import com.artvenn.reading.media.CropArea
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The cover export through the platform encoder (A2b ruling 22, `exportProfileCover` of
 * apps/web/features/authors/profile-cover.ts): an opaque picture encodes as RGB (PNG color type 2,
 * about an eighth smaller), also a non-JPEG whose pixels hold no transparency; a picture with
 * transparency keeps RGBA (color type 6). The PNG is read back as the upload would send it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoverEncoderTest {
    private fun photo(transparent: Boolean): Bitmap = createBitmap(400, 300, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.rgb(47, 42, 38))
        if (transparent) setPixel(10, 10, Color.argb(0, 0, 0, 0))
    }

    /** The IHDR color type byte: signature (8), length (4), "IHDR" (4), width, height, bit depth, then the color type. */
    private fun colorType(png: ByteArray): Int = png[25].toInt() and 0xFF

    private fun export(pixels: Bitmap, opaque: Boolean): ByteArray =
        CoverExport.export(CropArea.FULL, pixels.width, pixels.height, BitmapCoverEncoder(pixels, opaque)).png

    @Test
    fun anOpaquePictureIsExportedAsRgb() {
        assertEquals(RGB, colorType(export(photo(transparent = false), opaque = true)))
    }

    @Test
    fun aPictureWithoutTransparentPixelsIsExportedAsRgbToo() {
        assertEquals(RGB, colorType(export(photo(transparent = false), opaque = false)))
    }

    @Test
    fun aPictureWithTransparencyKeepsItsAlpha() {
        assertEquals(RGBA, colorType(export(photo(transparent = true), opaque = false)))
    }

    private companion object {
        const val RGB = 2
        const val RGBA = 6
    }
}
