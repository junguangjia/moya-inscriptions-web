package com.artvenn.app.data

import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.DeviceFavoriteToggle
import com.artvenn.reading.DeviceFavoriteUndo
import com.artvenn.reading.DeviceFavorites
import kotlinx.coroutines.CompletableDeferred
import com.artvenn.reading.social.FavoriteMergeNotice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Share links and device favorites (N09, N10, N13) through [ContentActions] on fake stores, against
 * the guest branches of `favorite` and `shareContent` in apps/web/features/authors/author-context.tsx
 * (the toasts, the 6 s 撤销取消收藏, no server write) and content-actions.test.tsx "loads aggregate
 * counts for guests while local favorites do not inflate server totals".
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ContentActionsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val states = FakeContentStates()

    private fun work(digit: Char) = ContentTarget(ContentTargetType.WORK, "work-" + digit.toString().repeat(32))

    private val catalog = ContentTarget(ContentTargetType.CATALOG, "catalog-1")

    private fun favorites(vararg targets: ContentTarget): DeviceFavorites =
        targets.reversed().fold(DeviceFavorites.EMPTY) { kept, target -> kept.with(target, true) }

    private fun TestScope.actions(store: DeviceFavoritesStore, origin: String? = SHARE_WEB_ORIGIN) = ContentActions(
        store = { store },
        readState = states::read,
        webOrigin = origin,
        scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob()),
        clock = { testScheduler.currentTime },
    )

    @Test
    fun favoritingKeepsTheTargetFirstOnTheDeviceWithTheSavedToast() = runTest {
        val store = MemoryFavoritesStore(favorites(work('1')))
        val actions = actions(store)
        assertTrue(actions.toggle(work('2')))
        runCurrent()
        assertEquals(listOf(work('2'), work('1')), store.state.value.targets)
        assertEquals(ContentFeedback(ContentNotice.SAVED, undo = null), actions.feedback.value)
        // The toast stays 6 s.
        advanceTimeBy(DeviceFavoriteToggle.NOTICE_MILLIS - 1)
        assertEquals(ContentNotice.SAVED, actions.feedback.value.notice)
        advanceTimeBy(2)
        assertFalse(actions.feedback.value.visible)
    }

    @Test
    fun removingOffersUndoForSixSeconds() = runTest {
        val store = MemoryFavoritesStore(favorites(work('1'), work('2')))
        val actions = actions(store)
        val removedAt = testScheduler.currentTime
        actions.toggle(work('1'))
        runCurrent()
        assertEquals(listOf(work('2')), store.state.value.targets)
        assertEquals(
            ContentFeedback(ContentNotice.REMOVED, DeviceFavoriteUndo(work('1'), removedAt + DeviceFavoriteToggle.UNDO_MILLIS)),
            actions.feedback.value,
        )
        advanceTimeBy(DeviceFavoriteToggle.UNDO_MILLIS + 1)
        assertFalse(actions.feedback.value.visible)
        assertFalse(actions.undo())
        advanceUntilIdle()
        assertEquals(listOf(work('2')), store.state.value.targets)
    }

    @Test
    fun undoRestoresTheFavoriteFirstWithTheRestoredToast() = runTest {
        val store = MemoryFavoritesStore(favorites(work('1'), work('2')))
        val actions = actions(store)
        actions.toggle(work('2'))
        runCurrent()
        assertEquals(listOf(work('1')), store.state.value.targets)
        advanceTimeBy(3_000)
        assertTrue(actions.undo())
        runCurrent()
        assertEquals(listOf(work('2'), work('1')), store.state.value.targets)
        assertEquals(ContentFeedback(ContentNotice.RESTORED, undo = null), actions.feedback.value)
    }

    @Test
    fun aLaterToastLeavesAnOpenUndoOffer() = runTest {
        val store = MemoryFavoritesStore(favorites(work('1')))
        val actions = actions(store)
        actions.toggle(work('1'))
        runCurrent()
        val offer = actions.feedback.value.undo
        advanceTimeBy(1_000)
        actions.toggle(catalog)
        runCurrent()
        assertEquals(ContentFeedback(ContentNotice.SAVED, offer), actions.feedback.value)
        advanceTimeBy(5_001)
        assertNull(actions.feedback.value.undo)
        assertEquals(ContentNotice.SAVED, actions.feedback.value.notice)
    }

    @Test
    fun aTapWhileAWriteIsPendingIsIgnored() = runTest {
        val store = MemoryFavoritesStore().apply { gate = CompletableDeferred() }
        val actions = actions(store)
        assertTrue(actions.toggle(work('1')))
        assertFalse(actions.toggle(work('1')))
        runCurrent()
        store.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, store.writes)
        assertEquals(listOf(work('1')), store.state.value.targets)
        // The next tap is taken again.
        assertTrue(actions.toggle(work('1')))
    }

    @Test
    fun aTapOnAnotherTargetWhileAWriteIsPendingProceeds() = runTest {
        // The Web's inFlight guard is per content: only the target being written waits.
        val store = MemoryFavoritesStore().apply { gate = CompletableDeferred() }
        val actions = actions(store)
        assertTrue(actions.toggle(work('1')))
        runCurrent()
        assertFalse("The same target waits for its write", actions.toggle(work('1')))
        assertTrue("Another target is taken", actions.toggle(work('2')))
        assertTrue("A Catalog record too", actions.toggle(catalog))
        runCurrent()
        store.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(3, store.writes)
        assertEquals(setOf(work('1'), work('2'), catalog), store.state.value.targets.toSet())
        // Each target is taken again once its own write finished.
        assertTrue(actions.toggle(work('1')))
    }

    @Test
    fun anUndoWaitsOnlyForItsOwnTargetsWrite() = runTest {
        val store = MemoryFavoritesStore(favorites(work('1')))
        val actions = actions(store)
        actions.toggle(work('1'))
        runCurrent()
        assertEquals(work('1'), actions.feedback.value.undo?.target)
        store.gate = CompletableDeferred()
        // A write of another target is running: the undo of work 1 still proceeds.
        assertTrue(actions.toggle(work('2')))
        assertTrue(actions.undo())
        // Its own target is now in flight: neither a second undo nor a toggle of it is taken.
        assertFalse(actions.undo())
        assertFalse(actions.toggle(work('1')))
        store.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(setOf(work('1'), work('2')), store.state.value.targets.toSet())
    }

    @Test
    fun postShowsAnotherFeaturesToastInTheFeedbackRegionAndKeepsAnOpenUndo() = runTest {
        val store = MemoryFavoritesStore(favorites(work('1')))
        val actions = actions(store)
        actions.toggle(work('1'))
        runCurrent()
        val offer = actions.feedback.value.undo
        actions.post(ContentNotice.HISTORY_FAILED)
        assertEquals(ContentFeedback(ContentNotice.HISTORY_FAILED, offer), actions.feedback.value)
        // Nothing is written for a notice; it clears after the toast time.
        assertEquals(1, store.writes)
        advanceTimeBy(DeviceFavoriteToggle.NOTICE_MILLIS + 1)
        assertNull(actions.feedback.value.notice)
    }

    @Test
    fun aRefusedWriteKeepsTheFavoritesAndSaysSo() = runTest {
        val store = MemoryFavoritesStore(favorites(work('1'))).apply { refuse = true }
        val actions = actions(store)
        actions.toggle(work('1'))
        runCurrent()
        assertEquals(listOf(work('1')), store.state.value.targets)
        assertEquals(ContentFeedback(ContentNotice.FAILED, undo = null), actions.feedback.value)
    }

    @Test
    fun aTargetTheDeviceListRefusesIsNotToggled() = runTest {
        val store = MemoryFavoritesStore()
        val actions = actions(store)
        val invalid = ContentTarget(ContentTargetType.WORK, "work-1")
        assertFalse(actions.canFavorite(invalid))
        assertFalse(actions.toggle(invalid))
        assertFalse(actions.canFavorite(ContentTarget(ContentTargetType.UNKNOWN, "x")))
        advanceUntilIdle()
        assertEquals(0, store.writes)
        assertFalse(actions.feedback.value.visible)
    }

    @Test
    fun theFavoritesAreReadOnlyWhenFirstCollected() = runTest {
        var built = 0
        val store = MemoryFavoritesStore(favorites(catalog))
        val actions = ContentActions(
            store = { built++; store },
            readState = states::read,
            webOrigin = SHARE_WEB_ORIGIN,
            scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob()),
            clock = { testScheduler.currentTime },
        )
        actions.shareLink(catalog)
        actions.feedback.value
        assertNull(actions.favorites.value)
        advanceUntilIdle()
        assertEquals(0, built)
        val first = launch { actions.favorites.filterNotNull().first() }
        advanceUntilIdle()
        assertTrue(first.isCompleted)
        assertEquals(1, built)
        assertEquals(listOf(catalog), actions.favorites.value?.targets)
    }

    @Test
    fun shareLinksCarryOnlyTheRecordIdOnTheConfiguredOrigin() = runTest {
        val actions = actions(MemoryFavoritesStore(), origin = "$SHARE_WEB_ORIGIN/")
        assertEquals("$SHARE_WEB_ORIGIN/?catalogId=catalog-1#detail", actions.shareLink(catalog))
        assertEquals("$SHARE_WEB_ORIGIN/?workId=${work('a').id}#detail", actions.shareLink(work('a')))
        // No Web origin: no share action.
        assertNull(actions(MemoryFavoritesStore(), origin = "").shareLink(catalog))
        assertNull(actions(MemoryFavoritesStore(), origin = null).shareLink(work('a')))
    }

    @Test
    fun theFavoriteCountIsTheServerTotalWhichDeviceFavoritesNeverChange() = runTest {
        states.counts[catalog] = 4
        val store = MemoryFavoritesStore()
        val actions = actions(store)
        assertEquals(4L, actions.favoriteCount(catalog))
        actions.toggle(catalog)
        advanceUntilIdle()
        assertEquals(4L, actions.favoriteCount(catalog))
        // A failed read keeps the count hidden.
        assertNull(actions.favoriteCount(work('1')))
        assertEquals(listOf(catalog, catalog, work('1')), states.requests)
    }

    @Test
    fun aToggledFavoritePersistsOnTheDeviceAndIsReadBackByANewStore() = runTest {
        val root = folder.newFolder("reader")
        val io = StandardTestDispatcher(testScheduler)
        val store = SnapshotDeviceFavoritesStore(ReaderSnapshotStore({ root }, io).let { snapshots -> { snapshots } })
        val actions = actions(store)
        actions.toggle(work('1'))
        advanceUntilIdle()
        actions.toggle(catalog)
        advanceUntilIdle()
        val again = SnapshotDeviceFavoritesStore(ReaderSnapshotStore({ root }, io).let { snapshots -> { snapshots } })
        assertEquals(listOf(catalog, work('1')), again.targets())
        // Removing and undoing is stored too.
        actions.toggle(work('1'))
        advanceTimeBy(100)
        actions.undo()
        advanceUntilIdle()
        val third = SnapshotDeviceFavoritesStore(ReaderSnapshotStore({ root }, io).let { snapshots -> { snapshots } })
        assertEquals(listOf(work('1'), catalog), third.targets())
    }

    // A2b B18 and ruling 11: the merge notices share the feedback bar; only the two failures offer 重试合并.
    @Test
    fun mergeNoticesShareTheBarAndOnlyFailuresOfferTheirRetry() = runTest {
        var retries = 0
        val actions = ContentActions(
            store = { MemoryFavoritesStore(DeviceFavorites.EMPTY) },
            readState = states::read,
            webOrigin = SHARE_WEB_ORIGIN,
            scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob()),
            clock = { testScheduler.currentTime },
            onRetryMerge = { retries++ },
        )
        actions.showMerge(FavoriteMergeNotice.MERGED)
        assertEquals(ContentFeedback(merge = FavoriteMergeNotice.MERGED), actions.feedback.value)
        actions.retryMerge()
        assertEquals("No retry on a success", 0, retries)
        actions.showMerge(FavoriteMergeNotice.OTHER_ACCOUNT)
        actions.retryMerge()
        assertEquals(0, retries)
        for (failure in listOf(FavoriteMergeNotice.PARTIAL, FavoriteMergeNotice.FAILED)) {
            actions.showMerge(failure)
            actions.retryMerge()
            assertEquals(null, actions.feedback.value.merge)
        }
        assertEquals(2, retries)
        // A later toast replaces a merge notice; each clears after 6 s.
        actions.showMerge(FavoriteMergeNotice.FAILED)
        actions.signInToLike()
        assertEquals(ContentFeedback(ContentNotice.SIGN_IN_TO_LIKE), actions.feedback.value)
        actions.showMerge(FavoriteMergeNotice.MERGED)
        runCurrent()
        advanceTimeBy(DeviceFavoriteToggle.NOTICE_MILLIS + 1)
        assertFalse(actions.feedback.value.visible)
    }
}
