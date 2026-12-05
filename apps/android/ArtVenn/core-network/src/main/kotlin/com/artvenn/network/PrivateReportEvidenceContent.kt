package com.artvenn.network

import com.artvenn.model.CommunityReportEvidenceMimeType

/** The private Backend body. No URL, credential, storage key or printable payload. */
public class PrivateReportEvidenceContent internal constructor(
    public val mimeType: CommunityReportEvidenceMimeType,
    private val payload: ByteArray,
) : AutoCloseable {
    public val size: Int get() = payload.size

    /** Returns a private copy. Keep it scoped to the authorized case and account. */
    public fun copyBytes(): ByteArray = payload.copyOf()

    override fun close() {
        payload.fill(0)
    }

    override fun toString(): String = "PrivateReportEvidenceContent"
}
