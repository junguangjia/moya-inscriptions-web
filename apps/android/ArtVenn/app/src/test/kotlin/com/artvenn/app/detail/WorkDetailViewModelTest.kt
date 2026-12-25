package com.artvenn.app.detail

import com.artvenn.app.data.OwnerWorkDetail
import com.artvenn.app.data.WorkDetailChange
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.WorkDetailFailure
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The work Detail's states, kept copies and history (N05, N12) through its ViewModel, on fake
 * sources, against apps/web/features/authors/work-detail.test.tsx ("keeps the work its read
 * returned for the next open", "forgets the work when the account may not read it, and keeps it
 * after a transport failure", "records no history while the work is provisional, and exactly once
 * after its read confirms it") and preview-catalog-detail-overlay.test.tsx ("opens a known work at
 * once and confirms it in place", "keeps the known work, still provisional, after %s while it is
 * still held", "shows the read's unavailable answer once that read forgot the work", "shows
 * not-found when the read answers 404 after the known work").
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WorkDetailViewModelTest {
    private fun TestScope.model(sources: FakeWorkDetailSources, id: String = WORK_ID, onHistoryRefused: () -> Unit = {}) =
        WorkDetailViewModel(id, sources, CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob()), onHistoryRefused)

    private fun WorkDetailViewModel.loaded() = (state.value as WorkDetailUiState.Loaded).detail

    @Test
    fun withoutAKeptCopyTheSkeletonShowsThenTheWorkIsShownKeptAndRecorded() = runTest {
        val sources = FakeWorkDetailSources().apply {
            answers += WorkAnswer.Value(detailWork())
            gate = CompletableDeferred()
        }
        val model = model(sources)
        assertEquals(WorkDetailUiState.Opening, model.state.value)
        runCurrent()
        assertEquals(WorkDetailUiState.Loading, model.state.value)
        sources.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals("春日临帖", model.loaded().title)
        assertFalse(model.loaded().provisional)
        assertEquals(listOf(WORK_ID), sources.reads)
        assertEquals(listOf(WORK_ID), sources.writes.map { it.id })
        assertEquals(listOf(WORK_ID), sources.recorded)
    }

    @Test
    fun aKnownWorkOpensAtOnceProvisionallyAndItsReadConfirmsItInPlace() = runTest {
        val sources = FakeWorkDetailSources(knownWork = detailWork(title = "已知标题")).apply {
            answers += WorkAnswer.Value(detailWork(title = "确认标题"))
            gate = CompletableDeferred()
        }
        val model = model(sources)
        // No Opening frame: the known work is the first state.
        assertEquals("已知标题", model.loaded().title)
        assertTrue(model.loaded().provisional)
        runCurrent()
        assertTrue(sources.recorded.isEmpty())
        sources.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals("确认标题", model.loaded().title)
        assertFalse(model.loaded().provisional)
        assertEquals(1, sources.reads.size)
        assertEquals(listOf(WORK_ID), sources.recorded)
    }

    @Test
    fun aStoredWorkRendersAtOnceAndTheRefreshReplacesIt() = runTest {
        val sources = FakeWorkDetailSources(storedWork = detailWork(title = "缓存标题")).apply {
            answers += WorkAnswer.Value(detailWork(title = "刷新标题"))
            gate = CompletableDeferred()
        }
        val model = model(sources)
        runCurrent()
        assertEquals("缓存标题", model.loaded().title)
        assertTrue(model.loaded().provisional)
        sources.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals("刷新标题", model.loaded().title)
        assertEquals("刷新标题", sources.storedWork?.title)
    }

    @Test
    fun aReadThatMayNotShowTheWorkForgetsItAndReplacesTheKeptCopy() = runTest {
        val cases = listOf(
            WorkAnswer.Failure(ReadingFailure.NOT_FOUND, 404) to WorkDetailFailure.NOT_FOUND,
            WorkAnswer.Failure(ReadingFailure.UNAVAILABLE, 401) to WorkDetailFailure.UNAVAILABLE,
            WorkAnswer.Failure(ReadingFailure.UNAVAILABLE, 403) to WorkDetailFailure.UNAVAILABLE,
        )
        for ((answer, expected) in cases) {
            for (known in listOf(true, false)) {
                val sources = FakeWorkDetailSources().apply {
                    if (known) knownWork = detailWork() else storedWork = detailWork()
                    answers += answer
                }
                val model = model(sources)
                advanceUntilIdle()
                assertEquals(answer.toString(), WorkDetailUiState.Failed(expected), model.state.value)
                assertEquals(listOf(WORK_ID), sources.forgotten)
                assertEquals(listOf(WORK_ID), sources.refused)
                assertTrue(sources.recorded.isEmpty())
            }
        }
    }

    @Test
    fun anyOtherFailureKeepsTheShownCopyProvisionalAndRecordsNothing() = runTest {
        val answers = listOf(
            WorkAnswer.Failure(ReadingFailure.UNAVAILABLE, 503),
            WorkAnswer.Failure(ReadingFailure.UNEXPECTED, 500),
            WorkAnswer.Failure(ReadingFailure.NETWORK),
            WorkAnswer.Failure(ReadingFailure.INVALID_RESPONSE),
            WorkAnswer.Failure(ReadingFailure.CONFLICT, 409),
            // A 200 for another work.
            WorkAnswer.Value(detailWork(id = "work-" + "e".repeat(32))),
        )
        for (answer in answers) {
            val sources = FakeWorkDetailSources(storedWork = detailWork()).apply { this.answers += answer }
            val model = model(sources)
            advanceUntilIdle()
            assertEquals(answer.toString(), "春日临帖", model.loaded().title)
            assertTrue(model.loaded().provisional)
            assertTrue(sources.forgotten.isEmpty())
            assertTrue(sources.writes.isEmpty())
            assertTrue(sources.recorded.isEmpty())
            // Nothing retries on its own.
            assertEquals(1, sources.reads.size)
        }
    }

    @Test
    fun failuresWithoutAKeptCopyShowNotFoundOrUnavailable() = runTest {
        val cases = listOf(
            WorkAnswer.Failure(ReadingFailure.NOT_FOUND, 404) to WorkDetailFailure.NOT_FOUND,
            WorkAnswer.Failure(ReadingFailure.UNAVAILABLE, 401) to WorkDetailFailure.UNAVAILABLE,
            WorkAnswer.Failure(ReadingFailure.UNAVAILABLE, 403) to WorkDetailFailure.UNAVAILABLE,
            WorkAnswer.Failure(ReadingFailure.UNAVAILABLE, 503) to WorkDetailFailure.UNAVAILABLE,
            WorkAnswer.Failure(ReadingFailure.UNEXPECTED, 500) to WorkDetailFailure.UNAVAILABLE,
            WorkAnswer.Failure(ReadingFailure.NETWORK) to WorkDetailFailure.UNAVAILABLE,
            WorkAnswer.Failure(ReadingFailure.INVALID_RESPONSE) to WorkDetailFailure.UNAVAILABLE,
            WorkAnswer.Value(detailWork(id = "work-" + "e".repeat(32))) to WorkDetailFailure.UNAVAILABLE,
        )
        for ((answer, expected) in cases) {
            val sources = FakeWorkDetailSources().apply { answers += answer }
            val model = model(sources)
            advanceUntilIdle()
            assertEquals(answer.toString(), WorkDetailUiState.Failed(expected), model.state.value)
            assertEquals(1, sources.reads.size)
            assertTrue(sources.writes.isEmpty())
        }
    }

    @Test
    fun retryReadsTheWorkOncePerTapFromTheUnavailableStateOnly() = runTest {
        val sources = FakeWorkDetailSources().apply {
            answers += WorkAnswer.Failure(ReadingFailure.NETWORK)
            answers += WorkAnswer.Value(detailWork())
        }
        val model = model(sources)
        advanceUntilIdle()
        assertTrue((model.state.value as WorkDetailUiState.Failed).retryable)
        assertEquals(1, sources.reads.size)
        sources.gate = CompletableDeferred()
        model.retry()
        assertEquals(WorkDetailUiState.Loading, model.state.value)
        model.retry()
        runCurrent()
        sources.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(2, sources.reads.size)
        assertEquals("春日临帖", model.loaded().title)
        assertEquals(listOf(WORK_ID), sources.recorded)
        model.retry()
        advanceUntilIdle()
        assertEquals(2, sources.reads.size)

        val missing = FakeWorkDetailSources().apply { answers += WorkAnswer.Failure(ReadingFailure.NOT_FOUND, 404) }
        val gone = model(missing)
        advanceUntilIdle()
        assertFalse((gone.state.value as WorkDetailUiState.Failed).retryable)
        gone.retry()
        advanceUntilIdle()
        assertEquals(1, missing.reads.size)
    }

    @Test
    fun anIdThatCannotNameAWorkIsNotFoundWithoutARequest() = runTest {
        for (id in listOf("work-1", "catalog-one", "work-" + "C".repeat(32))) {
            val sources = FakeWorkDetailSources(knownWork = detailWork())
            val model = model(sources, id)
            advanceUntilIdle()
            assertEquals(WorkDetailUiState.Failed(WorkDetailFailure.NOT_FOUND), model.state.value)
            assertTrue(sources.reads.isEmpty())
        }
    }

    @Test
    fun aRefusedHistoryWriteIsNotMarkedRecordedAndSaysSo() = runTest {
        // work-detail.tsx: recordLocalHistory throws -> author.notify("浏览记录无法保存在本机").
        val sources = FakeWorkDetailSources().apply {
            answers += WorkAnswer.Value(detailWork())
            refuseHistory = true
        }
        var refusals = 0
        val model = model(sources, onHistoryRefused = { refusals++ })
        advanceUntilIdle()
        assertEquals("春日临帖", model.loaded().title)
        assertEquals(listOf(WORK_ID), sources.recordAttempts)
        assertTrue(sources.recorded.isEmpty())
        assertEquals(1, refusals)
    }

    @Test
    fun aKeptHistoryWriteSaysNothing() = runTest {
        val sources = FakeWorkDetailSources().apply { answers += WorkAnswer.Value(detailWork()) }
        var refusals = 0
        model(sources, onHistoryRefused = { refusals++ })
        advanceUntilIdle()
        assertEquals(listOf(WORK_ID), sources.recorded)
        assertEquals(0, refusals)
    }

    @Test
    fun aWorkThatIsNotAvailableShowsButIsNotRecorded() = runTest {
        val sources = FakeWorkDetailSources().apply { answers += WorkAnswer.Value(detailWork(available = false)) }
        val model = model(sources)
        advanceUntilIdle()
        assertFalse(model.loaded().available)
        assertTrue(sources.recorded.isEmpty())
    }

    @Test
    fun aConfirmedPrivateGridTapBypassesThePublicMissWithoutChangingOtherEntrances() = runTest {
        val reader = IdentityState(WORK_AUTHOR, null, IdentityStatus.CONFIRMED, revision = 4, sequence = 1)
        val sources = FakeWorkDetailSources(identity = MutableStateFlow(reader)).apply {
            ownerWork = OwnerWorkDetail(detailWork(title = "仅本人").copy(canEdit = true), reader.revision)
        }
        val context = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val owner = WorkDetailViewModel(WORK_ID, sources, context, preferOwner = true)
        advanceUntilIdle()
        assertTrue(sources.reads.isEmpty())
        assertEquals(listOf(WORK_ID), sources.ownerReads)
        assertEquals("仅本人", owner.loaded().title)
        assertTrue(sources.recorded.isEmpty())
        assertTrue(sources.writes.isEmpty())

        sources.answers += WorkAnswer.Value(detailWork(title = "公开版本"))
        val public = model(sources)
        advanceUntilIdle()
        assertEquals(listOf(WORK_ID), sources.reads)
        assertEquals("公开版本", public.loaded().title)
    }

    @Test
    fun aPrivateWorkStaysInTheOpenLayerAndDisappearsWhenTheSessionLeaves() = runTest {
        val reader = IdentityState(WORK_AUTHOR, null, IdentityStatus.CONFIRMED, revision = 4, sequence = 1)
        val privateWork = detailWork(title = "仅自己可见").copy(canEdit = true)
        val sources = FakeWorkDetailSources(knownWork = privateWork, identity = MutableStateFlow(reader)).apply {
            answers += WorkAnswer.Failure(ReadingFailure.NOT_FOUND, 404)
            ownerWork = OwnerWorkDetail(privateWork, reader.revision)
        }
        val model = model(sources)
        assertEquals(WorkDetailUiState.Opening, model.state.value)
        advanceUntilIdle()
        assertEquals("仅自己可见", model.loaded().title)
        assertEquals(listOf(WORK_ID), sources.forgotten)
        assertTrue(sources.writes.isEmpty())
        assertTrue(sources.recordAttempts.isEmpty())

        val guest = reader.copy(accountId = null, status = IdentityStatus.GUEST, revision = 5)
        sources.identity!!.value = guest
        assertEquals(WorkDetailUiState.Failed(WorkDetailFailure.NOT_FOUND), model.state.value.forReader(guest))
        runCurrent()
        assertEquals(WorkDetailUiState.Failed(WorkDetailFailure.NOT_FOUND), model.state.value)
    }

    @Test
    fun aLateOwnerReadCannotReappearAfterSwitchingAwayAndBack() = runTest {
        val reader = IdentityState(WORK_AUTHOR, null, IdentityStatus.CONFIRMED, revision = 4, sequence = 1)
        val sources = FakeWorkDetailSources(identity = MutableStateFlow(reader)).apply {
            answers += WorkAnswer.Failure(ReadingFailure.NOT_FOUND, 404)
            ownerWork = OwnerWorkDetail(detailWork(title = "原会话的私密资料").copy(canEdit = true), reader.revision)
            ownerGate = CompletableDeferred()
        }
        val model = model(sources)
        runCurrent()
        assertEquals(WorkDetailUiState.Loading, model.state.value)
        sources.identity!!.value = reader.copy(accountId = "user-" + "b".repeat(32), revision = 5)
        sources.identity!!.value = reader.copy(revision = 6)
        sources.ownerGate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(WorkDetailUiState.Failed(WorkDetailFailure.NOT_FOUND), model.state.value)
        assertTrue(sources.writes.isEmpty())
        assertTrue(sources.recordAttempts.isEmpty())
    }

    @Test
    fun anUnsettledSessionKeepsARetryAndOnlyAnExplicitOwnerMissRefusesTheWork() = runTest {
        val reader = IdentityState(WORK_AUTHOR, null, IdentityStatus.CONFIRMED, revision = 4, sequence = 1)
        val sources = FakeWorkDetailSources(identity = MutableStateFlow(reader)).apply {
            ownerFailure = ReadingRequestException(ReadingFailure.UNAVAILABLE)
        }
        val context = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val model = WorkDetailViewModel(WORK_ID, sources, context, preferOwner = true)
        advanceUntilIdle()
        assertTrue(sources.refused.isEmpty())
        assertEquals(WorkDetailUiState.Failed(WorkDetailFailure.UNAVAILABLE), model.state.value)
        assertTrue((model.state.value as WorkDetailUiState.Failed).retryable)

        // The retry reaches the owner read again, which now answers that the reader is not its author.
        sources.ownerFailure = null
        model.retry()
        advanceUntilIdle()
        assertEquals(listOf(WORK_ID, WORK_ID), sources.ownerReads)
        assertEquals(listOf(WORK_ID), sources.refused)
        assertEquals(WorkDetailUiState.Failed(WorkDetailFailure.NOT_FOUND), model.state.value)
    }

    @Test
    fun onlyTheMatchingWorkChangeRefreshesAnOpenOwnerDetail() = runTest {
        val reader = IdentityState(WORK_AUTHOR, null, IdentityStatus.CONFIRMED, revision = 4, sequence = 1)
        val sources = FakeWorkDetailSources(identity = MutableStateFlow(reader)).apply {
            answers += WorkAnswer.Failure(ReadingFailure.NOT_FOUND, 404)
            ownerWork = OwnerWorkDetail(detailWork(title = "旧私密版本").copy(canEdit = true), reader.revision)
        }
        val model = model(sources)
        advanceUntilIdle()
        assertEquals("旧私密版本", model.loaded().title)

        sources.ownerWork = OwnerWorkDetail(detailWork(title = "新私密版本").copy(canEdit = true), reader.revision)
        sources.workChanges.emit(WorkDetailChange("work-" + "b".repeat(32), WORK_AUTHOR, 4))
        sources.workChanges.emit(WorkDetailChange(WORK_ID, WORK_AUTHOR, 3))
        advanceUntilIdle()
        assertEquals("旧私密版本", model.loaded().title)
        assertEquals(listOf(WORK_ID), sources.ownerReads)

        sources.workChanges.emit(WorkDetailChange(WORK_ID, WORK_AUTHOR, 4))
        advanceUntilIdle()
        assertEquals("新私密版本", model.loaded().title)
        assertEquals(listOf(WORK_ID), sources.reads)
        assertEquals(listOf(WORK_ID, WORK_ID), sources.ownerReads)
        assertTrue(sources.writes.isEmpty())
        assertTrue(sources.recordAttempts.isEmpty())
    }

    @Test
    fun theCompositionFollowsTheFeedLayout() = runTest {
        val sources = FakeWorkDetailSources(layout = FeedLayout.DOUBLE).apply { answers += WorkAnswer.Value(detailWork()) }
        val model = model(sources)
        assertEquals(FeedLayout.DOUBLE, model.layout.value)
        sources.layouts.value = FeedLayout.SINGLE
        advanceUntilIdle()
        assertEquals(FeedLayout.SINGLE, model.layout.value)
    }
}
