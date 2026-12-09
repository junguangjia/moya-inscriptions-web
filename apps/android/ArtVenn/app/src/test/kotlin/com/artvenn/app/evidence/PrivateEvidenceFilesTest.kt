package com.artvenn.app.evidence

import com.artvenn.model.CommunityReportEvidenceMimeType
import com.artvenn.model.MAX_REPORT_EVIDENCE_BYTES
import java.io.ByteArrayInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PrivateEvidenceFilesTest {
    @Test
    fun selectionStreamsAtMostThePublishedLimit() {
        val ordinary = byteArrayOf(1, 2, 3, 4, 5)
        assertArrayEquals(ordinary, ByteArrayInputStream(ordinary).use(::readPrivateEvidenceBytes))
        val oversized = ByteArray(MAX_REPORT_EVIDENCE_BYTES + 1)
        assertThrows(IllegalArgumentException::class.java) {
            ByteArrayInputStream(oversized).use(::readPrivateEvidenceBytes)
        }
    }

    @Test
    fun privateNamesRetainOnlyTheVisibleBaseName() {
        assertEquals("示例.pdf", evidenceFileName("some/folder/示例.pdf", CommunityReportEvidenceMimeType.PDF))
        assertEquals("photo.jpg", evidenceFileName("folder\\photo.jpg", CommunityReportEvidenceMimeType.JPEG))
        assertEquals("evidence.webp", evidenceFileName("..", CommunityReportEvidenceMimeType.WEBP))
    }
}
