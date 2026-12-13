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
import com.artvenn.app.data.SessionRequired
import com.artvenn.app.data.TimelineDirectory
import com.artvenn.app.data.SessionTransport
import com.artvenn.app.discussion.DiscussionReader
import com.artvenn.app.discussion.discussionReader
import com.artvenn.model.PublishedArticleDetail
import com.artvenn.model.SessionCredential
import com.artvenn.model.Timeline
import com.artvenn.model.TimelineEntry
import com.artvenn.network.PublicApiClient
import com.artvenn.network.PublicApiFailure
import com.artvenn.reading.ReaderIdentity
import com.artvenn.reading.account.IdentityState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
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
    private val scope: CoroutineScope,
    private val snapshotsFor: (String) -> ReaderSnapshotStore,
) {
    val identity: StateFlow<IdentityState> get() = transport().identity

    private class TimelineSession(@Volatile var directoryRevision: Long? = 0L) {
        val restore = Mutex()
        @Volatile var directory: ReaderSnapshotStore? = null
        val lock = Mutex()
        val opening = TimelineOpening()
        @Volatile var snapshot: TimelineSnapshot? = null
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
        val old = timelineSession
        timelineSession = TimelineSession(directoryRevision = null)
        old.directory?.let { store ->
            scope.launch(io) { store.saveTimelineDirectory(null) { timelineSession.snapshot == null } }
        }
    }

    private fun current(reader: DiscussionReader, revision: Long): Boolean =
        reader == identity.value.discussionReader() && revision == contentRevision.value

    fun cachedTimeline(reader: DiscussionReader, revision: Long): TimelineSnapshot? =
        timelineSession.snapshot?.takeIf { current(reader, revision) && it.canShow(reader, revision, SystemClock.elapsedRealtime()) }

    /** A reader can open this directory while a warm-up is waiting on the network. */
    suspend fun restoreTimeline(reader: DiscussionReader, revision: Long): TimelineSnapshot? {
        val session = timelineSession
        if (reader.accountId != reader.confirmedAccountId || !current(reader, revision)) return null
        return session.restore.withLock {
            cachedTimeline(reader, revision)?.let { return@withLock it }
            if (session !== timelineSession || session.directoryRevision != revision) return@withLock null
            val previous = session.snapshot
            val store = snapshotsFor(reader.accountId ?: ReaderIdentity.GUEST)
            session.directory = store
            val directory = store.readTimelineDirectory() ?: return@withLock null
            val age = directory.age(System.currentTimeMillis()) ?: return@withLock null
            val readAt = SystemClock.elapsedRealtime() - age
            val index = withContext(io) { TimelineIndex(directory.timeline, directory.portraits) }
            currentCoroutineContext().ensureActive()
            if (session === timelineSession && current(reader, revision) &&
                session.directoryRevision == revision && session.snapshot === previous
            ) session.snapshot = TimelineSnapshot(reader, revision, index, readAt)
            cachedTimeline(reader, revision)
        }
    }

    /** No viewer counts, detail reads, or interactions are started speculatively. */
    suspend fun prepareTimeline(reader: DiscussionReader, revision: Long, allowNetwork: Boolean = true) {
        if (reader.accountId != reader.confirmedAccountId || !current(reader, revision)) return
        restoreTimeline(reader, revision)
        if (allowNetwork) timelinePage(reader, revision)
    }

    private fun saveDirectory(session: TimelineSession, reader: DiscussionReader, revision: Long, page: TimelineSnapshot?) {
        if (reader.accountId != reader.confirmedAccountId) return
        val store = snapshotsFor(reader.accountId ?: ReaderIdentity.GUEST)
        session.directory = store
        session.directoryRevision = null
        val time = System.currentTimeMillis()
        scope.launch(io) {
            fun valid() = session === timelineSession && session.snapshot === page && current(reader, revision)
            if (!valid()) return@launch
            val directory = page?.index?.timeline?.takeIf { it.entries.isNotEmpty() }?.let {
                try { TimelineDirectory.from(it, time) } catch (_: IllegalArgumentException) { null }
            }
            store.saveTimelineDirectory(directory, ::valid)
            if (valid() && directory != null) session.directoryRevision = revision
        }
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
            val next = try {
                // Parsing, comparing the whole directory and building its row index all run off the UI thread.
                read(reader) { client, credential ->
                    val fresh = client.readTimeline(credential)
                    cached?.index?.takeIf { !it.projected && it.timeline == fresh } ?: TimelineIndex(fresh)
                }
            } catch (error: Exception) {
                if (error is SessionRequired || (error is PublicApiFailure && error.status in listOf(401, 403, 404, 410))) {
                    session.snapshot = null
                    saveDirectory(session, reader, revision, null)
                }
                throw error
            }
            currentCoroutineContext().ensureActive()
            check(session === timelineSession && current(reader, revision))
            // Until the new counts arrive, entries without a catalog require a probe.
            TimelineSnapshot(reader, revision, next, SystemClock.elapsedRealtime()).also {
                session.snapshot = it
                saveDirectory(session, reader, revision, it)
            }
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

/** Full media data expires at four minutes. A display-only projection always needs revalidation. */
internal class TimelineSnapshot(
    private val reader: DiscussionReader,
    private val revision: Long,
    val index: TimelineIndex,
    private val readAt: Long,
) {
    val countsLock = Mutex()
    @Volatile var counts: TimelineCountsSnapshot? = null

    fun isFresh(now: Long): Boolean = !index.projected && now - readAt in 0L until 60_000L

    fun canShow(current: DiscussionReader, contentRevision: Long, now: Long): Boolean =
        reader == current && revision == contentRevision &&
            now - readAt in 0L until (if (index.projected) TimelineDirectory.MAX_AGE_MS else 240_000L)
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
    private data class Key(val sources: EditorialSources, val reader: DiscussionReader, val id: String)
    private var key: Key? = null
    private var request = EditorialRequest<PublishedArticleDetail>()

    fun forArticle(sources: EditorialSources, reader: DiscussionReader, id: String): EditorialRequest<PublishedArticleDetail> {
        val next = Key(sources, reader, id)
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
            EditorialRead.Ready(load())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            EditorialRead.Failed((error as? PublicApiFailure)?.status == 404)
        }
    }
}
