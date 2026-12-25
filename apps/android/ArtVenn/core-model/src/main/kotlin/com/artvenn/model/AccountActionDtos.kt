package com.artvenn.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private val FEEDBACK_ID = Regex("^feedback-[0-9a-f]{32}$")
private val FEEDBACK_IMAGE_ID = Regex("^media-item-[0-9a-f]{32}$")

/** A private feedback submission. Its content must never be printed by diagnostics. */
@Serializable
public data class SubmitFeedbackRequest(
    public val submissionId: String,
    public val message: String,
    public val imageIds: List<String>? = null,
) {
    init {
        requireRequestIdentity(submissionId)
        require(message.length in 1..5_000 && message.any { !it.isWireWhitespace() })
        require(imageIds == null || (imageIds.size <= 3 && imageIds.all(FEEDBACK_IMAGE_ID::matches)))
    }

    override fun toString(): String = "SubmitFeedbackRequest"
}

@Serializable
public data class FeedbackReceipt(public val id: String, public val createdAt: String) {
    init {
        require(FEEDBACK_ID.matches(id) && createdAt.endsWith('Z'))
        requirePublishedOffsetDateTime(createdAt)
    }
}

/** Deletion needs the existing session and its separately verified proof. */
@Serializable
public data class AuthAccountDeletionRequest(
    @SerialName("reauthToken") public val reauthProof: AuthProof,
    public val idempotencyKey: String,
) {
    init {
        requireRequestIdentity(idempotencyKey)
    }

    override fun toString(): String = "AuthAccountDeletionRequest"
}

/** Only this checked receipt tells a caller to clear the deleted account. */
@Serializable
public data class AuthAccountDeletionResult(
    public val outcome: String,
    public val deletedAt: String,
) {
    init {
        require(outcome == "deleted" && deletedAt.endsWith('Z'))
        requirePublishedOffsetDateTime(deletedAt)
    }
}
