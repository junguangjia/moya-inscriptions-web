package com.artvenn.network

import com.artvenn.model.InvalidPublicApiPayload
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
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class ReportingOperationsTest {
    private val json = headersOf(HttpHeaders.ContentType, "application/json")

    @Test
    fun everyPrivateReportingCallCarriesTheAssertedSessionAndNoRequestBody() = runBlocking<Unit> {
        with(ReportingTestWire) {
            val calls = mutableListOf<PublicApiOperation>()
            val engine = MockEngine { request ->
                val operation = requireNotNull(operation(request.method.value, request.url.encodedPath))
                calls += operation
                assertTrue(request.headers[HttpHeaders.Authorization] == "Bearer ${credential.value}")
                assertEquals(account, request.headers["x-author-account"])
                assertNull(request.headers[HttpHeaders.Cookie])
                assertTrue(request.body.toByteArray().isEmpty())
                val page = operation == PublicApiOperation.LIST_OWN_REPORTS ||
                    operation == PublicApiOperation.LIST_OWN_REPORTING_DECISIONS
                assertEquals(if (page) setOf("page", "pageSize") else emptySet(), request.url.parameters.names())
                if (page) {
                    assertEquals("2", request.url.parameters["page"])
                    assertEquals("30", request.url.parameters["pageSize"])
                }
                respond(requireNotNull(response(operation)), HttpStatusCode.OK, json)
            }
            HttpClient(engine) { configureForPublicApi() }.use { http ->
                PublicApiClient("http://127.0.0.1:3001", http).use { api ->
                    invokeEveryOperation(api)
                }
            }
            assertEquals(operations, calls)
        }
    }

    @Test
    fun invalidIdentifiersAndPaginationNeverReachTheWire() = runBlocking<Unit> {
        with(ReportingTestWire) {
            var count = 0
            val engine = MockEngine {
                count += 1
                respond("{}", HttpStatusCode.OK, json)
            }
            HttpClient(engine) { configureForPublicApi() }.use { http ->
                PublicApiClient("http://127.0.0.1:3001", http).use { api ->
                    assertFailsWith<IllegalArgumentException> { api.readOwnReport("../reports", credential, account) }
                    assertFailsWith<IllegalArgumentException> { api.markReportingMessageRead("$messageId/extra", credential, account) }
                    assertFailsWith<IllegalArgumentException> { api.readReportingInbox(credential, "user-unsafe\r\nheader") }
                    assertFailsWith<IllegalArgumentException> { api.listOwnReports(credential, account, page = 100_001) }
                    assertFailsWith<IllegalArgumentException> { api.listOwnReportingDecisions(credential, account, pageSize = 101) }
                }
            }
            assertEquals(0, count)
        }
    }

    @Test
    fun rejectionsAndForeignOrFalseSuccessEnvelopesCannotBecomeSuccess() = runBlocking<Unit> {
        with(ReportingTestWire) {
            val engine = MockEngine { request ->
                when (operation(request.method.value, request.url.encodedPath)) {
                    PublicApiOperation.READ_OWN_REPORT -> respond(report.replace(caseId, foreignCaseId), HttpStatusCode.OK, json)
                    PublicApiOperation.MARK_REPORTING_MESSAGE_READ -> respond("""{"read":false}""", HttpStatusCode.OK, json)
                    else -> respond(
                        """{"error":{"code":"UNAUTHENTICATED","message":"Account changed","requestId":"synthetic-report-refusal"}}""",
                        HttpStatusCode.Unauthorized,
                        json,
                    )
                }
            }
            HttpClient(engine) { configureForPublicApi() }.use { http ->
                PublicApiClient("http://127.0.0.1:3001", http).use { api ->
                    assertFailsWith<InvalidPublicApiPayload> { api.readOwnReport(caseId, credential, account) }
                    assertFailsWith<InvalidPublicApiPayload> { api.markReportingMessageRead(messageId, credential, account) }
                    val rejected = assertFailsWith<PublicApiFailure> { api.readReportingInbox(credential, account) }
                    assertEquals(401, rejected.status)
                }
            }
        }
    }
}

/** Reusable sanitized wire fixtures for the installed operation coverage test. */
internal object ReportingTestWire {
    val credential = SessionCredential("synthetic-" + "r".repeat(33))
    val account = "user-" + "1".repeat(32)
    val caseId = "report-" + "2".repeat(32)
    val foreignCaseId = "report-" + "3".repeat(32)
    val messageId = "report-message-" + "4".repeat(32)
    private const val date = "2026-12-04T00:00:00Z"
    val report = """
        {"id":"$caseId","target":{"type":"catalog","id":"catalog-fixture"},"canonicalPath":"/?catalogId=catalog-fixture#detail",
         "kind":"standard","reason":"other","description":"合成","status":"open","urgent":false,"version":1,
         "createdAt":"$date","updatedAt":"$date","decision":null,"appeal":null,"messages":[],"evidence":[]}
    """.trimIndent()

    val operations = listOf(
        PublicApiOperation.LIST_OWN_REPORTS,
        PublicApiOperation.READ_OWN_REPORT,
        PublicApiOperation.LIST_OWN_REPORTING_DECISIONS,
        PublicApiOperation.READ_REPORTING_INBOX,
        PublicApiOperation.MARK_REPORTING_MESSAGE_READ,
    )

    fun operation(method: String, path: String): PublicApiOperation? = operations.singleOrNull {
        it.method == method && it.pathTemplate.replace("{caseId}", caseId).replace("{messageId}", messageId) == path
    }

    fun response(operation: PublicApiOperation): String? = when (operation) {
        PublicApiOperation.LIST_OWN_REPORTS -> """{"items":[$report],"total":1,"page":2,"pageSize":30}"""
        PublicApiOperation.READ_OWN_REPORT -> report
        PublicApiOperation.LIST_OWN_REPORTING_DECISIONS -> """{"items":[],"total":0,"page":2,"pageSize":30}"""
        PublicApiOperation.READ_REPORTING_INBOX -> """{"items":[]}"""
        PublicApiOperation.MARK_REPORTING_MESSAGE_READ -> """{"read":true}"""
        else -> null
    }

    suspend fun invokeEveryOperation(api: PublicApiClient) {
        api.listOwnReports(credential, account, page = 2, pageSize = 30)
        api.readOwnReport(caseId, credential, account)
        api.listOwnReportingDecisions(credential, account, page = 2, pageSize = 30)
        api.readReportingInbox(credential, account)
        api.markReportingMessageRead(messageId, credential, account)
    }
}
