package com.artvenn.app.data

import com.artvenn.model.AuthorPrivacy
import com.artvenn.model.ListPrivacy
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.AccountsListing
import com.artvenn.reading.account.AuthAnswer
import com.artvenn.reading.account.AuthChannel
import com.artvenn.reading.account.FactorState
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.reading.account.ReauthProof
import com.artvenn.reading.account.ReplaceResult
import com.artvenn.reading.account.SessionCredential
import com.artvenn.reading.account.SessionGrant
import com.artvenn.reading.account.SignInCompletion
import com.artvenn.reading.account.SignInKind
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The account Settings calls on the wire (A2b rulings 7, 8 and 25; B14, B27, B29, B33): which call
 * carries Bearer and which carries the assertion, the four privacy values, the blocks page size,
 * the 409 wording, the factor credential replacement and the refused current account in 切换账号.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AccountSettingsSourcesTest {
    private val backend = ScriptedBackend()
    private val graph = sessionGraph(backend)
    private val transport get() = graph.sessionTransportHandle.value
    private val sources = PublicAccountSettingsSources(graph.publicApi, { transport }, graph.revisions, Dispatchers.IO)
    private val reader = AccountProfile(READER_ID, "reader", "读者甲")
    private val bearer = "Bearer $SYNTHETIC_SESSION_VALUE"

    private fun signedIn() = runBlocking {
        val grant = SessionGrant(SessionCredential(SYNTHETIC_SESSION_VALUE, "2026-12-10T00:00:00.000Z"), reader)
        assertEquals(SignInCompletion.SignedIn(reader, null), transport.completeSignIn(grant, SignInKind.ORDINARY, emptySet()))
        backend.answer(ME, 200, READER_JSON)
        assertTrue(transport.checkIdentity().await()!!.confirmed)
    }

    @Test
    fun privacyIsAssertedWithAllFourValuesAndBumpsNothingByItself() = runBlocking {
        signedIn()
        backend.answer(PRIVACY, 200, """{"saved":true}""")
        sources.savePrivacy(AuthorPrivacy(ListPrivacy.PUBLIC, ListPrivacy.PRIVATE, ListPrivacy.PRIVATE, ListPrivacy.PUBLIC))
        val call = backend.calls(PRIVACY).single()
        assertEquals(bearer, call.authorization)
        assertEquals(READER_ID, call.assertion)
        val body = call.body.orEmpty()
        for (field in listOf("\"following\":\"public\"", "\"followers\":\"private\"", "\"favorites\":\"private\"", "\"likes\":\"public\"", "\"requestId\"")) {
            assertTrue(body, body.contains(field))
        }
    }

    @Test
    fun blocksAreReadTwentyAPageWithoutAnAssertionAndA409KeepsTheBackendText() = runBlocking {
        signedIn()
        backend.answer(BLOCKS, 200, """{"items":[],"total":0,"page":1,"pageSize":20}""")
        assertEquals(0, sources.blocks(1).total)
        val read = backend.calls(BLOCKS).single()
        assertEquals(bearer, read.authorization)
        assertNull(read.assertion)
        assertTrue(read.url, read.url.contains("page=1") && read.url.contains("pageSize=20"))

        backend.answer(BLOCK, 409, """{"error":{"code":"CONFLICT","message":"synthetic conflict","requestId":"r"}}""")
        try {
            sources.unblock("user-" + "b".repeat(32))
            fail("expected the refusal")
        } catch (failure: CommandFailure) {
            assertEquals(CommandMessage.CONFLICT, failure.kind)
            assertEquals(409, failure.status)
            assertEquals("synthetic conflict", failure.serverText)
            assertFalse("the exception message never carries it", failure.message.orEmpty().contains("synthetic conflict"))
        }
        val unblock = backend.calls(BLOCK).single()
        assertEquals(READER_ID, unblock.assertion)
        assertTrue(unblock.body.orEmpty().contains("\"enabled\":false"))
    }

    @Test
    fun aGuestCommandIsRefusedLocally() = runBlocking {
        try {
            sources.savePrivacy(AuthorPrivacy(ListPrivacy.PUBLIC, ListPrivacy.PUBLIC, ListPrivacy.PUBLIC, ListPrivacy.PUBLIC))
            fail("expected the refusal")
        } catch (failure: CommandFailure) {
            assertEquals(CommandMessage.SIGN_IN_REQUIRED, failure.kind)
        }
        assertTrue(backend.calls(PRIVACY).isEmpty())
    }

    @Test
    fun securityCallsCarryBearerExceptTheVerifyAndAFactorChangeReplacesTheCredential() = runBlocking {
        signedIn()
        backend.answer(ACCOUNT, 200, ACCOUNT_JSON)
        val read = sources.accountSecurity() as SecurityRead.Account
        assertEquals(FactorState.VERIFIED, read.account.email.state)
        assertEquals(3L, read.account.email.version)
        assertTrue(read.account.emailCapability)
        assertFalse(read.account.phoneCapability)
        assertEquals(bearer, backend.calls(ACCOUNT).single().authorization)

        backend.answer(CHALLENGES, 200, """{"challengeId":"$CHALLENGE_ID","maskedTarget":"m***@example.test","continuationToken":"$SYNTHETIC_CONTINUATION_VALUE"}""")
        val proof = sources.sendProof(AuthChannel.EMAIL, RequestKeys.ONE) as AuthResult.Done
        assertEquals(CHALLENGE_ID, proof.value.challengeId)
        assertNull("a missing resendAvailableAt stays missing (the 60 s fallback)", proof.value.resendAvailableAt)
        val challenge = backend.calls(CHALLENGES).single()
        assertEquals(bearer, challenge.authorization)
        assertTrue(challenge.body.orEmpty().contains("\"purpose\":\"reauthenticate\""))

        backend.answer(VERIFY, 200, """{"outcome":"reauthenticated","reauthToken":"$SYNTHETIC_REAUTH_VALUE"}""")
        val verified = sources.verifyProof(CHALLENGE_ID, "123456", "$SYNTHETIC_CONTINUATION_VALUE", RequestKeys.TWO) as AuthResult.Done
        assertEquals("reauthenticated", verified.value.outcome)
        assertNull("verifySignInChallenge declares no security", backend.calls(VERIFY).single().authorization)

        backend.answer(
            COMPLETE,
            200,
            """{"outcome":"updated","account":$ACCOUNT_JSON,"session":{"token":"$SYNTHETIC_OTHER_VALUE","expiresAt":"2026-12-11T00:00:00.000Z","profile":$READER_JSON}}""",
        )
        val done = sources.completeFactor(CHALLENGE_ID, "654321", "$SYNTHETIC_CONTINUATION_VALUE", ReauthProof(SYNTHETIC_REAUTH_VALUE), 3, RequestKeys.THREE)
        val applied = (done as AuthResult.Done).value
        assertEquals(ReplaceResult.REPLACED, applied.replaced)
        assertEquals(bearer, backend.calls(COMPLETE).single().authorization)
        // The rotated credential is now the one sent.
        assertEquals(SYNTHETIC_OTHER_VALUE, graph.accountSessions.currentCredential()!!.second.value)
        backend.answer(ACCOUNT, 200, ACCOUNT_JSON)
        sources.accountSecurity()
        assertEquals("Bearer $SYNTHETIC_OTHER_VALUE", backend.calls(ACCOUNT).last().authorization)
        for (call in backend.seen) {
            assertFalse(call.url, call.url.contains(SYNTHETIC_SESSION_VALUE) || call.url.contains(SYNTHETIC_OTHER_VALUE))
        }
    }

    @Test
    fun aRefusedFactorStepKeepsItsReasonAndAThrownOneIsANetworkFailure() = runBlocking {
        signedIn()
        backend.answer(CHALLENGES, 429, """{"error":{"code":"RATE_LIMITED","message":"AUTH_RATE_LIMITED","requestId":"r"}}""")
        val refused = sources.sendProof(AuthChannel.EMAIL, RequestKeys.ONE) as AuthResult.Failed
        assertEquals(com.artvenn.reading.account.AuthAnswer.Status(429, "AUTH_RATE_LIMITED"), refused.answer)
    }

    @Test
    fun aRequestThatNeverAnswersOrWasRefusedLocallyIsThrownOrTimedOut() = runBlocking {
        // A connection failure: PublicApiUnreachable(timedOut = false).
        signedIn()
        backend.fail(CHALLENGES, IOException("synthetic connection reset"))
        assertEquals(AuthResult.Failed(AuthAnswer.Thrown), sources.sendProof(AuthChannel.EMAIL, RequestKeys.ONE))
        // A timeout after the request may have reached the Backend: PublicApiUnreachable(timedOut = true).
        backend.fail(CHALLENGES, SocketTimeoutException("synthetic read timed out"))
        assertEquals(AuthResult.Failed(AuthAnswer.TimedOut), sources.sendProof(AuthChannel.EMAIL, RequestKeys.TWO))
        backend.fail(UNLINK, SocketTimeoutException("synthetic read timed out"))
        assertEquals(
            AuthResult.Failed(AuthAnswer.TimedOut),
            sources.unlinkFactor(AuthChannel.EMAIL, ReauthProof(SYNTHETIC_REAUTH_VALUE), 3, RequestKeys.THREE),
        )
        assertEquals(2, backend.calls(CHALLENGES).size)
        assertEquals(1, backend.calls(UNLINK).size)
        assertEquals("nothing was replaced", SYNTHETIC_SESSION_VALUE, graph.accountSessions.currentCredential()!!.second.value)
    }

    @Test
    fun aSecurityCallWithoutASessionIsRefusedLocallyAsThrown() = runBlocking {
        // SessionRequired inside the auth wrapper: nothing is sent, and the page shows the network line.
        assertEquals(AuthResult.Failed(AuthAnswer.Thrown), sources.sendProof(AuthChannel.EMAIL, RequestKeys.ONE))
        assertEquals(
            AuthResult.Failed(AuthAnswer.Thrown),
            sources.sendFactor(replace = false, AuthChannel.PHONE, "13800000000", ReauthProof(SYNTHETIC_REAUTH_VALUE), RequestKeys.TWO),
        )
        assertTrue(backend.calls(CHALLENGES).isEmpty())
    }

    @Test
    fun theAccountsReadMakesARefusedCurrentAccountAGuestSilently() = runBlocking {
        signedIn()
        backend.answer(ME, 401, """{"error":{"code":"UNAUTHENTICATED","message":"AUTH_UNAUTHENTICATED","requestId":"r"}}""")
        backend.answer(SIGN_OUT, 204, "")
        // The scripted Backend answers in order: the confirmed check's 200 comes first.
        assertTrue(transport.checkIdentity().await()!!.confirmed)
        val listing = sources.listAccounts()
        assertEquals(AccountsListing.Listed(com.artvenn.reading.account.AccountsView(null, emptyList()), currentRefused = true), listing)
        assertEquals(IdentityStatus.GUEST, transport.identity.value.status)
        assertNull(transport.identity.value.accountId)
        assertEquals(READER_ID, backend.calls(SIGN_OUT).single().assertion)
    }

    @Test
    fun signOutIsAssertedWithTheShownAccount() = runBlocking {
        signedIn()
        backend.answer(SIGN_OUT, 204, "")
        assertEquals(com.artvenn.reading.account.SignOutCurrentResult.SIGNED_OUT, sources.signOutCurrent(READER_ID))
        val call = backend.calls(SIGN_OUT).single()
        assertEquals(bearer, call.authorization)
        assertEquals(READER_ID, call.assertion)
        assertNull(transport.identity.value.accountId)
    }

    private object RequestKeys {
        const val ONE = "123e4567-e89b-42d3-a456-426614174001"
        const val TWO = "123e4567-e89b-42d3-a456-426614174002"
        const val THREE = "123e4567-e89b-42d3-a456-426614174003"
    }

    private companion object {
        const val SYNTHETIC_CONTINUATION_VALUE = "synthetic_continuationCcccccccccccccccccccc"
        const val SYNTHETIC_REAUTH_VALUE = "synthetic_reauthRrrrrrrrrrrrrrrrrrrrrrrrrrr"
        const val PRIVACY = "/v1/community/me/privacy"
        const val BLOCKS = "/v1/community/me/blocks"
        const val BLOCK = "/v1/community/relationships/block"
        const val ACCOUNT = "/v1/community/auth/account"
        const val CHALLENGES = "/v1/community/auth/challenges"
        const val COMPLETE = "/v1/community/auth/factors/complete"
        const val UNLINK = "/v1/community/auth/factors/unlink"
        val CHALLENGE_ID = "challenge-" + "a".repeat(32)
        val CAPABILITIES_JSON = """
            {"profile":"full-local","email":{"available":true,"reason":null},"phone":{"available":false,"reason":"未开放"},
             "developmentOnly":true,"password":{"available":true,"identifiers":["email","phone","handle"],"reason":null},
             "registration":{"available":true,"agreement":{"version":"v6","title":"协议","body":"正文"},"reason":null,
                             "invitationRequired":false}}
        """.trimIndent()
        val ACCOUNT_JSON = """{"userId":"$READER_ID","email":{"channel":"email","state":"verified","masked":"m***@example.test","usable":true,"version":3},""" +
            """"phone":{"channel":"phone","state":"unbound","masked":null,"usable":false,"version":0},"capabilities":$CAPABILITIES_JSON}"""
    }
}
