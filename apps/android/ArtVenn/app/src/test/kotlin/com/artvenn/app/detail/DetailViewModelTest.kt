package com.artvenn.app.detail

import com.artvenn.reading.DetailFailure
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ReadingFailure
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Catalog Detail's states and cache rules (M22, M28, M33) through its ViewModel, on fake sources. */
@OptIn(ExperimentalCoroutinesApi::class)
class DetailViewModelTest {
    private fun TestScope.model(sources: FakeDetailSources, id: String = "catalog-complete", onHistoryRefused: () -> Unit = {}) =
        DetailViewModel(id, sources, CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob()), onHistoryRefused)

    private fun DetailViewModel.loaded() = (state.value as DetailUiState.Loaded).detail

    @Test
    fun withoutAStoredCopyTheSkeletonShowsThenTheRecordIsShownAndStored() = runTest {
        val sources = FakeDetailSources().apply {
            answers += DetailAnswer.Value(completeDetail())
            gate = CompletableDeferred()
        }
        val model = model(sources)
        assertEquals(DetailUiState.Opening, model.state.value)
        runCurrent()
        assertEquals(DetailUiState.Loading, model.state.value)
        sources.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals("完整详情", model.loaded().title)
        assertEquals(listOf("catalog-complete"), sources.reads)
        assertEquals(listOf("catalog-complete"), sources.writes.map { it.id })
    }

    @Test
    fun aStoredDetailRendersAtOnceAndTheRefreshReplacesIt() = runTest {
        val sources = FakeDetailSources(storedDetail = completeDetail().copy(title = "缓存标题")).apply {
            answers += DetailAnswer.Value(completeDetail().copy(title = "刷新标题"))
            gate = CompletableDeferred()
        }
        val model = model(sources)
        runCurrent()
        // The stored copy is on screen before the read answers.
        assertEquals("缓存标题", model.loaded().title)
        sources.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals("刷新标题", model.loaded().title)
        assertEquals("刷新标题", sources.storedDetail?.title)
    }

    @Test
    fun aRefreshThatAnswers404ReplacesTheStoredDetailWithNotFound() = runTest {
        val sources = FakeDetailSources(storedDetail = completeDetail()).apply {
            answers += DetailAnswer.Failure(ReadingFailure.NOT_FOUND, 404)
        }
        val model = model(sources)
        advanceUntilIdle()
        assertEquals(DetailUiState.Failed(DetailFailure.NOT_FOUND), model.state.value)
        assertEquals(listOf("catalog-complete"), sources.forgotten)
    }

    @Test
    fun anyOtherFailedRefreshKeepsTheStoredDetailVisible() = runTest {
        for (failure in listOf(ReadingFailure.UNAVAILABLE, ReadingFailure.NETWORK, ReadingFailure.UNEXPECTED, ReadingFailure.INVALID_RESPONSE)) {
            val sources = FakeDetailSources(storedDetail = completeDetail()).apply { answers += DetailAnswer.Failure(failure) }
            val model = model(sources)
            advanceUntilIdle()
            assertEquals("完整详情", model.loaded().title)
            assertTrue(sources.forgotten.isEmpty())
            // Nothing retries on its own.
            assertEquals(1, sources.reads.size)
        }
    }

    @Test
    fun failuresWithoutAStoredCopyShowTheWebStates() = runTest {
        val cases = listOf(
            DetailAnswer.Failure(ReadingFailure.NOT_FOUND, 404) to DetailFailure.NOT_FOUND,
            DetailAnswer.Failure(ReadingFailure.UNAVAILABLE, 503) to DetailFailure.UNAVAILABLE,
            DetailAnswer.Failure(ReadingFailure.UNAVAILABLE, 401) to DetailFailure.UNAVAILABLE,
            DetailAnswer.Failure(ReadingFailure.UNAVAILABLE, 403) to DetailFailure.UNAVAILABLE,
            DetailAnswer.Failure(ReadingFailure.UNEXPECTED, 500) to DetailFailure.UNEXPECTED_ERROR,
            DetailAnswer.Failure(ReadingFailure.INVALID_RESPONSE) to DetailFailure.UNEXPECTED_ERROR,
            DetailAnswer.Failure(ReadingFailure.NETWORK) to DetailFailure.UNEXPECTED_ERROR,
            // A 200 for another record.
            DetailAnswer.Value(completeDetail(id = "catalog-other")) to DetailFailure.UNEXPECTED_ERROR,
        )
        for ((answer, expected) in cases) {
            val sources = FakeDetailSources().apply { answers += answer }
            val model = model(sources)
            advanceUntilIdle()
            assertEquals(answer.toString(), DetailUiState.Failed(expected), model.state.value)
            assertEquals(1, sources.reads.size)
            assertTrue(sources.writes.isEmpty())
        }
    }

    @Test
    fun retryReadsTheRecordOncePerTapFromTheUnavailableAndUnexpectedStates() = runTest {
        for (failure in listOf(ReadingFailure.UNAVAILABLE, ReadingFailure.UNEXPECTED)) {
            val sources = FakeDetailSources().apply {
                answers += DetailAnswer.Failure(failure)
                answers += DetailAnswer.Failure(failure)
                answers += DetailAnswer.Value(completeDetail())
            }
            val model = model(sources)
            advanceUntilIdle()
            assertTrue((model.state.value as DetailUiState.Failed).retryable)
            // Nothing retries on its own.
            assertEquals(1, sources.reads.size)

            sources.gate = CompletableDeferred()
            model.retry()
            assertEquals(DetailUiState.Loading, model.state.value)
            // A second tap while that read runs does nothing.
            model.retry()
            runCurrent()
            sources.gate!!.complete(Unit)
            advanceUntilIdle()
            assertEquals(2, sources.reads.size)
            assertTrue(model.state.value is DetailUiState.Failed)

            sources.gate = null
            model.retry()
            advanceUntilIdle()
            assertEquals(3, sources.reads.size)
            assertEquals("完整详情", model.loaded().title)
            // Retry does nothing once the record shows.
            model.retry()
            advanceUntilIdle()
            assertEquals(3, sources.reads.size)
        }
    }

    @Test
    fun notFoundOffersNoRetry() = runTest {
        val sources = FakeDetailSources().apply { answers += DetailAnswer.Failure(ReadingFailure.NOT_FOUND, 404) }
        val model = model(sources)
        advanceUntilIdle()
        assertEquals(false, (model.state.value as DetailUiState.Failed).retryable)
        model.retry()
        advanceUntilIdle()
        assertEquals(1, sources.reads.size)
        assertEquals(DetailUiState.Failed(DetailFailure.NOT_FOUND), model.state.value)
    }

    @Test
    fun anIdThatCannotNameARecordIsNotFoundWithoutARequest() = runTest {
        val sources = FakeDetailSources()
        val model = model(sources, id = "catalog with space")
        advanceUntilIdle()
        assertEquals(DetailUiState.Failed(DetailFailure.NOT_FOUND), model.state.value)
        assertTrue(sources.reads.isEmpty())
    }

    // N12: the device history records a Detail once its own read shows it, never a stored copy alone.

    @Test
    fun theDetailIsRecordedInTheDeviceHistoryOnceItsReadShowsIt() = runTest {
        val sources = FakeDetailSources(storedDetail = completeDetail()).apply {
            answers += DetailAnswer.Value(completeDetail())
            gate = CompletableDeferred()
        }
        val model = model(sources)
        runCurrent()
        // The stored copy is shown, but provisional: nothing recorded yet.
        assertEquals("完整详情", model.loaded().title)
        assertTrue(sources.recorded.isEmpty())
        sources.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("catalog-complete"), sources.recorded)
    }

    @Test
    fun aRefusedHistoryWriteIsNotMarkedRecordedAndSaysSo() = runTest {
        // work-detail.tsx: recordLocalHistory throws -> author.notify("浏览记录无法保存在本机").
        val sources = FakeDetailSources().apply {
            answers += DetailAnswer.Value(completeDetail())
            refuseHistory = true
        }
        var refusals = 0
        val model = model(sources, onHistoryRefused = { refusals++ })
        advanceUntilIdle()
        // The record is still shown; the device kept nothing and the reader is told once.
        assertEquals("完整详情", model.loaded().title)
        assertEquals(listOf("catalog-complete"), sources.recordAttempts)
        assertTrue(sources.recorded.isEmpty())
        assertEquals(1, refusals)
    }

    @Test
    fun aKeptHistoryWriteSaysNothing() = runTest {
        val sources = FakeDetailSources().apply { answers += DetailAnswer.Value(completeDetail()) }
        var refusals = 0
        model(sources, onHistoryRefused = { refusals++ })
        advanceUntilIdle()
        assertEquals(listOf("catalog-complete"), sources.recorded)
        assertEquals(0, refusals)
    }

    @Test
    fun aStoredCopyKeptAfterAFailedRefreshIsNotRecorded() = runTest {
        val sources = FakeDetailSources(storedDetail = completeDetail()).apply { answers += DetailAnswer.Failure(ReadingFailure.NETWORK) }
        val model = model(sources)
        advanceUntilIdle()
        assertEquals("完整详情", model.loaded().title)
        assertTrue(sources.recorded.isEmpty())
    }

    @Test
    fun theCompositionFollowsTheFeedLayout() = runTest {
        val sources = FakeDetailSources(layout = FeedLayout.DOUBLE).apply { answers += DetailAnswer.Value(completeDetail()) }
        val model = model(sources)
        assertEquals(FeedLayout.DOUBLE, model.layout.value)
        sources.layouts.value = FeedLayout.SINGLE
        advanceUntilIdle()
        assertEquals(FeedLayout.SINGLE, model.layout.value)
    }
}
