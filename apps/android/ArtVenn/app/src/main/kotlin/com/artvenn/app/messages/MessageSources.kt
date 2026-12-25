package com.artvenn.app.messages

import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.app.data.SessionTransport
import com.artvenn.model.AuthorPeoplePage
import com.artvenn.model.AuthAccountDeletionRequest
import com.artvenn.model.AuthChallengeRequest
import com.artvenn.model.AuthVerifyRequest
import com.artvenn.model.CommunityReportAppealRequest
import com.artvenn.model.CommunityReportEvidence
import com.artvenn.model.CommunityReportEvidenceUploadRequest
import com.artvenn.network.PrivateReportEvidenceContent
import com.artvenn.model.CommunityReportMaterialRequest
import com.artvenn.model.ContentTarget
import com.artvenn.model.CreateCommunityReportRequest
import com.artvenn.model.DirectConversation
import com.artvenn.model.DirectConversationPage
import com.artvenn.model.DirectMessage
import com.artvenn.model.DirectMessagePage
import com.artvenn.model.DirectMessageReadCommand
import com.artvenn.model.NotificationCursor
import com.artvenn.model.NotificationFilter
import com.artvenn.model.NotificationObservation
import com.artvenn.model.NotificationPage
import com.artvenn.model.NotificationUnread
import com.artvenn.model.SendDirectMessageCommand
import com.artvenn.model.SubmitFeedbackRequest
import com.artvenn.model.SessionCredential
import com.artvenn.app.data.ListPreview
import com.artvenn.app.data.ListSlot
import com.artvenn.app.data.RecentLists
import com.artvenn.app.data.rememberFirstPage
import com.artvenn.network.PublicApiClient
import com.artvenn.network.PublicApiFailure
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import com.artvenn.reading.account.IdentityState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch

internal val LocalMessageSources = staticCompositionLocalOf<Lazy<MessageSources>?> { null }

internal data class MessageActor(val accountId: String, val revision: Long)

internal fun IdentityState.messageActor(): MessageActor? =
    confirmedAccountId?.let { MessageActor(it, revision) }

internal enum class ConversationAction { HIDE, RESTORE, MUTE, UNMUTE }

internal interface MessageSources {
    val recent: RecentLists? get() = null
    val archive: LocalInbox? get() = null
    val previews: ConversationPreviews? get() = null
    val identity: StateFlow<IdentityState>

    suspend fun notifications(actor: MessageActor, filter: NotificationFilter, cursor: NotificationCursor?): NotificationPage
    suspend fun confirmContent(actor: MessageActor, target: ContentTarget): Boolean
    suspend fun notificationUnread(actor: MessageActor): NotificationUnread =
        notifications(actor, NotificationFilter.ALL, null).unread
    suspend fun followers(actor: MessageActor, page: Long): AuthorPeoplePage
    suspend fun markNotifications(actor: MessageActor, observation: NotificationObservation)
    fun notificationSignals(actor: MessageActor): Flow<Unit>

    suspend fun conversations(actor: MessageActor, cursor: String?): DirectConversationPage
    suspend fun directUnread(actor: MessageActor): Long =
        conversations(actor, null).items.count { !it.muted && it.unreadCount > 0 }.toLong()
    suspend fun lookup(actor: MessageActor, recipient: String): DirectConversation?
    suspend fun history(actor: MessageActor, conversation: String, before: Long?): DirectMessagePage
    suspend fun send(actor: MessageActor, request: SendDirectMessageCommand): DirectMessage
    suspend fun markConversation(actor: MessageActor, conversation: String, command: DirectMessageReadCommand): DirectConversation
    suspend fun conversationAction(
        actor: MessageActor,
        conversation: String,
        requestId: String,
        action: ConversationAction,
    ): DirectConversation
}

/** A message request always carries a confirmation from the exact account that opened the screen. */
internal class PublicMessageSources(
    private val scope: CoroutineScope,
    revalidations: StateFlow<Long>,
    foreground: () -> Boolean,
    avatars: InboxAvatarWarmup,
    override val archive: LocalInbox? = null,
    override val recent: RecentLists? = null,
    private val transport: () -> SessionTransport,
) : MessageSources, SupportSources {
    override val previews by lazy { ConversationPreviews(scope, identity, revalidations, foreground, avatars) }
    override val identity: StateFlow<IdentityState> get() = transport().identity

    override suspend fun notifications(actor: MessageActor, filter: NotificationFilter, cursor: NotificationCursor?): NotificationPage =
        recent.rememberFirstPage(ListSlot.activity(filter), actor.accountId, if (cursor == null) 1L else 2L,
            { ListPreview.activity(it.items) }) {
            authorized(actor) { api, credential -> api.readNotifications(credential, actor.accountId, filter = filter, cursor = cursor) }
        }

    override suspend fun confirmContent(actor: MessageActor, target: ContentTarget): Boolean =
        authorized(actor) { api, credential -> api.contentCard(target.type, target.id, credential).target == target }

    override suspend fun notificationUnread(actor: MessageActor): NotificationUnread =
        authorized(actor) { api, credential -> api.readNotifications(credential, actor.accountId, limit = 1).unread }

    override suspend fun followers(actor: MessageActor, page: Long): AuthorPeoplePage =
        recent.rememberFirstPage(ListSlot.FOLLOWERS, actor.accountId, page, { ListPreview.people(it.items) }) {
            authorized(actor) { api, credential -> api.followers(actor.accountId, page, credential) }
        }

    override suspend fun markNotifications(actor: MessageActor, observation: NotificationObservation) =
        write(actor) { api, credential -> api.markObservedNotificationsRead(observation, credential, actor.accountId) }

    override fun notificationSignals(actor: MessageActor): Flow<Unit> = flow {
        // Construct the flow while the actual transport account and the screen actor agree.
        val source = authorized(actor) { api, credential -> api.streamNotificationRefresh(credential, actor.accountId) }
        checkActor(actor)
        emitAll(source)
    }

    override suspend fun conversations(actor: MessageActor, cursor: String?): DirectConversationPage {
        val owner = identity.value
        val revision = archive?.changes?.value
        val started = archive?.startRead()
        val result = inboxRead(actor) { api, credential -> api.listDirectConversations(credential, actor.accountId, cursor) }
        if (cursor == null) archive?.let { db ->
            val check = db.confirmedAt(actor.accountId) ?: return@let
            val stamp = db.receivedAt()
            scope.launch {
                db.save(actor.accountId, check, inbox = result, started = checkNotNull(started), received = stamp) {
                    identity.value == owner && db.changes.value == revision
                }
            }
        }
        return result
    }

    override suspend fun directUnread(actor: MessageActor): Long =
        inboxRead(actor) { api, credential -> api.readDirectMessageUnread(credential, actor.accountId).unreadConversations }

    override suspend fun lookup(actor: MessageActor, recipient: String): DirectConversation? =
        inboxRead(actor) { api, credential -> api.findDirectConversationWith(recipient, credential, actor.accountId).conversation }

    override suspend fun history(actor: MessageActor, conversation: String, before: Long?): DirectMessagePage {
        val owner = identity.value
        val revision = archive?.changes?.value
        val started = archive?.startRead()
        val result = inboxRead(actor) { api, credential ->
            api.readDirectConversation(conversation, credential, actor.accountId, before = before)
        }
        if (result.conversation.id == conversation) archive?.let { db ->
            val check = db.confirmedAt(actor.accountId) ?: return@let
            val stamp = db.receivedAt()
            // These are explicit reads only. Serialize persistence before the caller
            // can request the next page. A navigation cancellation must not undo a
            // known withdrawal. The archive checks the reader again at commit.
            withContext(NonCancellable) {
                db.save(actor.accountId, check, history = result, started = checkNotNull(started),
                    before = before, received = stamp) {
                    identity.value == owner && db.changes.value == revision
                }
            }
        }
        return result
    }

    override suspend fun send(actor: MessageActor, request: SendDirectMessageCommand): DirectMessage =
        inboxWrite(actor) { api, credential -> api.sendDirectMessage(request, credential, actor.accountId) }

    override suspend fun markConversation(actor: MessageActor, conversation: String, command: DirectMessageReadCommand): DirectConversation =
        inboxWrite(actor) { api, credential -> api.readDirectMessagesUpTo(conversation, command, credential, actor.accountId) }

    override suspend fun conversationAction(
        actor: MessageActor,
        conversation: String,
        requestId: String,
        action: ConversationAction,
    ): DirectConversation = inboxWrite(actor) { api, credential ->
        when (action) {
            ConversationAction.HIDE -> api.hideDirectConversation(conversation, requestId, credential, actor.accountId)
            ConversationAction.RESTORE -> api.unhideDirectConversation(conversation, requestId, credential, actor.accountId)
            ConversationAction.MUTE -> api.muteDirectConversation(conversation, requestId, credential, actor.accountId)
            ConversationAction.UNMUTE -> api.unmuteDirectConversation(conversation, requestId, credential, actor.accountId)
        }
    }

    override suspend fun reports(actor: MessageActor, page: Long) =
        authorized(actor) { api, credential -> api.listOwnReports(credential, actor.accountId, page) }

    override suspend fun decisions(actor: MessageActor, page: Long) =
        authorized(actor) { api, credential -> api.listOwnReportingDecisions(credential, actor.accountId, page) }

    override suspend fun notices(actor: MessageActor) =
        authorized(actor) { api, credential -> api.readReportingInbox(credential, actor.accountId).items }

    override suspend fun report(actor: MessageActor, id: String) =
        authorized(actor) { api, credential -> api.readOwnReport(id, credential, actor.accountId) }

    override suspend fun markNotice(actor: MessageActor, id: String) {
        write(actor) { api, credential -> api.markReportingMessageRead(id, credential, actor.accountId) }
    }

    override suspend fun feedback(actor: MessageActor, command: SubmitFeedbackRequest) {
        write(actor) { api, credential -> api.submitFeedback(command, credential, actor.accountId) }
    }

    override suspend fun uploadEvidence(actor: MessageActor, caseId: String, request: CommunityReportEvidenceUploadRequest) =
        write(actor) { api, credential -> api.uploadPrivateReportEvidence(caseId, request, credential, actor.accountId) }

    override suspend fun readEvidence(actor: MessageActor, caseId: String, evidence: CommunityReportEvidence): PrivateReportEvidenceContent =
        transport().authorized { api, credential, account ->
            checkActor(actor, account)
            val bytes = api.readPrivateReportEvidence(caseId, evidence, credential, account)
            try {
                checkActor(actor)
                bytes
            } catch (cancelled: CancellationException) {
                bytes.close()
                throw cancelled
            }
        }

    override suspend fun createReport(actor: MessageActor, command: CreateCommunityReportRequest) =
        write(actor) { api, credential -> api.createReport(command, credential, actor.accountId) }

    override suspend fun supplement(actor: MessageActor, id: String, command: CommunityReportMaterialRequest) =
        write(actor) { api, credential -> api.supplementOwnReport(id, command, credential, actor.accountId) }

    override suspend fun statement(actor: MessageActor, id: String, command: CommunityReportMaterialRequest) =
        write(actor) { api, credential -> api.submitRightsStatement(id, command, credential, actor.accountId) }

    override suspend fun appeal(actor: MessageActor, id: String, command: CommunityReportAppealRequest) =
        write(actor) { api, credential -> api.appealReportingDecision(id, command, credential, actor.accountId) }

    override suspend fun deletionSecurity(actor: MessageActor) =
        authorized(actor) { api, credential ->
            api.authAccountSecurity(credential).also { checkActor(actor, it.userId) }
        }

    override suspend fun deletionChallenge(actor: MessageActor, request: AuthChallengeRequest) =
        authorized(actor) { api, credential -> api.createSignInChallenge(request, credential) }

    override suspend fun deletionVerify(actor: MessageActor, request: AuthVerifyRequest) =
        authorized(actor) { api, _ -> api.verifySignInChallenge(request) }

    override suspend fun prepareDeletion(actor: MessageActor, request: AuthAccountDeletionRequest): DeletionAttempt {
        val attempt = transport().prepareAccountDeletion(actor.accountId, actor.revision, request)
        return object : DeletionAttempt {
            override suspend fun submit() = attempt.submit()
            override fun release() = attempt.release()
        }
    }

    private suspend fun <T> inboxRead(actor: MessageActor, block: suspend (PublicApiClient, SessionCredential) -> T): T =
        authorized(actor) { api, credential -> privateRead(actor) { block(api, credential) } }

    private suspend fun <T> inboxWrite(actor: MessageActor, block: suspend (PublicApiClient, SessionCredential) -> T): T =
        write(actor) { api, credential -> privateRead(actor) { block(api, credential) } }

    private suspend fun <T> privateRead(actor: MessageActor, block: suspend () -> T): T = try {
        block()
    } catch (failure: PublicApiFailure) {
        if (failure.status in setOf(401, 403, 404, 410) && identity.value.messageActor() == actor) {
            previews.clear()
            withContext(NonCancellable) { archive?.deny() }
        }
        throw failure
    }

    private suspend fun <T> authorized(actor: MessageActor, block: suspend (PublicApiClient, SessionCredential) -> T): T =
        transport().authorized { api, credential, account ->
            checkActor(actor, account)
            block(api, credential).also { checkActor(actor) }
        }

    private suspend fun <T> write(actor: MessageActor, block: suspend (PublicApiClient, SessionCredential) -> T): T =
        transport().write { api, credential, account ->
            checkActor(actor, account)
            block(api, credential).also { checkActor(actor) }
        }

    private fun checkActor(actor: MessageActor, account: String = actor.accountId) {
        if (account != actor.accountId || identity.value.messageActor() != actor) {
            throw CancellationException("Message account changed")
        }
    }
}
