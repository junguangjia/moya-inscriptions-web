package com.artvenn.app.discussion

import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.app.data.KnownWorks
import com.artvenn.app.data.PublicApiAccess
import com.artvenn.app.data.SessionTransport
import com.artvenn.model.ProposeThreadCommand
import com.artvenn.model.SessionCredential
import com.artvenn.model.ThreadPage
import com.artvenn.model.ThreadReadResult
import com.artvenn.model.ThreadSummary
import com.artvenn.model.WorkPage
import com.artvenn.model.UserWork
import com.artvenn.network.PublicApiClient
import com.artvenn.reading.account.IdentityState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

internal val LocalThreadSources = staticCompositionLocalOf<Lazy<ThreadSources>?> { null }

internal interface ThreadSources {
    val identity: StateFlow<IdentityState>
    val visibility: StateFlow<Long>
    val firstPage: ThreadFirstPage

    suspend fun prepareThreads(reader: DiscussionReader) = firstPage.prepare(reader)
    fun clearThreadMemory() = firstPage.clear()

    suspend fun list(reader: DiscussionReader, page: Long, anchor: String?): ThreadPage

    suspend fun thread(reader: DiscussionReader, threadId: String): ThreadSummary

    fun rememberPost(work: UserWork) = Unit

    suspend fun posts(reader: DiscussionReader, threadId: String, page: Long): WorkPage

    suspend fun markRead(reader: DiscussionReader, threadId: String): ThreadReadResult

    suspend fun propose(reader: DiscussionReader, request: ProposeThreadCommand): ThreadSummary
}

internal class PublicThreadSources(
    private val api: PublicApiAccess,
    private val transport: () -> SessionTransport,
    private val io: CoroutineDispatcher,
    scope: CoroutineScope,
    override val visibility: StateFlow<Long>,
    private val known: KnownWorks? = null,
) : ThreadSources {
    override val identity: StateFlow<IdentityState> get() = transport().identity

    override val firstPage by lazy {
        ThreadFirstPage(scope, identity, visibility, { reader -> requestList(reader, 1L, null) })
    }

    override suspend fun list(reader: DiscussionReader, page: Long, anchor: String?): ThreadPage =
        if (page == 1L && anchor == null) firstPage.load(reader) else requestList(reader, page, anchor)

    private suspend fun requestList(reader: DiscussionReader, page: Long, anchor: String?): ThreadPage =
        publicRead(reader) { client, credential ->
            client.listThreads(page, THREADS_PAGE_SIZE, anchor, credential).also { result ->
                check(result.page == page && (anchor == null || result.anchor == anchor))
            }
        }

    override suspend fun thread(reader: DiscussionReader, threadId: String): ThreadSummary =
        publicRead(reader) { client, credential -> client.readThread(threadId, credential) }

    override fun rememberPost(work: UserWork) {
        known?.record(work)
    }

    override suspend fun posts(reader: DiscussionReader, threadId: String, page: Long): WorkPage =
        publicRead(reader) { client, credential ->
            client.listThreadPosts(threadId, page, POSTS_PAGE_SIZE, credential).also { result ->
                check(result.page == page && result.total >= 0 && result.pageSize in 1..50)
            }
        }

    override suspend fun markRead(reader: DiscussionReader, threadId: String): ThreadReadResult =
        transport().write { client, credential, account ->
            checkReader(reader)
            check(account == reader.confirmedAccountId)
            client.markThreadRead(threadId, credential, account)
        }.also {
            checkReader(reader)
            clearThreadMemory()
        }

    override suspend fun propose(reader: DiscussionReader, request: ProposeThreadCommand): ThreadSummary =
        transport().write { client, credential, account ->
            checkReader(reader)
            check(account == reader.confirmedAccountId)
            client.proposeThread(request, credential, account)
        }.also {
            checkReader(reader)
            clearThreadMemory()
        }

    private suspend fun <T> publicRead(
        reader: DiscussionReader,
        request: suspend (PublicApiClient, SessionCredential?) -> T,
    ): T = withContext(io) {
        val session = transport()
        session.load()
        checkReader(reader)
        val expectedAccount = reader.confirmedAccountId
        val result = if (expectedAccount == null) {
            api.read { client ->
                checkReader(reader)
                request(client, null)
            }
        } else {
            // These GETs permit anonymous access; only a confirmed active account
            // may add its credential. Keep the captured reader even during a switch.
            session.authorized { client, credential, account ->
                checkReader(reader)
                check(account == expectedAccount)
                request(client, credential)
            }
        }
        checkReader(reader)
        result
    }

    private fun checkReader(reader: DiscussionReader) {
        check(identity.value.discussionReader() == reader)
    }
}

private const val THREADS_PAGE_SIZE = 22
private const val POSTS_PAGE_SIZE = 20
