package com.artvenn.app.feedback

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.publishing.PreparedPublishingPhoto
import com.artvenn.app.publishing.PublishingActor
import com.artvenn.app.publishing.PublishingSources
import com.artvenn.app.publishing.publishingActor
import com.artvenn.model.CreatePublishingSession
import com.artvenn.model.PublishingComponentRole
import com.artvenn.model.PublishingComponentState
import com.artvenn.model.PublishingHolder
import com.artvenn.model.PublishingMediaItem
import com.artvenn.model.PublishingMediaPurpose
import com.artvenn.model.PublishingMediaState
import com.artvenn.model.PublishingSession
import com.artvenn.model.PublishingSessionState
import com.artvenn.model.RegisterStandardImage
import com.artvenn.model.RequestIdentity
import com.artvenn.model.ResetPublishingComponent
import com.artvenn.network.PublicApiFailure
import com.artvenn.reading.account.IdentityState
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class StandardAttachmentUse(val purpose: PublishingMediaPurpose, val limit: Int) {
    FEEDBACK(PublishingMediaPurpose.FEEDBACK, 3),
    COMMENT(PublishingMediaPurpose.COMMENT, 6),
    CONTENT(PublishingMediaPurpose.CONTENT, 1),
    ;

    // The article save can outlive the picker. Its temporary hold may expire naturally,
    // but must never be actively discarded before a durable article reference exists.
    val discardOnClose: Boolean get() = this != CONTENT
}
private const val STANDARD_ATTACHMENT_BYTES = 10L * 1024 * 1024

internal enum class FeedbackPhotoStage { WAITING, TRANSFERRING, READY, RETRY }

internal data class FeedbackPhoto(
    val local: PreparedPublishingPhoto,
    val registerId: String = RequestIdentity.next(),
    val remoteId: String? = null,
    val attempt: String? = null,
    val reset: String? = null,
    val cancel: String? = null,
    val processingRetry: String? = null,
    val stage: FeedbackPhotoStage = FeedbackPhotoStage.WAITING,
) {
    override fun toString() = "FeedbackPhoto($stage)"
}

internal data class FeedbackPhotoState(
    val items: List<FeedbackPhoto> = emptyList(),
    val busy: Boolean = false,
    val failed: Boolean = false,
    val leaseProblem: Boolean = false,
) {
    fun readyIds(): List<String>? {
        if (busy || (items.isNotEmpty() && leaseProblem)) return null
        return items.map { row ->
            if (row.stage != FeedbackPhotoStage.READY || row.cancel != null) return null
            row.remoteId ?: return null
        }
    }

    /** Keep bytes, request identities and cancellation attempts available for an explicit retry. */
    fun interrupted(): FeedbackPhotoState = copy(
        busy = false, failed = true,
        items = items.map { photo ->
            if (photo.stage == FeedbackPhotoStage.TRANSFERRING) photo.copy(stage = FeedbackPhotoStage.RETRY) else photo
        },
    )
}

/** A picker result can precede foreground account confirmation. Never cross an owner revision. */
private suspend fun StateFlow<IdentityState>.awaitAttachmentOwner(actor: PublishingActor) {
    val settled = first { it.accountId != actor.id || it.revision != actor.revision || it.confirmedAccountId == actor.id }
    if (settled.publishingActor() != actor) throw CancellationException("Attachment account changed")
}

/** Uses a dedicated temporary Standard lease for this attachment use. */
internal class FeedbackPhotos(
    private val sources: PublishingSources,
    private val actor: PublishingActor,
    val use: StandardAttachmentUse = StandardAttachmentUse.FEEDBACK,
    contentLimit: Int = 1,
) : ViewModel() {
    private val limit = if (use == StandardAttachmentUse.CONTENT) contentLimit.coerceIn(1, 20) else use.limit
    private val store = checkNotNull(sources.temporaryPhotos)
    private val mutable = MutableStateFlow(FeedbackPhotoState())
    val state = mutable.asStateFlow()
    private var lease: PublishingSession? = null
    private var createId = RequestIdentity.next()
    private var heartbeat: Job? = null
    private var work: Job? = null
    private var picking = false
    private var contentConsumed = false
    private var confirmedContentKeys = emptyList<String>()
    private val contentReady = mutableMapOf<String, PublishingMediaItem>()
    private var lastCommentReceipt = 0L
    @Volatile
    private var closed = false

    init {
        viewModelScope.launch {
            sources.identity.collect { state ->
                if (state.accountId != actor.id || state.revision != actor.revision) close()
            }
        }
    }

    /** Only a picker started by this exact layer may enqueue URI grants. Nothing is persisted. */
    fun beginThreadPick(): Boolean {
        if (!isCurrent() || mutable.value.busy || mutable.value.items.size >= limit) return false
        if (use == StandardAttachmentUse.CONTENT && (contentConsumed || mutable.value.items.isNotEmpty())) return false
        picking = true
        mutable.value = mutable.value.copy(busy = true)
        return true
    }

    fun finishThreadPick(uris: List<Uri>) {
        if (!picking) return
        picking = false
        if (!ownsAccount()) return close()
        mutable.value = mutable.value.copy(busy = false)
        if (uris.isNotEmpty()) add(uris, awaitConfirmation = true)
    }

    fun add(uris: List<Uri>) = add(uris, awaitConfirmation = false)

    private fun add(uris: List<Uri>, awaitConfirmation: Boolean) {
        val available = limit - mutable.value.items.size
        if (available <= 0 || uris.isEmpty()) return
        run(awaitConfirmation) {
            if (use == StandardAttachmentUse.CONTENT) {
                prepareContent(uris, awaitConfirmation)
                return@run
            }
            var rejected = false
            var prepared = false
            for (uri in uris.distinct().take(available)) {
                if (awaitConfirmation) sources.identity.awaitAttachmentOwner(actor)
                val item = try {
                    withContext(NonCancellable) {
                        val local = store.preparePrivate(actor.id, uri, STANDARD_ATTACHMENT_BYTES)
                        if (!ownsAccount()) {
                            store.remove(actor.id, local.key)
                            throw CancellationException("Feedback account changed")
                        }
                        FeedbackPhoto(local)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    rejected = true
                    continue
                }
                mutable.value = mutable.value.copy(items = mutable.value.items + item)
                prepared = true
            }
            if (rejected) mutable.value = mutable.value.copy(failed = true)
            if (prepared) {
                if (awaitConfirmation) sources.identity.awaitAttachmentOwner(actor)
                transmitWaiting(leaseForWork())
            }
        }
    }

    /** One picker result, all or nothing. No lease or uploads until the reviewed selection is confirmed. */
    private suspend fun prepareContent(uris: List<Uri>, awaitConfirmation: Boolean) {
        check(mutable.value.items.isEmpty() && uris.size <= limit && uris.distinct().size == uris.size)
        if (awaitConfirmation) sources.identity.awaitAttachmentOwner(actor)
        val limits = sources.limits(actor)
        demandOwner()
        check(uris.size <= limits.maxItems)
        val staged = mutableListOf<FeedbackPhoto>()
        try {
            for (uri in uris) {
                if (awaitConfirmation) sources.identity.awaitAttachmentOwner(actor)
                demandOwner()
                withContext(NonCancellable) {
                    val local = store.preparePrivate(actor.id, uri, limits.standardComponentMaxBytes)
                    staged.add(FeedbackPhoto(local))
                }
                demandOwner()
            }
            check(staged.distinctBy { it.local.key }.size == uris.size)
            mutable.value = mutable.value.copy(items = staged.toList())
        } catch (failure: Exception) {
            withContext(NonCancellable) {
                for (item in staged) runCatching { store.remove(actor.id, item.local.key) }
            }
            throw failure
        }
    }

    fun confirmContentUpload() {
        if (use != StandardAttachmentUse.CONTENT || contentConsumed || !isCurrent() || mutable.value.busy) return
        val items = mutable.value.items
        if (items.isEmpty() || items.any { it.cancel != null }) return
        confirmedContentKeys = items.map { it.local.key }
        retry((items.firstOrNull { it.stage != FeedbackPhotoStage.READY } ?: items.first()).local.key)
    }

    /** Consume the complete confirmed selection once, in picker order, while its lease is live. */
    fun takeContentImages(): List<PublishingMediaItem>? {
        if (use != StandardAttachmentUse.CONTENT || confirmedContentKeys.isEmpty()) return null
        val ids = canSubmit() ?: return null
        if (ids.size != confirmedContentKeys.size || ids.distinct().size != ids.size) return null
        val media = confirmedContentKeys.map { contentReady[it] ?: return null }
        if (media.map { it.id } != ids) return null
        contentConsumed = true
        contentReady.clear()
        confirmedContentKeys = emptyList()
        return media
    }

    fun takeContentImage(): PublishingMediaItem? =
        if (mutable.value.items.size == 1) takeContentImages()?.singleOrNull() else null

    fun retry(key: String) {
        if (use == StandardAttachmentUse.CONTENT && (key !in confirmedContentKeys ||
            confirmedContentKeys != mutable.value.items.map { it.local.key })) return
        if (mutable.value.items.none { it.local.key == key && it.cancel == null }) return
        run {
            val active = leaseForWork()
            val selected = row(key)
            if (selected.stage != FeedbackPhotoStage.READY) transmit(active, key)
            // Replacing an expired lease invalidates all prior remote item IDs, not just this row.
            transmitWaiting(active)
        }
    }

    fun renew() {
        if (use == StandardAttachmentUse.CONTENT) return
        run {
            val active = leaseForWork(refresh = true)
            transmitWaiting(active)
        }
    }

    private suspend fun transmitWaiting(active: PublishingSession) {
        for (photo in mutable.value.items.filter { it.stage == FeedbackPhotoStage.WAITING && it.cancel == null }) {
            transmit(active, photo.local.key)
        }
    }

    suspend fun thumbnail(photo: FeedbackPhoto, maxEdge: Int = 192): Bitmap? = withContext(Dispatchers.IO) {
        if (!isCurrent()) return@withContext null
        val file = store.file(actor.id, photo.local.key)
        val sample = (maxOf(photo.local.width, photo.local.height) / maxEdge).coerceAtLeast(1)
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            .takeIf { isCurrent() }
    }

    fun remove(key: String) {
        if (mutable.value.items.none { it.local.key == key }) return
        run {
            val photo = row(key)
            if (photo.remoteId != null && lease?.isLive() == true) {
                val cancelId = photo.cancel ?: RequestIdentity.next()
                replace(photo.copy(cancel = cancelId))
                try {
                    sources.cancelItem(actor, photo.remoteId, cancelId)
                } catch (failure: PublicApiFailure) {
                    if (failure.status != 404) throw failure
                }
            }
            demandOwner()
            store.remove(actor.id, photo.local.key)
            mutable.value = mutable.value.copy(items = mutable.value.items.filterNot { it.local.key == key })
            if (mutable.value.items.isEmpty()) detachLease()
        }
    }

    fun confirmedFeedbackReceipt() = close()

    fun confirmedCommentReceipt(receipt: Long) {
        if (receipt <= lastCommentReceipt) return
        lastCommentReceipt = receipt
        releasePhotos(stop = false)
    }

    fun canSubmit(): List<String>? {
        if (!isCurrent()) return null
        if (mutable.value.items.isNotEmpty() && lease?.isLive() != true) {
            mutable.value = mutable.value.copy(leaseProblem = true)
            return null
        }
        return mutable.value.readyIds()
    }

    private suspend fun leaseForWork(refresh: Boolean = false): PublishingSession {
        val previous = lease
        if (previous != null && previous.isLive()) {
            if (refresh || mutable.value.leaseProblem) {
                return try {
                    sources.renewSession(actor, previous.id).also {
                        if (use == StandardAttachmentUse.CONTENT) check(it.id == previous.id)
                        setLease(it)
                    }
                } catch (failure: PublicApiFailure) {
                    if (failure.status !in listOf(404, 409, 410)) throw failure
                    recoverLease()
                }
            }
            return previous
        }
        if (previous != null) return recoverLease()
        return sources.createSession(actor, CreatePublishingSession(createId, null)).also(::setLease)
    }

    private suspend fun recoverLease(): PublishingSession {
        detachLease()
        contentReady.clear()
        // Register fresh IDs only after a lease is known unusable. The photo bytes stay immutable.
        val previous = mutable.value.items
        for (removed in previous.filter { it.cancel != null }) store.remove(actor.id, removed.local.key)
        mutable.value = mutable.value.copy(items = previous.filter { it.cancel == null }.map { FeedbackPhoto(it.local) })
        return sources.createSession(actor, CreatePublishingSession(createId, null)).also(::setLease)
    }

    private fun setLease(value: PublishingSession) {
        demandOwner()
        check(value.workId == null && value.isLive())
        lease = value
        mutable.value = mutable.value.copy(leaseProblem = false)
        if (heartbeat?.isActive != true) {
            heartbeat = viewModelScope.launch {
                while (ownsAccount()) {
                    val current = lease ?: break
                    delay(feedbackHeartbeatDelayMillis(current.leaseExpiresAt, Instant.now()))
                    if (lease?.id != current.id) continue
                    while (ownsAccount() && !isCurrent()) delay(250)
                    if (!isCurrent() || lease?.id != current.id) continue
                    try {
                        val renewed = sources.renewSession(actor, current.id)
                        if (isCurrent() && lease?.id == current.id) {
                            check(renewed.workId == null && renewed.isLive())
                            if (use == StandardAttachmentUse.CONTENT) check(renewed.id == current.id)
                            lease = renewed
                            mutable.value = mutable.value.copy(leaseProblem = false)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        if (isCurrent()) mutable.value = mutable.value.copy(leaseProblem = true)
                        break
                    }
                }
            }
        }
    }

    private suspend fun transmit(session: PublishingSession, key: String) {
        var photo = row(key).copy(stage = FeedbackPhotoStage.TRANSFERRING)
        replace(photo)
        try {
            val local = photo.local
            var item = photo.remoteId?.let { sources.item(actor, it) }
                ?: sources.registerImage(actor, photo.registerForAttachment(session.id, use))
            if (use == StandardAttachmentUse.CONTENT && photo.remoteId != null) check(item.id == photo.remoteId)
            photo = photo.copy(remoteId = item.id)
            replace(photo)
            var still = item.still(local.length)
            if (still.state == PublishingComponentState.RECEIVING) {
                val previous = checkNotNull(photo.attempt)
                val reset = photo.reset ?: RequestIdentity.next()
                photo = photo.copy(reset = reset)
                replace(photo)
                sources.resetStill(actor, item.id, ResetPublishingComponent(reset, previous))
                item = sources.item(actor, item.id)
                still = item.still(local.length)
            }
            if (still.state == PublishingComponentState.AWAITING) {
                val prepared = store.file(actor.id, local.key)
                val attempt = RequestIdentity.next()
                check(prepared.isFile && prepared.length() == local.length)
                photo = photo.copy(attempt = attempt, reset = null)
                replace(photo)
                val confirmed = sources.uploadStill(
                    actor, still.id, attempt, local.length, prepared::inputStream, {},
                )
                check(confirmed.sha256 == local.digest && confirmed.item.id == item.id)
                item = confirmed.item
            } else if (item.state == PublishingMediaState.FAILED) {
                val retryId = photo.processingRetry ?: RequestIdentity.next()
                photo = photo.copy(processingRetry = retryId)
                replace(photo)
                item = sources.retryItemProcessing(actor, item.id, retryId).item
                check(item.id == photo.remoteId)
            }
            repeat(30) {
                item.still(local.length)
                when (item.state) {
                    PublishingMediaState.READY -> {
                        check(item.still(local.length).state == PublishingComponentState.VERIFIED)
                        if (use == StandardAttachmentUse.CONTENT) {
                            check(item.id == photo.remoteId && item.media != null && item.presentation != null)
                            demandOwner()
                            check(lease?.id == session.id)
                            check(contentReady.none { (other, media) -> other != key && media.id == item.id })
                            contentReady[key] = item
                        }
                        replace(photo.copy(stage = FeedbackPhotoStage.READY))
                        return
                    }
                    PublishingMediaState.PROCESSING, PublishingMediaState.AWAITING_UPLOAD -> {
                        delay(1_000)
                        demandOwner()
                        item = sources.itemProgress(actor, item.id).item
                        check(item.id == photo.remoteId)
                    }
                    else -> error("Feedback image could not be prepared")
                }
            }
            error("Feedback image is still processing")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            replace(row(key).copy(stage = FeedbackPhotoStage.RETRY))
            throw failure
        }
    }

    private fun run(awaitConfirmation: Boolean = false, task: suspend () -> Unit) {
        if (!ownsAccount() || (!awaitConfirmation && !isCurrent()) || mutable.value.busy) return
        mutable.value = mutable.value.copy(busy = true, failed = false)
        work = viewModelScope.launch {
            try {
                task()
            } catch (cancelled: CancellationException) {
                if (ownsAccount() && mutable.value.busy) mutable.value = mutable.value.interrupted()
                throw cancelled
            } catch (failure: Exception) {
                val status = (failure as? PublicApiFailure)?.status
                if (ownsAccount()) mutable.value = mutable.value.interrupted().copy(
                    leaseProblem = mutable.value.leaseProblem || status == 410 || lease?.isLive() == false,
                )
            } finally {
                if (ownsAccount() && mutable.value.busy) mutable.value = mutable.value.copy(busy = false)
            }
        }
    }

    private suspend fun detachLease() {
        heartbeat?.cancel()
        heartbeat = null
        val previous = lease
        lease = null
        createId = RequestIdentity.next()
        if (use.discardOnClose && previous != null && isCurrent()) {
            try {
                sources.discardSession(actor, previous.id, RequestIdentity.next())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The temporary Backend lease expires without use.
            }
        }
    }

    private fun close() = releasePhotos(stop = true)

    private fun releasePhotos(stop: Boolean) {
        if (closed) return
        val wasCurrent = isCurrent()
        if (stop) closed = true
        picking = false
        confirmedContentKeys = emptyList()
        contentReady.clear()
        val running = work
        running?.cancel()
        heartbeat?.cancel()
        heartbeat = null
        val cleanup = mutable.value.items
        val detached = lease
        lease = null
        createId = RequestIdentity.next()
        mutable.value = FeedbackPhotoState()
        CoroutineScope(Dispatchers.IO).launch {
            running?.join()
            for (photo in cleanup) runCatching { store.remove(actor.id, photo.local.key) }
            if (use.discardOnClose && wasCurrent && detached != null && sources.identity.value.publishingActor() == actor) {
                runCatching { sources.discardSession(actor, detached.id, RequestIdentity.next()) }
            }
        }
    }

    override fun onCleared() = close()

    private fun row(key: String) = mutable.value.items.first { it.local.key == key }

    private fun replace(photo: FeedbackPhoto) {
        demandOwner()
        mutable.value = mutable.value.copy(items = mutable.value.items.map { if (it.local.key == photo.local.key) photo else it })
    }

    private fun demandOwner() {
        if (!isCurrent()) throw CancellationException("Feedback account changed")
    }

    private fun ownsAccount(): Boolean {
        val current = sources.identity.value
        return !closed && current.accountId == actor.id && current.revision == actor.revision
    }

    private fun isCurrent() = !closed && sources.identity.value.publishingActor() == actor
}

private fun PublishingMediaItem.still(length: Long) =
    components.single().also { check(it.role == PublishingComponentRole.STILL && it.byteSize == length) }

private fun PublishingSession.isLive(): Boolean =
    state == PublishingSessionState.ACTIVE && OffsetDateTime.parse(leaseExpiresAt).toInstant().isAfter(Instant.now())

internal fun feedbackHeartbeatDelayMillis(expiresAt: String, now: Instant): Long =
    (Duration.between(now, OffsetDateTime.parse(expiresAt).toInstant()).toMillis() / 2).coerceIn(250L, 600_000L)

internal fun FeedbackPhoto.registerForAttachment(
    sessionId: String,
    use: StandardAttachmentUse = StandardAttachmentUse.FEEDBACK,
): RegisterStandardImage = RegisterStandardImage(
    registerId, PublishingHolder(sessionId = sessionId), local.length, requireNotNull(local.contentType),
    requireNotNull(local.outcome), use.purpose,
)
