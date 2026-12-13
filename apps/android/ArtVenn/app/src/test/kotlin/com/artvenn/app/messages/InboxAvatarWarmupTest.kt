package com.artvenn.app.messages

import com.artvenn.app.data.FakeCommunitySources
import com.artvenn.app.data.PostReads
import com.artvenn.app.data.authorId
import com.artvenn.app.data.profile
import com.artvenn.model.DirectConversation
import com.artvenn.model.DirectConversationPage
import com.artvenn.model.DirectConversationParticipant
import com.artvenn.model.DirectConversationState
import com.artvenn.model.DirectMessageSendRefusal
import com.artvenn.model.ProfileMedia
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class InboxAvatarWarmupTest {
    private val actor = MessageActor(authorId('a'), 1L)

    private fun row(id: Char) = DirectConversation(
        "dm-" + id.toString().repeat(32), DirectConversationParticipant(authorId(id), "合成读者", true),
        DirectConversationState.ACTIVE, true, null, null, 0, false, false, 0, "2026-12-01T00:00:00Z",
    )

    @Test
    fun firstFourEligibleAuthorsShareVisibleReadsAndOnlyTwoRunAtOnce() = runTest {
        val gate = CompletableDeferred<Unit>()
        val source = FakeCommunitySources().apply { authorGate = gate }
        val reads = PostReads(source, backgroundScope)
        val warmer = InboxAvatarWarmup(lazyOf(reads)) { error("No avatars to fetch") }
        val page = DirectConversationPage(
            listOf(
                row('7').copy(hidden = true),
                row('8').copy(sendRefusal = DirectMessageSendRefusal.BLOCKED),
                row('9').let { it.copy(participant = it.participant.copy(available = false)) },
                row('1'), row('1'), row('2'), row('3'), row('4'), row('5'),
            ), null,
        )
        val task = checkNotNull(warmer.start(backgroundScope, actor, page) { true })
        runCurrent()
        reads.readAuthor(authorId('1'))
        runCurrent()
        assertEquals(listOf(authorId('1'), authorId('2')), source.authorRequests)
        gate.complete(Unit)
        runCurrent()
        task.join()
        assertEquals("1234".map(::authorId), source.authorRequests)
    }

    @Test
    fun latePublicProfileDoesNotStartAnImageOrAnotherLookupForAReaderThatLeft() = runTest {
        val gate = CompletableDeferred<Unit>()
        val source = FakeCommunitySources().apply {
            authorGate = gate
            profiles[authorId('1')] = profile(authorId('1'), avatar = ProfileMedia("a", "/api/community/media/a", 512, 512))
        }
        var current = true
        val warmer = InboxAvatarWarmup(lazyOf(PostReads(source, backgroundScope))) { error("Reader left") }
        val page = DirectConversationPage(listOf(row('1'), row('2'), row('3')), null)
        val task = checkNotNull(warmer.start(backgroundScope, actor, page) { current })
        runCurrent()
        current = false
        gate.complete(Unit)
        runCurrent()
        task.join()
        assertEquals(2, source.authorRequests.size)
        assertNull(warmer.start(backgroundScope, actor, page) { current })
    }
}
