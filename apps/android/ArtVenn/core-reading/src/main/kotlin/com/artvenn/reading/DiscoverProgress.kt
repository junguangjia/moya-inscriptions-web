package com.artvenn.reading

import com.artvenn.model.DiscoverQueueRequest
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.abs

// Discover queue progress (M13), ported from
// apps/web/features/authors/discover-queue-state.ts.

/**
 * Passed state of one queue: every delivered ordinal up to [after] counts as
 * passed (the prefix), and [passed] holds the sparse passed ordinals above it,
 * ascending, at most [MAX_SPARSE].
 */
public data class DiscoverProgress(
    public val after: Long,
    public val passed: List<Long>,
) {
    /** True when [ordinal] is passed under this progress. */
    public fun covers(ordinal: Long): Boolean = ordinal <= after || ordinal in passed

    public companion object {
        public const val MAX_SPARSE: Int = 200
        public val INITIAL: DiscoverProgress = DiscoverProgress(0, emptyList())

        /**
         * `mergePasses`: add [ordinals] to [old]. Values not above the prefix are
         * ignored. When more than [MAX_SPARSE] sparse values would remain the
         * prefix jumps so that exactly [MAX_SPARSE] stay above it, then it
         * advances over every consecutive passed ordinal. It never decreases.
         */
        public fun merge(old: DiscoverProgress, ordinals: Collection<Long>): DiscoverProgress {
            val sorted = (old.passed.asSequence() + ordinals.asSequence())
                .filter { isSafeInteger(it) && it > old.after }
                .toSortedSet()
                .toList()
            var after = old.after
            if (sorted.size > MAX_SPARSE) after = sorted[sorted.size - MAX_SPARSE - 1]
            for (n in sorted) {
                if (n == after + 1) after = n
            }
            return DiscoverProgress(after, sorted.filter { it > after })
        }
    }
}

/**
 * The progress of the list currently shown: its queue and the progress it started
 * from. It carries no resume token.
 */
public data class DiscoverListStart(
    public val queue: String,
    public val after: Long,
    public val passed: List<Long>,
) {
    public val progress: DiscoverProgress get() = DiscoverProgress(after, passed)

    public fun covers(ordinal: Long): Boolean = progress.covers(ordinal)

    internal companion object {
        fun of(queue: String, progress: DiscoverProgress) = DiscoverListStart(queue, progress.after, progress.passed)
    }
}

internal const val MAX_SAFE_INTEGER: Long = 9_007_199_254_740_991L

internal fun isSafeInteger(value: Long): Boolean = value in -MAX_SAFE_INTEGER..MAX_SAFE_INTEGER

/**
 * The device queue record (`DeviceQueue`). [owner] is always null for the
 * signed-out reader of A1; a record bound to an account is never used by a guest.
 * The token never appears in [toString].
 */
internal data class DiscoverQueueRecord(
    val queue: String,
    val token: String,
    val owner: String?,
    val after: Long,
    val passed: List<Long>,
) {
    val progress: DiscoverProgress get() = DiscoverProgress(after, passed)

    override fun toString(): String = "DiscoverQueueRecord(after=$after, passed=${passed.size})"
}

/** The record's stored text: the Web's JSON shape `{queue, token, owner, after, passed}`. */
internal object DiscoverQueueRecordCodec {
    fun encode(record: DiscoverQueueRecord): String = buildJsonObject {
        put("queue", record.queue)
        put("token", record.token)
        put("owner", record.owner)
        put("after", record.after)
        put("passed", buildJsonArray { record.passed.forEach { add(JsonPrimitive(it)) } })
    }.toString()

    /**
     * `decode`: anything but a well-formed record is absent. As on the Web, the
     * queue and token are strings, the owner is null or a string, and the numbers
     * are safe integers; in addition the prefix must not be negative and sparse
     * ordinals must be positive, which every record this client writes satisfies
     * and the Backend requires.
     */
    fun decode(raw: String?): DiscoverQueueRecord? {
        if (raw.isNullOrEmpty()) return null
        val obj = try {
            Json.parseToJsonElement(raw) as? JsonObject
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } ?: return null
        val queue = obj.string("queue") ?: return null
        val resume = obj.string("token") ?: return null
        val ownerElement = obj["owner"] ?: return null
        val owner = when {
            ownerElement == JsonNull -> null
            ownerElement is JsonPrimitive && ownerElement.isString -> ownerElement.content
            else -> return null
        }
        val after = obj["after"]?.safeInteger()?.takeIf { it >= 0 } ?: return null
        val passedArray = obj["passed"] as? JsonArray ?: return null
        val passed = passedArray.map { it.safeInteger()?.takeIf { n -> n > 0 } ?: return null }
        return DiscoverQueueRecord(queue, resume, owner, after, passed)
    }

    private fun JsonObject.string(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** `Number.isSafeInteger` on a JSON number. */
    private fun kotlinx.serialization.json.JsonElement.safeInteger(): Long? {
        val primitive = this as? JsonPrimitive ?: return null
        if (primitive.isString || primitive == JsonNull) return null
        val value = primitive.content.toDoubleOrNull() ?: return null
        if (!value.isFinite() || value != Math.floor(value) || abs(value) > MAX_SAFE_INTEGER) return null
        return value.toLong()
    }
}

/** Building the queue request (`call` in `loadDiscoverPage`). */
public object DiscoverRequests {
    /** The page size the Web always sends. */
    public const val PAGE_SIZE: Int = 12

    /**
     * The request for a page. [passed] is the list start's sparse passed values
     * for every page of a list. A new queue is requested without queue and token,
     * which callers express with a null [record] together with `after = 0` and no
     * passed values.
     */
    internal fun queue(
        preferences: DiscoverPreferences,
        after: Long,
        passed: List<Long>,
        record: DiscoverQueueRecord?,
    ): DiscoverQueueRequest {
        val fields = preferences.requestFields()
        // Positional: after, pageSize, passed, queue, the queue's resume value (body only),
        // interests, personalization.
        return DiscoverQueueRequest(
            after,
            PAGE_SIZE,
            passed,
            record?.queue,
            record?.token,
            fields.interests,
            fields.personalization,
        )
    }
}
