package com.artvenn.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class ReportingCommandsTest {
    @Test
    fun createUsesEachPublishedBranchAndOmitsUnrelatedFields() {
        val forms = listOf(
            CreateCommunityReportRequest.standard(catalog, CommunityReportReason.PRIVACY, key, " 合成说明 "),
            CreateCommunityReportRequest.quickComment("comment-" + "1".repeat(32), key),
            CreateCommunityReportRequest.rightsNotice(catalog, "说明", "姓名", "contact-marker", "依据", key),
        )
        val json = forms.map { Json.parseToJsonElement(PublicApiDtoCodec.encodeCreateReport(it)).jsonObject }
        assertEquals(listOf("standard", "quick_comment", "rights_notice"), json.map { it.getValue("kind").jsonPrimitive.content })
        assertEquals("合成说明", json[0].getValue("description").jsonPrimitive.content)
        assertEquals(setOf("kind", "target", "requestId"), json[1].keys)
        assertEquals("copyright", json[2].getValue("reason").jsonPrimitive.content)
        assertFalse(forms.last().toString().contains("contact-marker"))
        assertFailsWith<IllegalArgumentException> {
            CreateCommunityReportRequest.standard(CommunityReportTarget(CommunityReportTargetType.COMMENT, "x"), CommunityReportReason.OTHER, key)
        }
        assertFailsWith<IllegalArgumentException> {
            CreateCommunityReportRequest.rightsNotice(catalog, "说明", " ", "synthetic", "依据", key)
        }
    }

    @Test
    fun jsonCapsTheEncodedBodyAndPreservesTheStableMaterialIdentity() {
        val material = CommunityReportMaterialRequest.create(" 合成材料 ", key)
        assertEquals(
            Json.parseToJsonElement("""{"text":"合成材料","requestId":"$key"}"""),
            Json.parseToJsonElement(PublicApiDtoCodec.encodeReportMaterial(material)),
        )
        assertFailsWith<IllegalArgumentException> {
            PublicApiDtoCodec.encodeCreateReport(
                CreateCommunityReportRequest.rightsNotice(
                    catalog, "\u0000".repeat(10_000), "合成", "synthetic", "\u0000".repeat(10_000), key,
                ),
            )
        }
    }

    @Test
    fun evidenceChecksMediaSignaturesBoundsAndTheSensitiveMarker() {
        val sources = mapOf(
            CommunityReportEvidenceMimeType.JPEG to byteArrayOf(-1, -40, -1, 0),
            CommunityReportEvidenceMimeType.PNG to byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10),
            CommunityReportEvidenceMimeType.WEBP to "RIFF0000WEBP".encodeToByteArray(),
            CommunityReportEvidenceMimeType.PDF to "%PDF-".encodeToByteArray(),
        )
        for ((mimeType, bytes) in sources) {
            val request = CommunityReportEvidenceUploadRequest.fromBytes(" synthetic ", mimeType, bytes, key)
            val body = Json.parseToJsonElement(PublicApiDtoCodec.encodeReportEvidenceUpload(request)).jsonObject
            assertEquals(setOf("fileName", "mimeType", "contentBase64", "requestId", "sensitive"), body.keys)
            assertEquals("true", body.getValue("sensitive").jsonPrimitive.content)
            assertEquals("synthetic", body.getValue("fileName").jsonPrimitive.content)
            assertFalse(request.toString().contains(body.getValue("contentBase64").jsonPrimitive.content))
        }
        assertTrue(CommunityReportEvidenceMimeType.JPEG.accepts(ByteArray(MAX_REPORT_EVIDENCE_BYTES).apply {
            byteArrayOf(-1, -40, -1).copyInto(this)
        }))
        assertFalse(CommunityReportEvidenceMimeType.JPEG.accepts(ByteArray(MAX_REPORT_EVIDENCE_BYTES + 1).apply {
            byteArrayOf(-1, -40, -1).copyInto(this)
        }))
        assertFailsWith<IllegalArgumentException> {
            CommunityReportEvidenceUploadRequest.fromBytes("synthetic.pdf", CommunityReportEvidenceMimeType.PDF, ByteArray(8), key)
        }
    }

    private companion object {
        const val key = "11111111-1111-4111-8111-111111111111"
        val catalog = CommunityReportTarget(CommunityReportTargetType.CATALOG, "catalog-fixture")
    }
}
