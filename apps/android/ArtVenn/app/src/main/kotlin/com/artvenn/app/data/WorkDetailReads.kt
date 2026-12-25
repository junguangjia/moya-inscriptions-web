package com.artvenn.app.data

import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.UserWork
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.account.IdentityState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlin.coroutines.cancellation.CancellationException

/** The author's revision, held only while the same account revision owns the open Detail. */
data class OwnerWorkDetail(val work: UserWork, val accountRevision: Long)

data class WorkDetailChange(val workId: String, val accountId: String, val accountRevision: Long)

/**
 * The reads and kept copies of a work Detail (N05 to N07, N12): `readExistingWork` on the Public
 * API, the works received in this process ([known], the Web's work snapshots), the opened work
 * Details in the reader's snapshot store (with the Catalog Details' bounds), the device history
 * and the feed layout that chooses the composition.
 */
interface WorkDetailSources {
    /** Only an explicit current refusal invalidates other views. */
    suspend fun refused(workId: String) {}

    /** The public work; failures arrive as [com.artvenn.reading.ReadingRequestException]. */
    suspend fun read(workId: String): UserWork

    /**
     * After a public 404, reads the current author's revision without keeping a copy: null when
     * the reader is not its author. A session that moves or is being checked meanwhile fails as
     * [ReadingFailure.UNAVAILABLE] (retryable, never a refusal).
     */
    suspend fun readOwner(workId: String): OwnerWorkDetail? = null

    val identity: StateFlow<IdentityState>? get() = null

    /** Successful publication or management of an individual work under the matching account. */
    val workChanges: Flow<WorkDetailChange> get() = emptyFlow()

    /** A work received in this process (a post's full-text read, an earlier Detail read), at once. */
    fun known(workId: String): UserWork?

    suspend fun stored(workId: String): UserWork?

    /** Keep a work its own read returned, in memory and on the device. */
    suspend fun store(work: UserWork)

    /** Drop every kept copy of a work the reader may not read any more (401, 403, 404). */
    suspend fun forget(workId: String)

    /**
     * Record the work in the device history: it is shown from its own read and available (N12).
     * False when the device refused the write (the history is unchanged).
     */
    suspend fun recordOpened(workId: String): Boolean

    /** The layout known now (null before the preferences were first read), then every change. */
    val currentFeedLayout: FeedLayout?
    val feedLayout: Flow<FeedLayout>
}

/** [WorkDetailSources] on the community reads, the known works, the snapshot store and the preferences. */
class PublicWorkDetailSources(
    private val community: () -> CommunitySources,
    private val transport: () -> SessionTransport,
    private val known: KnownWorks,
    private val snapshots: () -> ReaderSnapshotStore,
    private val preferences: () -> DevicePreferenceStore,
    private val history: () -> DeviceHistoryStore,
    override val workChanges: Flow<WorkDetailChange>,
    private val onRefused: suspend (String) -> Unit,
) : WorkDetailSources {
    override suspend fun refused(workId: String) = onRefused(workId)

    override suspend fun read(workId: String): UserWork = community().work(workId)

    override val identity: StateFlow<IdentityState> get() = transport().identity

    override suspend fun readOwner(workId: String): OwnerWorkDetail? {
        val session = transport()
        session.load()
        val current = session.identity.value
        val account = current.accountId ?: return null
        // The session moved or is being checked: no answer about the work, so nothing is refused.
        fun unsettled() = ReadingRequestException(ReadingFailure.UNAVAILABLE)
        val owner = if (current.confirmedAccountId == account) current else {
            session.checkIdentity().await()?.takeIf { it.confirmed && it.state.accountId == account }?.state ?: throw unsettled()
        }
        fun isCurrent(): Boolean = session.identity.value.let { it.confirmedAccountId == account && it.revision == owner.revision }
        val work = try {
            session.authorized { api, credential, accountId ->
                if (accountId != account || !isCurrent()) return@authorized null
                api.work(workId, credential)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SessionRequired) {
            throw unsettled()
        } catch (error: Exception) {
            if (!isCurrent()) throw unsettled()
            throw error.asReadingFailure()
        } ?: throw unsettled()
        if (!isCurrent()) throw unsettled()
        return if (work.authorId == account && work.canEdit) OwnerWorkDetail(work, owner.revision) else null
    }

    override fun known(workId: String): UserWork? = known.get(workId)

    override suspend fun stored(workId: String): UserWork? = snapshots().readWork(workId)

    override suspend fun store(work: UserWork) {
        if (work.canEdit) return
        known.record(work)
        snapshots().writeWork(work)
    }

    override suspend fun forget(workId: String) {
        known.forget(workId)
        snapshots().removeWork(workId)
    }

    override suspend fun recordOpened(workId: String): Boolean =
        history().record(ContentTarget(ContentTargetType.WORK, workId))

    override val currentFeedLayout: FeedLayout? get() = preferences().latest?.effectiveFeedLayout

    override val feedLayout: Flow<FeedLayout>
        get() = preferences().preferences.map { it.effectiveFeedLayout }.distinctUntilChanged()
}

/** The work Detail reads and stores, as a lazy handle: nothing is built until a work Detail opens. */
val LocalWorkDetailSources = staticCompositionLocalOf<Lazy<WorkDetailSources>?> { null }
