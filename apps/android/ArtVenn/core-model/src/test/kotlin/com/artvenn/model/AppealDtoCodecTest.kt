package com.artvenn.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class AppealDtoCodecTest {
    private val codec = PublicApiDtoCodec
    private val token = "synthetic-appeal-" + "r".repeat(26)
    private val profile = """{"id":"user-${"1".repeat(32)}","handle":"fixture","displayName":"Synthetic"}"""
    private val grant =
        """{"outcome":"appeal_signed_in","session":{"token":"$token","expiresAt":"2026-12-04T00:30:00Z","profile":$profile}}"""

    @Test
    fun appealGrantHasItsOwnCredentialAndRedactsItsAccountData() {
        val result = codec.decodeAppealSignInResult(grant)
        assertEquals("appeal_signed_in", result.outcome)
        assertEquals("fixture", result.session.profile.handle)
        assertFalse(SessionCredential::class.java.isAssignableFrom(result.session.credential.javaClass))
        assertFalse(result.toString().contains(token))
        assertFalse(result.session.toString().contains(token))
        assertFalse(result.session.credential.toString().contains(token))
        assertFalse(result.session.credential.equals(SessionCredential(token)))
    }

    @Test
    fun aNormalOutcomeOrMalformedRestrictedGrantIsRejectedWithoutQuotingIt() {
        for (body in listOf(
            grant.replace("appeal_signed_in", "signed_in"),
            grant.replace("2026-12-04T00:30:00Z", "not-an-expiry"),
            grant.replace(token, "synthetic-malformed"),
        )) {
            val failure = assertFailsWith<InvalidPublicApiPayload> { codec.decodeAppealSignInResult(body) }
            assertFalse(failure.toString().contains(token))
            assertFalse(failure.toString().contains("synthetic-malformed"))
        }
    }

    @Test
    fun commandReusesItsRequestIdAndNeverLogsTheAppealText() {
        val id = "11111111-1111-4111-8111-111111111111"
        val text = "synthetic appeal statement"
        val request = CommunityReportAppealRequest(text, id)
        assertEquals(codec.encodeCommunityReportAppeal(request), codec.encodeCommunityReportAppeal(request))
        assertFalse(request.toString().contains(text))
        assertFailsWith<IllegalArgumentException> { CommunityReportAppealRequest("  ", id) }
        assertFailsWith<IllegalArgumentException> { CommunityReportAppealRequest("x".repeat(10_001), id) }
    }
}
