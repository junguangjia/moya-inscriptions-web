package com.artvenn.app.discussion

import com.artvenn.app.messages.DraftWrite
import com.artvenn.app.messages.LocalInbox
import com.artvenn.app.messages.UnsentText
import com.artvenn.model.DiscussionTarget
import com.artvenn.model.MentionReference
import com.artvenn.model.RequestIdentity
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Only editor input. Names come from the currently visible page, never a previous reader's copy. */
@Serializable
internal class DiscussionInput(
    val text: String,
    val mentions: List<MentionReference> = emptyList(),
    val rootId: String? = null,
    val replyId: String? = null,
    val requestId: String? = null,
) {
    init {
        require(text.length <= DISCUSSION_BODY_LIMIT && mentions.size <= DISCUSSION_MENTION_LIMIT)
        require(remapDiscussionMentions(mentions, emptyList(), text) == mentions)
        require(replyId == null || rootId != null)
        require(requestId == null || RequestIdentity.isValid(requestId))
    }
}

internal enum class InputStatus {
    Loading, Unreadable, Ready, Saving, Warning, Full, Failed;

    val blocked: Boolean get() = this == Loading || this == Unreadable
    val unsaved: Boolean get() = this == Saving || this == Full || this == Failed
}

/**
 * Share the inbox's encrypted atomic files and account erasure. The prefix is outside the
 * grammar for a message peer. The application scope finishes the last edit after navigation.
 */
internal class DiscussionDraftStore(
    private val inbox: LocalInbox,
    private val scope: CoroutineScope,
) {
    private val queue = Mutex()

    // Order before dispatching so a visit opened immediately after Back sees the queued edit.
    private fun <T> ordered(fallback: T, action: suspend () -> T): Deferred<T> =
        scope.async(start = CoroutineStart.UNDISPATCHED) {
            queue.withLock {
                yield()
                try {
                    action()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    fallback
                }
            }
        }

    inner class Editor(private val account: String, target: DiscussionTarget) {
        private val key = "note-v1:" + requireNotNull(target.type.wire) + ":" + target.id
        private var opened = false
        private var previous: String? = null
        private val latest = AtomicLong()

        suspend fun open(): DiscussionInput? = ordered<DiscussionInput?>(null) {
            val read = inbox.readDraft(account, key) ?: return@ordered null
            check(read.value?.command == null)
            val encoded = read.value?.text
            val input = encoded?.let { Json.decodeFromString(DiscussionInput.serializer(), it) } ?: DiscussionInput("")
            previous = encoded
            opened = true
            input
        }.await()

        fun save(input: DiscussionInput, current: () -> Boolean): Deferred<DraftWrite> {
            val ticket = latest.incrementAndGet()
            return ordered(DraftWrite.Failed) {
                // A clear is an explicit erase or a confirmed submission. Complete it even
                // when the user immediately types the first character of a new note.
                if (!opened || (input.text.isNotEmpty() && ticket != latest.get()) || !current()) {
                    return@ordered DraftWrite.Failed
                }
                // Feed and detail can both retain a writer. Never overwrite a newer visit's
                // input or erase it when a late send from the older visit completes.
                val read = inbox.readDraft(account, key) ?: return@ordered DraftWrite.Failed
                if (read.value?.command != null || read.value?.text != previous) return@ordered DraftWrite.Failed
                val encoded = input.takeIf { it.text.isNotEmpty() }?.let {
                    Json.encodeToString(DiscussionInput.serializer(), it)
                }
                val result = inbox.writeDraft(account, key, UnsentText(encoded.orEmpty()), current)
                if (result.saved) previous = encoded
                result
            }
        }
    }
}
