package com.artvenn.app.publishing

import com.artvenn.app.data.SessionTransport
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.EditablePublishedWork
import com.artvenn.model.OpenWorkEditDraft
import com.artvenn.model.PublishingDeviceClass
import com.artvenn.model.PublishingDraft
import com.artvenn.model.PublishingSnapshotPage
import com.artvenn.model.PublishingVisibility
import com.artvenn.model.ResolvePublishingConflict
import com.artvenn.model.RestorePublishingSnapshot
import com.artvenn.model.SessionCredential
import com.artvenn.model.SetWorkTimelineEntry
import com.artvenn.model.SetWorkVisibility
import com.artvenn.model.WorkTimelineEntryUpdate
import com.artvenn.model.WorkVisibilityUpdate
import com.artvenn.network.PublicApiClient

internal class PublishingManagement(
    private val sessions: SessionTransport,
    private val onWithdrawn: suspend (PublishingActor, String) -> Unit,
    private val onContentChanged: suspend (PublishingActor, String) -> Unit,
) {
    suspend fun history(actor: PublishingActor, draftId: String, page: Int): PublishingSnapshotPage =
        sessions.authorized { api, credential, actual ->
            checkActor(actor, actual)
            api.readPublishingDraftHistory(draftId, page, 20, credential).also { checkActor(actor, actual) }
        }

    suspend fun resolve(actor: PublishingActor, draftId: String, command: ResolvePublishingConflict): PublishingDraft =
        write(actor) { api, credential, actual -> api.resolvePublishingConflict(draftId, command, credential, actual) }

    suspend fun restore(actor: PublishingActor, draftId: String, command: RestorePublishingSnapshot): PublishingDraft =
        write(actor) { api, credential, actual -> api.restorePublishingSnapshot(draftId, command, credential, actual) }

    suspend fun readWork(actor: PublishingActor, workId: String): EditablePublishedWork =
        sessions.authorized { api, credential, actual ->
            checkActor(actor, actual)
            api.readEditableWork(workId, credential).also { checkActor(actor, actual) }
        }

    suspend fun readTimeline(actor: PublishingActor, workId: String): String? =
        sessions.authorized { api, credential, actual ->
            checkActor(actor, actual)
            api.readContentTimelineEntry(ContentTarget(ContentTargetType.WORK, workId), credential).entry?.id
                .also { checkActor(actor, actual) }
        }

    suspend fun openEdit(actor: PublishingActor, workId: String, requestId: String): PublishingDraft =
        write(actor) { api, credential, actual ->
            api.openWorkEditDraft(workId, OpenWorkEditDraft(requestId, PublishingDeviceClass.PHONE), credential, actual).draft
        }

    suspend fun timeline(actor: PublishingActor, workId: String, entry: String?, requestId: String): WorkTimelineEntryUpdate =
        write(actor) { api, credential, actual ->
            api.setWorkTimelineEntry(workId, SetWorkTimelineEntry(entry, requestId), credential, actual)
        }.also { onContentChanged(actor, workId) }

    suspend fun visibility(
        actor: PublishingActor, workId: String, visibility: PublishingVisibility, requestId: String,
    ): WorkVisibilityUpdate = write(actor) { api, credential, actual ->
        api.setWorkVisibility(workId, SetWorkVisibility(visibility, requestId), credential, actual)
    }.also {
        if (visibility == PublishingVisibility.SELF) onWithdrawn(actor, workId)
        else onContentChanged(actor, workId)
    }

    suspend fun delete(actor: PublishingActor, workId: String, requestId: String) {
        write(actor) { api, credential, actual -> api.deleteOwnWorkPermanently(workId, requestId, credential, actual) }
        onWithdrawn(actor, workId)
    }

    private fun checkActor(actor: PublishingActor, actual: String) {
        check(actual == actor.id && sessions.identity.value.publishingActor() == actor)
    }

    private suspend fun <T> write(
        actor: PublishingActor, operation: suspend (PublicApiClient, SessionCredential, String) -> T,
    ): T = sessions.write { api, credential, actual ->
        checkActor(actor, actual)
        operation(api, credential, actual).also { checkActor(actor, actual) }
    }
}
