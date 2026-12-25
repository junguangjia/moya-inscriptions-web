package com.artvenn.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private val MANAGED_WORK_ID = Regex("^work-[0-9a-f]{32}$")
private val MANAGED_REVISION_ID = Regex("^work-revision-[0-9a-f]{32}$")
private val SNAPSHOT_ID = Regex("^work-snapshot-[0-9a-f]{32}$")
private const val MANAGEMENT_MAX_SAFE = 9_007_199_254_740_991L

@Serializable
public enum class PublishingSnapshotKind {
    @SerialName("saved") SAVED,
    @SerialName("submitted") SUBMITTED,
    @SerialName("published") PUBLISHED,
    @SerialName("conflict") CONFLICT,
    @SerialName("restored") RESTORED,
    @SerialName("legacy_draft") LEGACY_DRAFT,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class PublishingDraftSnapshot(
    public val id: String,
    public val kind: PublishingSnapshotKind,
    public val draftId: String?,
    public val workId: String?,
    public val sourceRevision: Int?,
    public val pinned: Boolean,
    public val createdAt: String,
    public val content: PublishingContent,
) {
    init {
        require(SNAPSHOT_ID.matches(id))
        require(draftId == null || isPublishingDraftId(draftId))
        require(workId == null || MANAGED_WORK_ID.matches(workId))
        require(sourceRevision == null || sourceRevision >= 1)
        requirePublishedOffsetDateTime(createdAt)
    }
    override fun toString(): String = "PublishingDraftSnapshot"
}

@Serializable
public data class PublishingSnapshotPage(
    public val items: List<PublishingDraftSnapshot>,
    public val page: Long,
    public val pageSize: Int,
    public val total: Long,
    public val totalPages: Long,
) {
    init {
        require(page in 1..MANAGEMENT_MAX_SAFE && pageSize in 1..50 && items.size <= pageSize)
        require(total in 0..MANAGEMENT_MAX_SAFE && totalPages in 0..MANAGEMENT_MAX_SAFE)
    }
}

@Serializable
public enum class PublishingConflictChoice {
    @SerialName("device") DEVICE,
    @SerialName("account") ACCOUNT,
}

@Serializable
public data class ResolvePublishingConflict(
    public val conflictId: String, public val choice: PublishingConflictChoice, public val requestId: String,
) {
    init { require(isPublishingDraftId(conflictId)); requireRequestIdentity(requestId) }
}

@Serializable
public data class RestorePublishingSnapshot(public val snapshotId: String, public val requestId: String) {
    init { require(SNAPSHOT_ID.matches(snapshotId)); requireRequestIdentity(requestId) }
}

@Serializable
public data class OpenWorkEditDraft(public val requestId: String, public val deviceClass: PublishingDeviceClass?) {
    init { requireRequestIdentity(requestId); require(deviceClass != PublishingDeviceClass.UNKNOWN) }
}

@Serializable
public data class PublishingOpenedEditDraft(public val created: Boolean, public val draft: PublishingDraft)

@Serializable
public data class EditablePublishedWork(
    public val workId: String,
    public val revisionId: String,
    public val version: Int,
    public val firstPublishedAt: String?,
    public val editedAt: String?,
    public val draftId: String?,
    public val visibility: PublishingVisibility,
    public val content: PublishingContent,
    public val mediaItems: List<PublishingMediaItem>,
) {
    init {
        require(MANAGED_WORK_ID.matches(workId) && MANAGED_REVISION_ID.matches(revisionId) && version >= 0)
        require(draftId == null || isPublishingDraftId(draftId))
        firstPublishedAt?.let(::requirePublishedOffsetDateTime)
        editedAt?.let(::requirePublishedOffsetDateTime)
    }
    override fun toString(): String = "EditablePublishedWork"
}

@Serializable
public data class SetWorkTimelineEntry(public val entryId: String?, public val requestId: String) {
    init { require(entryId == null || isPublishingTimelineEntryId(entryId)); requireRequestIdentity(requestId) }
}

@Serializable
public data class WorkTimelineEntryUpdate(public val entryId: String?, public val version: Int, public val workId: String) {
    init {
        require(MANAGED_WORK_ID.matches(workId) && version >= 0)
        require(entryId == null || isPublishingTimelineEntryId(entryId))
    }
}

@Serializable
public data class SetWorkVisibility(public val visibility: PublishingVisibility, public val requestId: String) {
    init { require(visibility != PublishingVisibility.UNKNOWN); requireRequestIdentity(requestId) }
}

@Serializable
public data class WorkVisibilityUpdate(public val visibility: PublishingVisibility, public val workId: String) {
    init { require(MANAGED_WORK_ID.matches(workId)) }
}
