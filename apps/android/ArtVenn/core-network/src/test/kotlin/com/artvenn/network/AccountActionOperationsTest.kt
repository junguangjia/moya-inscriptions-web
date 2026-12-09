package com.artvenn.network

import com.artvenn.model.AuthAccountDeletionRequest
import com.artvenn.model.AuthProof
import com.artvenn.model.InvalidPublicApiPayload
import com.artvenn.model.PublicApiOperation
import com.artvenn.model.SessionCredential
import com.artvenn.model.SubmitFeedbackRequest
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking

internal fun accountActionBody(operation: PublicApiOperation): String? = when (operation) {
    PublicApiOperation.SUBMIT_FEEDBACK -> """{"id":"feedback-${"b".repeat(32)}","createdAt":"2026-12-04T00:00:00Z"}"""
    PublicApiOperation.DELETE_OWN_ACCOUNT -> """{"outcome":"deleted","deletedAt":"2026-12-04T00:00:00Z"}"""
    else -> null
}

internal suspend fun PublicApiClient.callEveryAccountAction() {
    val credential = SessionCredential(SYNTHETIC_SESSION)
    submitFeedback(SubmitFeedbackRequest(REQUEST_ID, "合成反馈"), credential, ACCOUNT_ID)
    deleteOwnAccount(AuthAccountDeletionRequest(AuthProof(SYNTHETIC_PROOF), REQUEST_ID), credential, ACCOUNT_ID)
}

class AccountActionOperationsTest {
    @Test
    fun deletionRequiresAnAuthoritativeReceiptAndUsesOnlyTheConfirmedAccount() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            requests += request
            respond("""{"outcome":"pending","deletedAt":"2026-12-04T00:00:00Z"}""", HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"))
        }
        PublicApiClient("http://127.0.0.1:3001", HttpClient(engine) { configureForPublicApi() }).use { api ->
            assertFailsWith<InvalidPublicApiPayload> {
                api.deleteOwnAccount(
                    AuthAccountDeletionRequest(AuthProof(SYNTHETIC_PROOF), REQUEST_ID),
                    SessionCredential(SYNTHETIC_SESSION), ACCOUNT_ID,
                )
            }
        }
        val attempt = requests.single()
        assertEquals("/v1/community/auth/account/deletion", attempt.url.encodedPath)
        assertEquals(ACCOUNT_ID, attempt.headers["x-author-account"])
        assertEquals("Bearer $SYNTHETIC_SESSION", attempt.headers[HttpHeaders.Authorization])
    }
}
