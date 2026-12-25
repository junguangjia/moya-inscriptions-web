package com.artvenn.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private val DRAFT_ID = Regex("^work-draft-[0-9a-f]{32}$")
private val WORK_ID = Regex("^work-[0-9a-f]{32}$")
private val WORK_REVISION = Regex("^work-revision-[0-9a-f]{32}$")
private val TIMELINE_ENTRY = Regex("^[a-z0-9-]{1,64}$")
private val SESSION_ID = Regex("^publishing-session-[0-9a-f]{32}$")
private val ITEM_ID = Regex("^media-item-[0-9a-f]{32}$")
private val ITEM_KEY = Regex("^[A-Za-z0-9_-]{1,64}$")
private val EDIT_KEY = Regex("^(?:base|[0-9a-f]{32})$")
private const val SAFE_INTEGER = 9_007_199_254_740_991L

public fun isPublishingDraftId(value: String): Boolean = DRAFT_ID.matches(value)

public fun isPublishingSessionId(value: String): Boolean = SESSION_ID.matches(value)

public fun isPublishingTimelineEntryId(value: String): Boolean = TIMELINE_ENTRY.matches(value)

@Serializable
public enum class PublishingVisibility {
    @SerialName("public") PUBLIC,
    @SerialName("self") SELF,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public enum class PublishingDeviceClass {
    @SerialName("phone") PHONE,
    @SerialName("tablet") TABLET,
    @SerialName("desktop") DESKTOP,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public enum class PublishingDraftKind {
    @SerialName("new") NEW,
    @SerialName("edit") EDIT,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public enum class PublishingSessionState {
    @SerialName("active") ACTIVE,
    @SerialName("submitted") SUBMITTED,
    @SerialName("discarded") DISCARDED,
    @SerialName("expired") EXPIRED,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class PublishingLimits(
    public val maxItems: Int,
    public val originalItemMaxBytes: Long,
    public val standardComponentMaxBytes: Long,
    public val titleMax: Long,
    public val bodyMax: Long,
) {
    init {
        require(maxItems in 1..100)
        require(listOf(originalItemMaxBytes, standardComponentMaxBytes, titleMax, bodyMax).all { it in 1..SAFE_INTEGER })
    }
}

@Serializable
public data class PublishingCrop(
    public val x: Double,
    public val y: Double,
    public val width: Double,
    public val height: Double,
) {
    init {
        require(listOf(x, y, width, height).all { it.isFinite() })
        require(x in 0.0..1.0 && y in 0.0..1.0 && width > 0.0 && height > 0.0)
        require(x + width <= 1.000001 && y + height <= 1.000001)
    }
}

@Serializable
public enum class PublishingFeedFit {
    @SerialName("contain") CONTAIN,
    @SerialName("cover") COVER,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class PublishingFeed(public val fit: PublishingFeedFit, public val y: Double? = null) {
    init {
        require(y == null || (y.isFinite() && y in 0.0..1.0))
        require(fit != PublishingFeedFit.COVER || y != null)
        require(fit != PublishingFeedFit.CONTAIN || y == null)
    }
}

@Serializable
public data class PublishingEdit(
    public val rotation: Int,
    public val crop: PublishingCrop?,
    public val feed: PublishingFeed? = null,
) {
    init { require(rotation == 0 || rotation == 90 || rotation == 180 || rotation == 270) }
}

@Serializable
public enum class PublishingItemKind {
    @SerialName("static") STATIC,
    @SerialName("live") LIVE,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public enum class PublishingQuality {
    @SerialName("standard") STANDARD,
    @SerialName("original") ORIGINAL,
    @SerialName("legacy") LEGACY,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class PublishingContentItem(
    public val key: String,
    public val itemId: String?,
    public val kind: PublishingItemKind,
    public val qualityMode: PublishingQuality,
    public val edit: PublishingEdit,
    public val origin: String? = null,
    public val pendingLabel: String? = null,
) {
    init {
        require(ITEM_KEY.matches(key))
        require(itemId == null || ITEM_ID.matches(itemId))
    }
}

@Serializable
public data class PublishingContent(
    public val title: String,
    public val body: String,
    public val authorship: WorkAuthorship?,
    public val visibility: PublishingVisibility,
    public val items: List<PublishingContentItem>,
    public val coverKey: String?,
    public val coverCrop: PublishingCrop?,
    public val mentions: List<MentionReference>? = null,
    public val timelineEntryId: String? = null,
) {
    init { require(timelineEntryId == null || isPublishingTimelineEntryId(timelineEntryId)) }

    override fun toString(): String = "PublishingContent"
}

@Serializable
public data class NewPublishingDraft(
    public val requestId: String,
    public val content: PublishingContent,
    public val deviceClass: PublishingDeviceClass?,
) {
    init { requireRequestIdentity(requestId) }

    override fun toString(): String = "NewPublishingDraft"
}

@Serializable
public data class SavePublishingDraft(
    public val baseRevision: Long,
    public val content: PublishingContent,
    public val deviceClass: PublishingDeviceClass?,
) {
    init { require(baseRevision in 1..SAFE_INTEGER) }

    override fun toString(): String = "SavePublishingDraft"
}

@Serializable
public data class DeletePublishingDraft(public val requestId: String, public val expectedRevision: Long? = null) {
    init {
        requireRequestIdentity(requestId)
        require(expectedRevision == null || expectedRevision in 1..SAFE_INTEGER)
    }
}

@Serializable
public data class PublishingDraftDeletion(
    public val deleted: Boolean,
    public val conflictCopies: Long,
    public val mediaItems: Long,
    public val snapshots: Long,
) {
    init { require(deleted && listOf(conflictCopies, mediaItems, snapshots).all { it in 0..SAFE_INTEGER }) }
}

@Serializable
public data class PublishingDeviceDraftVersion(
    public val content: PublishingContent,
    public val baseRevision: Long,
    public val deviceClass: PublishingDeviceClass?,
    public val savedAt: String,
) {
    init {
        require(baseRevision in 1..SAFE_INTEGER)
        requirePublishedOffsetDateTime(savedAt)
    }
}

@Serializable
public data class PublishingAccountDraftVersion(
    public val content: PublishingContent,
    public val revision: Long,
    public val deviceClass: PublishingDeviceClass?,
    public val updatedAt: String,
) {
    init {
        require(revision in 1..SAFE_INTEGER)
        requirePublishedOffsetDateTime(updatedAt)
    }
}

@Serializable
public data class PublishingDraftConflict(
    public val id: String,
    public val device: PublishingDeviceDraftVersion? = null,
    public val account: PublishingAccountDraftVersion? = null,
    public val createdAt: String? = null,
) {
    init {
        require(isPublishingDraftId(id))
        createdAt?.let(::requirePublishedOffsetDateTime)
    }
}

@Serializable
public data class PublishingDraft(
    public val id: String,
    public val kind: PublishingDraftKind,
    public val workId: String?,
    public val baseRevisionId: String?,
    public val revision: Long,
    public val updatedAt: String,
    public val content: PublishingContent,
    public val conflict: PublishingDraftConflict?,
    public val deviceClass: PublishingDeviceClass? = null,
    public val createdAt: String? = null,
    public val mediaItems: List<PublishingMediaItem> = emptyList(),
) {
    init {
        require(isPublishingDraftId(id) && revision in 1..SAFE_INTEGER)
        require(workId == null || WORK_ID.matches(workId))
        require(baseRevisionId == null || WORK_REVISION.matches(baseRevisionId))
        requirePublishedOffsetDateTime(updatedAt)
        createdAt?.let(::requirePublishedOffsetDateTime)
        require(mediaItems.size <= 500)
    }

    override fun toString(): String = "PublishingDraft"
}

@Serializable
public data class PublishingDraftSummary(
    public val id: String,
    public val kind: PublishingDraftKind,
    public val title: String,
    public val excerpt: String,
    public val itemCount: Int,
    public val updatedAt: String,
) {
    init {
        require(isPublishingDraftId(id) && itemCount in 0..500)
        requirePublishedOffsetDateTime(updatedAt)
    }

    override fun toString(): String = "PublishingDraftSummary"
}

@Serializable
public data class PublishingDraftPage(
    public val items: List<PublishingDraftSummary>,
    public val page: Long,
    public val pageSize: Int,
    public val total: Int,
    public val totalPages: Int,
) {
    init {
        require(items.size <= 50 && page in 1..SAFE_INTEGER && pageSize in 1..50)
        require(total >= 0 && totalPages >= 0)
    }

    override fun toString(): String = "PublishingDraftPage"
}

@Serializable
public enum class PublishingSaveStatus {
    @SerialName("saved") SAVED,
    @SerialName("conflict") CONFLICT,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class PublishingDraftSaveResult(
    public val status: PublishingSaveStatus,
    public val draft: PublishingDraft,
    public val conflict: PublishingDraftConflict? = null,
) {
    init {
        require(status != PublishingSaveStatus.CONFLICT || conflict != null)
        require(status != PublishingSaveStatus.SAVED || conflict == null)
    }

    override fun toString(): String = "PublishingDraftSaveResult"
}

@Serializable
public data class CreatePublishingSession(public val requestId: String, public val workId: String?) {
    init {
        requireRequestIdentity(requestId)
        require(workId == null || WORK_ID.matches(workId))
    }
}

@Serializable
public data class PublishingSession(
    public val id: String,
    public val state: PublishingSessionState,
    public val workId: String?,
    public val createdAt: String,
    public val leaseExpiresAt: String,
) {
    init {
        require(isPublishingSessionId(id))
        require(workId == null || WORK_ID.matches(workId))
        requirePublishedOffsetDateTime(createdAt)
        requirePublishedOffsetDateTime(leaseExpiresAt)
    }
}

@Serializable
public data class DiscardPublishingSession(public val requestId: String) {
    init { requireRequestIdentity(requestId) }
}

@Serializable
public data class DiscardedPublishingSession(public val discarded: Boolean) {
    init { require(discarded) }
}

@Serializable
public data class PublishingReadinessCommand(public val content: PublishingContent) {
    override fun toString(): String = "PublishingReadinessCommand"
}

@Serializable
public data class PublishingReadiness(
    public val ready: Boolean,
    public val pendingItemKeys: List<String>,
    public val failedItemKeys: List<String>,
    public val editKeys: Map<String, String>,
) {
    init {
        require(pendingItemKeys.size <= 500 && failedItemKeys.size <= 500)
        require((pendingItemKeys + failedItemKeys).all(ITEM_KEY::matches))
        require(editKeys.keys.all(ITEM_KEY::matches) && editKeys.values.all(EDIT_KEY::matches))
        require(!ready || (pendingItemKeys.isEmpty() && failedItemKeys.isEmpty()))
    }
}

@Serializable
public data class PublishingHolder(public val draftId: String? = null, public val sessionId: String? = null) {
    init {
        require((draftId == null) != (sessionId == null))
        require(draftId == null || isPublishingDraftId(draftId))
        require(sessionId == null || isPublishingSessionId(sessionId))
    }
}

@Serializable
public data class PublishingSubmissionCommand(
    public val requestId: String,
    public val holder: PublishingHolder,
    public val baseRevisionId: String?,
    public val content: PublishingContent,
    public val threadId: String? = null,
    public val timelineEntryId: String? = null,
) {
    init {
        requireRequestIdentity(requestId)
        require(baseRevisionId == null || WORK_REVISION.matches(baseRevisionId))
        // The submission carries its relationship at the top level. Drafts carry it in content.
        require(content.timelineEntryId == null)
        require(threadId == null || timelineEntryId == null)
        require(timelineEntryId == null || isPublishingTimelineEntryId(timelineEntryId))
    }

    override fun toString(): String = "PublishingSubmissionCommand"
}

public sealed interface PublishingSubmissionResult

@Serializable
public data class WorkSubmissionReceipt(
    public val state: String,
    public val requestId: String,
    public val workId: String,
    public val revisionId: String,
    public val visibility: PublishingVisibility,
    public val submittedAt: String,
) : PublishingSubmissionResult {
    init {
        require(state == "confirmed")
        requireRequestIdentity(requestId)
        require(WORK_ID.matches(workId) && WORK_REVISION.matches(revisionId))
        require(visibility != PublishingVisibility.UNKNOWN)
        requirePublishedOffsetDateTime(submittedAt)
    }
}

@Serializable
public data class PublishingNotReady(public val state: String, public val itemKeys: List<String>) : PublishingSubmissionResult {
    init {
        require(state == "not_ready")
        require(itemKeys.size in 1..500 && itemKeys.all(ITEM_KEY::matches))
    }
}
