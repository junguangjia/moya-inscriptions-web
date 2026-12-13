package com.artvenn.app.messages

import android.os.SystemClock
import com.artvenn.model.DirectConversationPage
import com.artvenn.reading.account.IdentityState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One short-lived inbox page. The preview contains message text, so it never enters
 * saved state or disk. Invalidate both the page and outstanding writes on account,
 * security check, block or product access changes. No timer when there is no page.
 */
internal class ConversationPreviews(
    private val scope: CoroutineScope,
    private val identity: StateFlow<IdentityState>,
    val revalidations: StateFlow<Long>,
    private val now: () -> Long = { SystemClock.elapsedRealtime() },
) {
    class Read(val actor: MessageActor, val sequence: Long, val revision: Long, val generation: Long)

    private var generation = 0L
    private var owner: Read? = null
    private var page: DirectConversationPage? = null
    private var storedAt = 0L
    private var expiry: Job? = null

    @Synchronized
    fun begin(actor: MessageActor) = Read(actor, identity.value.sequence, revalidations.value, ++generation)

    private fun matches(read: Read, state: IdentityState, revision: Long): Boolean =
        state.messageActor() == read.actor && state.sequence == read.sequence && revision == read.revision

    @Synchronized
    fun peek(actor: MessageActor): DirectConversationPage? {
        val read = owner ?: return null
        if (actor != read.actor || !matches(read, identity.value, revalidations.value) ||
            now() - storedAt !in 0L until TTL_MS
        ) return null
        return page
    }

    @Synchronized
    fun put(read: Read, value: DirectConversationPage) {
        if (generation != read.generation || !matches(read, identity.value, revalidations.value)) return
        expiry?.cancel()
        owner = read
        page = value
        storedAt = now()
        expiry = scope.launch {
            withTimeoutOrNull(TTL_MS) {
                combine(identity, revalidations) { state, revision -> matches(read, state, revision) }.first { !it }
            }
            synchronized(this@ConversationPreviews) {
                if (owner === read) {
                    page = null
                    owner = null
                }
            }
        }
    }

    @Synchronized
    fun clear() {
        generation++
        expiry?.cancel()
        expiry = null
        owner = null
        page = null
    }

    private companion object {
        const val TTL_MS = 10_000L
    }
}
