package com.artvenn.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private const val MAX_DIRECT_SEQUENCE = 9_007_199_254_740_991L
private const val MAX_DIRECT_PAGE_SIZE = 50
private const val MAX_DIRECT_CURSOR_LENGTH = 200
private const val MAX_DIRECT_MESSAGE_CODE_POINTS = 2_000
private const val MAX_DIRECT_REQUEST_TEXT_LENGTH = 8_000
private val DIRECT_CONVERSATION_ID = Regex("^dm-[0-9a-f]{32}$")
private val DIRECT_MESSAGE_ID = Regex("^dmsg-[0-9a-f]{32}$")
private val DIRECT_USER_ID = Regex("^user-[0-9a-f]{32}$")

public fun isDirectConversationId(value: String): Boolean = DIRECT_CONVERSATION_ID.matches(value)

@Serializable
public enum class DirectConversationState {
    @SerialName("requested") REQUESTED,
    @SerialName("active") ACTIVE,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public enum class DirectMessageSendRefusal {
    @SerialName("request_pending") REQUEST_PENDING,
    @SerialName("blocked") BLOCKED,
    @SerialName("unavailable") UNAVAILABLE,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class DirectConversationParticipant(
    public val id: String,
    public val displayName: String,
    public val available: Boolean,
    public val studioName: String? = null,
) {
    init {
        require(DIRECT_USER_ID.matches(id))
    }

    override fun toString(): String = "DirectConversationParticipant"
}

/** The bounded last-message projection. A removed body cannot reach presentation. */
@Serializable
public data class DirectMessagePreview(
    public val sequence: Long,
    public val senderId: String,
    public val text: String?,
    public val removed: Boolean,
    public val createdAt: String,
) {
    init {
        requireDirectMessageFields(sequence, senderId, text, removed)
        requirePublishedOffsetDateTime(createdAt)
    }

    override fun toString(): String = "DirectMessagePreview"
}

@Serializable
public data class DirectMessage(
    public val id: String,
    public val conversationId: String,
    public val sequence: Long,
    public val senderId: String,
    public val text: String?,
    public val removed: Boolean,
    public val createdAt: String,
) {
    init {
        require(DIRECT_MESSAGE_ID.matches(id) && isDirectConversationId(conversationId))
        requireDirectMessageFields(sequence, senderId, text, removed)
        requirePublishedOffsetDateTime(createdAt)
    }

    override fun toString(): String = "DirectMessage"
}

private fun requireDirectMessageFields(sequence: Long, senderId: String, text: String?, removed: Boolean) {
    require(sequence in 1..MAX_DIRECT_SEQUENCE && DIRECT_USER_ID.matches(senderId))
    require(text == null || (!removed && text.codePointCount(0, text.length) <= MAX_DIRECT_MESSAGE_CODE_POINTS))
}

@Serializable
public data class DirectConversation(
    public val id: String,
    public val participant: DirectConversationParticipant,
    public val state: DirectConversationState,
    @SerialName("canSend") private val wireCanSend: Boolean,
    public val sendRefusal: DirectMessageSendRefusal?,
    public val lastMessage: DirectMessagePreview?,
    public val unreadCount: Long,
    public val muted: Boolean,
    public val hidden: Boolean,
    public val readSequence: Long,
    public val createdAt: String,
) {
    init {
        require(isDirectConversationId(id))
        require(unreadCount in 0..MAX_DIRECT_SEQUENCE && readSequence in 0..MAX_DIRECT_SEQUENCE)
        requirePublishedOffsetDateTime(createdAt)
    }

    /** The Backend's capability, with unknown or inconsistent permission states closed. */
    public val canSend: Boolean
        get() = wireCanSend && participant.available && state != DirectConversationState.UNKNOWN && sendRefusal == null

    override fun toString(): String = "DirectConversation"
}

@Serializable
public data class DirectConversationPage(
    public val items: List<DirectConversation>,
    public val nextCursor: String?,
) {
    init {
        require(items.size <= MAX_DIRECT_PAGE_SIZE)
        require(nextCursor == null || nextCursor.length <= MAX_DIRECT_CURSOR_LENGTH)
    }

    override fun toString(): String = "DirectConversationPage"
}

@Serializable
public data class DirectConversationLookup(public val conversation: DirectConversation?) {
    override fun toString(): String = "DirectConversationLookup"
}

@Serializable
public data class DirectMessagePage(
    public val conversation: DirectConversation,
    public val items: List<DirectMessage>,
    public val nextBefore: Long?,
) {
    init {
        require(items.size <= MAX_DIRECT_PAGE_SIZE && items.all { it.conversationId == conversation.id })
        require(nextBefore == null || nextBefore in 1..MAX_DIRECT_SEQUENCE)
    }

    override fun toString(): String = "DirectMessagePage"
}

@Serializable
public data class DirectMessageUnread(public val unreadConversations: Long) {
    init {
        require(unreadConversations in 0..MAX_DIRECT_SEQUENCE)
    }
}

/** Supply exactly one destination. The Backend trims the text after accepting the command. */
@Serializable
public data class SendDirectMessageCommand(
    public val requestId: String,
    public val text: String,
    public val recipientId: String? = null,
    public val conversationId: String? = null,
) {
    init {
        requireRequestIdentity(requestId)
        require((recipientId == null) != (conversationId == null))
        require(recipientId == null || DIRECT_USER_ID.matches(recipientId))
        require(conversationId == null || isDirectConversationId(conversationId))
        require(text.length <= MAX_DIRECT_REQUEST_TEXT_LENGTH)
        val trimmed = text.trim(::isJavaScriptWhitespace)
        require(trimmed.codePointCount(0, trimmed.length) in 1..MAX_DIRECT_MESSAGE_CODE_POINTS)
    }

    override fun toString(): String = "SendDirectMessageCommand"
}

// JavaScript String.trim() as used by the published request validator.
private fun isJavaScriptWhitespace(character: Char): Boolean = when (character) {
    in '\u0009'..'\u000D', ' ', '\u00A0', '\u1680', in '\u2000'..'\u200A',
    '\u2028', '\u2029', '\u202F', '\u205F', '\u3000', '\uFEFF' -> true
    else -> false
}

@Serializable
public data class DirectMessageReadCommand(public val requestId: String, public val sequence: Long) {
    init {
        requireRequestIdentity(requestId)
        require(sequence in 0..MAX_DIRECT_SEQUENCE)
    }
}

/** Each participant-state change carries only its existing request identity. */
@Serializable
public data class DirectConversationActionCommand(public val requestId: String) {
    init {
        requireRequestIdentity(requestId)
    }
}
