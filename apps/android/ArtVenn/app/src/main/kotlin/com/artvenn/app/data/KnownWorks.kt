package com.artvenn.app.data

import com.artvenn.model.UserWork

/**
 * The works received in this process (apps/web/features/authors/work-snapshots.ts, for the one
 * reader identity of A2a): a work post's full-text read and a work Detail's read record the work,
 * so the next Detail of it opens at once from it (provisionally, until its own read answers). A
 * Detail read that answers 401, 403 or 404 forgets it. At most [CAPACITY] works are kept, the
 * least recently recorded first out. Memory only; thread-safe.
 */
class KnownWorks {
    private val works = LinkedHashMap<String, UserWork>()

    @Synchronized
    fun get(workId: String): UserWork? = works[workId]

    @Synchronized
    fun record(work: UserWork) {
        // The author's revision can contain private edits even when a public revision exists.
        if (work.canEdit) return
        works.remove(work.id)
        works[work.id] = work
        while (works.size > CAPACITY) works.remove(works.keys.first())
    }

    @Synchronized
    fun forget(workId: String) {
        works.remove(workId)
    }

    /**
     * Forgets every work of [authorId] (a block, A2b B26: they no longer seed Detail or post
     * bodies); answers the forgotten work ids.
     */
    @Synchronized
    fun forgetAuthor(authorId: String): List<String> {
        val ids = works.values.filter { it.authorId == authorId }.map { it.id }
        ids.forEach(works::remove)
        return ids
    }

    /** Forgets every work: a product access reload drops what this process held (N16). */
    @Synchronized
    fun clear() {
        works.clear()
    }

    companion object {
        /** The Web keeps 200 works. */
        const val CAPACITY: Int = 200
    }
}
