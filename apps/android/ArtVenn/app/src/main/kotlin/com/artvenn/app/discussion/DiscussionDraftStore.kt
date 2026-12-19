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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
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
    /** [Conflict]: another visit of the target changed the stored draft; it is opened again. */
    Loading, Unreadable, Ready, Saving, Warning, Full, Failed, Conflict;

    val blocked: Boolean get() = this == Loading || this == Unreadable || this == Conflict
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

    // Any later save, visit or exit ends a settling keystroke save at once.
    private val activity = MutableStateFlow(0L)

    private fun nudge(): Long = activity.updateAndGet { it + 1 }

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

    private fun key(target: DiscussionTarget) = "note-v1:" + requireNotNull(target.type.wire) + ":" + target.id

    /**
     * Deletes [target]'s stored draft only while it cannot be read, its note included (what
     * [Editor.open] reports as unreadable), after the reader confirmed; a readable note or any
     * pending command is never discarded this way.
     */
    suspend fun discardUnreadable(account: String, target: DiscussionTarget): Boolean {
        nudge()
        return ordered(false) {
            inbox.discardUnreadableDraft(account, key(target)) { stored ->
                stored.command == null && runCatching { Json.decodeFromString(DiscussionInput.serializer(), stored.text) }.isFailure
            }
        }.await()
    }

    inner class Editor(private val account: String, target: DiscussionTarget) {
        private val key = key(target)
        private var opened = false
        private var previous: String? = null
        private val latest = AtomicLong()

        suspend fun open(): DiscussionInput? {
            nudge() // A settling save of any visit lands before this read.
            return ordered<DiscussionInput?>(null) {
                val read = inbox.readDraft(account, key) ?: return@ordered null
                check(read.value?.command == null)
                val encoded = read.value?.text
                val input = encoded?.let { Json.decodeFromString(DiscussionInput.serializer(), it) } ?: DiscussionInput("")
                previous = encoded
                opened = true
                input
            }.await()
        }

        /** Write a settling keystroke save now, for example when the reader leaves. */
        fun flush() {
            nudge()
        }

        /**
         * A [settle] save waits up to [SETTLE_MS] in order, so continuous typing writes once per
         * pause. A newer save supersedes it; a visit, exit or any explicit save writes it at once.
         */
        fun save(input: DiscussionInput, settle: Boolean = false, current: () -> Boolean): Deferred<DraftWrite> {
            val ticket = latest.incrementAndGet()
            val seen = nudge()
            return ordered(DraftWrite.Failed) {
                if (settle) withTimeoutOrNull(SETTLE_MS) { activity.first { it != seen } }
                // A clear is an explicit erase or a confirmed submission. Complete it even
                // when the user immediately types the first character of a new note.
                if (!opened || (input.text.isNotEmpty() && ticket != latest.get()) || !current()) {
                    return@ordered DraftWrite.Failed
                }
                val expected = previous
                val encoded = input.takeIf { it.text.isNotEmpty() }?.let {
                    Json.encodeToString(DiscussionInput.serializer(), it)
                }
                // Feed and detail can both retain a writer. Never overwrite a newer visit's
                // input or erase it when a late send from the older visit completes.
                val result = inbox.writeDraft(
                    account, key, UnsentText(encoded.orEmpty()), { it?.command == null && it?.text == expected }, current,
                )
                if (result.saved) previous = encoded
                result
            }
        }
    }

    private companion object {
        const val SETTLE_MS = 250L
    }
}
