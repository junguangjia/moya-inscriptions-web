package com.artvenn.network

import com.artvenn.model.AuthChannel
import com.artvenn.model.AuthPasswordLoginRequest
import com.artvenn.model.AuthProof
import com.artvenn.model.AuthVerifyRequest
import com.artvenn.model.CommunityReportAppealRequest
import com.artvenn.model.CommunityReportEvidenceMimeType
import com.artvenn.model.CommunityReportEvidenceUploadRequest
import com.artvenn.model.CommunityReportMaterialRequest
import com.artvenn.model.InvalidPublicApiPayload
import com.artvenn.model.PasswordIdentifier
import com.artvenn.model.PublicApiOperation
import com.artvenn.model.SessionCredential
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class AppealOperationsTest {
    private val origin = "http://127.0.0.1:3001"
    private val json = headersOf(HttpHeaders.ContentType, "application/json")

    @Test
    fun credentialsAreSeparatedAcrossSignedOutRestrictedAndOrdinaryCalls() = runBlocking {
        val calls = mutableListOf<PublicApiOperation>()
        var exitCount = 0
        var appealCount = 0
        with(AppealTestWire) {
            val engine = MockEngine { request ->
                val op = operations.single {
                    it.method == request.method.value &&
                        it.pathTemplate.replace("{decisionId}", decisionId) == request.url.encodedPath
                }
                calls += op
                assertEquals("127.0.0.1", request.url.host)
                assertEquals(3_001, request.url.port)
                assertTrue(request.url.parameters.names().isEmpty())
                assertNull(request.headers[HttpHeaders.Cookie])
                val body = request.body.toByteArray().decodeToString()
                val bearer = request.headers[HttpHeaders.Authorization]
                val assertion = request.headers["x-author-account"]
                when (op) {
                    PublicApiOperation.CREATE_APPEAL_SIGN_IN_CHALLENGE -> {
                        assertNull(bearer)
                        assertNull(assertion)
                        assertTrue(""""purpose":"sign_in"""" in body)
                        assertTrue(""""idempotencyKey":""" in body)
                        assertTrue(""""identifier":""" in body)
                        assertTrue(""""channel":""" in body)
                    }
                    PublicApiOperation.VERIFY_APPEAL_SIGN_IN_CHALLENGE, PublicApiOperation.SIGN_IN_FOR_APPEAL -> {
                        assertNull(bearer)
                        assertNull(assertion)
                        assertTrue(body.isNotEmpty())
                    }
                    PublicApiOperation.READ_OWN_APPEAL_SESSION -> {
                        assertTrue(bearer == "Bearer $restrictedValue")
                        assertNull(assertion)
                        assertTrue(body.isEmpty())
                    }
                    PublicApiOperation.SIGN_OUT_APPEAL_SESSION -> {
                        exitCount++
                        if (exitCount == 1) assertTrue(bearer == "Bearer $restrictedValue") else assertNull(bearer)
                        assertNull(assertion)
                        assertTrue(body.isEmpty())
                    }
                    PublicApiOperation.APPEAL_REPORTING_DECISION -> {
                        appealCount++
                        assertTrue(bearer == "Bearer ${if (appealCount == 1) restrictedValue else ordinary.value}")
                        assertEquals(account, assertion)
                        assertTrue(""""text":""" in body && """"requestId":""" in body)
                    }
                    else -> error("Unexpected appeal fixture operation")
                }
                respond(requireNotNull(response(op)), HttpStatusCode.fromValue(op.successStatus), json)
            }
            HttpClient(engine) { configureForPublicApi() }.use { http ->
                PublicApiClient(origin, http).use { api ->
                    val accepted = api.createAppealSignInChallenge(AuthChannel.EMAIL, identifier, key)
                    val otp = api.verifyAppealSignInChallenge(
                        AuthVerifyRequest(accepted.challengeId, "000000", requireNotNull(accepted.continuation), key),
                    )
                    val passwordGrant = api.signInForAppeal(passwordRequest)
                    assertTrue(otp.credential == passwordGrant.credential)
                    assertEquals(account, api.readOwnAppealSession(otp.credential).profile.id)
                    assertEquals(decisionId, api.appealReportingDecision(decisionId, appealRequest, otp.credential, account).decision.id)
                    assertEquals(decisionId, api.appealReportingDecision(decisionId, appealRequest, ordinary, account).decision.id)
                    api.signOutAppealSession(otp.credential)
                    api.signOutAppealSession()
                }
            }
            assertEquals(8, calls.size)
            assertEquals(operations.toSet(), calls.toSet())
            assertEquals(2, exitCount)
            assertEquals(2, appealCount)
        }
    }

    @Test
    fun refusedAuthorizationAndWrongDecisionRemainFailuresWithoutRetries() = runBlocking {
        val seen = mutableListOf<String>()
        with(AppealTestWire) {
            val engine = MockEngine { request ->
                val path = request.url.encodedPath
                seen += path
                if (path == PublicApiOperation.READ_OWN_APPEAL_SESSION.pathTemplate) {
                    respond(
                        """{"error":{"code":"UNAUTHENTICATED","message":"AUTH_UNAUTHENTICATED","requestId":"synthetic-denial"}}""",
                        HttpStatusCode.Unauthorized,
                        json,
                    )
                } else {
                    respond(decision.replace(decisionId, "report-decision-" + "9".repeat(32)), HttpStatusCode.OK, json)
                }
            }
            HttpClient(engine) { configureForPublicApi() }.use { http ->
                PublicApiClient(origin, http).use { api ->
                    val restricted = com.artvenn.model.PublicApiDtoCodec.decodeAppealSignInResult(grant).session.credential
                    assertFailsWith<IllegalArgumentException> {
                        api.appealReportingDecision("..", appealRequest, restricted, account)
                    }
                    assertFailsWith<IllegalArgumentException> {
                        api.appealReportingDecision("..", appealRequest, ordinary, account)
                    }
                    val refusal = assertFailsWith<PublicApiFailure> { api.readOwnAppealSession(restricted) }
                    assertEquals(401, refusal.status)
                    assertFalse(refusal.toString().contains(restrictedValue))
                    assertFailsWith<InvalidPublicApiPayload> {
                        api.appealReportingDecision(decisionId, appealRequest, restricted, account)
                    }
                }
            }
            assertEquals(2, seen.size)
        }
    }

    @Test
    fun restrictedCaseReadsAndStatementsUseOnlyTheirGrantAndMatchingAssertion() = runBlocking {
        var checks = 0
        with(AppealTestWire) {
            val restricted = com.artvenn.model.PublicApiDtoCodec.decodeAppealSignInResult(grant).session.credential
            val engine = MockEngine { request ->
                assertTrue(request.headers[HttpHeaders.Authorization] == "Bearer $restrictedValue")
                assertEquals(account, request.headers["x-author-account"])
                assertNull(request.headers[HttpHeaders.Cookie])
                checks++
                when (request.url.encodedPath) {
                    PublicApiOperation.LIST_OWN_REPORTING_DECISIONS.pathTemplate -> {
                        assertEquals("GET", request.method.value)
                        assertEquals("2", request.url.parameters["page"])
                        assertEquals("20", request.url.parameters["pageSize"])
                        respond("""{"items":[$decision],"total":21,"page":2,"pageSize":20}""", HttpStatusCode.OK, json)
                    }
                    PublicApiOperation.SUBMIT_RIGHTS_STATEMENT.pathTemplate.replace("{caseId}", caseId) -> {
                        assertEquals("POST", request.method.value)
                        assertTrue(request.body.toByteArray().decodeToString().contains("Synthetic case material"))
                        respond(decision, HttpStatusCode.OK, json)
                    }
                    else -> error("Unexpected restricted case route")
                }
            }
            HttpClient(engine) { configureForPublicApi() }.use { http ->
                PublicApiClient(origin, http).use { api ->
                    assertEquals(decisionId, api.listOwnReportingDecisions(restricted, account, page = 2).items.single().decision.id)
                    val material = CommunityReportMaterialRequest.create("Synthetic case material", key)
                    assertEquals(caseId, api.submitRightsStatement(caseId, material, restricted, account).caseId)
                }
            }
        }
        assertEquals(2, checks)
    }

    @Test
    fun restrictedEvidenceKeepsItsCaseBearerAndStableReplayIdentity() = runBlocking {
        with(AppealTestWire) {
            val evidenceId = "evidence-" + "a".repeat(32)
            val uploadPath = PublicApiOperation.UPLOAD_PRIVATE_REPORT_EVIDENCE.pathTemplate.replace("{caseId}", caseId)
            val readPath = PublicApiOperation.READ_PRIVATE_REPORT_EVIDENCE.pathTemplate
                .replace("{caseId}", caseId).replace("{evidenceId}", evidenceId)
            val fileName = "synthetic-attachment.jpg"
            val media = CommunityReportEvidenceMimeType.JPEG
            val fixture = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 1)
            val draft = CommunityReportEvidenceUploadRequest.fromBytes(fileName, media, fixture, key)
            val restricted = com.artvenn.model.PublicApiDtoCodec.decodeAppealSignInResult(grant).session.credential
            val bodies = mutableListOf<String>()
            val engine = MockEngine { request ->
                assertTrue(request.headers[HttpHeaders.Authorization] == "Bearer $restrictedValue")
                assertEquals(account, request.headers["x-author-account"])
                assertNull(request.headers[HttpHeaders.Cookie])
                when (request.url.encodedPath) {
                    uploadPath -> {
                        assertEquals("POST", request.method.value)
                        bodies += request.body.toByteArray().decodeToString()
                        val jsonBody = """{"id":"$evidenceId","fileName":"$fileName","mimeType":"image/jpeg","size":4,"sensitive":true,"createdAt":"2026-12-04T00:30:00Z","downloadPath":"$readPath"}"""
                        respond(jsonBody, HttpStatusCode.Created, json)
                    }
                    readPath -> {
                        assertEquals("GET", request.method.value)
                        assertEquals(media.wire, request.headers[HttpHeaders.Accept])
                        val binary = headersOf(
                            HttpHeaders.ContentType to listOf(media.wire),
                            HttpHeaders.ContentLength to listOf(fixture.size.toString()),
                        )
                        respond(fixture, HttpStatusCode.OK, binary)
                    }
                    else -> error("Unexpected evidence case route")
                }
            }
            HttpClient(engine) { configureForPublicApi() }.use { http ->
                PublicApiClient(origin, http).use { api ->
                    val accepted = api.uploadPrivateReportEvidence(caseId, draft, restricted, account)
                    assertEquals(evidenceId, accepted.id)
                    assertEquals(accepted, api.uploadPrivateReportEvidence(caseId, draft, restricted, account))
                    assertEquals(2, bodies.size)
                    assertTrue(bodies[0] == bodies[1])
                    val content = api.readPrivateReportEvidence(caseId, accepted, restricted, account)
                    assertContentEquals(fixture, content.copyBytes())
                    content.close()
                    assertContentEquals(ByteArray(fixture.size), content.copyBytes())
                }
            }
        }
    }

    @Test
    fun onlyAppealSessionAndImplementedCaseRoutesAcceptRestrictedCredentials() {
        assertEquals(
            setOf(
                PublicApiOperation.READ_OWN_APPEAL_SESSION,
                PublicApiOperation.SIGN_OUT_APPEAL_SESSION,
                PublicApiOperation.APPEAL_REPORTING_DECISION,
                PublicApiOperation.LIST_OWN_REPORTING_DECISIONS,
                PublicApiOperation.SUBMIT_RIGHTS_STATEMENT,
                PublicApiOperation.UPLOAD_PRIVATE_REPORT_EVIDENCE,
                PublicApiOperation.READ_PRIVATE_REPORT_EVIDENCE,
            ),
            PublicApiOperation.entries.filter(PublicApiOperation::acceptsAppealCredential).toSet(),
        )
        assertFalse(PublicApiOperation.READ_OWN_REPORT.acceptsAppealCredential)
        assertFalse(PublicApiOperation.READ_NOTIFICATIONS.acceptsAppealCredential)
        assertFalse(PublicApiOperation.SIGN_OUT_PUBLIC_SESSION.acceptsAppealCredential)
    }
}

/** Every credential-like value and account in these fixtures is synthetic. */
internal object AppealTestWire {
    val account = "user-" + "1".repeat(32)
    val caseId = "report-" + "2".repeat(32)
    val decisionId = "report-decision-" + "3".repeat(32)
    val restrictedValue = "synthetic-appeal-" + "r".repeat(26)
    val ordinary = SessionCredential("synthetic-" + "o".repeat(33))
    const val key = "11111111-1111-4111-8111-111111111111"
    const val identifier = "appeal-fixture@example.test"
    private const val date = "2026-12-04T00:30:00Z"
    private val profile = """{"id":"$account","handle":"fixture","displayName":"Synthetic"}"""
    private val challenge =
        """{"challengeId":"challenge-${"4".repeat(32)}","maskedTarget":"a***@example.test","resendAvailableAt":"$date","continuationToken":"${AuthProof("p".repeat(43)).value}"}"""
    val grant = """{"outcome":"appeal_signed_in","session":{"token":"$restrictedValue","expiresAt":"$date","profile":$profile}}"""
    private val metadata = """{"expiresAt":"$date","profile":$profile}"""
    val decision = """
        {"caseId":"$caseId","kind":"moderation","evidence":[],
         "target":{"type":"catalog","id":"catalog-fixture"},"canonicalPath":"/?catalogId=catalog-fixture#detail",
         "decision":{"id":"$decisionId","action":"suspend","reason":"synthetic","createdAt":"$date",
                     "reversedAt":null,"reviewReason":null},
         "appeal":{"text":"synthetic appeal statement","status":"pending","createdAt":"$date"},"messages":[]}
    """.trimIndent()
    val passwordRequest = AuthPasswordLoginRequest(PasswordIdentifier.EMAIL, identifier, SYNTHETIC_PASSWORD, key)
    val appealRequest = CommunityReportAppealRequest("synthetic appeal statement", key)

    val operations = listOf(
        PublicApiOperation.CREATE_APPEAL_SIGN_IN_CHALLENGE,
        PublicApiOperation.VERIFY_APPEAL_SIGN_IN_CHALLENGE,
        PublicApiOperation.SIGN_IN_FOR_APPEAL,
        PublicApiOperation.READ_OWN_APPEAL_SESSION,
        PublicApiOperation.SIGN_OUT_APPEAL_SESSION,
        PublicApiOperation.APPEAL_REPORTING_DECISION,
    )

    fun response(op: PublicApiOperation): String? = when (op) {
        PublicApiOperation.CREATE_APPEAL_SIGN_IN_CHALLENGE -> challenge
        PublicApiOperation.VERIFY_APPEAL_SIGN_IN_CHALLENGE, PublicApiOperation.SIGN_IN_FOR_APPEAL -> grant
        PublicApiOperation.READ_OWN_APPEAL_SESSION -> metadata
        PublicApiOperation.SIGN_OUT_APPEAL_SESSION -> ""
        PublicApiOperation.APPEAL_REPORTING_DECISION -> decision
        else -> null
    }

    suspend fun invokeEveryOperation(api: PublicApiClient) {
        val accepted = api.createAppealSignInChallenge(AuthChannel.EMAIL, identifier, key)
        api.verifyAppealSignInChallenge(
            AuthVerifyRequest(accepted.challengeId, "000000", requireNotNull(accepted.continuation), key),
        )
        val grant = api.signInForAppeal(passwordRequest)
        api.readOwnAppealSession(grant.credential)
        api.appealReportingDecision(decisionId, appealRequest, grant.credential, account)
        api.signOutAppealSession(grant.credential)
    }
}
