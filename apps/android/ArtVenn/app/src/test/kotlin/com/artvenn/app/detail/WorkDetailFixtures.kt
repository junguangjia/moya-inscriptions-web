package com.artvenn.app.detail

import com.artvenn.app.data.WorkDetailSources
import com.artvenn.app.data.OwnerWorkDetail
import com.artvenn.app.data.WorkDetailChange
import com.artvenn.model.UserWork
import com.artvenn.model.WorkAuthorship
import com.artvenn.model.WorkAuthorshipKind
import com.artvenn.model.WorkMedia
import com.artvenn.model.WorkMediaKind
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.account.IdentityState
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

// Synthetic work Detail fixtures (the Web test's `authorWork`, third-party fields only); no real
// records, media or network.

internal val WORK_AUTHOR = "user-" + "a".repeat(32)
internal val WORK_ID = "work-" + "c".repeat(32)

internal fun workMedia(n: Int, live: Boolean = false) = WorkMedia(
    id = "item-$n" + "d".repeat(27),
    src = "$MEDIA_ORIGIN/work-$n.png",
    width = 800,
    height = 600,
    kind = if (live) WorkMediaKind.LIVE else WorkMediaKind.STATIC,
    motionSrc = if (live) "$MEDIA_ORIGIN/work-$n-motion.mp4" else null,
)

internal fun detailWork(
    id: String = WORK_ID,
    title: String = "春日临帖",
    text: String = "正文",
    media: List<WorkMedia> = emptyList(),
    firstPublishedAt: String? = "2026-09-10T08:00:00.000Z",
    editedAt: String? = null,
    authorship: WorkAuthorship? = null,
    available: Boolean = true,
    authorStudioName: String? = null,
) = UserWork(
    id = id,
    authorId = WORK_AUTHOR,
    authorName = "临帖人",
    title = title,
    text = text,
    media = media,
    firstPublishedAt = firstPublishedAt,
    version = 1,
    canEdit = false,
    available = available,
    authorStudioName = authorStudioName,
    authorship = authorship,
    editedAt = editedAt,
)

internal val COPY_PRACTICE = WorkAuthorship(
    kind = WorkAuthorshipKind.COPY_PRACTICE,
    referenceTitle = "兰亭序",
    originalAuthor = "王羲之",
    sourceNote = "碑帖拓本",
)

/** A scripted answer of the fake work read. */
internal sealed interface WorkAnswer {
    data class Value(val work: UserWork) : WorkAnswer

    data class Failure(val failure: ReadingFailure, val status: Int? = null) : WorkAnswer
}

internal class FakeWorkDetailSources(
    var knownWork: UserWork? = null,
    var storedWork: UserWork? = null,
    layout: FeedLayout = FeedLayout.SINGLE,
    override val identity: MutableStateFlow<IdentityState>? = null,
) : WorkDetailSources {
    val answers = ArrayDeque<WorkAnswer>()
    val reads = CopyOnWriteArrayList<String>()
    val writes = CopyOnWriteArrayList<UserWork>()
    val forgotten = CopyOnWriteArrayList<String>()
    val refused = CopyOnWriteArrayList<String>()
    override suspend fun refused(workId: String) { refused += workId }
    val recorded = CopyOnWriteArrayList<String>()
    val layouts = MutableStateFlow(layout)
    override val workChanges = MutableSharedFlow<WorkDetailChange>()
    val ownerReads = CopyOnWriteArrayList<String>()
    var ownerWork: OwnerWorkDetail? = null
    var ownerGate: CompletableDeferred<Unit>? = null
    var ownerFailure: Exception? = null

    /** When set, a read waits for it, so a test can look at the state before the answer. */
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun read(workId: String): UserWork {
        reads += workId
        gate?.await()
        return when (val answer = answers.removeFirstOrNull() ?: WorkAnswer.Failure(ReadingFailure.NETWORK)) {
            is WorkAnswer.Value -> answer.work
            is WorkAnswer.Failure -> throw ReadingRequestException(answer.failure, answer.status)
        }
    }

    override suspend fun readOwner(workId: String): OwnerWorkDetail? {
        ownerReads += workId
        ownerGate?.await()
        ownerFailure?.let { throw it }
        return ownerWork
    }

    override fun known(workId: String): UserWork? = knownWork

    override suspend fun stored(workId: String): UserWork? = storedWork

    override suspend fun store(work: UserWork) {
        writes += work
        knownWork = work
        storedWork = work
    }

    override suspend fun forget(workId: String) {
        forgotten += workId
        knownWork = null
        storedWork = null
    }

    /** Every history write asked for, kept or refused. */
    val recordAttempts = CopyOnWriteArrayList<String>()

    /** When true, the device refuses every history write. */
    var refuseHistory = false

    override suspend fun recordOpened(workId: String): Boolean {
        recordAttempts += workId
        if (refuseHistory) return false
        recorded += workId
        return true
    }

    override val currentFeedLayout: FeedLayout get() = layouts.value

    override val feedLayout = layouts
}
