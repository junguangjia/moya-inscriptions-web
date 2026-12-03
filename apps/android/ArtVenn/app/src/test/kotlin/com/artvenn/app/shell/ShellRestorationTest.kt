package com.artvenn.app.shell

import androidx.lifecycle.SavedStateHandle
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.HomeFeed
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Process death: the shell state round-trips through the saved instance state (M06). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ShellRestorationTest {
    private val work = ContentTarget(ContentTargetType.WORK, "work-" + "a".repeat(32))

    private val rich = ShellState(
        destination = Destination.HOME,
        homeFeed = HomeFeed.CALLIGRAPHY,
        discussionTab = DiscussionTab.TOPICS,
        layers = listOf(
            ShellLayer.Search,
            ShellLayer.Detail("catalog-one"),
            ShellLayer.Viewer(ViewerOwner.Detail("catalog-one"), "media-2"),
        ),
        openedHomeFeeds = setOf(HomeFeed.DISCOVER, HomeFeed.CALLIGRAPHY),
    )

    @Test
    fun theCodecRoundTripsEveryLayerKind() {
        for (state in listOf(
            ShellState(),
            rich,
            ShellState(destination = Destination.USER, layers = listOf(ShellLayer.Settings(SettingsChild.DISPLAY))),
            ShellState(layers = listOf(ShellLayer.Viewer(ViewerOwner.FeedPost(work), "media-1"))),
            ShellState(
                destination = Destination.USER,
                layers = listOf(ShellLayer.WorkDetail(work.id), ShellLayer.Profile("user-" + "b".repeat(32), ProfilePeople.FOLLOWERS)),
            ),
            ShellState(layers = listOf(ShellLayer.WorkDetail(work.id), ShellLayer.Viewer(ViewerOwner.WorkDetail(work.id), "item-2"))),
        )) {
            assertEquals(state, ShellStateCodec.decode(ShellStateCodec.encode(state)))
        }
    }

    @Test
    fun anUnreadableSavedValueIsAFreshShell() {
        for (value in listOf(null, "", "not json", "{\"destination\":\"inscriptions\"}", "[]")) {
            assertEquals(ShellState(), ShellStateCodec.decode(value))
        }
        assertEquals(
            ShellState(destination = Destination.USER),
            ShellStateCodec.decode("{\"destination\":\"user\",\"future\":1}"),
        )
    }

    @Test
    fun theViewModelRestoresDestinationTabsAndLayersAfterProcessDeath() {
        val handle = SavedStateHandle()
        val before = ShellViewModel(handle)
        listOf(
            ShellAction.SelectHomeFeed(HomeFeed.CALLIGRAPHY),
            ShellAction.SelectDestination(Destination.DISCUSSION),
            ShellAction.SelectDiscussionTab(DiscussionTab.TOPICS),
            ShellAction.SelectDestination(Destination.HOME),
            ShellAction.OpenSearch,
            ShellAction.OpenDetail("catalog-one"),
            ShellAction.OpenDetailViewer("catalog-one", "media-1"),
            ShellAction.ChangeViewerMedia("media-2"),
        ).forEach(before::dispatch)
        assertEquals(rich, before.state.value)

        // A new process sees only the saved string.
        val saved = handle.get<String>(ShellViewModel.KEY)
        val after = ShellViewModel(SavedStateHandle(mapOf(ShellViewModel.KEY to saved)), Dispatchers.Unconfined)
        assertTrue(after.isRestored)
        assertEquals(rich, after.state.value)
        assertEquals(before.state.value.layers.map { it.identity }, after.state.value.layers.map { it.identity })
    }

    @Test
    fun theSavedShellIsDecodedOffTheMainThreadAndQueuedActionsFollowIt() {
        val saved = ShellStateCodec.encode(rich)
        val decode = StandardTestDispatcher()
        val model = ShellViewModel(SavedStateHandle(mapOf(ShellViewModel.KEY to saved)), decode)
        // Until the decode runs, the shell is fresh and actions wait.
        assertFalse(model.isRestored)
        assertEquals(ShellState(), model.state.value)
        model.dispatch(ShellAction.Back)
        assertEquals(ShellState(), model.state.value)

        decode.scheduler.advanceUntilIdle()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(model.isRestored)
        // The queued Back closed the restored Viewer.
        assertEquals(rich.copy(layers = rich.layers.dropLast(1)), model.state.value)
    }

    @Test
    fun aShellWithoutSavedStateIsRestoredAtOnce() {
        assertTrue(ShellViewModel(SavedStateHandle(), StandardTestDispatcher()).isRestored)
    }

    @Test
    fun aRefusedActionWritesNothing() {
        val handle = SavedStateHandle()
        val model = ShellViewModel(handle)
        model.dispatch(ShellAction.SelectDestination(Destination.HOME))
        model.dispatch(ShellAction.Back)
        assertNull(handle.get<String>(ShellViewModel.KEY))
        assertEquals(ShellState(), ShellViewModel(handle).state.value)
    }
}
