package com.artvenn.app.discussion

import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.app.data.PublicApiAccess
import com.artvenn.app.data.SessionTransport
import com.artvenn.model.CommentLikeUpdate
import com.artvenn.model.DiscussionCreateRequest
import com.artvenn.model.DiscussionLocation
import com.artvenn.model.DiscussionImageIdentity
import com.artvenn.model.DiscussionPage
import com.artvenn.model.DiscussionReplyPage
import com.artvenn.model.DiscussionReplyRequest
import com.artvenn.model.DiscussionSubmitResult
import com.artvenn.model.DiscussionTarget
import com.artvenn.model.OwnCommentPage
import com.artvenn.model.PublicUserProfile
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
    val drafts: DiscussionDraftStore? get() = null

    suspend fun lookupMentions(reader: DiscussionReader, query: String): List<PublicUserProfile> =
        throw UnsupportedOperationException()

    suspend fun readPhoto(reader: DiscussionReader, image: DiscussionImageIdentity): ByteArray =
        throw UnsupportedOperationException()

    suspend fun ownComments(reader: DiscussionReader, page: Long): OwnCommentPage =
        throw UnsupportedOperationException()

    suspend fun read(target: DiscussionTarget, reader: DiscussionReader, page: Long, pinnedRootIds: List<String>?): DiscussionPage

    suspend fun submit(
        target: DiscussionTarget,
        reader: DiscussionReader,
        request: DiscussionCreateRequest,
    ): DiscussionSubmitResult

    suspend fun locate(target: DiscussionTarget, commentId: String, reader: DiscussionReader, pinned: List<String>): DiscussionLocation

    suspend fun setLike(reader: DiscussionReader, commentId: String, command: CommentLikeUpdate)

    suspend fun deleteBranch(reader: DiscussionReader, commentId: String, key: String)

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
    override val drafts: DiscussionDraftStore? = null,
) : DiscussionSources {
    override val identity: StateFlow<IdentityState> get() = transport().identity

    override suspend fun lookupMentions(reader: DiscussionReader, query: String): List<PublicUserProfile> =
        transport().authorized { client, credential, account ->
            checkReader(reader)
            check(account == reader.confirmedAccountId)
            client.lookupMentionPeople(query, credential, account).items
        }.also { checkReader(reader) }

    override suspend fun read(
        target: DiscussionTarget,
        reader: DiscussionReader,
        page: Long,
        pinnedRootIds: List<String>?,
    ): DiscussionPage = readAs(reader) { client, credential ->
        client.readDiscussion(target, page, DISCUSSION_PAGE_SIZE, pinnedRootIds, canonicalImages = true, credential = credential).also {
            check(it.page == page && (it.hot + it.items).all { comment -> comment.target == target })
        }
    }

    override suspend fun ownComments(reader: DiscussionReader, page: Long): OwnCommentPage =
        transport().authorized { client, credential, account ->
            checkReader(reader)
            check(account == reader.confirmedAccountId)
            client.readOwnComments(credential, account, page, OWN_COMMENTS_PAGE_SIZE)
        }.also { checkReader(reader) }

    override suspend fun locate(target: DiscussionTarget, commentId: String, reader: DiscussionReader, pinned: List<String>): DiscussionLocation =
        transport().authorized { client, credential, account ->
            checkReader(reader)
            check(account == reader.confirmedAccountId)
            client.locateOwnDiscussion(target, commentId, credential, account, pageSize = DISCUSSION_PAGE_SIZE, pinnedRootIds = pinned)
        }.also { checkReader(reader) }

    override suspend fun readReplies(
        target: DiscussionTarget,
        rootId: String,
        reader: DiscussionReader,
        page: Long,
    ): DiscussionReplyPage = readAs(reader) { client, credential ->
        client.readDiscussionReplies(target, rootId, page, DISCUSSION_PAGE_SIZE, canonicalImages = true, credential = credential).also {
            check(it.page == page)
        }
    }

    override suspend fun setLike(reader: DiscussionReader, commentId: String, command: CommentLikeUpdate) =
        transport().write { client, credential, account ->
            checkReader(reader)
            check(account == reader.confirmedAccountId)
            client.setCommentLike(commentId, command, credential, account)
        }

    override suspend fun deleteBranch(reader: DiscussionReader, commentId: String, key: String) =
        transport().write { client, credential, account ->
            checkReader(reader)
            check(account == reader.confirmedAccountId)
            client.deleteOwnCommentBranch(commentId, key, credential, account)
        }

    override suspend fun readPhoto(reader: DiscussionReader, image: DiscussionImageIdentity): ByteArray =
        readAs(reader) { client, credential -> client.readBoundedDiscussionImage(image, credential) }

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
