package com.artvenn.reading

import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

// Device favorites (r6 ruling 5, N10) and device history (r6 ruling 6, N12), ported from
// apps/web/features/authors/local-library.ts and the guest branch of `favorite` in
// apps/web/features/authors/author-context.tsx. The app stores the encoded text under the
// reader identity and clears it with that identity; nothing here reaches a server.

/** The Web's target rule for device lists (`validTarget`): a Catalog id of 1 to 128 units, or a work id. */
public object DeviceContentTargets {
    public const val MAX_ID_LENGTH: Int = 128
    private val WORK_ID = Regex("^work-[0-9a-f]{32}$")

    public fun isValid(target: ContentTarget): Boolean = when (target.type) {
        ContentTargetType.CATALOG -> target.id.length in 1..MAX_ID_LENGTH
        ContentTargetType.WORK -> WORK_ID.matches(target.id)
        ContentTargetType.UNKNOWN -> false
    }

    /** `{type, id}` as the Web stores it. */
    internal fun encode(target: ContentTarget): JsonObject = buildJsonObject {
        put("type", target.type.pathValue)
        put("id", target.id)
    }

    /** A stored `{type, id}`, or null when it is not a valid target. */
    internal fun decode(element: JsonElement?): ContentTarget? {
        val obj = element as? JsonObject ?: return null
        val type = when (obj.string("type")) {
            "catalog" -> ContentTargetType.CATALOG
            "work" -> ContentTargetType.WORK
            else -> return null
        }
        val id = obj.string("id") ?: return null
        return ContentTarget(type, id).takeIf(::isValid)
    }
}

/** A v4 UUID in the Web's lowercase form (`requestIdentity`), for favorite revisions and merge requests. */
public object RequestIdentity {
    public fun next(): String = UUID.randomUUID().toString()
}

/** One device favorite; [revision] identifies this addition for the A2b merge reservation. */
public data class DeviceFavoriteEntry(
    public val target: ContentTarget,
    public val revision: String,
)

/**
 * Favorites reserved for one account's merge request (`GuestBatch`). The batch model (this
 * shape, [DeviceFavorites.pendingBatch], [DeviceFavorites.hasOtherBatch],
 * [DeviceFavorites.acknowledge], [DeviceFavorites.forgetAccount] and the codec's batch fields) is
 * prepared for A2b, which adds the merge (`mergeGuestFavorites`) and its callers. A2a has no
 * caller: it writes no batch, so a store it created holds none. A2b's review re-examines this
 * model, with [DeviceHistory.key] and [DeviceContentList.resolve], before A2b uses it.
 */
public data class DeviceFavoriteBatch(
    public val accountId: String,
    public val requestId: String,
    public val entries: List<DeviceFavoriteEntry>,
) {
    /** The merge request's items, in the batch's order. */
    public val items: List<ContentTarget> get() = entries.map { it.target }
}

/** A batch reservation: the store after it, and the batch to send (null when nothing is left to merge). */
public data class DeviceFavoriteReservation(
    public val favorites: DeviceFavorites,
    public val batch: DeviceFavoriteBatch?,
)

/**
 * The device favorites (`GuestState`): newest first, unique by [identityKey], at most
 * [MAX_ITEMS]. Every operation returns a new value.
 */
public data class DeviceFavorites(
    public val items: List<DeviceFavoriteEntry> = emptyList(),
    public val batches: List<DeviceFavoriteBatch> = emptyList(),
) {
    /** `readGuestFavorites`: the targets, newest first. */
    public val targets: List<ContentTarget> get() = items.map { it.target }

    public operator fun contains(target: ContentTarget): Boolean = items.any { it.target.identityKey == target.identityKey }

    /**
     * `setGuestFavorite`: an addition goes first unless the target is already kept (it keeps its
     * place); a removal drops it; the list is then cut to [MAX_ITEMS], dropping the oldest. A
     * target the read rule refuses is not written (the Web writes it, and a later read here
     * would drop it).
     */
    public fun with(target: ContentTarget, enabled: Boolean, revision: () -> String = RequestIdentity::next): DeviceFavorites {
        if (!DeviceContentTargets.isValid(target)) return this
        val key = target.identityKey
        val next = if (enabled) {
            if (items.any { it.target.identityKey == key }) items else listOf(DeviceFavoriteEntry(target, revision())) + items
        } else {
            items.filter { it.target.identityKey != key }
        }
        return copy(items = next.take(MAX_ITEMS))
    }

    /**
     * `pendingGuestBatch`: the account's existing batch (an idempotent replay), else a new one of
     * at most [MAX_BATCH] entries no batch has reserved, under a fresh request id.
     */
    public fun pendingBatch(accountId: String, requestId: () -> String = RequestIdentity::next): DeviceFavoriteReservation {
        batches.firstOrNull { it.accountId == accountId }?.let { return DeviceFavoriteReservation(this, it) }
        val reserved = batches.flatMapTo(HashSet()) { batch -> batch.entries.map { it.revision } }
        val entries = items.filter { it.revision !in reserved }.take(MAX_BATCH)
        if (entries.isEmpty()) return DeviceFavoriteReservation(this, null)
        val batch = DeviceFavoriteBatch(accountId, requestId(), entries)
        return DeviceFavoriteReservation(copy(batches = batches + batch), batch)
    }

    /** `hasOtherGuestBatch`: another account holds a non-empty batch. */
    public fun hasOtherBatch(accountId: String): Boolean = batches.any { it.accountId != accountId && it.entries.isNotEmpty() }

    /**
     * `acknowledgeGuestBatch`: the acknowledged entries leave the favorites; the rest of the batch
     * stays reserved under a fresh request id, and an emptied batch is removed. An unknown batch
     * changes nothing.
     */
    public fun acknowledge(
        batch: DeviceFavoriteBatch,
        acknowledged: List<ContentTarget>,
        requestId: () -> String = RequestIdentity::next,
    ): DeviceFavorites {
        val index = batches.indexOfFirst { it.requestId == batch.requestId && it.accountId == batch.accountId }
        if (index < 0) return this
        val keys = acknowledged.mapTo(HashSet()) { it.identityKey }
        val versions = batch.entries.filter { it.target.identityKey in keys }.mapTo(HashSet()) { it.revision }
        val remaining = batch.entries.filter { it.revision !in versions }
        val nextBatches = batches.toMutableList()
        if (remaining.isNotEmpty()) nextBatches[index] = batch.copy(requestId = requestId(), entries = remaining)
        else nextBatches.removeAt(index)
        return DeviceFavorites(items.filter { it.revision !in versions }, nextBatches)
    }

    /** `forgetLocalLibraryAccount`: drop the account's batches; its reserved favorites stay with the guest. */
    public fun forgetAccount(accountId: String): DeviceFavorites = copy(batches = batches.filter { it.accountId != accountId })

    public companion object {
        public const val MAX_ITEMS: Int = 500

        /** The merge request's item limit (`mergeGuestFavorites`). */
        public const val MAX_BATCH: Int = 100
        public val EMPTY: DeviceFavorites = DeviceFavorites()
    }
}

/**
 * The stored text of [DeviceFavorites]: the Web's `GuestState` as JSON,
 * `{"items":[{"target":{"type","id"},"revision"}],"batches":[{"accountId","requestId","entries"}]}`.
 * Reading never throws: text that is absent or not a JSON object is the empty store; an entry
 * whose target fails the Web's target rule or whose revision is not a non-empty string is
 * dropped; duplicates keep their first (newest) entry; at most [DeviceFavorites.MAX_ITEMS] are
 * kept. A batch without an account, a request id or any readable entry is dropped. The earlier
 * single `batch` envelope is read as one batch when `batches` is absent, as the Web upgrades it.
 */
public object DeviceFavoritesCodec {
    public fun decode(raw: String?): DeviceFavorites {
        val obj = parse(raw) as? JsonObject ?: return DeviceFavorites.EMPTY
        val items = entries(obj["items"]).take(DeviceFavorites.MAX_ITEMS)
        val batchElements = when (val batches = obj["batches"]) {
            is JsonArray -> batches
            null, JsonNull -> listOfNotNull(obj["batch"] as? JsonObject)
            else -> emptyList()
        }
        return DeviceFavorites(items, batchElements.mapNotNull(::batch))
    }

    public fun encode(favorites: DeviceFavorites): String = buildJsonObject {
        put("items", buildJsonArray { favorites.items.forEach { add(entry(it)) } })
        put(
            "batches",
            buildJsonArray {
                favorites.batches.forEach { batch ->
                    add(
                        buildJsonObject {
                            put("accountId", batch.accountId)
                            put("requestId", batch.requestId)
                            put("entries", buildJsonArray { batch.entries.forEach { add(entry(it)) } })
                        },
                    )
                }
            },
        )
    }.toString()

    private fun entry(entry: DeviceFavoriteEntry): JsonObject = buildJsonObject {
        put("target", DeviceContentTargets.encode(entry.target))
        put("revision", entry.revision)
    }

    private fun entries(element: JsonElement?): List<DeviceFavoriteEntry> {
        val list = element as? JsonArray ?: return emptyList()
        val seen = HashSet<String>()
        return list.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val target = DeviceContentTargets.decode(obj["target"]) ?: return@mapNotNull null
            val revision = obj.string("revision")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            DeviceFavoriteEntry(target, revision).takeIf { seen.add(target.identityKey) }
        }
    }

    private fun batch(element: JsonElement): DeviceFavoriteBatch? {
        val obj = element as? JsonObject ?: return null
        val accountId = obj.string("accountId")?.takeIf { it.isNotEmpty() } ?: return null
        val requestId = obj.string("requestId")?.takeIf { it.isNotEmpty() } ?: return null
        val entries = entries(obj["entries"]).takeIf { it.isNotEmpty() } ?: return null
        return DeviceFavoriteBatch(accountId, requestId, entries)
    }
}

/** The guest favorite toasts (the app shows each through its string resource). */
public enum class DeviceFavoriteNotice {
    /** 已收藏在本机；登录后可合并到账户 */
    SAVED,

    /** 已取消本机收藏 (with 撤销取消收藏 for [DeviceFavoriteToggle.UNDO_MILLIS]) */
    REMOVED,

    /** 已恢复收藏 */
    RESTORED,
}

/** The 撤销取消收藏 offer after a removal, open until [expiresAtMillis] (a monotonic or wall clock the app chooses). */
public data class DeviceFavoriteUndo(
    public val target: ContentTarget,
    public val expiresAtMillis: Long,
) {
    public fun isOpen(nowMillis: Long): Boolean = nowMillis < expiresAtMillis
}

/**
 * The result of a toggle: the store to write, the toast, and a new undo offer. [undo] is set
 * only by a removal; an addition leaves an offer already shown as it is (the Web keeps it until
 * it expires or is used).
 */
public data class DeviceFavoriteChange(
    public val favorites: DeviceFavorites,
    public val notice: DeviceFavoriteNotice,
    public val undo: DeviceFavoriteUndo?,
)

/** The guest `favorite` action and its undo (`author-context.tsx`). */
public object DeviceFavoriteToggle {
    /** How long 撤销取消收藏 stays offered. */
    public const val UNDO_MILLIS: Long = 6_000

    /** How long a toast stays (the same 6 s notice region). */
    public const val NOTICE_MILLIS: Long = 6_000

    public fun set(
        favorites: DeviceFavorites,
        target: ContentTarget,
        enabled: Boolean,
        nowMillis: Long,
        revision: () -> String = RequestIdentity::next,
    ): DeviceFavoriteChange = DeviceFavoriteChange(
        favorites = favorites.with(target, enabled, revision),
        notice = if (enabled) DeviceFavoriteNotice.SAVED else DeviceFavoriteNotice.REMOVED,
        undo = if (enabled) null else DeviceFavoriteUndo(target, nowMillis + UNDO_MILLIS),
    )

    /**
     * 撤销取消收藏: favorite the target again (it goes first, as a new addition) and show
     * 已恢复收藏; the offer is spent. Null once the offer has expired.
     */
    public fun undo(
        favorites: DeviceFavorites,
        offer: DeviceFavoriteUndo,
        nowMillis: Long,
        revision: () -> String = RequestIdentity::next,
    ): DeviceFavoriteChange? {
        if (!offer.isOpen(nowMillis)) return null
        return DeviceFavoriteChange(favorites.with(offer.target, true, revision), DeviceFavoriteNotice.RESTORED, null)
    }
}

/**
 * The device history (`readLocalHistory` / `recordLocalHistory`): opened Catalog and work
 * Details, newest first. The stored text is a JSON array of `{type, id}`.
 */
public object DeviceHistory {
    /** At most this many entries are written. */
    public const val MAX_WRITTEN: Int = 200

    /** At most this many entries are read back (the Web's read bound). */
    public const val MAX_READ: Int = 500

    /**
     * The Web's storage key for [userId] (`guest` for a signed-out reader). Prepared for A2b's
     * per-account history; A2a has no caller (its history is one snapshot file under the reader
     * identity), so A2b's review re-examines it with the batch model of [DeviceFavoriteBatch].
     */
    public fun key(userId: String?): String = "artvenn.phase4.history.${userId ?: ReaderIdentity.GUEST}.v1"

    /**
     * `readLocalHistory`: anything but a JSON array is empty; entries failing the target rule are
     * dropped, duplicates keep their first entry, and at most [MAX_READ] are kept.
     */
    public fun decode(raw: String?): List<ContentTarget> {
        val list = parse(raw) as? JsonArray ?: return emptyList()
        val seen = HashSet<String>()
        return list.mapNotNull(DeviceContentTargets::decode).filter { seen.add(it.identityKey) }.take(MAX_READ)
    }

    public fun encode(history: List<ContentTarget>): String =
        buildJsonArray { history.forEach { add(DeviceContentTargets.encode(it)) } }.toString()

    /**
     * `recordLocalHistory`: [target] goes first, an earlier entry for it is removed, and the list
     * is cut to [MAX_WRITTEN]. An invalid target leaves the history unchanged.
     */
    public fun record(history: List<ContentTarget>, target: ContentTarget): List<ContentTarget> {
        if (!DeviceContentTargets.isValid(target)) return history
        return (listOf(target) + history.filter { it.identityKey != target.identityKey }).take(MAX_WRITTEN)
    }

    /**
     * Whether a shown Detail is recorded (`DetailActions`): never while it is provisional (shown
     * from a cache before its own read confirms it); a work only while it is [available].
     */
    public fun recordable(type: ContentTargetType, provisional: Boolean, available: Boolean = true): Boolean =
        !provisional && when (type) {
            ContentTargetType.CATALOG -> true
            ContentTargetType.WORK -> available
            ContentTargetType.UNKNOWN -> false
        }
}

private fun parse(raw: String?): JsonElement? {
    if (raw.isNullOrEmpty()) return null
    return try {
        Json.parseToJsonElement(raw)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}

private fun JsonObject.string(name: String): String? =
    (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
