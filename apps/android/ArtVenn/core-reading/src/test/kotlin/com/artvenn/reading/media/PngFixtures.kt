package com.artvenn.reading.media

import java.io.ByteArrayOutputStream

/** Synthetic PNG byte layouts (the chunk helpers of profile-cover.test.ts and avatar-image.test.ts). */
internal object PngFixtures {
    val SIGNATURE: ByteArray = byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10)

    /** A chunk of [type] with [data] and a synthetic, recognizable CRC (kept byte for byte). */
    fun chunk(type: String, data: ByteArray = ByteArray(0), crc: Int = 0x0BADF00D): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(int(data.size))
        out.write(type.toByteArray(Charsets.ISO_8859_1))
        out.write(data)
        out.write(int(crc))
        return out.toByteArray()
    }

    fun png(vararg chunks: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(SIGNATURE)
        chunks.forEach(out::write)
        return out.toByteArray()
    }

    /** A structurally valid PNG with an eXIf chunk the Backend would refuse, [total] bytes long when given. */
    fun withExif(total: Int? = null): ByteArray {
        val base = png(chunk("IHDR", ByteArray(13)), chunk("eXIf", ByteArray(4)), chunk("IDAT", ByteArray(8)), chunk("IEND"))
        val extra = total?.let { it - base.size } ?: 0
        require(extra >= 0)
        return png(chunk("IHDR", ByteArray(13)), chunk("eXIf", ByteArray(4)), chunk("IDAT", ByteArray(8 + extra)), chunk("IEND"))
    }

    private fun int(value: Int) = byteArrayOf((value ushr 24).toByte(), (value ushr 16).toByte(), (value ushr 8).toByte(), value.toByte())
}
