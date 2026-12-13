package com.artvenn.app.discussion

import androidx.lifecycle.viewModelScope
import com.artvenn.model.ProposeThreadCommand
import com.artvenn.model.ThreadPage
import com.artvenn.model.ThreadReadResult
import com.artvenn.model.ThreadStatus
import com.artvenn.model.ThreadSummary
import com.artvenn.model.WorkPage
import com.artvenn.network.PublicApiFailure
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ThreadOpeningTest {
    private class Sources(scope: CoroutineScope) : ThreadSources {
        private val account = "user-" + "a".repeat(32)
        override val identity = MutableStateFlow(IdentityState(account, null, IdentityStatus.CONFIRMED, 1, 2))
        override val visibility = MutableStateFlow(1L)
        private val date = "2026-12-01T00:00:00Z"
        val row = ThreadSummary("thread-" + "a".repeat(32), "合成标题", "", emptyList(), ThreadStatus.OPEN,
            1.0, 0, date, date, true)
        private val page = ThreadPage(listOf(row), 1, 1, 22, 1, date)
        override val firstPage = ThreadFirstPage(scope, identity, visibility, { page })
        var receipts = 0
        var posts = 0
        val detail = CompletableDeferred<ThreadSummary>()
        override suspend fun list(reader: DiscussionReader, page: Long, anchor: String?) = this.page
        override suspend fun thread(reader: DiscussionReader, threadId: String) = detail.await()
        override suspend fun posts(reader: DiscussionReader, threadId: String, page: Long): WorkPage {
            posts++
            return WorkPage(emptyList(), 0, page, 20)
        }
        override suspend fun markRead(reader: DiscussionReader, threadId: String): ThreadReadResult {
            receipts++
            return ThreadReadResult(date)
        }
        override suspend fun propose(reader: DiscussionReader, request: ProposeThreadCommand) = error("Unexpected write")
    }

    @Test
    fun parallelPostsAndTitlePreviewWaitForLiveDetailBeforePublishingOrMarkingRead() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            for (refused in listOf(false, true)) {
                val sources = Sources(backgroundScope)
                val reader = sources.identity.value.discussionReader()
                sources.firstPage.prepare(reader)
                val model = ThreadTopicModel(sources, readsFeed = false)
                model.setActive(true)
                model.openThread(sources.row.id)
                runCurrent()
                assertEquals(sources.row.title, model.state.value.previewTitle)
                assertNull(model.state.value.detail)
                assertNull(model.state.value.posts)
                assertEquals(1, sources.posts)
                assertEquals(0, sources.receipts)
                if (refused) sources.detail.completeExceptionally(PublicApiFailure(410, null))
                else sources.detail.complete(sources.row.copy(title = "新标题"))
                runCurrent()
                assertNull(model.state.value.previewTitle)
                if (refused) {
                    assertEquals(ThreadDetailIssue.MISSING, model.state.value.detailIssue)
                    assertNull(model.state.value.posts)
                    assertNull(sources.firstPage.peek(reader))
                    sources.firstPage.select(reader, 1L, sources.row)
                    assertNull(sources.firstPage.title(reader, sources.row.id))
                    assertEquals(0, sources.receipts)
                } else {
                    assertEquals("新标题", model.state.value.detail?.title)
                    assertEquals(0, model.state.value.posts?.items?.size)
                    assertEquals(1, sources.receipts)
                }
                model.viewModelScope.cancel()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }
}
