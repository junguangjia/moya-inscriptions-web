package com.artvenn.network

import com.artvenn.model.CompletePublishingDirectUpload
import com.artvenn.model.CreatePublishingSession
import com.artvenn.model.DeletePublishingDraft
import com.artvenn.model.DiscardPublishingSession
import com.artvenn.model.NewPublishingDraft
import com.artvenn.model.PublishingComponentRole
import com.artvenn.model.PublishingDirectCapabilities
import com.artvenn.model.RegisterStandardImage
import com.artvenn.model.ResetPublishingComponent
import com.artvenn.model.StandardStillOutcome
import com.artvenn.model.StandardStillType
import com.artvenn.model.PublishingContent
import com.artvenn.model.PublishingDeviceClass
import com.artvenn.model.PublishingHolder
import com.artvenn.model.PublishingReadinessCommand
import com.artvenn.model.PublishingSubmissionCommand
import com.artvenn.model.PublishingVisibility
import com.artvenn.model.PublicApiOperation
import com.artvenn.model.OpenWorkEditDraft
import com.artvenn.model.ResolvePublishingConflict
import com.artvenn.model.RestorePublishingSnapshot
import com.artvenn.model.SetWorkTimelineEntry
import com.artvenn.model.SetWorkVisibility
import com.artvenn.model.PublishingConflictChoice
import com.artvenn.model.SavePublishingDraft
import com.artvenn.model.SessionCredential
import com.artvenn.model.SignPublishingDirectPart
import com.artvenn.model.StartPublishingDirectUpload
import com.artvenn.model.WorkAuthorship
import com.artvenn.model.WorkAuthorshipKind
import com.artvenn.model.WorkSubmissionReceipt
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

internal object PublishingTestWire {
    private val credential = SessionCredential(SYNTHETIC_SESSION)
    private val draftId = "work-draft-" + "a".repeat(32)
    private val workId = "work-" + "b".repeat(32)
    private val revisionId = "work-revision-" + "c".repeat(32)
    private val sessionId = "publishing-session-" + "d".repeat(32)
    private val itemId = "media-item-" + "a".repeat(32)
    private val componentId = "media-component-" + "e".repeat(32)
    internal val imageBytes = byteArrayOf(1, 2, 3)
    private val item = """{"id":"$itemId","kind":"static","qualityMode":"standard","state":"processing","failureCode":null,
        "components":[{"id":"$componentId","role":"still","state":"received","byteSize":3,"receivedBytes":3}],
        "presentation":null,"media":null}"""
    private val progress = """{"item":$item,"processing":{"previewStatus":"processing","highResolutionStatus":"not_required",
        "completedRenditions":0}}"""
    private val upload = """{"componentId":"$componentId","receivedBytes":3,"sha256":"${"f".repeat(64)}","item":$item}"""
    private const val timestamp = "2026-12-04T10:00:00Z"
    private val content = PublishingContent(
        "标题", "檀纸", WorkAuthorship(WorkAuthorshipKind.ORIGINAL), PublishingVisibility.PUBLIC,
        emptyList(), null, null,
    )
    private val draft = """{"id":"$draftId","kind":"new","workId":null,"baseRevisionId":null,"revision":1,
        "updatedAt":"$timestamp","conflict":null,
        "content":{"title":"标题","body":"檀纸","authorship":{"kind":"original"},"visibility":"public",
        "items":[],"coverKey":null,"coverCrop":null}}"""
    private val receipt = """{"requestId":"$REQUEST_ID","workId":"$workId","revisionId":"$revisionId",
        "state":"confirmed","visibility":"public","submittedAt":"$timestamp"}"""
    private val session = """{"id":"$sessionId","state":"active","workId":null,
        "createdAt":"$timestamp","leaseExpiresAt":"2026-12-04T11:00:00Z"}"""

    fun response(operation: PublicApiOperation): String? = when (operation) {
        PublicApiOperation.GET_PUBLISHING_DIRECT_CAPABILITIES -> """{"available":true}"""
        PublicApiOperation.START_PUBLISHING_DIRECT_UPLOAD ->
            """{"status":"open","taskId":"$REQUEST_ID","partBytes":8388608,"partCount":1,"receivedParts":[]}"""
        PublicApiOperation.SIGN_PUBLISHING_DIRECT_PART ->
            """{"url":"https://storage.example.test/part","expiresAt":"$timestamp"}"""
        PublicApiOperation.COMPLETE_PUBLISHING_DIRECT_UPLOAD -> """{"status":"committed","result":$upload}"""
        PublicApiOperation.READ_PUBLISHING_LIMITS ->
            """{"maxItems":50,"originalItemMaxBytes":5000,"standardComponentMaxBytes":1000,"titleMax":200,"bodyMax":10000}"""
        PublicApiOperation.LIST_PUBLISHING_DRAFTS -> """{"items":[],"page":1,"pageSize":20,"total":0,"totalPages":0}"""
        PublicApiOperation.READ_PUBLISHING_DRAFT, PublicApiOperation.CREATE_PUBLISHING_DRAFT -> draft
        PublicApiOperation.READ_PUBLISHING_DRAFT_HISTORY -> """{"items":[],"page":1,"pageSize":20,"total":0,"totalPages":0}"""
        PublicApiOperation.RESOLVE_PUBLISHING_CONFLICT, PublicApiOperation.RESTORE_PUBLISHING_SNAPSHOT -> draft
        PublicApiOperation.SAVE_PUBLISHING_DRAFT -> """{"status":"saved","draft":$draft}"""
        PublicApiOperation.OPEN_WORK_EDIT_DRAFT ->
            """{"created":true,"draft":{"id":"$draftId","kind":"edit","workId":"$workId","baseRevisionId":"$revisionId","revision":1,
               "updatedAt":"$timestamp","conflict":null,"content":{"title":"","body":"","authorship":null,"visibility":"self","items":[],
               "coverKey":null,"coverCrop":null}}}"""
        PublicApiOperation.READ_EDITABLE_WORK ->
            """{"workId":"$workId","revisionId":"$revisionId","version":1,"firstPublishedAt":"$timestamp","editedAt":null,
                "draftId":null,"visibility":"self","content":{"title":"","body":"","authorship":null,"visibility":"self","items":[],
                "coverKey":null,"coverCrop":null},"mediaItems":[]}"""
        PublicApiOperation.SET_WORK_TIMELINE_ENTRY -> """{"workId":"$workId","entryId":null,"version":2}"""
        PublicApiOperation.SET_WORK_VISIBILITY -> """{"workId":"$workId","visibility":"self"}"""
        PublicApiOperation.DELETE_OWN_WORK_PERMANENTLY -> """{"deleted":true}"""
        PublicApiOperation.SAVE_PUBLISHING_DRAFT_NOW -> """{"status":"saved","draft":$draft}"""
        PublicApiOperation.DELETE_PUBLISHING_DRAFT -> """{"deleted":true,"conflictCopies":0,"mediaItems":0,"snapshots":1}"""
        PublicApiOperation.CREATE_PUBLISHING_SESSION, PublicApiOperation.RENEW_PUBLISHING_SESSION -> session
        PublicApiOperation.DISCARD_PUBLISHING_SESSION -> """{"discarded":true}"""
        PublicApiOperation.CHECK_PUBLISHING_DRAFT_READINESS, PublicApiOperation.CHECK_PUBLISHING_SESSION_READINESS ->
            """{"ready":true,"pendingItemKeys":[],"failedItemKeys":[],"editKeys":{}}"""
        PublicApiOperation.SUBMIT_WORK, PublicApiOperation.READ_WORK_SUBMISSION_RECEIPT -> receipt
        PublicApiOperation.REGISTER_MEDIA_ITEM, PublicApiOperation.READ_MEDIA_ITEM,
        PublicApiOperation.CANCEL_MEDIA_ITEM, PublicApiOperation.RESET_MEDIA_COMPONENT -> item
        PublicApiOperation.READ_MEDIA_ITEM_PROGRESS, PublicApiOperation.RETRY_MEDIA_ITEM_PROCESSING -> progress
        PublicApiOperation.UPLOAD_MEDIA_COMPONENT -> upload
        else -> null
    }

    fun operation(method: String, path: String): PublicApiOperation = PublicApiOperation.entries.first { op ->
        response(op) != null && method == op.method &&
            Regex("^" + op.pathTemplate.replace(Regex("\\{[A-Za-z]+\\}"), "[^/]+") + "$").matches(path)
    }

    suspend fun invokeEveryOperation(api: PublicApiClient) {
        val actor = ACCOUNT_ID
        api.publishingLimits(credential)
        assertEquals(PublishingDirectCapabilities(true), api.publishingDirectCapabilities(credential))
        api.startPublishingDirectUpload(componentId, StartPublishingDirectUpload(REQUEST_ID, 3, "f".repeat(64)), credential, actor)
        api.signPublishingDirectPart(componentId, SignPublishingDirectPart(REQUEST_ID, 1), credential, actor)
        api.completePublishingDirectUpload(componentId, CompletePublishingDirectUpload(REQUEST_ID), credential, actor)
        api.publishingDrafts(credential)
        api.publishingDraft(draftId, credential)
        api.createPublishingDraft(NewPublishingDraft(REQUEST_ID, content, PublishingDeviceClass.PHONE), credential, actor)
        api.savePublishingDraftNow(draftId, SavePublishingDraft(1, content, PublishingDeviceClass.PHONE), credential, actor)
        api.readPublishingDraftHistory(draftId, 1, 20, credential)
        api.resolvePublishingConflict(draftId, ResolvePublishingConflict(draftId, PublishingConflictChoice.DEVICE, REQUEST_ID), credential, actor)
        api.restorePublishingSnapshot(draftId, RestorePublishingSnapshot("work-snapshot-" + "c".repeat(32), REQUEST_ID), credential, actor)
        api.savePublishingDraft(draftId, SavePublishingDraft(1, content, PublishingDeviceClass.PHONE), credential, actor)
        api.openWorkEditDraft(workId, OpenWorkEditDraft(REQUEST_ID, PublishingDeviceClass.PHONE), credential, actor)
        api.readEditableWork(workId, credential)
        api.setWorkTimelineEntry(workId, SetWorkTimelineEntry(null, REQUEST_ID), credential, actor)
        api.setWorkVisibility(workId, SetWorkVisibility(PublishingVisibility.SELF, REQUEST_ID), credential, actor)
        api.deleteOwnWorkPermanently(workId, REQUEST_ID, credential, actor)
        api.publishingDraftReadiness(draftId, PublishingReadinessCommand(content), credential, actor)
        api.deletePublishingDraft(draftId, DeletePublishingDraft(REQUEST_ID, 1), credential, actor)
        api.createPublishingSession(CreatePublishingSession(REQUEST_ID, null), credential, actor)
        api.renewPublishingSession(sessionId, credential, actor)
        api.publishingSessionReadiness(sessionId, PublishingReadinessCommand(content), credential, actor)
        api.discardPublishingSession(sessionId, DiscardPublishingSession(REQUEST_ID), credential, actor)
        assertIs<WorkSubmissionReceipt>(api.submitWork(
            PublishingSubmissionCommand(REQUEST_ID, PublishingHolder(sessionId = sessionId), null, content), credential, actor,
        ))
        assertEquals(workId, api.workSubmissionReceipt(REQUEST_ID, credential).workId)
        api.registerStandardImage(
            RegisterStandardImage(REQUEST_ID, PublishingHolder(sessionId = sessionId), 3, StandardStillType.PNG, StandardStillOutcome.RETAINED),
            credential, actor,
        )
        api.publishingMediaItem(itemId, credential)
        api.publishingMediaProgress(itemId, credential)
        api.resetPublishingMedia(itemId, PublishingComponentRole.STILL, ResetPublishingComponent(REQUEST_ID, REQUEST_ID), credential, actor)
        api.retryPublishingMediaProcessing(itemId, REQUEST_ID, credential, actor)
        var sent = 0L
        val receipt = api.uploadPublishingMediaComponent(
            componentId, REQUEST_ID, 3, credential, actor, open = { imageBytes.inputStream() }, bytesSent = { sent = it },
        )
        assertEquals(3L, sent)
        assertEquals(3L, receipt.receivedBytes)
        api.cancelPublishingMedia(itemId, REQUEST_ID, credential, actor)
    }
}

class PublishingOperationsTest {
    @Test
    fun standardCommandsAssertTheAccountAndPreserveRequiredNullAndTheOriginalSubmissionKey() = runBlocking<Unit> {
        val operations = mutableSetOf<PublicApiOperation>()
        val engine = MockEngine { request ->
            val op = PublishingTestWire.operation(request.method.value, request.url.encodedPath)
            operations += op
            assertEquals("127.0.0.1", request.url.host)
            assertTrue(request.headers[HttpHeaders.Authorization] == "Bearer $SYNTHETIC_SESSION")
            assertEquals(if (op.acceptsAuthorAssertion) ACCOUNT_ID else null, request.headers["x-author-account"])
            val bytes = request.body.toByteArray()
            val body = bytes.decodeToString()
            when (op) {
                PublicApiOperation.UPLOAD_MEDIA_COMPONENT -> {
                    assertEquals("application/octet-stream", request.body.contentType.toString())
                    assertEquals(3L, request.body.contentLength)
                    assertEquals(REQUEST_ID, request.headers["x-upload-attempt"])
                    assertContentEquals(PublishingTestWire.imageBytes, bytes)
                }
                PublicApiOperation.START_PUBLISHING_DIRECT_UPLOAD -> assertTrue("preferredPartBytes" !in body)
                PublicApiOperation.REGISTER_MEDIA_ITEM -> {
                    assertTrue(""""processingProfile":"standard-image-v1"""" in body)
                    assertTrue(""""standardOutcome":"retained"""" in body)
                }
                PublicApiOperation.RESET_MEDIA_COMPONENT -> assertTrue(""""expectedAttempt":"$REQUEST_ID"""" in body)

                PublicApiOperation.CREATE_PUBLISHING_SESSION -> assertTrue(""""workId":null""" in body)
                PublicApiOperation.SUBMIT_WORK -> {
                    assertTrue(""""requestId":"$REQUEST_ID"""" in body)
                    assertTrue(""""baseRevisionId":null""" in body)
                    assertTrue(""""coverKey":null""" in body)
                    assertTrue(""""coverCrop":null""" in body)
                    assertTrue(""""draftId":""" !in body)
                }
                else -> Unit
            }
            respond(
                requireNotNull(PublishingTestWire.response(op)),
                HttpStatusCode.fromValue(op.successStatus),
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        HttpClient(engine) { configureForPublicApi() }.use { http ->
            PublicApiClient("http://127.0.0.1:3001", http).use { api -> PublishingTestWire.invokeEveryOperation(api) }
        }
        assertEquals(
            PublicApiOperation.entries.filter { PublishingTestWire.response(it) != null }.toSet(),
            operations,
        )
    }
}
