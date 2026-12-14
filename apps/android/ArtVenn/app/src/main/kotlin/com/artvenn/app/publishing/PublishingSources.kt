package com.artvenn.app.publishing

import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.app.data.SessionTransport
import com.artvenn.model.CompletePublishingDirectUpload
import com.artvenn.model.CreatePublishingSession
import com.artvenn.model.PublishingDirectCapabilities
import com.artvenn.model.PublishingDirectStatus
import com.artvenn.model.PublishingSignedPart
import com.artvenn.model.RegisterOriginalImage
import com.artvenn.model.RegisterOriginalAppleLivePhoto
import com.artvenn.model.RegisterOriginalMotionPhoto
import com.artvenn.model.SignPublishingDirectPart
import com.artvenn.model.StartPublishingDirectUpload
import com.artvenn.model.DeletePublishingDraft
import com.artvenn.model.DiscardPublishingSession
import com.artvenn.model.NewPublishingDraft
import com.artvenn.model.PublishingDraft
import com.artvenn.model.PublishingDraftPage
import com.artvenn.model.PublishingDraftSaveResult
import com.artvenn.model.PublishingLimits
import com.artvenn.model.PublishingComponentRole
import com.artvenn.model.PublishingMediaItem
import com.artvenn.model.PublishingMediaProgress
import com.artvenn.model.PublishingUploadReceipt
import com.artvenn.model.RegisterStandardImage
import com.artvenn.model.RegisterStandardLivePhoto
import com.artvenn.model.ResetPublishingComponent
import java.io.File
import java.io.InputStream
import com.artvenn.model.PublishingReadiness
import com.artvenn.model.PublishingReadinessCommand
import com.artvenn.model.PublishingSession
import com.artvenn.model.PublishingSubmissionCommand
import com.artvenn.model.PublishingSubmissionResult
import com.artvenn.model.SavePublishingDraft
import com.artvenn.model.SessionCredential
import com.artvenn.model.WorkSubmissionReceipt
import com.artvenn.network.PublicApiClient
import com.artvenn.network.PublicApiFailure
import com.artvenn.network.PublishingDirectPartUploader
import com.artvenn.reading.account.IdentityState
import kotlinx.coroutines.flow.StateFlow

internal val LocalPublishingSources = staticCompositionLocalOf<Lazy<PublishingSources>?> { null }

internal data class PublishingActor(val id: String, val revision: Long)

internal fun IdentityState.publishingActor(): PublishingActor? =
    confirmedAccountId?.let { PublishingActor(it, revision) }

internal interface PublishingSources {
    val identity: StateFlow<IdentityState>
    val recovery: PublishingRecovery
    val photos: PublishingPhotoStore?
    val temporaryPhotos: PublishingPhotoStore? get() = null
    val management: PublishingManagement? get() = null

    suspend fun limits(actor: PublishingActor): PublishingLimits
    suspend fun drafts(actor: PublishingActor, page: Long): PublishingDraftPage
    suspend fun draft(actor: PublishingActor, id: String): PublishingDraft
    suspend fun createDraft(actor: PublishingActor, command: NewPublishingDraft): PublishingDraft
    suspend fun saveDraft(actor: PublishingActor, id: String, command: SavePublishingDraft): PublishingDraftSaveResult
    suspend fun deleteDraft(actor: PublishingActor, id: String, command: DeletePublishingDraft)
    suspend fun createSession(actor: PublishingActor, command: CreatePublishingSession): PublishingSession
    suspend fun renewSession(actor: PublishingActor, id: String): PublishingSession
    suspend fun discardSession(actor: PublishingActor, id: String, requestId: String) = Unit
    suspend fun readiness(actor: PublishingActor, command: PublishingSubmissionCommand): PublishingReadiness
    suspend fun submit(actor: PublishingActor, command: PublishingSubmissionCommand): PublishingSubmissionResult
    suspend fun receipt(actor: PublishingActor, id: String): WorkSubmissionReceipt?
    suspend fun registerImage(actor: PublishingActor, request: RegisterStandardImage): PublishingMediaItem
    suspend fun registerStandardLivePhoto(actor: PublishingActor, request: RegisterStandardLivePhoto): PublishingMediaItem =
        error("Standard Live Photo registration is unavailable")
    suspend fun originalDirectCapabilities(actor: PublishingActor): PublishingDirectCapabilities = PublishingDirectCapabilities(false)
    suspend fun registerOriginal(actor: PublishingActor, request: RegisterOriginalImage): PublishingMediaItem =
        error("Original registration is unavailable")
    suspend fun registerOriginalMotionPhoto(actor: PublishingActor, request: RegisterOriginalMotionPhoto): PublishingMediaItem =
        error("Motion Photo registration is unavailable")
    suspend fun registerOriginalAppleLivePhoto(actor: PublishingActor, request: RegisterOriginalAppleLivePhoto): PublishingMediaItem =
        error("Live Photo registration is unavailable")
    suspend fun startOriginal(
        actor: PublishingActor, componentId: String, request: StartPublishingDirectUpload,
    ): PublishingDirectStatus = error("Original transfer is unavailable")
    suspend fun signOriginalPart(
        actor: PublishingActor, componentId: String, request: SignPublishingDirectPart,
    ): PublishingSignedPart = error("Original transfer is unavailable")
    suspend fun putOriginalPart(
        actor: PublishingActor, part: PublishingSignedPart, file: File, sourceLength: Long,
        offset: Long, length: Long, partBytes: Long, bytesSent: (Long) -> Unit,
    ): Unit = error("Original transfer is unavailable")
    suspend fun completeOriginal(
        actor: PublishingActor, componentId: String, request: CompletePublishingDirectUpload,
    ): PublishingDirectStatus = error("Original transfer is unavailable")
    suspend fun item(actor: PublishingActor, id: String): PublishingMediaItem
    suspend fun itemProgress(actor: PublishingActor, id: String): PublishingMediaProgress
    suspend fun resetStill(actor: PublishingActor, id: String, request: ResetPublishingComponent): PublishingMediaItem
    suspend fun resetMotionPhoto(actor: PublishingActor, id: String, request: ResetPublishingComponent): PublishingMediaItem =
        error("Motion Photo reset is unavailable")
    suspend fun resetMotionComponent(actor: PublishingActor, id: String, request: ResetPublishingComponent): PublishingMediaItem =
        error("Live Photo motion reset is unavailable")
    suspend fun cancelItem(actor: PublishingActor, id: String, requestId: String)
    suspend fun retryItemProcessing(actor: PublishingActor, id: String, requestId: String): PublishingMediaProgress
    suspend fun uploadStill(
        actor: PublishingActor, componentId: String, attemptId: String, length: Long,
        open: () -> InputStream, bytesSent: (Long) -> Unit,
    ): PublishingUploadReceipt
}

internal class PublicPublishingSources(
    private val sessions: SessionTransport,
    override val recovery: FilePublishingRecovery,
    override val photos: PlatformPublishingPhotoStore,
    override val temporaryPhotos: PlatformPublishingPhotoStore,
    private val originalParts: PublishingDirectPartUploader,
    private val onContentChanged: suspend (PublishingActor, String) -> Unit,
    onWithdrawn: suspend (PublishingActor, String) -> Unit = onContentChanged,
) : PublishingSources {
    override val identity: StateFlow<IdentityState> get() = sessions.identity
    override val management: PublishingManagement = PublishingManagement(sessions, onWithdrawn, onContentChanged)

    override suspend fun limits(actor: PublishingActor): PublishingLimits =
        authorized(actor) { api, credential -> api.publishingLimits(credential) }

    override suspend fun drafts(actor: PublishingActor, page: Long): PublishingDraftPage =
        authorized(actor) { api, credential -> api.publishingDrafts(credential, page) }

    override suspend fun draft(actor: PublishingActor, id: String): PublishingDraft =
        authorized(actor) { api, credential -> api.publishingDraft(id, credential) }

    override suspend fun createDraft(actor: PublishingActor, command: NewPublishingDraft): PublishingDraft =
        write(actor) { api, credential, account -> api.createPublishingDraft(command, credential, account) }

    override suspend fun saveDraft(
        actor: PublishingActor, id: String, command: SavePublishingDraft,
    ): PublishingDraftSaveResult =
        write(actor) { api, credential, account -> api.savePublishingDraftNow(id, command, credential, account) }

    override suspend fun deleteDraft(actor: PublishingActor, id: String, command: DeletePublishingDraft) {
        write(actor) { api, credential, account -> api.deletePublishingDraft(id, command, credential, account) }
    }

    override suspend fun createSession(actor: PublishingActor, command: CreatePublishingSession): PublishingSession =
        write(actor) { api, credential, account -> api.createPublishingSession(command, credential, account) }

    override suspend fun renewSession(actor: PublishingActor, id: String): PublishingSession =
        write(actor) { api, credential, account -> api.renewPublishingSession(id, credential, account) }

    override suspend fun discardSession(actor: PublishingActor, id: String, requestId: String) {
        write(actor) { api, credential, account ->
            api.discardPublishingSession(id, DiscardPublishingSession(requestId), credential, account)
        }
    }

    override suspend fun readiness(actor: PublishingActor, command: PublishingSubmissionCommand): PublishingReadiness =
        write(actor) { api, credential, account ->
            val input = PublishingReadinessCommand(command.content)
            val draft = command.holder.draftId
            if (draft != null) api.publishingDraftReadiness(draft, input, credential, account)
            else api.publishingSessionReadiness(requireNotNull(command.holder.sessionId), input, credential, account)
        }

    override suspend fun submit(actor: PublishingActor, command: PublishingSubmissionCommand): PublishingSubmissionResult =
        write(actor) { api, credential, account -> api.submitWork(command, credential, account) }
            .also { if (it is WorkSubmissionReceipt) onContentChanged(actor, it.workId) }

    override suspend fun receipt(actor: PublishingActor, id: String): WorkSubmissionReceipt? =
        authorized(actor) { api, credential ->
            try {
                api.workSubmissionReceipt(id, credential)
            } catch (failure: PublicApiFailure) {
                if (failure.status != 404) throw failure
                null
            }
        }.also { if (it != null) onContentChanged(actor, it.workId) }

    suspend fun eraseDeleted(accountId: String) {
        try {
            recovery.eraseAccount(accountId)
        } finally {
            try {
                photos.eraseAccount(accountId)
            } finally {
                temporaryPhotos.eraseAccount(accountId)
            }
        }
    }

    override suspend fun registerImage(actor: PublishingActor, request: RegisterStandardImage): PublishingMediaItem =
        write(actor) { api, credential, account -> api.registerStandardImage(request, credential, account) }

    override suspend fun registerStandardLivePhoto(
        actor: PublishingActor, request: RegisterStandardLivePhoto,
    ): PublishingMediaItem = write(actor) { api, credential, account -> api.registerStandardLivePhoto(request, credential, account) }

    override suspend fun originalDirectCapabilities(actor: PublishingActor): PublishingDirectCapabilities =
        authorized(actor) { api, credential ->
            try {
                api.publishingDirectCapabilities(credential)
            } catch (failure: PublicApiFailure) {
                if (failure.status != 404) throw failure
                PublishingDirectCapabilities(false)
            }
        }

    override suspend fun registerOriginal(actor: PublishingActor, request: RegisterOriginalImage): PublishingMediaItem =
        write(actor) { api, credential, account -> api.registerOriginalImage(request, credential, account) }

    override suspend fun registerOriginalMotionPhoto(actor: PublishingActor, request: RegisterOriginalMotionPhoto): PublishingMediaItem =
        write(actor) { api, credential, account -> api.registerOriginalMotionPhoto(request, credential, account) }

    override suspend fun registerOriginalAppleLivePhoto(
        actor: PublishingActor, request: RegisterOriginalAppleLivePhoto,
    ): PublishingMediaItem = write(actor) { api, credential, account -> api.registerOriginalAppleLivePhoto(request, credential, account) }

    override suspend fun startOriginal(
        actor: PublishingActor, componentId: String, request: StartPublishingDirectUpload,
    ): PublishingDirectStatus = write(actor) { api, credential, account ->
        api.startPublishingDirectUpload(componentId, request, credential, account)
    }

    override suspend fun signOriginalPart(
        actor: PublishingActor, componentId: String, request: SignPublishingDirectPart,
    ): PublishingSignedPart = write(actor) { api, credential, account ->
        api.signPublishingDirectPart(componentId, request, credential, account)
    }

    override suspend fun putOriginalPart(
        actor: PublishingActor, part: PublishingSignedPart, file: File, sourceLength: Long,
        offset: Long, length: Long, partBytes: Long, bytesSent: (Long) -> Unit,
    ) {
        check(identity.value.publishingActor() == actor)
        originalParts.put(part, file, sourceLength, offset, length, partBytes, bytesSent)
        check(identity.value.publishingActor() == actor)
    }

    override suspend fun completeOriginal(
        actor: PublishingActor, componentId: String, request: CompletePublishingDirectUpload,
    ): PublishingDirectStatus = write(actor) { api, credential, account ->
        api.completePublishingDirectUpload(componentId, request, credential, account)
    }

    override suspend fun item(actor: PublishingActor, id: String): PublishingMediaItem =
        authorized(actor) { api, credential -> api.publishingMediaItem(id, credential) }

    override suspend fun itemProgress(actor: PublishingActor, id: String): PublishingMediaProgress =
        authorized(actor) { api, credential -> api.publishingMediaProgress(id, credential) }

    override suspend fun resetStill(
        actor: PublishingActor, id: String, request: ResetPublishingComponent,
    ): PublishingMediaItem =
        write(actor) { api, credential, account -> api.resetPublishingMedia(id, PublishingComponentRole.STILL, request, credential, account) }

    override suspend fun resetMotionPhoto(
        actor: PublishingActor, id: String, request: ResetPublishingComponent,
    ): PublishingMediaItem = write(actor) { api, credential, account ->
        api.resetPublishingMedia(id, PublishingComponentRole.PACKAGE, request, credential, account)
    }

    override suspend fun resetMotionComponent(
        actor: PublishingActor, id: String, request: ResetPublishingComponent,
    ): PublishingMediaItem = write(actor) { api, credential, account ->
        api.resetPublishingMedia(id, PublishingComponentRole.MOTION, request, credential, account)
    }

    override suspend fun cancelItem(actor: PublishingActor, id: String, requestId: String) {
        write(actor) { api, credential, account -> api.cancelPublishingMedia(id, requestId, credential, account) }
    }

    override suspend fun retryItemProcessing(actor: PublishingActor, id: String, requestId: String): PublishingMediaProgress =
        write(actor) { api, credential, account -> api.retryPublishingMediaProcessing(id, requestId, credential, account) }

    override suspend fun uploadStill(
        actor: PublishingActor, componentId: String, attemptId: String, length: Long,
        open: () -> InputStream, bytesSent: (Long) -> Unit,
    ): PublishingUploadReceipt =
        write(actor) { api, credential, account ->
            api.uploadPublishingMediaComponent(componentId, attemptId, length, credential, account, open, bytesSent)
        }

    private suspend fun <T> authorized(actor: PublishingActor, block: suspend (PublicApiClient, SessionCredential) -> T): T =
        sessions.authorized { api, credential, account ->
            check(account == actor.id && identity.value.publishingActor() == actor)
            block(api, credential)
        }

    private suspend fun <T> write(
        actor: PublishingActor, block: suspend (PublicApiClient, SessionCredential, String) -> T,
    ): T = sessions.write { api, credential, account ->
        check(account == actor.id && identity.value.publishingActor() == actor)
        block(api, credential, account)
    }
}
