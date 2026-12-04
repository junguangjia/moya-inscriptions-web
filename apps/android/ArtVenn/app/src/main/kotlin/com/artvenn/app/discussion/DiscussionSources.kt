package com.artvenn.app.discussion

import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.app.data.PublicApiAccess
import com.artvenn.app.data.SessionTransport
import com.artvenn.model.DiscussionCreateRequest
import com.artvenn.model.DiscussionPage
import com.artvenn.model.DiscussionReplyPage
import com.artvenn.model.DiscussionReplyRequest
import com.artvenn.model.DiscussionSubmitResult
import com.artvenn.model.DiscussionTarget
import com.artvenn.model.SessionCredential
import com.artvenn.network.PublicApiClient
import com.artvenn.reading.account.IdentityState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

internal val LocalDiscussionSources = staticCompositionLocalOf<Lazy<DiscussionSources>?> { null }

internal const val DISCUSSION_PAGE_SIZE = 10

/** The owner of an edit and the authority used for a read can differ while confirming the account. */
internal data class DiscussionReader(val accountId: String?, val revision: Long, val confirmedAccountId: String?) {
    fun sameOwner(other: DiscussionReader): Boolean = accountId == other.accountId && revision == other.revision
}

internal fun IdentityState.discussionReader(): DiscussionReader = DiscussionReader(accountId, revision, confirmedAccountId)

internal interface DiscussionSources {
    val identity: StateFlow<IdentityState>

    suspend fun read(target: DiscussionTarget, reader: DiscussionReader, page: Long, pinnedRootIds: List<String>?): DiscussionPage

    suspend fun submit(
        target: DiscussionTarget,
        reader: DiscussionReader,
        request: DiscussionCreateRequest,
    ): DiscussionSubmitResult

    suspend fun readReplies(target: DiscussionTarget, rootId: String, reader: DiscussionReader, page: Long): DiscussionReplyPage

    suspend fun submitReply(
        target: DiscussionTarget,
        rootId: String,
        reader: DiscussionReader,
        request: DiscussionReplyRequest,
    ): DiscussionSubmitResult
}

internal class PublicDiscussionSources(
    private val api: PublicApiAccess,
    private val transport: () -> SessionTransport,
    private val io: CoroutineDispatcher,
) : DiscussionSources {
    override val identity: StateFlow<IdentityState> get() = transport().identity

    override suspend fun read(
        target: DiscussionTarget,
        reader: DiscussionReader,
        page: Long,
        pinnedRootIds: List<String>?,
    ): DiscussionPage = readAs(reader) { client, credential ->
        client.readDiscussion(target, page, DISCUSSION_PAGE_SIZE, pinnedRootIds, credential = credential).also {
            check(it.page == page && (it.hot + it.items).all { comment -> comment.target == target })
        }
    }

    override suspend fun readReplies(
        target: DiscussionTarget,
        rootId: String,
        reader: DiscussionReader,
        page: Long,
    ): DiscussionReplyPage = readAs(reader) { client, credential ->
        client.readDiscussionReplies(target, rootId, page, DISCUSSION_PAGE_SIZE, credential = credential).also {
            check(it.page == page)
        }
    }

    private suspend fun <T> readAs(
        reader: DiscussionReader,
        read: suspend (PublicApiClient, SessionCredential?) -> T,
    ): T = withContext(io) {
        val session = transport()
        session.load()
        checkReader(reader)
        val expectedAccount = reader.confirmedAccountId
        val result = if (expectedAccount == null) {
            // A guest read never borrows any held account.
            api.read { client ->
                checkReader(reader)
                read(client, null)
            }
        } else {
            // These GETs use the explicit credential without a guest retry or an author assertion.
            session.authorized { client, credential, account ->
                checkReader(reader)
                check(account == expectedAccount)
                read(client, credential)
            }
        }
        checkReader(reader)
        result
    }

    override suspend fun submit(
        target: DiscussionTarget,
        reader: DiscussionReader,
        request: DiscussionCreateRequest,
    ): DiscussionSubmitResult = transport().write { client, credential, account ->
        checkReader(reader)
        check(account == reader.confirmedAccountId)
        client.submitDiscussion(target, request, credential, account).also(::checkMatchingRoot)
    }

    override suspend fun submitReply(
        target: DiscussionTarget,
        rootId: String,
        reader: DiscussionReader,
        request: DiscussionReplyRequest,
    ): DiscussionSubmitResult = transport().write { client, credential, account ->
        checkReader(reader)
        check(account == reader.confirmedAccountId)
        client.submitDiscussionReply(target, rootId, request, credential, account).also {
            check(it.rootId == rootId && it.id == it.item.id)
        }
    }

    private fun checkReader(expected: DiscussionReader) {
        check(identity.value.discussionReader() == expected)
    }

    private fun checkMatchingRoot(result: DiscussionSubmitResult) {
        check(result.id == result.rootId && result.item.id == result.rootId)
    }
}
