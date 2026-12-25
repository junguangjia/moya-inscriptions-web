package com.artvenn.app.editorial

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.artvenn.app.data.PublicApiAccess
import com.artvenn.app.data.ReaderSnapshotStore
import com.artvenn.app.data.TimelineDirectory
import com.artvenn.app.data.TimelineParts
import com.artvenn.app.data.TIMELINE_TTL
import com.artvenn.app.data.SessionTransport
import com.artvenn.app.data.SessionRequired
import com.artvenn.app.discussion.DiscussionReader
import com.artvenn.app.discussion.discussionReader
import com.artvenn.model.PublishedArticleDetail
import com.artvenn.model.SessionCredential
import com.artvenn.model.Timeline
import com.artvenn.model.TimelineEntry
import com.artvenn.network.PublicApiClient
import com.artvenn.network.PublicApiFailure
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.ReaderIdentity
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal val LocalEditorialSources = staticCompositionLocalOf<Lazy<EditorialSources>?> { null }

/** Public reads use the confirmed reader when available. An in-flight result cannot cross an account change. */
internal class EditorialSources(
    private val api: PublicApiAccess,
    private val transport: () -> SessionTransport,
    private val io: CoroutineDispatcher,
    val contentRevision: StateFlow<Long>,
    private val directoryStore: ReaderSnapshotStore,
    private val bundledDirectory: () -> InputStream,
    private val snapshots: (() -> ReaderSnapshotStore)? = null,
) {
    val identity: StateFlow<IdentityState> get() = transport().identity

    private class TimelineSession {
        val restore = Mutex()
        @Volatile var parts: TimelineParts? = null
        @Volatile var withdrawn = false
        val lock = Mutex()
        val opening = TimelineOpening()
        @Volatile var snapshot: TimelineSnapshot? = null
        /** The index whose directory text this session read from or wrote to the store. */
        @Volatile var installed: TimelineIndex? = null
    }

    private var timelineSession by mutableStateOf(TimelineSession())
    val timelineOpening: TimelineOpening get() = timelineSession.opening

    /** Do not wait for a previous account's response or let it repopulate the cleared cache. */
    var articles by mutableStateOf(newArticleLists())
        private set

    private fun newArticleLists() = ArticleLists(::current, { reader, kind, page ->
        read(reader) { client, credential -> client.listPublishedArticles(page, 12, kind, credential) }
    })

    fun clearReader() {
        articles = newArticleLists()
        // The installed public reference contains no viewer state. Drop all live results,
        // permissions, counts and open handoffs before a new reader can see this layer.
        timelineSession = TimelineSession()
    }

    private fun current(reader: DiscussionReader, revision: Long): Boolean =
        reader == identity.value.discussionReader() && revision == contentRevision.value

    fun cachedTimeline(reader: DiscussionReader, revision: Long): TimelineSnapshot? =
        timelineSession.snapshot?.takeIf { current(reader, revision) && it.canShow(reader, revision, SystemClock.elapsedRealtime()) }

    /**
     * The directory is public even when account confirmation is offline. Never borrow another
     * reader's page, count or image, and never use this projection for detail navigation.
     */
    suspend fun restoreTimeline(reader: DiscussionReader, revision: Long): TimelineSnapshot? {
        val session = timelineSession
        if (!current(reader, revision)) return null
        return session.restore.withLock {
            cachedTimeline(reader, revision)?.let { return@withLock it }
            if (session !== timelineSession || session.withdrawn) return@withLock null
            val previous = session.snapshot
            val parts = session.parts ?: directoryStore.readTimelineParts()
            val now = System.currentTimeMillis()
            val live = reader.accountId == reader.confirmedAccountId &&
                parts?.visibleTo(directoryStore.timelineOwner(reader.accountId ?: ReaderIdentity.GUEST), now) == true
            val index = withContext(io) {
                when {
                    live -> TimelineIndex(checkNotNull(parts).timeline)
                    parts != null && parts.timeline.entries.isEmpty() -> TimelineIndex(parts.timeline, emptyMap())
                    else -> {
                        val text = parts?.let { TimelineDirectory.from(it.timeline, now) }
                            ?: directoryStore.readTimelineDirectory(bundledDirectory) ?: return@withContext null
                        TimelineIndex(text.timeline, text.portraits)
                    }
                }
            } ?: return@withLock null
            currentCoroutineContext().ensureActive()
            if (session === timelineSession && current(reader, revision) && !session.withdrawn && session.snapshot === previous) {
                session.parts = parts
                val age = if (live) now - checkNotNull(parts).head.confirmedAt else 0L
                session.snapshot = TimelineSnapshot(reader, revision, index, SystemClock.elapsedRealtime() - age, restored = true)
                session.installed = index
            }
            cachedTimeline(reader, revision)
        }
    }

    /** Preparing local text cannot start a network call, including when the device is offline. */
    suspend fun prepareTimeline(reader: DiscussionReader, revision: Long, allowNetwork: Boolean = true) {
        if (!current(reader, revision)) return
        restoreTimeline(reader, revision)
        if (allowNetwork && reader.accountId == reader.confirmedAccountId) timelinePage(reader, revision)
    }

    private suspend fun saveDirectory(
        session: TimelineSession, reader: DiscussionReader, revision: Long, index: TimelineIndex?,
    ): Boolean = withContext(io) {
        // The timeline endpoint has one public list. Viewer-specific values come from
        // separate calls and can never enter this format. Only explicit denials write a tombstone.
        val text = index?.timeline?.takeIf { it.entries.isNotEmpty() }?.let {
            try { TimelineDirectory.from(it, System.currentTimeMillis()) } catch (_: IllegalArgumentException) { null }
        }
        if (index != null && text == null) return@withContext false
        directoryStore.saveTimelineDirectory(text) { session === timelineSession && current(reader, revision) }
    }

    fun cachedCounts(reader: DiscussionReader, revision: Long): Map<String, Long>? =
        cachedTimeline(reader, revision)?.counts?.takeIf { it.isCurrent(reader, revision, SystemClock.elapsedRealtime()) }?.counts

    fun knownPostCount(reader: DiscussionReader, revision: Long, entryId: String): Long? =
        cachedCounts(reader, revision)?.getOrDefault(entryId, 0L)

    suspend fun timelinePostCounts(reader: DiscussionReader, revision: Long): Map<String, Long> {
        val page = checkNotNull(cachedTimeline(reader, revision))
        return page.countsLock.withLock {
            check(cachedTimeline(reader, revision) === page)
            cachedCounts(reader, revision)?.let { return@withLock it }
            val result = read(reader) { client, credential -> client.readTimelinePostCounts(credential).counts }
            currentCoroutineContext().ensureActive()
            // A slow count response cannot restore pre-refresh routing decisions.
            check(cachedTimeline(reader, revision) === page)
            page.counts = TimelineCountsSnapshot(reader, revision, result, SystemClock.elapsedRealtime())
            result
        }
    }

    suspend fun timeline(reader: DiscussionReader): Timeline =
        timelinePage(reader, contentRevision.value).index.timeline

    /** Serialize the picker, deep links and list. A second simultaneous pull shares the accepted page. */
    suspend fun timelinePage(reader: DiscussionReader, revision: Long, force: Boolean = false): TimelineSnapshot {
        val session = timelineSession
        val prior = session.snapshot
        return session.lock.withLock {
            check(session === timelineSession && current(reader, revision))
            val cached = cachedTimeline(reader, revision)
            if (cached != null && (!force || cached !== prior) && cached.isFresh(SystemClock.elapsedRealtime())) {
                return@withLock cached
            }
            val shown = session.snapshot?.index
            val installed = session.installed
            val (next, unchanged, parts) = read(reader) { client, credential ->
                val candidate: TimelineParts?
                val fresh = try {
                    val owner = directoryStore.timelineOwner(reader.accountId ?: ReaderIdentity.GUEST)
                    candidate = TimelineParts.refresh(client, credential, owner, session.parts ?: directoryStore.readTimelineParts())
                    candidate?.timeline ?: client.readTimeline(credential)
                } catch (failure: PublicApiFailure) {
                    // Persist an explicit refusal before the session transport starts a 401
                    // recheck. A delayed reply for a different reader must never affect this one.
                    if (failure.status in listOf(401, 403) && session === timelineSession &&
                        current(reader, revision)
                    ) {
                        session.parts = null
                        session.withdrawn = true
                        session.snapshot = null
                        session.installed = null
                        withContext(NonCancellable) { saveDirectory(session, reader, revision, null) }
                    }
                    throw failure
                }
                // Compare and group the full directory on the reader's I/O dispatcher. An expired
                // or restored directory with the same text keeps the file; only readAt moves.
                val next = shown?.takeIf { !it.projected && it.timeline == fresh } ?: TimelineIndex(fresh)
                Triple(next, candidate == null && installed != null && (next === installed || installed.storesAs(fresh)), candidate)
            }
            currentCoroutineContext().ensureActive()
            check(session === timelineSession && current(reader, revision))
            session.parts = parts
            session.installed = next.takeIf {
                if (parts == null) unchanged || saveDirectory(session, reader, revision, next)
                else directoryStore.installTimeline(parts) { session === timelineSession && current(reader, revision) }
            }
            currentCoroutineContext().ensureActive()
            check(session === timelineSession && current(reader, revision))
            session.withdrawn = false
            // Only a live directory can supply current counts, routing and pictures.
            TimelineSnapshot(reader, revision, next, SystemClock.elapsedRealtime()).also { session.snapshot = it }
        }
    }

    suspend fun localArticle(
        reader: DiscussionReader, revision: Long, id: String, updated: String,
    ): PublishedArticleDetail? {
        val window = articles
        val owner = reader.accountId ?: ReaderIdentity.GUEST
        fun valid() = reader.accountId == reader.confirmedAccountId && window === articles &&
            current(reader, revision) && window.allowed(id) && window.summary(reader, revision, id)?.updatedAt == updated
        if (!valid()) return null
        return snapshots?.invoke()?.articleText(id, updated, owner)?.takeIf { valid() }
    }

    suspend fun keepArticle(reader: DiscussionReader, revision: Long, detail: PublishedArticleDetail) {
        if (reader.accountId != reader.confirmedAccountId || !current(reader, revision)) return
        val window = articles
        val owner = reader.accountId ?: ReaderIdentity.GUEST
        try {
            snapshots?.invoke()?.saveArticleText(detail, owner) {
                current(reader, revision) && articles === window && window.allowed(detail.id)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Storage failure cannot turn a confirmed online article into an error.
        }
    }

    /** A rejected article also leaves the index and any pending text-only handoff. */
    suspend fun <T> readPublication(
        reader: DiscussionReader, revision: Long, id: String,
        request: suspend (PublicApiClient, SessionCredential?) -> T,
    ): T {
        val window = articles
        val store = snapshots?.invoke()
        try {
            val value = read(reader, request)
            currentCoroutineContext().ensureActive()
            check(window === articles && current(reader, revision))
            return value
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (failure is SessionRequired || (failure as? PublicApiFailure)?.status in setOf(401, 403, 404, 410)) {
                window.withdraw(reader, revision, id)
                if (window === articles && current(reader, revision)) {
                    withContext(NonCancellable) { store?.removeArticleText(id) }
                }
            }
            throw failure
        }
    }

    suspend fun <T> read(
        reader: DiscussionReader,
        request: suspend (PublicApiClient, SessionCredential?) -> T,
    ): T = withContext(io) {
        val session = transport()
        session.load()
        check(identity.value.discussionReader() == reader)
        val account = reader.confirmedAccountId
        val result = try {
            if (account == null) {
                api.read { client ->
                    check(identity.value.discussionReader() == reader)
                    request(client, null)
                }
            } else {
                session.authorized { client, credential, actual ->
                    check(actual == account && identity.value.discussionReader() == reader)
                    request(client, credential)
                }
            }
        } catch (failure: PublicApiFailure) {
            if (identity.value.discussionReader() == reader) api.reportFailure(failure)
            throw failure
        }
        check(identity.value.discussionReader() == reader)
        result
    }
}

/** Whether [timeline] stores the same directory text as this index, which may be a disk projection. */
private fun TimelineIndex.storesAs(timeline: Timeline): Boolean {
    val portraits = projectedMedia ?: return this.timeline == timeline
    val text = try {
        TimelineDirectory.from(timeline, 1)
    } catch (_: IllegalArgumentException) {
        return false
    }
    return text.timeline == this.timeline && text.portraits == portraits
}

/** Transfer the exact row seen by this reader, even if the full timeline cache has just expired. */
internal class TimelineOpening {
    class Selection(
        val reader: DiscussionReader,
        val revision: Long,
        val entry: TimelineEntry,
        val deck: Boolean,
    )

    private var next: Selection? = null

    fun stage(reader: DiscussionReader, revision: Long, entry: TimelineEntry, deck: Boolean) {
        next = Selection(reader, revision, entry, deck)
    }

    fun forLayer(reader: DiscussionReader, revision: Long, id: String): Selection? =
        next?.takeIf { it.reader == reader && it.revision == revision && it.entry.id == id }

    fun consumed(selection: Selection) {
        if (selection === next) next = null
    }
}

/** Full media data expires after one day. A display-only projection always needs revalidation. */
internal class TimelineSnapshot(
    private val reader: DiscussionReader,
    private val revision: Long,
    val index: TimelineIndex,
    private val readAt: Long,
    private val restored: Boolean = false,
) {
    val countsLock = Mutex()
    @Volatile var counts: TimelineCountsSnapshot? = null

    fun isFresh(now: Long): Boolean = !restored && !index.projected && now - readAt in 0L until 60_000L

    fun mediaRemaining(now: Long): Long = (TIMELINE_TTL - (now - readAt)).coerceIn(0L, TIMELINE_TTL)

    fun canShow(current: DiscussionReader, contentRevision: Long, now: Long): Boolean =
        reader == current && revision == contentRevision &&
            (index.projected || now - readAt in 0L until TIMELINE_TTL)
}

/** A successful response contains only positive counts. Missing keys mean zero for that reader and revision. */
internal class TimelineCountsSnapshot(
    private val reader: DiscussionReader,
    private val revision: Long,
    val counts: Map<String, Long>,
    private val readAt: Long,
) {
    fun isCurrent(current: DiscussionReader, contentRevision: Long, now: Long): Boolean =
        current == reader && contentRevision == revision && now - readAt in 0L until 60_000L

    fun count(current: DiscussionReader, contentRevision: Long, entryId: String, now: Long): Long? {
        if (!isCurrent(current, contentRevision, now)) return null
        return counts[entryId] ?: 0L
    }
}

internal sealed interface EditorialRead<out T> {
    data object Loading : EditorialRead<Nothing>
    data class Ready<T>(val value: T) : EditorialRead<T>
    data class Failed(val unavailable: Boolean) : EditorialRead<Nothing>
}

internal class EditorialRequest<T> {
    var storageAttempted = false
    var state: EditorialRead<T> by mutableStateOf(EditorialRead.Loading)
    var attempt by mutableIntStateOf(0)
        private set

    fun retry() {
        state = EditorialRead.Loading
        attempt++
    }
}

/** One article read per layer and reader, shared with the Viewer without caching privileged results globally. */
internal class PublishedArticleRequestStore : ViewModel() {
    private data class Key(
        val lists: ArticleLists, val reader: DiscussionReader, val revision: Long, val id: String,
    )
    private var key: Key? = null
    private var request = EditorialRequest<PublishedArticleDetail>()

    fun forArticle(sources: EditorialSources, reader: DiscussionReader, id: String): EditorialRequest<PublishedArticleDetail> {
        val next = Key(sources.articles, reader, sources.contentRevision.value, id)
        if (next != key) {
            key = next
            request = EditorialRequest()
        }
        return request
    }
}

@Composable
internal fun publishedArticleRequest(
    sources: EditorialSources,
    reader: DiscussionReader,
    id: String,
    owner: ViewModelStoreOwner,
): EditorialRequest<PublishedArticleDetail> {
    val store = viewModel<PublishedArticleRequestStore>(viewModelStoreOwner = owner)
    return store.forArticle(sources, reader, id)
}

@Composable
internal fun <T> rememberEditorialRequest(
    sources: EditorialSources,
    reader: DiscussionReader,
    key: Any,
    active: Boolean = true,
    load: suspend () -> T,
): EditorialRequest<T> {
    val result = remember(sources, reader, key) { EditorialRequest<T>() }
    LoadEditorialRequest(result, active, load)
    return result
}

@Composable
internal fun <T> LoadEditorialRequest(result: EditorialRequest<T>, active: Boolean, load: suspend () -> T) {
    LaunchedEffect(result, active, result.attempt) {
        if (!active || result.state != EditorialRead.Loading) return@LaunchedEffect
        result.state = try {
            val value = load()
            currentCoroutineContext().ensureActive()
            EditorialRead.Ready(value)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            EditorialRead.Failed(error is SessionRequired || (error as? PublicApiFailure)?.status in setOf(401, 403, 404, 410))
        }
    }
}
