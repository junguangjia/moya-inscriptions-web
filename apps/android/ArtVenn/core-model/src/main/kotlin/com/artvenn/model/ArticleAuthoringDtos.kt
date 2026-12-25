package com.artvenn.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

// OpenAPI 1.0.0, ArticleAuthoring. Never use the published reader's projection for writes.
// The canonical document includes unrendered attachments, layout, nested lists and stable IDs.
private val fingerprintPattern = Regex("[0-9a-f]{64}")
private val mediaCursor = Regex("[A-Za-z0-9_-]{1,512}")
private val legacyStill = Regex("/api/community/media/user-media-[0-9a-f]{32}")
private val editKey = Regex("base|[0-9a-f]{32}")

private fun requireArticleMetadata(
    id: String, ownerId: String, version: Int, title: String, coverRefId: String?, status: String,
    publicVersion: Int?, updatedAt: String, fingerprint: String,
) {
    require(isPublishedArticleId(id) && isPublicUserId(ownerId))
    require(version > 0 && (publicVersion == null || publicVersion > 0))
    requireArticleText(title, 120)
    require(coverRefId == null || articleStableId.matches(coverRefId))
    // An unfamiliar lifecycle state cannot be safely edited or acted on.
    require(status == "draft" || status == "pending" || status == "published" || status == "withdrawn")
    requirePublishedOffsetDateTime(updatedAt)
    require(fingerprintPattern.matches(fingerprint))
}

@Serializable
public data class ArticleDraft(
    public val id: String,
    public val ownerId: String,
    public val version: Int,
    public val title: String,
    public val coverRefId: String?,
    public val document: JsonObject,
    public val status: String,
    public val publicVersion: Int?,
    public val updatedAt: String,
    public val fingerprint: String,
) {
    init {
        requireArticleMetadata(id, ownerId, version, title, coverRefId, status, publicVersion, updatedAt, fingerprint)
        requireArticleDocument(document, coverRefId)
    }
    override fun toString(): String = "ArticleDraft"
}

@Serializable
public data class ArticleDraftSummary(
    public val id: String,
    public val ownerId: String,
    public val version: Int,
    public val title: String,
    public val coverRefId: String?,
    public val status: String,
    public val publicVersion: Int?,
    public val updatedAt: String,
    public val fingerprint: String,
) {
    init {
        requireArticleMetadata(id, ownerId, version, title, coverRefId, status, publicVersion, updatedAt, fingerprint)
    }
    override fun toString(): String = "ArticleDraftSummary"
}

@Serializable
public data class ArticleDraftPage(public val items: List<ArticleDraftSummary>, public val nextCursor: String?) {
    init {
        require(items.size <= 50 && items.distinctBy { it.id }.size == items.size)
        require(nextCursor == null || nextCursor.length in 1..512)
    }
    override fun toString(): String = "ArticleDraftPage"
}

@Serializable
public data class ArticleOwnMediaPage(public val items: List<PublishingMediaItem>, public val nextCursor: String?) {
    init {
        require(nextCursor == null || mediaCursor.matches(nextCursor))
        require(items.size <= 50 && items.distinctBy { it.id }.size == items.size)
        for (item in items) {
            require(item.state == PublishingMediaState.READY && item.presentation != null)
            val media = requireNotNull(item.media)
            fun matches(path: String, variant: String): Boolean {
                if (item.qualityMode == PublishingQuality.LEGACY) return legacyStill.matches(path)
                val prefix = "/api/community/publishing/media/${item.id}/$variant/"
                return path.startsWith(prefix) && editKey.matches(path.removePrefix(prefix))
            }
            require(matches(media.thumbSrc, "thumb") && matches(media.displaySrc, "display"))
        }
    }
    override fun toString(): String = "ArticleOwnMediaPage"
}

@Serializable
public data class CreateArticleDraftCommand(
    public val requestId: String,
    public val title: String,
    public val coverRefId: String?,
    public val document: JsonObject,
) {
    init {
        requireRequestIdentity(requestId)
        requireArticleText(title, 120)
        requireArticleDocument(document, coverRefId)
    }
    override fun toString(): String = "CreateArticleDraftCommand"
}

@Serializable
public data class UpdateArticleDraftCommand(
    public val requestId: String,
    public val expectedVersion: Int,
    public val title: String,
    public val coverRefId: String?,
    public val document: JsonObject,
) {
    init {
        requireRequestIdentity(requestId)
        require(expectedVersion > 0)
        requireArticleText(title, 120)
        requireArticleDocument(document, coverRefId)
    }
    override fun toString(): String = "UpdateArticleDraftCommand"
}

@Serializable
public data class DeleteArticleDraftCommand(public val requestId: String, public val expectedVersion: Int) {
    init {
        requireRequestIdentity(requestId)
        require(expectedVersion > 0)
    }
    override fun toString(): String = "DeleteArticleDraftCommand"
}

@Serializable
public data class ArticleDraftDeletionResult(public val id: String, public val deleted: Boolean, public val publicVersion: Int?) {
    init {
        require(isPublishedArticleId(id) && deleted && (publicVersion == null || publicVersion > 0))
    }
    override fun toString(): String = "ArticleDraftDeletionResult"
}

@Serializable
public data class ArticleCandidateCommand(
    public val requestId: String,
    public val expectedVersion: Int,
    public val fingerprint: String,
) {
    init {
        requireRequestIdentity(requestId)
        require(expectedVersion > 0 && fingerprintPattern.matches(fingerprint))
    }
    override fun toString(): String = "ArticleCandidateCommand"
}

@Serializable
public data class ArticleValidationIssue(public val code: String, public val path: JsonArray) {
    init {
        // Keep unfamiliar issue codes so the caller can show a generic rejection.
        require(code.isNotBlank() && path.size <= 12)
        for (part in path) {
            require(part is JsonPrimitive)
            require(if (part.isString) part.content.length <= 128 else (part.longOrNull ?: -1L) in 0L..9_007_199_254_740_991L)
        }
    }
    override fun toString(): String = "ArticleValidationIssue"
}

@Serializable
public data class ArticleValidationResult(
    public val id: String,
    public val version: Int,
    public val fingerprint: String,
    public val valid: Boolean,
    public val issues: List<ArticleValidationIssue>,
) {
    init {
        require(isPublishedArticleId(id) && version > 0 && fingerprintPattern.matches(fingerprint))
        require(issues.size <= 100 && valid == issues.isEmpty())
    }
    override fun toString(): String = "ArticleValidationResult"
}

@Serializable
public data class ArticlePreview(public val draft: ArticleDraft, public val validation: ArticleValidationResult) {
    init {
        require(validation.id == draft.id && validation.version == draft.version && validation.fingerprint == draft.fingerprint)
    }
    override fun toString(): String = "ArticlePreview"
}

@Serializable
public data class ArticlePublicationResult(
    public val requestId: String,
    public val status: String,
    public val draft: ArticleDraft,
) {
    init {
        requireRequestIdentity(requestId)
        require((status == "pending" || status == "published") && status == draft.status)
    }
    override fun toString(): String = "ArticlePublicationResult"
}
