package com.artvenn.app.discussion

import com.artvenn.model.ThreadPage
import com.artvenn.model.ThreadSummary
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Share only an unanchored first page. Ownership of every continued rank stays with its UI. */
internal class ThreadFirstPage(
    private val scope: CoroutineScope,
    private val identity: StateFlow<IdentityState>,
    private val visibility: StateFlow<Long>,
    private val fetch: suspend (DiscussionReader) -> ThreadPage,
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private data class Key(val reader: DiscussionReader, val sequence: Long, val visibility: Long)
    private class Read(val key: Key, val answer: Deferred<Result<ThreadPage>>) {
        var users = 0
    }
    private class Snapshot(val key: Key, val page: ThreadPage, val at: Long)

    private var previous: Snapshot? = null
    private var pending: Read? = null
    private class Selection(val key: Key, val id: String, val title: String, val at: Long)
    private var selected: Selection? = null
    private val rejected = MutableStateFlow<Pair<DiscussionReader, Set<String>>?>(null)
    val refusals: StateFlow<Pair<DiscussionReader, Set<String>>?> get() = rejected

    private fun denied(reader: DiscussionReader): Set<String> =
        rejected.value?.takeIf { it.first.sameOwner(reader) }?.second.orEmpty()

    @Synchronized
    fun withdraw(reader: DiscussionReader, id: String) {
        if (reader != identity.value.discussionReader()) return
        clear()
        if (denied(reader).size < 256) rejected.value = reader to (denied(reader) + id)
    }

    @Synchronized
    fun confirm(reader: DiscussionReader, id: String) {
        if (reader == identity.value.discussionReader() && id in denied(reader)) {
            rejected.value = reader to (denied(reader) - id)
        }
    }

    /** Page two and later belong to the feed. Pass only the title of the actual tap. */
    @Synchronized
    fun select(reader: DiscussionReader, visibility: Long, row: ThreadSummary) {
        val key = key(reader)?.takeIf { it.visibility == visibility } ?: return
        if (row.id !in denied(reader) && denied(reader).size < 256) selected = Selection(key, row.id, row.title, now())
    }

    @Synchronized
    fun title(reader: DiscussionReader, id: String): String? {
        if (id in denied(reader) || denied(reader).size >= 256) return null
        val active = key(reader) ?: return null
        return selected?.takeIf {
            it.key == active && it.id == id && now() - it.at in 0L until 60_000L
        }?.title ?: peek(reader)?.items?.firstOrNull { it.id == id }?.title
    }

    private fun key(reader: DiscussionReader): Key? {
        val current = identity.value
        if (reader != current.discussionReader()) return null
        if (current.status != IdentityStatus.GUEST && current.confirmedAccountId == null) return null
        return Key(reader, current.sequence, visibility.value)
    }

    @Synchronized
    fun peek(reader: DiscussionReader): ThreadPage? {
        val old = previous ?: return null
        return old.page.takeIf { old.key == key(reader) && now() - old.at in 0L until 60_000L }
    }

    suspend fun prepare(reader: DiscussionReader) {
        val owner = key(reader) ?: return
        await(owner)
    }

    suspend fun load(reader: DiscussionReader): ThreadPage {
        val owner = key(reader) ?: return fetch(reader) // Unconfirmed visits use the uncached public fallback.
        return await(owner)
    }

    private suspend fun await(owner: Key): ThreadPage {
        val reader = owner.reader
        val read = synchronized(this) {
            peek(reader)?.let { return it }
            check(key(reader) == owner)
            val shared = pending?.takeIf { it.key == owner } ?: run {
                pending?.answer?.cancel()
                Read(owner, scope.async(start = CoroutineStart.LAZY) {
                    try {
                        Result.success(fetch(reader))
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        Result.failure(failure)
                    }
                }).also { pending = it }
            }
            shared.users++
            shared
        }
        try {
            val page = read.answer.await().getOrThrow()
            currentCoroutineContext().ensureActive()
            synchronized(this) {
                check(pending === read && owner == key(reader) && page.page == 1L)
                // withdraw() cancels pending work, so only a later, verified page can restore a row.
                val blocked = denied(reader)
                if (blocked.isNotEmpty()) rejected.value = reader to (blocked - page.items.map { it.id }.toSet())
                previous = Snapshot(owner, page, now())
            }
            return page
        } finally {
            synchronized(this) {
                read.users--
                if (read.users == 0) {
                    if (pending === read) pending = null
                    read.answer.cancel()
                }
            }
        }
    }

    @Synchronized
    fun clear() {
        previous = null
        selected = null
        pending?.answer?.cancel()
        pending = null
    }
}
