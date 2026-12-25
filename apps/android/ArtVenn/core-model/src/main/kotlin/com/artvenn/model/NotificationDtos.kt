package com.artvenn.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

private const val MAX_TOKEN_LENGTH = 4_096
private const val MAX_SAFE_NUMBER = 9_007_199_254_740_991L
private val NOTIFICATION_ID = Regex("^notification-[0-9a-f]{32}$")

public enum class NotificationFilter(public val wire: String) {
    ALL("all"), LIKES("likes"), COMMENTS("comments"), MENTIONS("mentions"),
}

@Serializable
public enum class NotificationReason {
    @SerialName("like") LIKE,
    @SerialName("comment") COMMENT,
    @SerialName("reply") REPLY,
    @SerialName("mention") MENTION,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

/** Continue the same owner's notification filter. Never use a cursor as a read observation. */
@Serializable(with = NotificationCursorSerializer::class)
public data class NotificationCursor(public val value: String) {
    init {
        require(value.length in 1..MAX_TOKEN_LENGTH)
    }

    override fun toString(): String = "NotificationCursor(redacted)"
}

/** A Backend-issued observation: keep the value from the snapshot that the reader actually saw. */
@Serializable(with = NotificationObservationSerializer::class)
public data class NotificationObservation(public val value: String) {
    init {
        require(value.length in 1..MAX_TOKEN_LENGTH)
    }

    override fun toString(): String = "NotificationObservation(redacted)"
}

internal object NotificationCursorSerializer : KSerializer<NotificationCursor> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("com.artvenn.model.NotificationCursor", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): NotificationCursor =
        NotificationCursor(decoder.decodeString())

    override fun serialize(encoder: Encoder, value: NotificationCursor) {
        encoder.encodeString(value.value)
    }
}

internal object NotificationObservationSerializer : KSerializer<NotificationObservation> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("com.artvenn.model.NotificationObservation", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): NotificationObservation =
        NotificationObservation(decoder.decodeString())

    override fun serialize(encoder: Encoder, value: NotificationObservation) {
        encoder.encodeString(value.value)
    }
}

@Serializable
public data class NotificationItem(
    public val id: String,
    public val reason: NotificationReason,
    public val available: Boolean,
    @OmitItemWhenUnknown public val target: DiscussionTarget?,
    public val commentId: String?,
    public val actors: List<PublicUserProfile>,
    public val actorCount: Long,
    public val text: String,
    public val createdAt: String,
    public val unread: Boolean,
    public val observation: NotificationObservation,
) {
    init {
        require(NOTIFICATION_ID.matches(id))
        require(commentId == null || isPublicUserId(commentId))
        require(actors.size <= 3 && actorCount in 0..MAX_SAFE_NUMBER)
        require(text.length <= 240)
        require(createdAt.endsWith('Z'))
        requirePublishedOffsetDateTime(createdAt)
    }

    override fun toString(): String = "NotificationItem(redacted)"
}

@Serializable
public data class NotificationUnread(
    public val total: Long,
    public val likes: Long,
    public val comments: Long,
    public val mentions: Long,
) {
    init {
        require(total in 0..MAX_SAFE_NUMBER && likes in 0..MAX_SAFE_NUMBER)
        require(comments in 0..MAX_SAFE_NUMBER && mentions in 0..MAX_SAFE_NUMBER)
    }

    override fun toString(): String = "NotificationUnread(redacted)"
}

@Serializable
public data class NotificationPage(
    public val items: List<NotificationItem>,
    public val nextCursor: NotificationCursor?,
    public val observation: NotificationObservation,
    public val unread: NotificationUnread,
) {
    init {
        require(items.size <= 50)
    }

    override fun toString(): String = "NotificationPage(redacted)"
}

@Serializable
public data class NotificationReadCommand(public val observation: NotificationObservation)

@Serializable
public data class NotificationReadResult(public val read: Boolean) {
    init {
        require(read)
    }
}
