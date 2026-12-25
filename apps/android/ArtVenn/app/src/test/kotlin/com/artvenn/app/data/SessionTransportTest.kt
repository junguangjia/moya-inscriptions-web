package com.artvenn.app.data

import com.artvenn.model.AuthAccountDeletionRequest
import com.artvenn.model.AuthProof
import com.artvenn.model.CatalogFilters
import com.artvenn.model.CatalogKind
import com.artvenn.reading.ScopedDiscoverQuery
import com.artvenn.model.ContentRelationUpdate
import com.artvenn.model.InvalidPublicApiPayload
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.RequestIdentity
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.AuthBuild
import com.artvenn.reading.account.AuthChannel
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.reading.account.PasswordIdentifier
import com.artvenn.reading.account.SessionCredential
import com.artvenn.reading.account.SessionGrant
import com.artvenn.reading.account.SignInCompletion
import com.artvenn.reading.account.SignInKind
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.NetworkConfig
import com.artvenn.reading.account.CredentialCipher
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * The session transport (A2b rulings 2, 3 and 8; B09, B10, criterion 4): which credential goes on
 * which call, the 401 re-check that makes a refused account a guest, writes refused without a
 * confirmed account, and the sign-in calls carrying no credential.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SessionTransportTest {
    private val backend = ScriptedBackend()
    private val graph = sessionGraph(backend)
    private val transport get() = graph.sessionTransportHandle.value
    private val reader = AccountProfile(READER_ID, "reader", "读者甲")
    private val bearer = "Bearer $SYNTHETIC_SESSION_VALUE"
    private val like = ContentRelationUpdate(
        RequestIdentity.next(),
        ContentTarget(ContentTargetType.WORK, "work-" + "b".repeat(32)),
        enabled = true,
    )

    private fun signIn() = runBlocking {
        val grant = SessionGrant(SessionCredential(SYNTHETIC_SESSION_VALUE, "2026-12-10T00:00:00.000Z"), reader)
        assertEquals(SignInCompletion.SignedIn(reader, null), transport.completeSignIn(grant, SignInKind.ORDINARY, emptySet()))
    }

    @Test
    fun deletionReplaysAValidatedReceiptWithTheOriginalSessionAndOnlyErasesThatAccount() = runBlocking {
        val other = AccountProfile("user-" + "b".repeat(32), "other", "读者乙")
        transport.completeSignIn(
            SessionGrant(SessionCredential(SYNTHETIC_OTHER_VALUE, "2026-12-10T00:00:00.000Z"), other),
            SignInKind.ORDINARY,
            emptySet(),
        )
        transport.completeSignIn(
            SessionGrant(SessionCredential(SYNTHETIC_SESSION_VALUE, "2026-12-10T00:00:00.000Z"), reader),
            SignInKind.ADD,
            emptySet(),
        )
        backend.answer(ME, 200, READER_JSON)
        transport.checkIdentity().await()
        backend.answer(DELETE_ACCOUNT, 200, "!malformed")
        backend.answer(DELETE_ACCOUNT, 200, """{"outcome":"deleted","deletedAt":"2026-12-04T00:00:00Z"}""")
        val observed = async(start = CoroutineStart.UNDISPATCHED) { transport.changes.first() }
        val request = AuthAccountDeletionRequest(AuthProof(SYNTHETIC_OTHER_VALUE), RequestIdentity.next())
        val attempt = transport.prepareAccountDeletion(READER_ID, transport.identity.value.revision, request)
        try {
            attempt.submit()
            fail("expected an invalid receipt")
        } catch (_: InvalidPublicApiPayload) {
            assertEquals(READER_ID, graph.credentialStore.snapshot().current?.accountId)
            assertNull(transport.checkIdentity().await())
            assertEquals(1, backend.calls(ME).size)
            assertFalse(observed.isCompleted)
        }

        attempt.submit()
        assertEquals(SessionChange.Deleted(READER_ID, wasCurrent = true), observed.await())
        val calls = backend.calls(DELETE_ACCOUNT)
        assertEquals(2, calls.size)
        assertTrue(calls.all { it.authorization == bearer && it.assertion == READER_ID })
        assertTrue(calls[0].body != null && calls[0].body == calls[1].body)
        assertNull(graph.credentialStore.snapshot().current)
        assertEquals(listOf(other.id), graph.credentialStore.snapshot().others.map { it.accountId })
        assertEquals(IdentityStatus.GUEST, transport.identity.value.status)
    }

    @Test
    fun catalogFiltersReadAsGuestOrAsTheCurrentViewer() = runBlocking {
        val optionsPath = "/v1/community/filter-options"
        val listPath = "/v1/community/discover"
        val blank = """{"values":[],"unknown":0,"unsupplied":0}"""
        backend.answer(optionsPath, 200, """{"dynasty":$blank,"script":$blank,"calligrapher":$blank,"textAuthor":$blank,"originalRegion":$blank}""")
        backend.answer(listPath, 200, """{"items":[],"sequence":"0f8d8a7e-1a2b-4c3d-8e9f-0a1b2c3d4e5f","hasMore":false,"nextAfter":0}""")
        val sources = graph.listSources
        suspend fun read() {
            requireNotNull(sources.filterOptions)(CatalogKind.CALLIGRAPHY)
            sources.discover.discover(ScopedDiscoverQuery(null, 0, 24, CatalogKind.CALLIGRAPHY, CatalogFilters(dynasty = listOf("宋"))))
        }
        read()
        signIn()
        read()
        for (path in listOf(optionsPath, listPath)) {
            val calls = backend.calls(path)
            assertEquals(2, calls.size)
            assertNull(calls.first().authorization)
            assertTrue(calls.last().authorization == bearer)
            assertTrue(calls.none { it.url.contains(SYNTHETIC_SESSION_VALUE) })
        }
    }

    @Test
    fun aGuestReadsAndIsRefusedWritesWithoutAnyRequest() = runBlocking {
        backend.answer(ACCESS, 200, ACCESS_JSON)
        transport.read { api, credential -> api.productAccess(credential) }
        assertNull(backend.calls(ACCESS).single().authorization)
        assertEquals(SessionRefusal.SIGN_IN_REQUIRED, refusal { transport.write { api, credential, account -> api.setContentLike(like, credential, account) } })
        assertTrue(backend.calls(LIKE).isEmpty())
    }

    @Test
    fun aSignInIsAnnouncedAndWritesWaitForTheIdentityCheck() = runBlocking {
        val change = async(start = CoroutineStart.UNDISPATCHED) { transport.changes.first() }
        signIn()
        assertEquals(SessionChange.SignedIn(reader, null, SignInKind.ORDINARY), change.await())
        assertEquals(IdentityStatus.CHECKING, transport.identity.value.status)
        // Ruling 8: with no confirmed account the write is refused locally.
        assertEquals(SessionRefusal.ACCOUNT_UNCONFIRMED, refusal { transport.write { api, credential, account -> api.setContentLike(like, credential, account) } })
        assertTrue(backend.calls(LIKE).isEmpty())

        backend.answer(ME, 200, READER_JSON)
        val transition = transport.checkIdentity().await()!!
        assertTrue(transition.confirmed)
        assertEquals(IdentityStatus.CONFIRMED, transport.identity.value.status)
        val check = backend.calls(ME).single()
        assertEquals(bearer, check.authorization)
        assertNull(check.assertion)

        backend.answer(LIKE, 200, """{"saved":true}""")
        transport.write { api, credential, account -> api.setContentLike(like, credential, account) }
        val write = backend.calls(LIKE).single()
        assertEquals(bearer, write.authorization)
        assertEquals(READER_ID, write.assertion)
    }

    @Test
    fun aReadRefusedTwiceMakesTheAppAGuestAndIsRepeatedWithoutTheCredential() = runBlocking {
        signIn()
        backend.answer(ACCESS, 401)
        backend.answer(ACCESS, 200, ACCESS_JSON)
        backend.answer(ME, 401, """{"error":{"code":"UNAUTHENTICATED","message":"AUTH_UNAUTHENTICATED","requestId":"r"}}""")
        backend.answer(SIGN_OUT, 204, "")
        transport.read { api, credential -> api.productAccess(credential) }
        val reads = backend.calls(ACCESS)
        assertEquals(2, reads.size)
        assertEquals(bearer, reads[0].authorization)
        assertNull(reads[1].authorization)
        assertEquals(IdentityStatus.GUEST, transport.identity.value.status)
        assertNull(transport.identity.value.accountId)
        // Ruling 3: the refused credential is signed out with its own assertion, then deleted.
        val signOut = backend.calls(SIGN_OUT).single()
        assertEquals(bearer, signOut.authorization)
        assertEquals(READER_ID, signOut.assertion)
        assertNull(signOut.body?.takeIf { it.isNotEmpty() })
        val snapshot = graph.credentialStore.snapshot()
        assertNull(snapshot.current)
        assertTrue(snapshot.records.isEmpty())
    }

    @Test
    fun aReadRefusedOnlyOnceKeepsTheAccountAndFails() = runBlocking {
        signIn()
        backend.answer(ACCESS, 401)
        backend.answer(ME, 200, READER_JSON)
        try {
            transport.read { api, credential -> api.productAccess(credential) }
            fail("expected the refusal")
        } catch (failure: com.artvenn.network.PublicApiFailure) {
            assertEquals(401, failure.status)
        }
        assertEquals(1, backend.calls(ACCESS).size)
        assertEquals(IdentityStatus.CONFIRMED, transport.identity.value.status)
    }

    @Test
    fun aWriteRefusedTwiceAsksForSignIn() = runBlocking {
        signIn()
        backend.answer(ME, 200, READER_JSON)
        backend.answer(ME, 401)
        transport.checkIdentity().await()
        backend.answer(LIKE, 401)
        backend.answer(SIGN_OUT, 204, "")
        assertEquals(SessionRefusal.SIGN_IN_REQUIRED, refusal { transport.write { api, credential, account -> api.setContentLike(like, credential, account) } })
        // No write is repeated.
        assertEquals(1, backend.calls(LIKE).size)
        assertEquals(IdentityStatus.GUEST, transport.identity.value.status)
    }

    @Test
    fun anUnansweredCheckSignsNobodyOutAndRefusesWrites() = runBlocking {
        signIn()
        backend.answer(ME, 503)
        transport.checkIdentity().await()
        assertEquals(IdentityStatus.UNAVAILABLE, transport.identity.value.status)
        assertEquals(READER_ID, transport.identity.value.accountId)
        assertEquals(reader, transport.identity.value.profile)
        assertEquals(SessionRefusal.ACCOUNT_UNCONFIRMED, refusal { transport.write { api, credential, account -> api.setContentLike(like, credential, account) } })
        assertTrue(backend.calls(SIGN_OUT).isEmpty())
    }

    @Test
    fun theSignInCallsCarryNoCredentialAndNothingIsLogged() = runBlocking {
        signIn()
        backend.answer(PASSWORD_LOGIN, 200, SESSION_JSON)
        backend.answer(
            VERIFY,
            200,
            """{"outcome":"signed_in","session":{"token":"$SYNTHETIC_OTHER_VALUE","expiresAt":"2026-12-10T00:00:00.000Z","profile":$READER_JSON}}""",
        )
        val sources = PublicSignInSources(graph.publicApi, { transport }, AuthBuild.DEVELOPMENT, Dispatchers.IO)
        val login = sources.passwordSignIn(PasswordIdentifier.EMAIL, "reader@example.test", SYNTHETIC_PASS, RequestIdentity.next())
        val grant = (login as AuthResult.Done).value
        assertEquals(reader, grant.profile)
        val verified = sources.verify("challenge-" + "0".repeat(32), "123456", SYNTHETIC_SESSION_VALUE, RequestIdentity.next())
        assertEquals("signed_in", (verified as AuthResult.Done).value.answer.outcome)
        assertNull(backend.calls(PASSWORD_LOGIN).single().authorization)
        assertNull(backend.calls(VERIFY).single().authorization)
        // A granted session replacing the held one: the old credential is signed out first.
        backend.answer(SIGN_OUT, 204, "")
        assertTrue(sources.completeSignIn(grant, SignInKind.ORDINARY, emptySet()) is SignInCompletion.SignedIn)
        // Criterion 4: no credential, password or proof in any URL or log line.
        backend.seen.forEach { call ->
            assertFalse(call.url, call.url.contains(SYNTHETIC_SESSION_VALUE) || call.url.contains(SYNTHETIC_OTHER_VALUE))
        }
        ShadowLog.getLogs().forEach { line ->
            val text = "${line.tag} ${line.msg} ${line.throwable}"
            assertFalse(text.contains(SYNTHETIC_SESSION_VALUE) || text.contains(SYNTHETIC_OTHER_VALUE) || text.contains(SYNTHETIC_PASS))
        }
    }

    @Test
    fun capabilitiesMapOntoTheSignInRules() = runBlocking {
        backend.answer(
            CAPABILITIES,
            200,
            """{"profile":"full-local","password":{"available":true,"identifiers":["email","handle","future"],"reason":null},""" +
                """"email":{"available":true,"reason":null},"phone":{"available":false,"reason":"off"},"developmentOnly":true,""" +
                """"registration":{"available":true,"agreement":{"version":"v1","title":"说明","body":"正文"},"reason":null,"invitationRequired":true}}""",
        )
        val sources = PublicSignInSources(graph.publicApi, { transport }, AuthBuild.DEVELOPMENT, Dispatchers.IO)
        val capabilities = sources.capabilities()!!
        assertEquals(setOf(PasswordIdentifier.EMAIL, PasswordIdentifier.HANDLE), capabilities.password!!.identifiers)
        assertTrue(capabilities.available(AuthChannel.EMAIL))
        assertFalse(capabilities.available(AuthChannel.PHONE))
        assertTrue(capabilities.registration!!.invitationRequired)
        assertEquals("v1", capabilities.registration!!.agreement!!.version)
        backend.answer(CAPABILITIES, 503)
        val other = ScriptedBackend().apply { answer(CAPABILITIES, 200, "{\"profile\":") }
        assertNull(PublicSignInSources(sessionGraph(other).publicApi, { transport }, AuthBuild.DEVELOPMENT, Dispatchers.IO).capabilities())
    }

    /**
     * Criterion 5: at a signed-in cold start the activity holds the credential until its first
     * frame. A read that needs it (the 发现 queue) loads the stored account without the cipher,
     * then waits: no cipher use and no request until the first frame, then one read with Bearer.
     */
    @Test
    fun aSignedInLaunchOpensNoCredentialAndSendsNothingBeforeTheFirstFrame() = runBlocking {
        val key = softwareKey()
        val before = sessionGraph(backend, key).sessionTransportHandle.value
        before.completeSignIn(
            SessionGrant(SessionCredential(SYNTHETIC_SESSION_VALUE, "2026-12-10T00:00:00.000Z"), reader),
            SignInKind.ORDINARY,
            emptySet(),
        )
        val cipherUses = AtomicInteger()
        val launched = AppGraph(
            ApplicationProvider.getApplicationContext<Application>(),
            NetworkConfig(backendOrigin = SESSION_BACKEND, allowCleartext = false, interceptors = listOf(backend)),
            credentialCipher = { CountingCipher(KeystoreCredentialCipher { key }, cipherUses) },
        )
        launched.holdUntilFirstFrame()
        val sessions = launched.sessionTransportHandle.value
        backend.answer(ACCESS, 200, ACCESS_JSON)
        val read = async(Dispatchers.Default) { sessions.read { api, credential -> api.productAccess(credential) } }
        withTimeout(WAIT_MS) { sessions.identity.first { it.accountId == READER_ID } }
        delay(SETTLE_MS)
        assertFalse("The read waits for the first frame", read.isCompleted)
        assertFalse(launched.contentShown)
        assertEquals("No Keystore work before the first frame", 0, cipherUses.get())
        assertTrue("No request before the first frame", backend.calls(ACCESS).isEmpty())

        launched.firstFrameShown()
        withTimeout(WAIT_MS) { read.await() }
        assertTrue(launched.contentShown)
        assertTrue("The credential is opened after the first frame", cipherUses.get() > 0)
        assertEquals(bearer, backend.calls(ACCESS).single().authorization)
    }

    private class CountingCipher(private val cipher: CredentialCipher, private val uses: AtomicInteger) : CredentialCipher {
        override fun encrypt(plain: ByteArray, binding: ByteArray): ByteArray = cipher.encrypt(plain, binding).also { uses.incrementAndGet() }

        override fun decrypt(sealed: ByteArray, binding: ByteArray): ByteArray = cipher.decrypt(sealed, binding).also { uses.incrementAndGet() }
    }

    private companion object {
        const val DELETE_ACCOUNT = "/v1/community/auth/account/deletion"
        const val WAIT_MS = 10_000L
        const val SETTLE_MS = 300L
    }

    private suspend fun refusal(block: suspend () -> Unit): SessionRefusal {
        try {
            block()
        } catch (required: SessionRequired) {
            return required.refusal
        }
        fail("expected a session refusal")
        error("unreachable")
    }
}
