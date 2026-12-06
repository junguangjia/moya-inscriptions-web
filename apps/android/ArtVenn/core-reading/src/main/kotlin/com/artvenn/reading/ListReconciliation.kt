package com.artvenn.reading

import com.artvenn.model.ContentTarget

/** The identity of a card target, `type:id`, as the Web keys cards and their ordinals. */
public val ContentTarget.identityKey: String get() = "${type.pathValue}:$id"

/**
 * Merging a list the reader sees with a list that arrived later, without
 * duplicate records (M20) and without moving content under the reader's finger
 * (A1 rulings 5 and 6).
 */
public object ListReconciliation {
    /**
     * Append [next] to [current] in server order. A record already shown is not
     * added again; with [refreshExisting] it is replaced in place by the newer
     * copy, otherwise the shown copy stays (`appendUniqueItems`).
     */
    public fun <T, K> append(
        current: List<T>,
        next: List<T>,
        key: (T) -> K,
        refreshExisting: Boolean = false,
    ): List<T> {
        val incoming = LinkedHashMap<K, T>()
        for (item in next) incoming.putIfAbsent(key(item), item)
        val shown = HashSet<K>()
        val merged = current.map { item ->
            val k = key(item)
            shown += k
            if (refreshExisting) incoming[k] ?: item else item
        }.toMutableList()
        for ((k, item) in incoming) if (shown.add(k)) merged += item
        return merged
    }

    /**
     * Reconcile by identity: shown records the fresh list still holds are kept in
     * place with their fresh copy, shown records it omits are dropped unless
     * [keep] says they are not yet judged, and fresh records not shown are
     * appended in server order.
     */
    public fun <T, K> byIdentity(
        visible: List<T>,
        fresh: List<T>,
        key: (T) -> K,
        keep: (T) -> Boolean = { false },
    ): List<T> {
        val incoming = LinkedHashMap<K, T>()
        for (item in fresh) incoming.putIfAbsent(key(item), item)
        val kept = visible.mapNotNull { item -> incoming[key(item)] ?: item.takeIf(keep) }
        val shown = kept.mapTo(HashSet(), key)
        return kept + incoming.values.filter { shown.add(key(it)) }
    }

    /**
     * Ruling 6: a refreshed list replaces the visible one only while the reader
     * has not touched it and it rests at its top; otherwise it is reconciled by
     * identity.
     */
    public fun <T, K> refresh(
        visible: List<T>,
        fresh: List<T>,
        untouchedAtTop: Boolean,
        key: (T) -> K,
    ): List<T> =
        if (untouchedAtTop || visible.isEmpty()) fresh.distinctBy(key) else byIdentity(visible, fresh, key)
}
