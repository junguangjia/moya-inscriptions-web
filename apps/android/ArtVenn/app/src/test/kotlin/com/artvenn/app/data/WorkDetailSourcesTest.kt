package com.artvenn.app.data

import com.artvenn.app.detail.WORK_ID
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.SessionCredential
import com.artvenn.reading.account.SessionGrant
import com.artvenn.reading.account.SignInKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WorkDetailSourcesTest {
    private val backend = ScriptedBackend()
    private val graph = sessionGraph(backend)
    private val sources = graph.workDetailSourcesHandle.value
    private val workPath = "/v1/community/works/$WORK_ID"

    @Test
    fun theCurrentAuthorReadsAFreshPrivateRevisionWithoutStoringIt() = runBlocking {
        signIn(READER_ID, SYNTHETIC_SESSION_VALUE)
        backend.answer(workPath, 404)
        backend.answer(workPath, 200, privateWork())

        assertNotFound { sources.read(WORK_ID) }
        val owner = checkNotNull(sources.readOwner(WORK_ID))
        assertEquals("仅自己可见", owner.work.title)
        assertEquals(READER_ID, owner.work.authorId)
        assertEquals(graph.sessionTransportHandle.value.identity.value.revision, owner.accountRevision)
        assertTrue(owner.work.canEdit)
        assertEquals(listOf(null, "Bearer $SYNTHETIC_SESSION_VALUE"), backend.calls(workPath).map { it.authorization })
        assertTrue(backend.calls(workPath).all { it.assertion == null })

        sources.store(owner.work)
        assertNull(sources.known(WORK_ID))
        assertNull(sources.stored(WORK_ID))
        assertNull(KnownWorks().apply { record(owner.work) }.get(WORK_ID))
    }

    @Test
    fun aRecheckDuringTheOwnerReadIsAnUnsettledFailureNotAMissingWork() = runBlocking {
        signIn(READER_ID, SYNTHETIC_SESSION_VALUE)
        val transport = graph.sessionTransportHandle.value
        transport.checkIdentity().await()
        backend.answer(workPath, 200, privateWork())
        val work = backend.holdNextResponse(workPath)
        val me = backend.holdNextResponse(ME)
        val read = async(Dispatchers.IO) { runCatching { sources.readOwner(WORK_ID) } }
        withTimeout(10_000) { while (backend.calls(workPath).isEmpty()) delay(5) }
        val check = transport.checkIdentity()
        withTimeout(10_000) { while (transport.identity.value.status != IdentityStatus.CHECKING) delay(5) }
        work.countDown()
        val result = read.await()
        me.countDown()
        check.await()

        val error = result.exceptionOrNull() as? ReadingRequestException
        assertEquals(ReadingFailure.UNAVAILABLE, error?.failure)
        assertNull(error?.status)
    }

    @Test
    fun aGuestGetsTheOriginalNotFoundAndNeverMakesAnOwnerRequest() = runBlocking {
        backend.answer(workPath, 404)
        assertNotFound { sources.read(WORK_ID) }
        assertNull(sources.readOwner(WORK_ID))
        assertNull(backend.calls(workPath).single().authorization)
        assertTrue(backend.calls(ME).isEmpty())
    }

    @Test
    fun anotherSignedInAccountAlsoGetsNotFound() = runBlocking {
        val other = "user-" + "b".repeat(32)
        signIn(other, SYNTHETIC_OTHER_VALUE)
        backend.answer(workPath, 404)

        assertNotFound { sources.read(WORK_ID) }
        assertNotFound { sources.readOwner(WORK_ID) }
        assertEquals(listOf(null, "Bearer $SYNTHETIC_OTHER_VALUE"), backend.calls(workPath).map { it.authorization })
        assertNull(sources.known(WORK_ID))
        assertNull(sources.stored(WORK_ID))
    }

    private suspend fun signIn(accountId: String, session: String) {
        val profile = AccountProfile(accountId, "reader", "合成读者")
        graph.sessionTransportHandle.value.completeSignIn(
            SessionGrant(SessionCredential(session, "2026-12-10T00:00:00.000Z"), profile),
            SignInKind.ORDINARY,
            emptySet(),
        )
        backend.answer(ME, 200, """{"id":"$accountId","handle":"reader","displayName":"合成读者"}""")
    }

    private suspend fun assertNotFound(block: suspend () -> Any?) {
        val error = runCatching { block() }.exceptionOrNull() as? ReadingRequestException
        assertEquals(404, error?.status)
    }

    private fun privateWork(): String = """{"id":"$WORK_ID","authorId":"$READER_ID","authorName":"合成读者",
        "title":"仅自己可见","text":"私密作品正文","media":[],"firstPublishedAt":null,"version":1,"canEdit":true,"available":true}"""
}
