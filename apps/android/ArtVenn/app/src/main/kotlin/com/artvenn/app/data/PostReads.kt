package com.artvenn.app.data

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.media.ProfileImages
import com.artvenn.reading.CommunityIdentifiers
import com.artvenn.reading.WorkDetailReading
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** What a work post's header knows of its author (feed-post-author.tsx `useFeedAuthor`). */
@Immutable
sealed interface PostAuthor {
    /** The read has not answered: the header keeps its height and shows no name. */
    data object Pending : PostAuthor

    /** The author could not be read: a bare header (查看作者, no name, an empty avatar). */
    data object Unreadable : PostAuthor

    /** The profile's name (possibly empty), studio name and avatar thumbnail. */
    data class Known(val name: String, val studioName: String?, val avatar: ImageMedia?) : PostAuthor
}

/** A work post's full body text, read through `readExistingWork` (feed-post-body.tsx). */
@Immutable
sealed interface PostBodyRead {
    data object Loading : PostBodyRead

    data class Loaded(val text: String) : PostBodyRead

    /** 正文暂时无法加载: the read failed or the work is not available; 重试 reads again. */
    data object Failed : PostBodyRead
}

/**
 * The reads behind work posts, shared by every post on screen and kept for the process (the
 * Web's module-level stores in feed-post-author.tsx and work-snapshots.ts), for the one reader
 * identity of A2a (`guest`). Nothing is read until a post asks:
 *
 * - [readAuthor]: one `readAuthor` per distinct author, when a header is first composed. A
 *   failure leaves the header bare; it is not read again in the process (the Web reads again
 *   only on an account revision, which a guest on Android never has).
 * - [readBody]: one `readExistingWork` per work, when its body first becomes visible or is
 *   expanded. A failure is kept (the post keeps its excerpt) until [retryBody]; loaded texts are
 *   bounded to the [BODY_CAPACITY] most recent.
 *
 * Requests are claimed atomically, so a second post of the same author or work never starts a
 * second read. Nothing retries by itself. A work a body read returns is recorded in [known], so
 * its Detail opens at once from it (the Web's work snapshots).
 */
class PostReads(
    private val sources: CommunitySources,
    private val scope: CoroutineScope,
    private val known: KnownWorks? = null,
) {
    private val authors = MutableStateFlow<Map<String, PostAuthor>>(emptyMap())
    private val bodies = MutableStateFlow<Map<String, PostBodyRead>>(emptyMap())

    /** The header state of [authorId] now (pending until a read answers). */
    fun authorNow(authorId: String): PostAuthor = authors.value[authorId] ?: PostAuthor.Pending

    fun author(authorId: String): Flow<PostAuthor> =
        authors.map { it[authorId] ?: PostAuthor.Pending }.distinctUntilChanged()

    /** The body read of [workId] now, or null before it is first asked for. */
    fun bodyNow(workId: String): PostBodyRead? = bodies.value[workId]

    fun body(workId: String): Flow<PostBodyRead?> = bodies.map { it[workId] }.distinctUntilChanged()

    /** Reads [authorId] once. An id the Web would not open is unreadable without a request. */
    fun readAuthor(authorId: String) {
        if (!CommunityIdentifiers.isAuthorId(authorId)) {
            claim(authors, authorId, PostAuthor.Unreadable)
            return
        }
        if (!claim(authors, authorId, PostAuthor.Pending)) return
        scope.launch {
            val answer = try {
                val profile = sources.author(authorId)
                PostAuthor.Known(profile.displayName, profile.studioName, profile.avatar?.let(ProfileImages::avatarThumb))
            } catch (cancelled: CancellationException) {
                forget(authors, authorId)
                throw cancelled
            } catch (_: Exception) {
                PostAuthor.Unreadable
            }
            put(authors, authorId, answer)
        }
    }

    /** Reads the full text of [workId] once; nothing happens while it loads, is loaded or failed. */
    fun readBody(workId: String) {
        if (claim(bodies, workId, PostBodyRead.Loading)) startBody(workId)
    }

    /** 重试 after a failed body read: one new read. */
    fun retryBody(workId: String) {
        while (true) {
            val current = bodies.value
            if (current[workId] != PostBodyRead.Failed) return
            if (bodies.compareAndSet(current, current - workId + (workId to PostBodyRead.Loading))) break
        }
        startBody(workId)
    }

    private fun startBody(workId: String) {
        scope.launch {
            val answer = try {
                val work = sources.work(workId)
                if (work.available && WorkDetailReading.answers(workId, work)) {
                    known?.record(work)
                    PostBodyRead.Loaded(work.text)
                } else {
                    PostBodyRead.Failed
                }
            } catch (cancelled: CancellationException) {
                forget(bodies, workId)
                throw cancelled
            } catch (_: Exception) {
                PostBodyRead.Failed
            }
            put(bodies, workId, answer)
            trimBodies()
        }
    }

    /** Forgets the bodies of [workIds] (a blocked author's works, A2b B26). */
    fun forgetBodies(workIds: Collection<String>) {
        if (workIds.isEmpty()) return
        while (true) {
            val current = bodies.value
            if (bodies.compareAndSet(current, current - workIds.toSet())) return
        }
    }

    /**
     * Forgets every author and body: a product access reload drops what this process held (N16),
     * so the rebuilt posts read again. A read still in flight lands afterwards as a fresh answer.
     */
    fun clear() {
        authors.value = emptyMap()
        bodies.value = emptyMap()
    }

    /** Keeps the [BODY_CAPACITY] most recently answered bodies; reads in flight always stay. */
    private fun trimBodies() {
        while (true) {
            val current = bodies.value
            val excess = current.size - BODY_CAPACITY
            if (excess <= 0) return
            val dropped = current.entries.asSequence().filter { it.value != PostBodyRead.Loading }.take(excess).map { it.key }.toSet()
            if (dropped.isEmpty()) return
            if (bodies.compareAndSet(current, current - dropped)) return
        }
    }

    private companion object {
        /** The Web's work snapshot store keeps 200 works. */
        const val BODY_CAPACITY = 200

        /** Adds [key] with [value] unless present; true when this call added it. */
        fun <V> claim(flow: MutableStateFlow<Map<String, V>>, key: String, value: V): Boolean {
            while (true) {
                val current = flow.value
                if (key in current) return false
                if (flow.compareAndSet(current, current + (key to value))) return true
            }
        }

        /** Sets [key] to [value], moving it to the most recent position. */
        fun <V> put(flow: MutableStateFlow<Map<String, V>>, key: String, value: V) {
            while (true) {
                val current = flow.value
                if (flow.compareAndSet(current, current - key + (key to value))) return
            }
        }

        fun <V> forget(flow: MutableStateFlow<Map<String, V>>, key: String) {
            while (true) {
                val current = flow.value
                if (key !in current || flow.compareAndSet(current, current - key)) return
            }
        }
    }
}

/**
 * The post reads for the composition: a lazy handle, so nothing is built until a work post's
 * header or body first asks (P5). Null (tests without data) keeps headers pending and bodies on
 * their excerpts, and sends nothing.
 */
val LocalPostReads = staticCompositionLocalOf<Lazy<PostReads>?> { null }
