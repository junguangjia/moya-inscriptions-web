package com.artvenn.model

import kotlinx.serialization.Serializable

@Serializable
public data class OwnComment(
    public val id: String,
    public val rootId: String,
    @OmitItemWhenUnknown public val target: DiscussionTarget?,
    public val text: String,
    public val createdAt: String,
    public val deleted: Boolean,
    public val images: List<CommentImage>? = null,
) {
    init {
        require(isPublicUserId(id) && isPublicUserId(rootId))
        require(text.length <= 1_000 && (images == null || images.size <= 6))
        requirePublishedOffsetDateTime(createdAt)
    }

    override fun toString(): String = "OwnComment"
}

@Serializable
public data class OwnCommentPage(
    public val items: List<OwnComment>,
    public val total: Long,
    public val page: Long,
    public val pageSize: Int,
    public val totalPages: Long,
) {
    init {
        require(total in 0..9_007_199_254_740_991L && totalPages in 0..9_007_199_254_740_991L)
        require(page in 1..9_007_199_254_740_991L && pageSize in 1..50 && items.size <= 50)
    }
}

public enum class DiscussionImageVariant(public val wire: String) {
    THUMB("thumb"), DISPLAY("display"), FULL("full"),
}

private val DISCUSSION_IMAGE_COMMENT_ID = Regex("^comment-[0-9a-f]{32}$")
private val DISCUSSION_MEDIA_ID = Regex("^media-item-[0-9a-f]{32}$")

/** Identity for the documented Backend route. The image's Web relay URL is never used with Bearer. */
public data class DiscussionImageIdentity(
    public val commentId: String,
    public val itemId: String,
    public val variant: DiscussionImageVariant,
) {
    init {
        require(DISCUSSION_IMAGE_COMMENT_ID.matches(commentId) && DISCUSSION_MEDIA_ID.matches(itemId))
    }
}
