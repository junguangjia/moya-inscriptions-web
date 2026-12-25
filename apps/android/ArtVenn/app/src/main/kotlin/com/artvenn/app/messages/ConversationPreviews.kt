package com.artvenn.app.messages

import android.os.SystemClock
import com.artvenn.app.data.SessionRequired
import com.artvenn.model.DirectConversationPage
import com.artvenn.model.DirectMessagePage
import com.artvenn.network.PublicApiFailure
import com.artvenn.reading.account.IdentityState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** One foreground-only page of private summaries. Never store message data on disk. */
internal class ConversationPreviews(
    private val scope: CoroutineScope,
    private val identity: StateFlow<IdentityState>,
    val revalidations: StateFlow<Long>,
    private val foreground: () -> Boolean = { true },
    private val avatars: InboxAvatarWarmup? = null,
    private val now: () -> Long = { SystemClock.elapsedRealtime() },
) {
    class Read(val actor: MessageActor, val sequence: Long, val revision: Long, val generation: Long)
    private class Flight(val read: Read, val result: Deferred<Result<DirectConversationPage>>) {
        var readers = 0
    }

    private var generation = 0L
    private var owner: Read? = null
    private var page: DirectConversationPage? = null
    private var storedAt = 0L
    private var expiry: Job? = null
    private var avatarJob: Job? = null
    private var avatarRead: Read? = null
    private var avatarIds: List<String> = emptyList()
    private var flight: Flight? = null

    @Synchronized
    fun begin(actor: MessageActor) = Read(actor, identity.value.sequence, revalidations.value, ++generation)

    fun inForeground(): Boolean = foreground()

    private fun matches(read: Read, state: IdentityState, revision: Long): Boolean =
        foreground() && state.messageActor() == read.actor && state.sequence == read.sequence && revision == read.revision

    @Synchronized
    private fun current(read: Read) =
        generation == read.generation && matches(read, identity.value, revalidations.value)

    @Synchronized
    fun peek(actor: MessageActor, freshOnly: Boolean = false): DirectConversationPage? {
        val read = owner ?: return null
        val age = now() - storedAt
        if (actor != read.actor || !matches(read, identity.value, revalidations.value) ||
            age !in 0L until TTL_MS || (freshOnly && age >= FRESH_MS)
        ) return null
        return page
    }

    /** One in-flight GET, shared by the foreground warm-up and a real inbox visit. */
    suspend fun first(actor: MessageActor, fetch: suspend () -> DirectConversationPage): DirectConversationPage {
        val task = synchronized(this) {
            if (!foreground() || identity.value.messageActor() != actor) throw CancellationException("Inactive inbox")
            val existing = flight
            val next = if (existing != null && current(existing.read) && (existing.readers > 0 || !existing.result.isCompleted)) existing
            else {
                existing?.result?.cancel()
                val read = begin(actor)
                Flight(read, scope.async(start = CoroutineStart.LAZY) {
                    if (!current(read)) throw CancellationException("Inbox changed")
                    try {
                        val result = fetch()
                        currentCoroutineContext().ensureActive()
                        put(read, result)
                        Result.success(result)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        if (failure is SessionRequired || (failure is PublicApiFailure && failure.status in listOf(401, 403, 404, 410))) {
                            synchronized(this@ConversationPreviews) {
                                if (current(read)) discardPage()
                            }
                        }
                        Result.failure(failure)
                    }
                }).also { flight = it }
            }
            next.readers++
            next
        }
        try {
            val result = task.result.await()
            if (!current(task.read)) throw CancellationException("Inbox changed")
            return result.getOrThrow()
        } finally {
            release(task)
        }
    }

    @Synchronized
    private fun release(task: Flight) {
        if (--task.readers != 0 || flight !== task) return
        if (task.result.isCompleted) {
            flight = null
            return
        }
        // Opening the inbox disposes the warm-up before the new layer has a chance to join.
        scope.launch {
            delay(200)
            synchronized(this@ConversationPreviews) {
                if (flight === task && task.readers == 0) {
                    flight = null
                    generation++
                    task.result.cancel()
                }
            }
        }
    }

    @Synchronized
    fun put(read: Read, value: DirectConversationPage) {
        if (!current(read)) return
        expiry?.cancel()
        owner = read
        page = value
        storedAt = now()
        startAvatars(read, value)
        expiry = scope.launch {
            withTimeoutOrNull(TTL_MS) {
                combine(identity, revalidations) { state, revision -> matches(read, state, revision) }.first { !it }
            }
            synchronized(this@ConversationPreviews) {
                if (owner === read) discardPage()
            }
        }
    }

    /** A poll that shows the same leading participants to the same reader keeps the earlier warm-up. */
    private fun startAvatars(read: Read, value: DirectConversationPage) {
        val warmup = avatars ?: return
        val ids = warmup.participants(value)
        val started = avatarRead
        if (avatarJob != null && ids == avatarIds && started != null && started.sameReader(read)) return
        avatarJob?.cancel()
        avatarRead = read
        avatarIds = ids
        avatarJob = warmup.start(scope, read.actor, value) {
            synchronized(this@ConversationPreviews) {
                owner?.sameReader(read) == true && matches(read, identity.value, revalidations.value)
            }
        }
    }

    private fun Read.sameReader(other: Read) =
        actor == other.actor && sequence == other.sequence && revision == other.revision

    /** A confirmed withdrawal or permission change supersedes even a five-second-old inbox. */
    @Synchronized
    fun reconcile(actor: MessageActor, history: DirectMessagePage, latest: Boolean) {
        val row = peek(actor)?.items?.firstOrNull { it.id == history.conversation.id } ?: return
        if (row != history.conversation || (latest && !history.matchesSummary())) clear()
    }

    private fun discardPage() {
        avatarJob?.cancel()
        avatarJob = null
        avatarRead = null
        avatarIds = emptyList()
        expiry?.cancel()
        expiry = null
        owner = null
        page = null
    }

    @Synchronized
    fun clear() {
        generation++
        val old = flight
        flight = null
        old?.result?.cancel()
        discardPage()
    }

    private companion object {
        const val FRESH_MS = 5_000L
        const val TTL_MS = 60_000L
    }
}

/** The caller never receives message data and cannot trigger conversation reads or receipts. */
internal suspend fun MessageSources.prepareInbox(actor: MessageActor) {
    val cache = previews ?: return
    if (identity.value.messageActor() != actor || cache.peek(actor, freshOnly = true) != null) return
    try {
        cache.first(actor) { conversations(actor, null) }
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        // Speculative failure does not replace the next actual visit or change the visible UI.
    }
}
