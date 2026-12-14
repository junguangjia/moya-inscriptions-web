package com.artvenn.app.data

import com.artvenn.model.badge
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.media.ProfileImages
import com.artvenn.reading.CommunityIdentifiers
import com.artvenn.reading.WorkDetailReading
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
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
 * Shares author and body reads across posts, without keeping an unbounded index. Rebinding a
 * failed author after the cooldown can try again. Bodies still require explicit 重试.
 */
class PostReads(
    private val sources: CommunitySources,
    private val scope: CoroutineScope,
    private val known: KnownWorks? = null,
    private val elapsedMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val profiles: (() -> ProfileSources)? = null,
) {
    // With a display store (always in the app) an answer the store applied leaves only a Pending
    // marker here: the store holds the name, studio and avatar. An answer the store did not keep
    // (an unconfirmed identity reads around it) stays Known here. clear() runs on reader changes.
    private val authors = Reads<PostAuthor>(128, PostAuthor.Pending)
    private val bodies = Reads<PostBodyRead>(KnownWorks.CAPACITY, PostBodyRead.Loading)

    fun authorNow(authorId: String): PostAuthor {
        val saved = authors.get(authorId)
        return profiles?.invoke()?.displays?.header(authorId) ?: saved ?: PostAuthor.Pending
    }

    fun author(authorId: String): Flow<PostAuthor> {
        val display = profiles?.invoke()?.displays
        if (display == null) return authors.changes.map { authorNow(authorId) }.distinctUntilChanged()
        return combine(authors.changes, display.observe(authorId)) { _, _ -> authorNow(authorId) }.distinctUntilChanged()
    }

    fun bodyNow(workId: String): PostBodyRead? = bodies.get(workId)

    fun body(workId: String): Flow<PostBodyRead?> = bodies.changes.map { bodyNow(workId) }.distinctUntilChanged()

    fun readAuthor(authorId: String) {
        val shared = profiles?.invoke()
        val request = authors.claim(authorId) { value, answeredAt ->
            value == null || (value == PostAuthor.Unreadable && elapsedMs() - answeredAt >= AUTHOR_RETRY_MS) ||
                (value != PostAuthor.Unreadable && shared?.displays != null &&
                    ((value == PostAuthor.Pending && shared.displays?.now(authorId) == null) ||
                        elapsedMs() - answeredAt !in 0L until AUTHOR_REFRESH_MS))
        } ?: return
        if (!CommunityIdentifiers.isAuthorId(authorId)) {
            authors.finish(authorId, request, PostAuthor.Unreadable, elapsedMs())
            return
        }
        scope.launch {
            val answer = try {
                val profile = if (shared == null) sources.author(authorId).badge() else try {
                    shared.badge(authorId)
                } catch (changed: CancellationException) {
                    // The display store drops an answer whose request key changed in flight (an
                    // identity check, a follow or block). While this read is still wanted, read once more.
                    if (!currentCoroutineContext().isActive) throw changed
                    shared.badge(authorId)
                }
                check(profile.id == authorId)
                if (shared?.displays?.now(authorId) != null) PostAuthor.Pending
                else PostAuthor.Known(profile.displayName, profile.studioName, profile.avatar?.let(ProfileImages::avatarThumb))
            } catch (cancelled: CancellationException) {
                authors.finish(authorId, request, null)
                throw cancelled
            } catch (_: Exception) {
                PostAuthor.Unreadable
            }
            authors.finish(authorId, request, answer, elapsedMs())
        }
    }

    fun readBody(workId: String) = startBody(workId, retry = false)

    fun retryBody(workId: String) = startBody(workId, retry = true)

    private fun startBody(workId: String, retry: Boolean) {
        val request = bodies.claim(workId) { value, _ ->
            if (retry) value == PostBodyRead.Failed else value == null
        } ?: return
        scope.launch {
            val work = try {
                sources.work(workId).takeIf { it.available && WorkDetailReading.answers(workId, it) }
            } catch (cancelled: CancellationException) {
                bodies.finish(workId, request, null)
                throw cancelled
            } catch (_: Exception) {
                null
            }
            val answer = work?.let { PostBodyRead.Loaded(it.text) } ?: PostBodyRead.Failed
            bodies.finish(workId, request, answer) {
                if (work != null) known?.record(work)
            }
        }
    }

    /** A block invalidates even a late answer for a work being read again under the same id. */
    fun forgetAuthor(authorId: String) {
        profiles?.invoke()?.forgetAuthor(authorId)
        authors.forget(listOf(authorId))
    }

    fun forgetBodies(workIds: Collection<String>) = bodies.forget(workIds)

    fun clear() {
        authors.forget()
        bodies.forget()
    }

    /**
     * Lock only the in-memory transitions. One ticket per in-flight read protects a newer claim
     * from a stale completion or cancellation. Publish a revision instead of copying the whole map.
     */
    private class Reads<T : Any>(private val capacity: Int, private val loading: T) {
        private class Answer<T>(val value: T, val at: Long)

        private val answers = LinkedHashMap<String, Answer<T>>()
        private val pending = HashMap<String, Any>()
        val changes = MutableStateFlow(0L)

        @Synchronized
        fun get(id: String): T? = if (id in pending) loading else answers[id]?.value

        @Synchronized
        fun claim(id: String, eligible: (T?, Long) -> Boolean): Any? {
            val old = answers[id]
            if (id in pending || !eligible(old?.value, old?.at ?: 0L)) return null
            val ticket = Any()
            pending[id] = ticket
            answers.remove(id)
            changes.value++
            return ticket
        }

        @Synchronized
        fun finish(id: String, ticket: Any, value: T?, at: Long = 0L, onCommit: () -> Unit = {}) {
            if (pending[id] !== ticket) return
            pending.remove(id)
            if (value != null) {
                onCommit()
                answers[id] = Answer(value, at)
                if (answers.size > capacity) answers.remove(answers.keys.first())
            }
            changes.value++
        }

        @Synchronized
        fun forget(ids: Collection<String>? = null) {
            if (ids == null) {
                answers.clear()
                pending.clear()
            } else {
                for (id in ids) {
                    answers.remove(id)
                    pending.remove(id)
                }
            }
            changes.value++
        }
    }

    private companion object {
        const val AUTHOR_RETRY_MS = 15_000L
        const val AUTHOR_REFRESH_MS = 30 * 60_000L
    }
}

/**
 * The post reads for the composition: a lazy handle, so nothing is built until a work post's
 * header or body first asks (P5). Null (tests without data) keeps headers pending and bodies on
 * their excerpts, and sends nothing.
 */
val LocalPostReads = staticCompositionLocalOf<Lazy<PostReads>?> { null }
