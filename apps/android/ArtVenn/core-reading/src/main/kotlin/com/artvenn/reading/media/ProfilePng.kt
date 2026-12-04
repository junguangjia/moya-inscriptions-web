package com.artvenn.reading.media

import java.io.ByteArrayOutputStream

// The stored-output normalization of a profile PNG (avatar and background, A2b ruling 22), ported
// from apps/web/features/authors/profile-png.ts (`normalizeAvatarPng`, PROFILE_PNG_MAX_BYTES).

/** Why a PNG was refused. */
public enum class ProfilePngFailure {
    /** Over the 4 MiB bound, not a PNG, truncated or with bytes after IEND: 「图像导出失败，请重试」. */
    MALFORMED,

    /** A critical chunk the Backend refuses: 「当前设备导出的图像格式不支持」 (A2b ruling 28). */
    UNSUPPORTED,
}

/** The message names only the classification, never image bytes. */
public class ProfilePngException(public val failure: ProfilePngFailure) : Exception("Profile PNG refused: $failure")

public object ProfilePng {
    /** PROFILE_PNG_MAX_BYTES: the Backend, the relay and nginx accept at most 4 MiB. */
    public const val MAX_BYTES: Int = 4 * 1024 * 1024

    /** The chunks the Backend accepts; every other ancillary chunk is dropped. */
    public val KEPT_CHUNKS: Set<String> = setOf("IHDR", "IDAT", "IEND", "sRGB", "gAMA", "pHYs", "cHRM")

    private val SIGNATURE = byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10)

    /** Whether [bytes] start with the PNG signature. */
    public fun hasSignature(bytes: ByteArray): Boolean =
        bytes.size >= SIGNATURE.size && SIGNATURE.indices.all { bytes[it] == SIGNATURE[it] }

    /**
     * Keeps the accepted chunks with their original bytes and CRCs (the compressed pixels are
     * unchanged), drops other ancillary chunks, and refuses another critical chunk. Throws
     * [ProfilePngException].
     */
    public fun normalize(bytes: ByteArray): ByteArray {
        if (bytes.size > MAX_BYTES || !hasSignature(bytes)) throw ProfilePngException(ProfilePngFailure.MALFORMED)
        val out = ByteArrayOutputStream(bytes.size)
        out.write(bytes, 0, SIGNATURE.size)
        var offset = SIGNATURE.size.toLong()
        var ended = false
        val total = bytes.size.toLong()
        while (offset + 12 <= total) {
            val at = offset.toInt()
            val size = ((bytes[at].toLong() and 0xFF) shl 24) or
                ((bytes[at + 1].toLong() and 0xFF) shl 16) or
                ((bytes[at + 2].toLong() and 0xFF) shl 8) or
                (bytes[at + 3].toLong() and 0xFF)
            val end = offset + size + 12
            if (end > total) throw ProfilePngException(ProfilePngFailure.MALFORMED)
            // String.fromCharCode of each byte: Latin-1.
            val type = String(CharArray(4) { (bytes[at + 4 + it].toInt() and 0xFF).toChar() })
            if (type in KEPT_CHUNKS) {
                out.write(bytes, at, (end - offset).toInt())
            } else if (isCritical(type)) {
                throw ProfilePngException(ProfilePngFailure.UNSUPPORTED)
            }
            offset = end
            if (type == "IEND") {
                ended = true
                break
            }
        }
        if (!ended || offset != total) throw ProfilePngException(ProfilePngFailure.MALFORMED)
        return out.toByteArray()
    }

    /** The Web's `type[0] === type[0].toUpperCase()`: any first character that upper-cases to itself. */
    private fun isCritical(type: String): Boolean {
        val first = type.substring(0, 1)
        return first.uppercase() == first
    }
}
