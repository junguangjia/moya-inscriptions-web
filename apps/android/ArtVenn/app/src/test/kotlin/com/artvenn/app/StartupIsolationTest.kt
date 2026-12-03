package com.artvenn.app

import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import com.artvenn.app.discover.DISCOVER_POSTS_TAG
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.RequestKind
import com.artvenn.app.search.SEARCH_MODEL_KEY
import com.artvenn.app.search.SearchViewModel
import com.artvenn.app.settings.SettingsViewModel
import com.artvenn.app.shell.LayerViewModelStores
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.ShellViewModel
import com.artvenn.app.shell.ViewerOwner
import com.artvenn.app.viewer.ViewerSession
import com.artvenn.model.PublicApiOperation
import com.artvenn.reading.DiscoverPreferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * P5 startup isolation (acceptance criterion 6, M01): launching the product activity to its first
 * frame creates only what that frame needs (the preferences, the 发现 sources and the queue request),
 * and Search, Settings, the interest options (requested when the reader nears the interest card's
 * position), Detail, the Viewer, 碑刻 and 书帖 and the image pipeline initialize on first use. Observed through the graph's lazy handles, the
 * activity's and the layers' ViewModel stores, and the request observer of [StartupTestApplication].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = StartupTestApplication::class)
class StartupIsolationTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<StartupTestApplication>()

    private val graph: AppGraph get() = checkNotNull(app.built) { "The activity did not build the graph" }

    private fun operations() = app.records.map { it.operation }

    /**
     * Launches the activity and waits for its first frame (the restored 发现 list, the frame that
     * reports fully drawn on a device) and for the 发现 queue answer.
     */
    private fun launchToFirstFrame(): ActivityScenario<MainActivity> {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        rule.waitUntil(WAIT_MS) { rule.showsDiscoverList() }
        rule.waitUntil(WAIT_MS) { PublicApiOperation.SERVE_DISCOVER_QUEUE in operations() }
        rule.waitForIdle()
        return scenario
    }

    @Test
    fun `the first frame creates only the preferences, the 发现 sources and the requests 发现 needs`() {
        assertEquals("Nothing is built at process start", null, app.built)
        launchToFirstFrame().use { scenario ->
            // A fresh reader is offered the interest card, but its options are requested only when
            // the reader nears its position (acceptance criterion 6). Nothing for 碑刻, 书帖, Detail or Search.
            assertEquals(listOf(PublicApiOperation.SERVE_DISCOVER_QUEUE), operations())
            assertTrue(app.records.all { it.kind == RequestKind.PUBLIC_API })
            assertCreatedOnlyForTheFirstFrame(scenario)
        }
    }

    @Test
    fun `with the interest card settled the launch sends only the 发现 queue request`() {
        runBlocking { app.graph.preferenceStore.setDiscover(DiscoverPreferences(dismissed = true)) }
        assertTrue(app.records.isEmpty())
        launchToFirstFrame().use { scenario ->
            assertEquals(listOf(PublicApiOperation.SERVE_DISCOVER_QUEUE), operations())
            assertCreatedOnlyForTheFirstFrame(scenario)
        }
    }

    private fun assertCreatedOnlyForTheFirstFrame(scenario: ActivityScenario<MainActivity>) {
        assertTrue("发现 is the first screen", graph.discoverSourcesHandle.isInitialized())
        assertFalse("Search", graph.catalogSearchHandle.isInitialized())
        assertFalse("Settings and its interest options read", graph.settingsSourcesHandle.isInitialized())
        assertFalse("Detail", graph.detailSourcesHandle.isInitialized())
        assertFalse("碑刻 and 书帖", graph.listSourcesHandle.isInitialized())
        assertFalse("No image on the first screen: no image pipeline", graph.imagePipelineHandle.isInitialized())
        assertFalse("No work post on the first screen: no author or body reads", graph.postReadsHandle.isInitialized())
        assertFalse("Community reads", graph.communitySourcesHandle.isInitialized())
        assertFalse("No profile: no profile reads", graph.profileSourcesHandle.isInitialized())
        assertFalse("No 用户 page: no device lists or card reads", graph.userPageSourcesHandle.isInitialized())
        assertFalse("No post shown and no favorite toggled: the device favorites are not read", graph.deviceFavoritesHandle.isInitialized())
        scenario.read { activity ->
            assertTrue(ViewModelProvider(activity)[ShellViewModel::class.java].state.value.layers.isEmpty())
            // No layer store exists, so no Settings, Detail or Viewer ViewModel (or Viewer session) does.
            assertEquals(emptySet<String>(), ViewModelProvider(activity)[LayerViewModelStores::class.java].storeIdentities)
            assertFalse("Search ViewModel", activity.viewModelStore.holds(SearchViewModel::class.java, SEARCH_MODEL_KEY))
        }
    }

    @Test
    fun `Search, Settings, the interest options, Detail and the Viewer are created on first use`() {
        launchToFirstFrame().use { scenario ->
            dispatch(scenario, ShellAction.OpenSearch)
            rule.waitUntil(WAIT_MS) { graph.catalogSearchHandle.isInitialized() }
            scenario.read { activity ->
                assertTrue(activity.viewModelStore.holds(SearchViewModel::class.java, SEARCH_MODEL_KEY))
            }
            assertFalse(graph.settingsSourcesHandle.isInitialized())
            assertFalse(graph.detailSourcesHandle.isInitialized())
            dispatch(scenario, ShellAction.Back)

            dispatch(scenario, ShellAction.OpenSettings)
            rule.waitUntil(WAIT_MS) { graph.settingsSourcesHandle.isInitialized() }
            val settings = ShellLayer.Settings().identity
            rule.waitUntil(WAIT_MS) { scenario.read { layerStore(it, settings)?.holds(SettingsViewModel::class.java) == true } }
            // Opening Settings reads no interest options; expanding 兴趣方向 does.
            rule.waitForIdle()
            val optionReads = operations().count { it == PublicApiOperation.GET_DISCOVER_INTEREST_OPTIONS }
            scenario.read { activity ->
                val store = checkNotNull(layerStore(activity, settings))
                ViewModelProvider.create(store, Absent)[SettingsViewModel::class.java].toggleInterestEditor()
            }
            rule.waitUntil(WAIT_MS) { operations().count { it == PublicApiOperation.GET_DISCOVER_INTEREST_OPTIONS } == optionReads + 1 }
            dispatch(scenario, ShellAction.Back)

            assertFalse(graph.detailSourcesHandle.isInitialized())
            dispatch(scenario, ShellAction.OpenDetail(StartupTestApplication.CATALOG_ID))
            rule.waitUntil(WAIT_MS) { graph.detailSourcesHandle.isInitialized() }
            rule.waitUntil(WAIT_MS) { PublicApiOperation.GET_CATALOG in operations() }
            // The Detail's image is the first image shown: the pipeline exists from then on.
            rule.waitUntil(WAIT_MS) {
                rule.layOutAll()
                graph.imagePipelineHandle.isInitialized()
            }

            val viewer = ShellLayer.Viewer(ViewerOwner.Detail(StartupTestApplication.CATALOG_ID), StartupTestApplication.MEDIA_ID)
            scenario.read { assertFalse(layerStore(it, viewer.identity)?.holds(ViewerSession::class.java) == true) }
            dispatch(scenario, ShellAction.OpenDetailViewer(StartupTestApplication.CATALOG_ID, StartupTestApplication.MEDIA_ID))
            rule.waitUntil(WAIT_MS) { scenario.read { layerStore(it, viewer.identity)?.holds(ViewerSession::class.java) == true } }

            // Search is never asked for anything it was not given; 碑刻 and 书帖 were never opened.
            assertFalse(PublicApiOperation.SEARCH_CATALOG in operations())
            assertFalse(graph.listSourcesHandle.isInitialized())
        }
    }

    private fun dispatch(scenario: ActivityScenario<MainActivity>, action: ShellAction) {
        scenario.onActivity { ViewModelProvider(it)[ShellViewModel::class.java].dispatch(action) }
        rule.waitForIdle()
    }

    /** The ViewModel store of the open layer [identity], or null when it has none. */
    private fun layerStore(activity: MainActivity, identity: String): ViewModelStore? {
        val stores = ViewModelProvider(activity)[LayerViewModelStores::class.java]
        return if (identity in stores.storeIdentities) stores.ownerFor(identity).viewModelStore else null
    }

    private companion object {
        const val WAIT_MS = 30_000L // generous under machine load; only bounds a hang
    }
}

/** Whether the 发现 list (书法模式, the default layout) is composed; false before any content is set. */
internal fun ComposeTestRule.showsDiscoverList(): Boolean =
    runCatching { onAllNodesWithTag(DISCOVER_POSTS_TAG).fetchSemanticsNodes().size }.getOrDefault(0) == 1

/** Runs a layout pass on every composition (reading the semantics tree does), so image slots learn their sizes. */
internal fun ComposeTestRule.layOutAll() {
    runCatching { onAllNodes(isRoot()).fetchSemanticsNodes() }
}

/** Reads from the activity on the main thread. */
private fun <T> ActivityScenario<MainActivity>.read(block: (MainActivity) -> T): T {
    var result: Result<T>? = null
    onActivity { result = runCatching { block(it) } }
    return checkNotNull(result).getOrThrow()
}

/** A factory that never creates: asking a store for a ViewModel it lacks fails instead. */
private object Absent : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T =
        throw AbsentViewModel(modelClass.simpleName)
}

private class AbsentViewModel(name: String) : IllegalStateException("$name is not in the store")

/** Whether this store already holds a [type] under [key] (or the default key), without creating one. */
private fun <T : ViewModel> ViewModelStore.holds(type: Class<T>, key: String? = null): Boolean = try {
    val provider = ViewModelProvider.create(this, Absent)
    if (key == null) provider[type] else provider[key, type]
    true
} catch (_: AbsentViewModel) {
    false
}
