package com.artvenn.network

import com.artvenn.model.CommunityReportEvidence
import com.artvenn.model.CommunityReportEvidenceMimeType
import com.artvenn.model.CommunityReportEvidenceUploadRequest
import com.artvenn.model.CommunityReportKind
import com.artvenn.model.CommunityReportMaterialRequest
import com.artvenn.model.CommunityReportReason
import com.artvenn.model.CommunityReportTarget
import com.artvenn.model.CommunityReportTargetType
import com.artvenn.model.CreateCommunityReportRequest
import com.artvenn.model.InvalidPublicApiPayload
import com.artvenn.model.PublicApiDtoCodec
import com.artvenn.model.PublicApiOperation
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class ReportingCommandOperationsTest {
    @Test
    fun anOrdinaryReportCanReturnAnExistingRightsCaseButAFormalComplaintMustReturnARightsCase() = runBlocking<Unit> {
        with(ReportingCommandTestWire) {
            val target = CommunityReportTarget(CommunityReportTargetType.CATALOG, "catalog-fixture")
            val engine = MockEngine { request ->
                val body = request.body.toByteArray().decodeToString()
                val receipt = if (""""kind":"standard"""" in body) {
                    ReportingTestWire.report.replace(""""kind":"standard"""", """"kind":"rights_notice"""")
                } else ReportingTestWire.report
                respond(receipt, HttpStatusCode.Created, jsonHeaders)
            }
            HttpClient(engine) { configureForPublicApi() }.use { http ->
                val api = PublicApiClient("https://backend.example.test", http)
                val existing = api.createReport(
                    CreateCommunityReportRequest.standard(target, CommunityReportReason.COPYRIGHT, key), credential, account,
                )
                assertEquals(CommunityReportKind.RIGHTS_NOTICE, existing.kind)
                val formal = CreateCommunityReportRequest.rightsNotice(
                    target, "合成说明", "合成权利人", "contact@example.test", "合成依据", key,
                )
                assertFailsWith<InvalidPublicApiPayload> { api.createReport(formal, credential, account) }
            }
        }
    }

    @Test
    fun writesUsePublishedStatusPathsBodyAndAccountAssertion() = runBlocking<Unit> {
        with(ReportingCommandTestWire) {
            val operations = mutableListOf<PublicApiOperation>()
            val engine = MockEngine { request ->
                val op = jsonOperations.single {
                    it.method == request.method.value && it.pathTemplate.replace("{caseId}", caseId) == request.url.encodedPath
                }
                operations += op
                assertTrue(request.headers[HttpHeaders.Authorization] == "Bearer ${credential.value}")
                assertEquals(account, request.headers["x-author-account"])
                assertNull(request.headers[HttpHeaders.Cookie])
                assertTrue(request.url.parameters.isEmpty())
                val body = request.body.toByteArray().decodeToString()
                assertTrue(""""requestId":"$key"""" in body)
                when (op) {
                    PublicApiOperation.CREATE_REPORT -> assertTrue(""""kind":"standard"""" in body)
                    PublicApiOperation.UPLOAD_PRIVATE_REPORT_EVIDENCE -> {
                        assertTrue(""""sensitive":true""" in body)
                        assertTrue(""""mimeType":"application/pdf"""" in body)
                    }
                    else -> assertTrue(""""text":""" in body)
                }
                respond(requireNotNull(response(op)), HttpStatusCode.fromValue(op.successStatus), jsonHeaders)
            }
            HttpClient(engine) { configureForPublicApi() }.use { http ->
                PublicApiClient("http://127.0.0.1:3001", http).use { api -> invokeEveryJsonCommand(api) }
            }
            assertEquals(jsonOperations, operations)
        }
    }

    @Test
    fun binaryResponseUsesOnlyTheFixedBackendRouteAndTheAssertedAccount() = runBlocking<Unit> {
        with(ReportingCommandTestWire) {
            var calls = 0
            val engine = MockEngine { request ->
                calls += 1
                assertEquals("127.0.0.1", request.url.host)
                assertEquals("GET", request.method.value)
                assertEquals(evidencePath, request.url.encodedPath)
                assertTrue(request.url.parameters.isEmpty())
                assertTrue(request.headers[HttpHeaders.Authorization] == "Bearer ${credential.value}")
                assertEquals(account, request.headers["x-author-account"])
                assertEquals("application/pdf", request.headers[HttpHeaders.Accept])
                assertTrue(request.body.toByteArray().isEmpty())
                respond(example, HttpStatusCode.OK, contentHeaders("application/pdf", example.size))
            }
            HttpClient(engine) { configureForPublicApi() }.use { http ->
                PublicApiClient("http://127.0.0.1:3001", http).use { api ->
                    assertFailsWith<IllegalArgumentException> {
                        api.readPrivateReportEvidence(ReportingTestWire.foreignCaseId, evidence, credential, account)
                    }
                    val bytes = api.readPrivateReportEvidence(caseId, evidence, credential, account)
                    assertEquals(CommunityReportEvidenceMimeType.PDF, bytes.mimeType)
                    assertTrue(bytes.copyBytes().contentEquals(example))
                    assertEquals("PrivateReportEvidenceContent", bytes.toString())
                }
            }
            assertEquals(1, calls)
        }
    }

    @Test
    fun binaryRefusesWrongMediaOverflowAuthAndRedirectWithoutReadingTheirDataAsJson() = runBlocking<Unit> {
        with(ReportingCommandTestWire) {
            var calls = 0
            val engine = MockEngine {
                when (++calls) {
                    1 -> respond(example, HttpStatusCode.OK, contentHeaders("image/png", example.size))
                    2 -> respond(example + 0.toByte(), HttpStatusCode.OK, contentHeaders("application/pdf", example.size))
                    3 -> respond(ByteArray(example.size), HttpStatusCode.OK, contentHeaders("application/pdf", example.size))
                    4 -> respond("synthetic private refusal", HttpStatusCode.Unauthorized, jsonHeaders)
                    else -> respond(
                        "",
                        HttpStatusCode.Found,
                        headersOf(HttpHeaders.Location, "https://synthetic.example.invalid/elsewhere"),
                    )
                }
            }
            HttpClient(engine) { configureForPublicApi() }.use { http ->
                PublicApiClient("http://127.0.0.1:3001", http).use { api ->
                    repeat(3) {
                        assertFailsWith<InvalidPublicApiPayload> {
                            api.readPrivateReportEvidence(caseId, evidence, credential, account)
                        }
                    }
                    val failure = assertFailsWith<PublicApiFailure> {
                        api.readPrivateReportEvidence(caseId, evidence, credential, account)
                    }
                    assertEquals(401, failure.status)
                    assertNull(failure.error)
                    val redirect = assertFailsWith<PublicApiFailure> {
                        api.readPrivateReportEvidence(caseId, evidence, credential, account)
                    }
                    assertEquals(302, redirect.status)
                }
            }
            assertEquals(5, calls)
        }
    }
}

internal object ReportingCommandTestWire {
    val account = ReportingTestWire.account
    val credential = ReportingTestWire.credential
    val caseId = ReportingTestWire.caseId
    val example = "%PDF-".encodeToByteArray()
    val key = "11111111-1111-4111-8111-111111111111"
    val evidenceId = "evidence-" + "e".repeat(32)
    val evidencePath = "/v1/community/reports/$caseId/evidence/$evidenceId"
    private val decisionId = "report-decision-" + "d".repeat(32)
    private const val date = "2026-12-04T00:00:00Z"
    val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
    fun contentHeaders(mime: String, bytes: Int) =
        headersOf(HttpHeaders.ContentType to listOf(mime), HttpHeaders.ContentLength to listOf(bytes.toString()))
    private val target = CommunityReportTarget(CommunityReportTargetType.CATALOG, "catalog-fixture")
    private val material = CommunityReportMaterialRequest.create("合成材料", key)
    private val evidenceJson = """
        {"id":"$evidenceId","fileName":"synthetic.pdf","mimeType":"application/pdf","size":${example.size},
         "sensitive":true,"createdAt":"$date","downloadPath":"$evidencePath"}
    """.trimIndent()
    val evidence: CommunityReportEvidence = PublicApiDtoCodec.decodeCommunityReportEvidence(evidenceJson)

    val jsonOperations = listOf(
        PublicApiOperation.CREATE_REPORT,
        PublicApiOperation.SUPPLEMENT_OWN_REPORT,
        PublicApiOperation.SUBMIT_RIGHTS_STATEMENT,
        PublicApiOperation.UPLOAD_PRIVATE_REPORT_EVIDENCE,
    )

    fun response(operation: PublicApiOperation): String? = when (operation) {
        PublicApiOperation.CREATE_REPORT, PublicApiOperation.SUPPLEMENT_OWN_REPORT -> ReportingTestWire.report
        PublicApiOperation.SUBMIT_RIGHTS_STATEMENT -> """
            {"caseId":"$caseId","kind":"rights_notice","target":{"type":"catalog","id":"catalog-fixture"},
             "canonicalPath":"/","decision":{"id":"$decisionId","action":"retain","reason":"合成",
             "createdAt":"$date","reversedAt":null,"reviewReason":null},"appeal":null,"messages":[],"evidence":[]}
        """.trimIndent()
        PublicApiOperation.UPLOAD_PRIVATE_REPORT_EVIDENCE -> evidenceJson
        else -> null
    }

    suspend fun invokeEveryJsonCommand(api: PublicApiClient) {
        api.createReport(CreateCommunityReportRequest.standard(target, CommunityReportReason.OTHER, key), credential, account)
        api.supplementOwnReport(caseId, material, credential, account)
        api.submitRightsStatement(caseId, material, credential, account)
        api.uploadPrivateReportEvidence(
            caseId,
            CommunityReportEvidenceUploadRequest.fromBytes("synthetic.pdf", CommunityReportEvidenceMimeType.PDF, example, key),
            credential,
            account,
        )
    }
}
