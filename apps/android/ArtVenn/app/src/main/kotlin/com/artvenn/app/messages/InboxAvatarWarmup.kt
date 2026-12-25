package com.artvenn.app.messages

import com.artvenn.app.data.PostAuthor
import com.artvenn.app.data.PostReads
import com.artvenn.app.media.ImagePipeline
import com.artvenn.model.DirectConversationPage
import com.artvenn.model.DirectMessageSendRefusal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/** Prepare only the leading inbox avatars. A real binding shares both the author ticket and Coil's request. */
internal class InboxAvatarWarmup(
    private val posts: Lazy<PostReads>,
    private val pipeline: (String) -> Lazy<ImagePipeline>,
) {
    private val slots = Semaphore(2)

    /** The leading eligible participant ids: the only part of a page a warm-up keeps. */
    fun participants(page: DirectConversationPage): List<String> = page.items.asSequence()
        .filter { !it.hidden && it.participant.available && it.sendRefusal != DirectMessageSendRefusal.BLOCKED }
        .map { it.participant.id }
        .distinct().take(4).toList()

    fun start(scope: CoroutineScope, actor: MessageActor, page: DirectConversationPage, current: () -> Boolean): Job? {
        // Never retain a conversation, participant name or private preview in a background job.
        val ids = participants(page)
        if (ids.isEmpty() || !current()) return null
        return scope.launch {
            for (id in ids) launch {
                slots.withPermit {
                    if (!current()) return@withPermit
                    val reads = posts.value
                    reads.readAuthor(id)
                    // A reset can invalidate the ticket without emitting a terminal author.
                    val result = withTimeoutOrNull(10_000) {
                        reads.author(id).first { it != PostAuthor.Pending }
                    }
                    val avatar = (result as? PostAuthor.Known)?.avatar ?: return@withPermit
                    currentCoroutineContext().ensureActive()
                    if (!current()) return@withPermit
                    val images = pipeline(actor.accountId).value
                    if (images.readerIdentity == actor.accountId && current()) images.prepareInboxAvatar(avatar)
                }
            }
        }
    }
}
