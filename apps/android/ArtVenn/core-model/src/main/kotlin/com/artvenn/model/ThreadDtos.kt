package com.artvenn.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private val THREAD_ID = Regex("^thread-[0-9a-f]{32}$")
private const val MAX_SAFE_NUMBER = 9_007_199_254_740_991L
private val FORBIDDEN_PROPOSAL_CHARACTER =
    Regex("""[\u0000-\u0009\u000B-\u001F\u007F-\u009F\u200B\u200E\u200F\u2028-\u202E\u2066-\u2069]""")

public fun isThreadId(value: String): Boolean = THREAD_ID.matches(value)

@Serializable
public enum class ThreadStatus {
    @SerialName("open") OPEN,
    @SerialName("closed") CLOSED,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class ThreadSummary(
    public val id: String,
    public val title: String,
    public val description: String,
    public val tags: List<String>,
    public val status: ThreadStatus,
    public val heat: Double,
    public val postCount: Long,
    public val latestActivityAt: String?,
    public val createdAt: String,
    public val unread: Boolean?,
) {
    init {
        require(isThreadId(id))
        require(title.length in 1..120 && description.length <= 2_000)
        require(tags.size <= 6 && tags.all { it.length in 1..24 })
        require(heat.isFinite() && heat >= 0.0 && postCount in 0..MAX_SAFE_NUMBER)
        requirePublishedOffsetDateTime(createdAt)
        latestActivityAt?.let(::requirePublishedOffsetDateTime)
    }
}

@Serializable
public data class ThreadPage(
    public val items: List<ThreadSummary>,
    public val total: Long,
    public val page: Long,
    public val pageSize: Int,
    public val totalPages: Long,
    public val anchor: String,
) {
    init {
        require(total in 0..MAX_SAFE_NUMBER && totalPages in 0..MAX_SAFE_NUMBER)
        require(page in 1..MAX_SAFE_NUMBER && pageSize in 1..50 && items.size <= 50)
        requirePublishedOffsetDateTime(anchor)
    }
}

/** The Backend's actual observed activity, including a thread with no activity. */
@Serializable
public data class ThreadReadResult(public val observedActivityAt: String?) {
    init {
        observedActivityAt?.let(::requirePublishedOffsetDateTime)
    }
}

/** The tags, visibility and ranking of a proposal are all decided by the Backend. */
@Serializable
public data class ProposeThreadCommand(
    public val requestId: String,
    public val title: String,
    public val description: String? = null,
) {
    init {
        requireRequestIdentity(requestId)
        val checkedTitle = requireProposalText(title, 120)
        require('\n' !in checkedTitle && checkedTitle.any { it != '\u200c' && it != '\u200d' })
        description?.let { requireProposalText(it, 2_000) }
    }
}

/** The Web proposal contract uses UTF-16 units after LF and ECMAScript trim normalization. */
private fun requireProposalText(raw: String, maximum: Int): String {
    require(raw.length <= maximum * 4)
    require(raw.indices.none { index ->
        val char = raw[index]
        char == '\u0000' ||
            (char.isHighSurrogate() && raw.getOrNull(index + 1)?.isLowSurrogate() != true) ||
            (char.isLowSurrogate() && raw.getOrNull(index - 1)?.isHighSurrogate() != true)
    })
    val normalized = raw.replace("\r\n", "\n").replace('\r', '\n').trim(Char::isWireWhitespace)
    require(normalized.length <= maximum && !FORBIDDEN_PROPOSAL_CHARACTER.containsMatchIn(normalized))
    return normalized
}
