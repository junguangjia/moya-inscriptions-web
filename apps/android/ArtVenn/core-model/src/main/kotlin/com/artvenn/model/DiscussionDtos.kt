package com.artvenn.model

import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private const val TEXT_MAXIMUM = 1_000
private const val IMAGE_MAXIMUM = 6
private const val MENTION_MAXIMUM = 20
private const val PAGE_SIZE_MAXIMUM = 50
private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
private val WORK_ID = Regex("^work-[0-9a-f]{32}$")
private val ARTICLE_ID = Regex("^article-[0-9a-f]{32}$")
private val MENTION_USER_ID = Regex("^user-[0-9a-f]{32}$")
private val MENTION_HANDLE = Regex("^[a-z][a-z0-9-]{2,31}$")
private val MEDIA_ITEM_ID = Regex("^media-item-[0-9a-f]{32}$")
private val IMAGE_PATH =
    Regex("^/api/community/discussion/images/comment-[0-9a-f]{32}/media-item-[0-9a-f]{32}/(thumb|display|full)$")
private val UTC_DATETIME =
    Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}T(?:[01][0-9]|2[0-3]):[0-5][0-9](?::[0-5][0-9](?:\\.[0-9]+)?)?Z$")

/** Discussion includes editorial Articles. The like and favorite content identity is narrower. */
@Serializable
public enum class DiscussionTargetType(public val wire: String?) {
    @SerialName("catalog") CATALOG("catalog"),
    @SerialName("work") WORK("work"),
    @SerialName("article") ARTICLE("article"),
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN(null),
}

@Serializable
public data class DiscussionTarget(
    @OmitItemWhenUnknown public val type: DiscussionTargetType,
    public val id: String,
) {
    init {
        require(
            when (type) {
                DiscussionTargetType.CATALOG, DiscussionTargetType.UNKNOWN -> isPublicUserId(id)
                DiscussionTargetType.WORK -> WORK_ID.matches(id)
                DiscussionTargetType.ARTICLE -> ARTICLE_ID.matches(id)
            },
        )
    }
}

/** A deleted account keeps its anonymized name and has no profile link. */
@Serializable
public data class CommentAuthor(
    public val id: String,
    public val displayName: String,
    public val studioName: String? = null,
    public val deleted: Boolean? = null,
) {
    init {
        require(isPublicUserId(id))
        require(displayName.length in 1..40 && displayName == displayName.trim(Char::isWireWhitespace))
        require(deleted != false)
    }
}

/** Managed image sources stay on the Web relay path named by the published schema. */
@Serializable
public data class CommentImage(
    public val id: String,
    public val offset: Int,
    public val width: Long,
    public val height: Long,
    public val thumbSrc: String,
    public val src: String,
    public val fullSrc: String? = null,
) {
    init {
        require(MEDIA_ITEM_ID.matches(id))
        require(offset in 0..TEXT_MAXIMUM)
        require(width.isPositiveSafeInteger() && height.isPositiveSafeInteger())
        require(thumbSrc.isImageSource("thumb") && src.isImageSource("display"))
        require(fullSrc == null || fullSrc.isImageSource("full"))
    }
}

@Serializable
public data class DiscussionReply(
    public val id: String,
    public val author: CommentAuthor,
    public val text: String,
    public val createdAt: String,
    public val likeCount: Long,
    public val liked: Boolean,
    public val deleted: Boolean,
    public val images: List<CommentImage>? = null,
    public val replyTo: CommentAuthor? = null,
) {
    init {
        requireDiscussionItem(id, text, createdAt, likeCount, images)
    }
}

/** A root and its first replies, kept in server order. */
@Serializable
public data class DiscussionComment(
    public val id: String,
    public val author: CommentAuthor,
    public val text: String,
    public val createdAt: String,
    public val likeCount: Long,
    public val liked: Boolean,
    public val deleted: Boolean,
    @OmitItemWhenUnknown public val target: DiscussionTarget,
    public val replies: List<DiscussionReply>,
    public val replyTotal: Long,
    public val replyPageTotal: Long,
    public val images: List<CommentImage>? = null,
    public val replyTo: CommentAuthor? = null,
) {
    init {
        requireDiscussionItem(id, text, createdAt, likeCount, images)
        require(replies.size <= 3)
        require(replyTotal.isCount() && replyPageTotal.isCount())
    }
}

@Serializable
public data class DiscussionPage(
    public val visibleTotal: Long,
    public val hot: List<DiscussionComment>,
    public val items: List<DiscussionComment>,
    public val total: Long,
    public val page: Long,
    public val pageSize: Int,
    public val totalPages: Long,
) {
    init {
        require(hot.size <= 3)
        requireDiscussionPage(visibleTotal, items.size, total, page, pageSize, totalPages)
    }
}

@Serializable
public data class DiscussionReplyPage(
    public val visibleTotal: Long,
    public val items: List<DiscussionReply>,
    public val total: Long,
    public val page: Long,
    public val pageSize: Int,
    public val totalPages: Long,
) {
    init {
        requireDiscussionPage(visibleTotal, items.size, total, page, pageSize, totalPages)
    }
}

@Serializable
public data class DiscussionLocation(
    public val rootId: String,
    public val page: Long,
    public val replyPage: Long,
) {
    init {
        require(isPublicUserId(rootId))
        require(page.isPositiveSafeInteger() && replyPage.isPositiveSafeInteger())
    }
}

@Serializable
public data class DiscussionSubmitResult(
    public val id: String,
    public val rootId: String,
    public val item: DiscussionReply,
    public val awaitingApproval: Boolean,
) {
    init {
        require(isPublicUserId(id) && isPublicUserId(rootId))
    }
}

@Serializable
public data class MentionLookupPage(public val items: List<PublicUserProfile>) {
    init {
        require(items.size <= 10)
    }
}

/** The offset is a UTF-16 position in the normalized comment. */
@Serializable
public data class CommentImageInput(public val itemId: String, public val offset: Int) {
    init {
        require(MEDIA_ITEM_ID.matches(itemId))
        require(offset in 0..TEXT_MAXIMUM)
    }
}

/** A recognized person and the UTF-16 range of their literal @handle. */
@Serializable
public data class MentionReference(
    public val userId: String,
    public val handle: String,
    public val start: Int,
    public val end: Int,
) {
    init {
        require(MENTION_USER_ID.matches(userId))
        require(MENTION_HANDLE.matches(handle))
        require(start in 0..100_000 && end in 1..100_000 && start < end)
    }
}

@Serializable
public data class DiscussionCreateRequest(
    public val text: String,
    public val requestId: String? = null,
    public val images: List<CommentImageInput>? = null,
    public val mentions: List<MentionReference>? = null,
) {
    init {
        requireDiscussionBody(text, requestId, images.orEmpty(), mentions.orEmpty())
    }
}

@Serializable
public data class DiscussionReplyRequest(
    public val text: String,
    public val requestId: String? = null,
    public val replyTo: String? = null,
    public val images: List<CommentImageInput>? = null,
    public val mentions: List<MentionReference>? = null,
) {
    init {
        require(replyTo == null || isPublicUserId(replyTo))
        requireDiscussionBody(text, requestId, images.orEmpty(), mentions.orEmpty())
    }
}

@Serializable
public data class CommentLikeUpdate(public val requestId: String, public val enabled: Boolean) {
    init {
        requireRequestIdentity(requestId)
    }
}

@Serializable
internal data class DiscussionDeleteRequest(val requestId: String) {
    init {
        requireRequestIdentity(requestId)
    }
}

@Serializable
internal data class DiscussionDeleted(val deleted: Boolean) {
    init {
        require(deleted)
    }
}

/** The Catalog-only compatibility representation predates the modern discussion state. */
@Serializable
public data class CatalogComment(
    public val id: String,
    public val catalogId: String,
    public val author: CommentAuthor,
    public val text: String,
    public val createdAt: String,
    public val replies: List<CatalogCommentReply>,
    public val replyTotal: Long,
    public val images: List<CommentImage>? = null,
) {
    init {
        require(isPublicUserId(catalogId) && replyTotal.isCount())
        requireCommentContent(id, text, createdAt, images)
    }
}

@Serializable
public data class CatalogCommentReply(
    public val id: String,
    public val author: CommentAuthor,
    public val text: String,
    public val createdAt: String,
    public val images: List<CommentImage>? = null,
    public val replyTo: CommentAuthor? = null,
) {
    init {
        requireCommentContent(id, text, createdAt, images)
    }
}

@Serializable
public data class CatalogCommentPage(
    public val hot: List<CatalogComment>,
    public val items: List<CatalogComment>,
    public val total: Long,
    public val page: Long,
    public val pageSize: Int,
    public val totalPages: Long,
) {
    init {
        require(hot.size <= 3)
        val hotIds = hot.mapTo(HashSet(), CatalogComment::id)
        require(hotIds.size == hot.size && items.none { it.id in hotIds })
        requireCatalogCommentPage(items.size, total, page, pageSize, totalPages)
    }
}

@Serializable
public data class CatalogCommentReplyPage(
    public val items: List<CatalogCommentReply>,
    public val total: Long,
    public val page: Long,
    public val pageSize: Int,
    public val totalPages: Long,
) {
    init {
        requireCatalogCommentPage(items.size, total, page, pageSize, totalPages)
    }
}

/** The legacy route conveys moderation through its status rather than the comment body. */
public data class CatalogCommentSubmission<T>(public val item: T, public val awaitingApproval: Boolean)

/** The published mention search trims before checking Unicode code points. */
public fun normalizeMentionLookupQuery(raw: String): String {
    val query = raw.trim(Char::isWireWhitespace)
    require(query.codePointCount(0, query.length) in 2..40 && query.none(Char::isISOControl))
    return query
}

private fun requireDiscussionItem(
    id: String,
    text: String,
    createdAt: String,
    likeCount: Long,
    images: List<CommentImage>?,
) {
    require(likeCount.isCount())
    requireCommentContent(id, text, createdAt, images)
}

private fun requireCommentContent(
    id: String,
    text: String,
    createdAt: String,
    images: List<CommentImage>?,
) {
    require(isPublicUserId(id))
    require(text.length <= TEXT_MAXIMUM)
    require(images == null || images.size <= IMAGE_MAXIMUM)
    require(UTC_DATETIME.matches(createdAt))
    try {
        LocalDate.parse(createdAt.substring(0, 10))
    } catch (_: DateTimeParseException) {
        throw IllegalArgumentException("Malformed discussion date")
    }
}

private fun requireDiscussionPage(
    visibleTotal: Long,
    itemCount: Int,
    total: Long,
    page: Long,
    pageSize: Int,
    totalPages: Long,
) {
    require(visibleTotal.isCount())
    requireCommentPage(itemCount, total, page, pageSize, totalPages)
}

private fun requireCommentPage(itemCount: Int, total: Long, page: Long, pageSize: Int, totalPages: Long) {
    require(total.isCount() && totalPages.isCount())
    require(page.isPositiveSafeInteger() && pageSize in 1..PAGE_SIZE_MAXIMUM)
    require(itemCount <= PAGE_SIZE_MAXIMUM)
}

private fun requireCatalogCommentPage(itemCount: Int, total: Long, page: Long, pageSize: Int, totalPages: Long) {
    requireCommentPage(itemCount, total, page, pageSize, totalPages)
    val expectedPages = total / pageSize + if (total % pageSize == 0L) 0 else 1
    require(totalPages == expectedPages && itemCount <= pageSize && itemCount <= total)
    require(page <= expectedPages || itemCount == 0)
}

private fun requireDiscussionBody(
    text: String,
    requestId: String?,
    images: List<CommentImageInput>,
    mentions: List<MentionReference>,
) {
    require(text.length <= TEXT_MAXIMUM && text == text.trim(Char::isWireWhitespace))
    require(text.isNotEmpty() || images.isNotEmpty())
    require(images.isEmpty() || requestId != null)
    requestId?.let(::requireRequestIdentity)
    val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
    requireImageOffsets(normalized, images)
    requireMentionRanges(normalized, mentions)
}

private fun requireImageOffsets(text: String, images: List<CommentImageInput>) {
    require(images.size <= IMAGE_MAXIMUM)
    val ids = HashSet<String>()
    var previous = 0
    for (image in images) {
        val offset = image.offset
        require(offset in previous..text.length && !text.splitsSurrogate(offset))
        require(ids.add(image.itemId))
        previous = offset
    }
}

private fun requireMentionRanges(text: String, mentions: List<MentionReference>) {
    require(mentions.size <= MENTION_MAXIMUM)
    val people = HashSet<String>()
    var previousEnd = 0
    for (mention in mentions) {
        require(mention.start >= previousEnd && mention.end <= text.length)
        require(!text.splitsSurrogate(mention.start) && !text.splitsSurrogate(mention.end))
        require(text.substring(mention.start, mention.end) == "@${mention.handle}" && people.add(mention.userId))
        previousEnd = mention.end
    }
}

private fun String.splitsSurrogate(offset: Int): Boolean =
    offset in 1 until length && this[offset - 1].isHighSurrogate() && this[offset].isLowSurrogate()

private fun String.isImageSource(variant: String): Boolean =
    IMAGE_PATH.matchEntire(this)?.groupValues?.get(1) == variant

// JavaScript String.trim, used by the contract before establishing UTF-16 offsets.
internal fun Char.isWireWhitespace(): Boolean =
    this in '\t'..'\r' || category == CharCategory.SPACE_SEPARATOR || this in '\u2028'..'\u2029' || this == '\ufeff'

private fun Long.isCount(): Boolean = this in 0..MAX_SAFE_INTEGER

private fun Long.isPositiveSafeInteger(): Boolean = this in 1..MAX_SAFE_INTEGER
