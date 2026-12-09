package com.artvenn.app

import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import com.artvenn.app.discover.DiscoverViewModel
import com.artvenn.app.shell.PRODUCT_ACCESS_NOTICE_TAG
import com.artvenn.app.shell.ProductViewModelStores
import com.artvenn.app.discover.DISCOVER_POSTS_TAG
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.RequestKind
import com.artvenn.app.media.ImageSlotState
import com.artvenn.app.media.ImageSlotStateKey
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
import com.artvenn.model.RankingVersion
import com.artvenn.reading.DiscoverEntry
import com.artvenn.reading.DiscoverPreferences
import com.artvenn.reading.DiscoverSnapshot
import com.artvenn.reading.InterestCardRules
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.SessionCredential
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * P5 startup isolation (acceptance criterion 6, M01): launching the product activity to its first
 * frame creates only what that frame needs (the preferences, the 发现 sources and the queue request,
 * and the image pipeline only when the first frame shows cached cards, fetching only their images),
 * and Search, Settings, the interest options (requested when the reader nears the interest card's
 * position), Detail, the Viewer, 碑刻 and 书帖 initialize on first use. Observed through the graph's
 * lazy handles, the activity's and the layers' ViewModel stores, and the request observer of
 * [StartupTestApplication]. Launches without a stored 发现 list show an empty first page. A signed-in
 * launch shows the stored account and touches neither the Keystore nor the network before its first
 * frame (A2b criterion 5).
 * No product access read happens at launch; it follows only a read refused with 401 or 403 (N16).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = StartupTestApplication::class)
class StartupIsolationTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<StartupTestApplication>()

    private val graph: AppGraph get() = checkNotNull(app.built) { "The activity did not build the graph" }

    private fun operations() = app.records.map { it.operation }

    @Before
    fun startSignedOut() {
        java.io.File(app.noBackupFilesDir, "credentials").deleteRecursively()
    }

    /**
     * Launches the activity and waits for its first frame (the restored 发现 list, the frame that
     * reports fully drawn on a device) and for the 发现 queue answer.
     */
    private fun launchToFirstFrame(): ActivityScenario<MainActivity> {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        waitWithMainLooper { rule.showsDiscoverList() }
        waitWithMainLooper { PublicApiOperation.SERVE_DISCOVER_QUEUE in operations() }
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

    @Test
    fun `with stored 发现 cards the first frame shows them and builds only what they need`() {
        // A previous session stored eight cards of the stored queue, none passed.
        val stored = (1L..STORED_CARDS).map { DiscoverEntry(StartupTestApplication.card(it), it, RankingVersion.OPEN) }
        runBlocking {
            app.graph.discoverProgressStore.write(StartupTestApplication.STORED_QUEUE_RECORD)
            assertTrue(app.graph.snapshots.writeDiscover(DiscoverSnapshot(StartupTestApplication.QUEUE, stored)))
        }
        assertTrue(app.records.isEmpty())
        app.queueAnswer = StartupTestApplication.queuePage(1L..STORED_CARDS)
        val gate = CountDownLatch(1)
        app.queueGate = gate
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                // The first frame of 发现 shows the stored cards while the queue answer is still held.
                waitWithMainLooper { rule.showsDiscoverList() }
                assertEquals(0, app.queueAnswers.get())
                rule.onAllNodesWithText("合成碑刻1").assertCountEquals(1)
                assertTrue("a cached card is on screen, so the image pipeline exists", graph.imagePipelineHandle.isInitialized())
                assertOnlyOnScreenImagesRequested()

                gate.countDown()
                waitWithMainLooper { app.queueAnswers.get() == 1 }
                rule.waitForIdle()
                // The answer serves the same cards. It may now unlock one next-card image.
                assertEquals(
                    listOf(PublicApiOperation.SERVE_DISCOVER_QUEUE),
                    app.records.filter { it.kind == RequestKind.PUBLIC_API }.map { it.operation },
                )
                assertTrue(app.records.all { it.kind == RequestKind.PUBLIC_API || it.kind == RequestKind.IMAGE })
                val onScreen = assertOnlyOnScreenImagesRequested(allowLookAhead = true)
                // What makes the absent options read below meaningful: 发现 is active (its queue was
                // requested), the stored preferences offer the interest card, there are enough cards
                // for its position, and the view stops short of the row that requests its options.
                // No interest card row is shown (no options), so the last laid-out row is card onScreen - 1.
                val discover = runBlocking { graph.preferenceStore.preferences.first() }.discover
                assertTrue("the interest card is offered", InterestCardRules.offered(discover, active = true))
                assertTrue("enough cards for the interest card", STORED_CARDS >= InterestCardRules.POSITION)
                assertTrue("the view stops short of the options request", onScreen - 1 < InterestCardRules.POSITION - 2)
                assertCreatedOnlyForTheFirstFrame(scenario, imagesOnScreen = true)
            }
        } finally {
            gate.countDown()
        }
    }

    /**
     * Every image slot on screen shows its image, and the image requests are exactly those slots'
     * images once each. Before the live queue, no speculative requests are sent. After the queue,
     * the one next-card candidate is permitted. Returns the number of displayed slots.
     */
    private fun assertOnlyOnScreenImagesRequested(allowLookAhead: Boolean = false): Int {
        val shown = SemanticsMatcher.expectValue(ImageSlotStateKey, ImageSlotState.SHOWN)
        val slots = SemanticsMatcher.keyIsDefined(ImageSlotStateKey)
        waitWithMainLooper {
            rule.layOutAll()
            val all = rule.onAllNodes(slots, useUnmergedTree = true).fetchSemanticsNodes().size
            all > 0 && rule.onAllNodes(shown, useUnmergedTree = true).fetchSemanticsNodes().size == all
        }
        rule.waitForIdle()
        val onScreen = rule.onAllNodes(slots, useUnmergedTree = true).fetchSemanticsNodes().size
        val images = app.records.filter { it.kind == RequestKind.IMAGE }
        assertTrue("a phone-sized first frame holds fewer than all stored cards", onScreen < STORED_CARDS)
        assertTrue("one request per image on screen, with bounded look-ahead", images.size in onScreen..(onScreen + if (allowLookAhead) 1 else 0))
        assertEquals(images.size, images.map { it.cacheIdentity }.toSet().size)
        val visibleSources = (1L..onScreen).map(StartupTestApplication::imageSource).toSet()
        assertTrue(images.none { it.rendition?.beyondAnchor == true })
        assertEquals(images.size, app.network.imageRequests.size)
        val fetched = app.network.imageRequests.map { it.url }.toSet()
        assertTrue(fetched.containsAll(visibleSources))
        val permitted = if (allowLookAhead) visibleSources + StartupTestApplication.imageSource(onScreen + 1L) else visibleSources
        assertTrue("only visible images and permitted look-ahead", permitted.containsAll(fetched))
        return onScreen
    }

    private fun assertCreatedOnlyForTheFirstFrame(scenario: ActivityScenario<MainActivity>, imagesOnScreen: Boolean = false) {
        assertTrue("发现 is the first screen", graph.discoverSourcesHandle.isInitialized())
        assertFalse("Search", graph.catalogSearchHandle.isInitialized())
        assertFalse("Settings and its interest options read", graph.settingsSourcesHandle.isInitialized())
        assertFalse("Detail", graph.detailSourcesHandle.isInitialized())
        assertFalse("碑刻 and 书帖", graph.listSourcesHandle.isInitialized())
        assertEquals(
            if (imagesOnScreen) "Cards on the first screen: the image pipeline" else "No image on the first screen: no image pipeline",
            imagesOnScreen,
            graph.imagePipelineHandle.isInitialized(),
        )
        // The interest card may be offered, but its options are requested only near its position.
        assertFalse(PublicApiOperation.GET_DISCOVER_INTEREST_OPTIONS in operations())
        assertFalse("No work post on the first screen: no author or body reads", graph.postReadsHandle.isInitialized())
        assertFalse("Community reads", graph.communitySourcesHandle.isInitialized())
        assertFalse("No profile: no profile reads", graph.profileSourcesHandle.isInitialized())
        assertFalse("No 用户 page: no device lists or card reads", graph.userPageSourcesHandle.isInitialized())
        if (!imagesOnScreen) {
            // Post rows on the first screen read the device favorites for their 收藏 state; without them nothing does.
            assertFalse("No post shown and no favorite toggled: the device favorites are not read", graph.deviceFavoritesHandle.isInitialized())
            // The feedback region is composed in every frame but builds no content actions (F2).
            assertFalse("No post row, Detail row or posted notice: no content actions", graph.contentActionsHandle.isInitialized())
            assertEquals(null, graph.contentActionsHandle.built.value)
        }
        assertFalse("No work Detail: no work Detail reads", graph.workDetailSourcesHandle.isInitialized())
        assertFalse("No Detail shown: the device history is not opened", graph.deviceHistoryHandle.isInitialized())
        // N16: no access read at launch; the watcher exists only after a refused read.
        assertFalse("Product access", PublicApiOperation.GET_PRODUCT_ACCESS in operations())
        assertFalse("No refusal: no product access watcher", graph.productAccessHandle.isInitialized())
        assertEquals(null, graph.productAccessGate.value)
        scenario.read { activity ->
            assertTrue(ViewModelProvider(activity)[ShellViewModel::class.java].state.value.layers.isEmpty())
            // No layer store exists, so no Settings, Detail or Viewer ViewModel (or Viewer session) does.
            assertEquals(emptySet<String>(), layerStores(activity).storeIdentities)
            assertFalse("Search ViewModel", productStore(activity).holds(SearchViewModel::class.java, SEARCH_MODEL_KEY))
        }
    }

    @Test
    fun `a guest launch checks no identity and opens no credential`() {
        launchToFirstFrame().use {
            waitWithMainLooper { graph.sessionLifecycleHandle.isInitialized() && graph.sessionLifecycle.started }
            rule.waitForIdle()
            assertFalse(PublicApiOperation.GET_CURRENT_USER in operations())
            assertTrue("No cipher use for a guest", app.cipherUses.isEmpty())
        }
    }

    @Test
    fun `a signed-in launch shows the stored account first and checks it only after the first frame`() {
        app.storeSignedIn(
            AccountProfile(StartupTestApplication.READER_ID, "reader", "读者甲"),
            SessionCredential(SYNTHETIC_STARTUP_VALUE, "2026-12-10T00:00:00.000Z"),
        )
        // The identity answer is held until the first frame's account is asserted (C8): what the
        // first frame shows cannot come from the check.
        val answer = java.util.concurrent.CountDownLatch(1)
        app.network.holding["/v1/me"] = answer
        launchToFirstFrame().use { scenario ->
            // Criterion 5: the first frame read only the stored account and its public profile.
            assertEquals(StartupTestApplication.READER_ID, graph.readerIdentity)
            val shown = graph.sessionTransportHandle.value.identity.value
            assertEquals(StartupTestApplication.READER_ID, shown.accountId)
            assertEquals("读者甲", shown.profile?.displayName)
            assertFalse("Not yet confirmed", shown.canWrite)
            waitWithMainLooper { PublicApiOperation.GET_CURRENT_USER in operations() }
            assertFalse("Still unanswered", graph.sessionTransportHandle.value.identity.value.canWrite)
            answer.countDown()
            rule.waitForIdle()
            // The marker is the first frame callback itself: the signed-in 发现 queue read, which
            // needs the credential, waits for it instead of decrypting while the frame is pending.
            assertTrue("The 发现 queue was read", app.requestTimes.any { it.first == "/v1/community/discover/queue" })
            assertTrue("No request before the first frame", app.requestTimes.all { it.second })
            assertTrue("A cipher use opened the credential", app.cipherUses.isNotEmpty())
            assertTrue("No Keystore work before the first frame", app.cipherUses.all { it })
            assertTrue("The key was asked for", app.keyUses.isNotEmpty())
            assertTrue("No Keystore key before the first frame", app.keyUses.all { it })
            assertEquals(1, operations().count { it == PublicApiOperation.GET_CURRENT_USER })
            // The check confirmed the account; nothing else at launch.
            waitWithMainLooper { graph.sessionTransportHandle.value.identity.value.canWrite }
            assertFalse(PublicApiOperation.GET_PRODUCT_ACCESS in operations())
            assertFalse("No device favorites: no merge", PublicApiOperation.MERGE_GUEST_FAVORITES in operations())
            assertCreatedOnlyForTheFirstFrameSignedIn(scenario)
        }
    }

    /**
     * C8: with the identity answer held, the 用户 page already shows the stored account's display
     * name (read at the cold start without the cipher), before the Backend has said anything.
     */
    @Test
    fun `the 用户 page shows the stored account's name before any identity answer`() {
        app.storeSignedIn(
            AccountProfile(StartupTestApplication.READER_ID, "reader", "读者甲"),
            SessionCredential(SYNTHETIC_STARTUP_VALUE, "2026-12-10T00:00:00.000Z"),
        )
        val answer = java.util.concurrent.CountDownLatch(1)
        app.network.holding["/v1/me"] = answer
        try {
            launchToFirstFrame().use { scenario ->
                scenario.onActivity {
                    ViewModelProvider(it)[ShellViewModel::class.java].dispatch(ShellAction.SelectDestination(com.artvenn.app.shell.Destination.USER))
                }
                waitWithMainLooper { rule.onAllNodesWithText("读者甲", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
                assertFalse("No identity answer yet", graph.sessionTransportHandle.value.identity.value.canWrite)
            }
        } finally {
            answer.countDown()
        }
    }

    /**
     * The P1 signed-in benchmark's case (a stored account the Backend refuses): the first frame shows
     * the stored account with no Keystore work and no request; the check runs only after it, and the
     * refused account leaves silently (ruling 3): the app is a guest with no layer and no notice.
     */
    @Test
    fun `a refused stored account is checked only after the first frame and leaves silently`() {
        app.storeSignedIn(
            AccountProfile(StartupTestApplication.READER_ID, "reader", "读者甲"),
            SessionCredential(SYNTHETIC_STARTUP_VALUE, "2026-12-10T00:00:00.000Z"),
        )
        app.network.refusing["/v1/me"] = 401
        app.network.refusing["/v1/community/auth/sign-out"] = 401
        // The refusal is held until the first frame's account is asserted, so the check cannot
        // race the assertion.
        val refusal = java.util.concurrent.CountDownLatch(1)
        app.network.holding["/v1/me"] = refusal
        launchToFirstFrame().use { scenario ->
            // Criterion 5: the first frame shows the stored account, read without the cipher or the network.
            assertEquals(StartupTestApplication.READER_ID, graph.readerIdentity)
            waitWithMainLooper { PublicApiOperation.GET_CURRENT_USER in operations() }
            refusal.countDown()
            waitWithMainLooper { graph.sessionTransportHandle.value.identity.value.accountId == null }
            rule.waitForIdle()
            // The refused GET /v1/me is recorded like every other request (FakeNetwork's onRequest),
            // and it, like every request, came after the first-frame marker.
            assertTrue("The refused identity check was recorded", app.requestTimes.any { it.first == "/v1/me" })
            assertTrue("The 发现 queue was read", app.requestTimes.any { it.first == "/v1/community/discover/queue" })
            assertTrue("No request before the first frame", app.requestTimes.all { it.second })
            assertTrue("No Keystore key before the first frame", app.keyUses.isNotEmpty() && app.keyUses.all { it })
            assertTrue("No cipher use before the first frame", app.cipherUses.all { it })
            assertEquals(1, operations().count { it == PublicApiOperation.GET_CURRENT_USER })
            waitWithMainLooper { graph.readerIdentity == com.artvenn.reading.ReaderIdentity.GUEST }
            // Silently: no sign-in layer, no layer at all, no product access read.
            assertFalse("No sign-in layer", graph.signInSourcesHandle.isInitialized())
            assertFalse(PublicApiOperation.GET_PRODUCT_ACCESS in operations())
            scenario.read { activity ->
                assertTrue(ViewModelProvider(activity)[ShellViewModel::class.java].state.value.layers.isEmpty())
            }
            assertTrue(rule.showsDiscoverList())
        }
    }

    /**
     * The splash's bound (MainActivity.FIRST_FRAME_TIMEOUT_MS, 400 ms): when the stored 发现 cards
     * are slow to read (here their store is held), the splash does not wait for them. The content
     * is not set while the clock stands before the bound (the positive control that the splash
     * waited), and it is set once the bound passes, while the stored cards are still unread.
     */
    @Test
    fun `the splash waits at most 400 ms for the stored 发现 cards`() {
        val held = java.util.concurrent.CountDownLatch(1)
        val entered = java.util.concurrent.CountDownLatch(1)
        val store = app.graph.snapshotsFor(com.artvenn.reading.ReaderIdentity.GUEST)
        val holder = Thread {
            runBlocking {
                store.updateFavorites {
                    entered.countDown()
                    held.await(MAIN_LOOPER_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
                    it
                }
            }
        }.apply { start() }
        try {
            assertTrue(entered.await(MAIN_LOOPER_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS))
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val contentViews = {
                    var count = 0
                    scenario.onActivity { count = it.findViewById<android.view.ViewGroup>(android.R.id.content).childCount }
                    count
                }
                val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                // The preferences arrive (real time passes; the main clock stands).
                Thread.sleep(SETTLE_MS)
                looper.idle()
                looper.idleFor(java.time.Duration.ofMillis(300))
                assertEquals("The splash still waits within the bound", 0, contentViews())
                looper.idleFor(java.time.Duration.ofMillis(200))
                waitWithMainLooper { contentViews() == 1 }
                assertFalse("The stored 发现 cards are still being read", app.graph.discoverSnapshot.isCompleted)
            }
        } finally {
            held.countDown()
            holder.join(MAIN_LOOPER_WAIT_MS)
        }
    }

    private fun assertCreatedOnlyForTheFirstFrameSignedIn(scenario: ActivityScenario<MainActivity>) {
        assertFalse("Search", graph.catalogSearchHandle.isInitialized())
        assertFalse("Settings", graph.settingsSourcesHandle.isInitialized())
        assertFalse("No profile", graph.profileSourcesHandle.isInitialized())
        assertFalse("No 用户 page", graph.userPageSourcesHandle.isInitialized())
        assertFalse("No sign-in layer", graph.signInSourcesHandle.isInitialized())
        assertFalse("No Detail shown: the device history is not opened", graph.deviceHistoryHandle.isInitialized())
        // No post row on the (empty) first page and no notice: the social state of a signed-in
        // reader does not make the feedback region build the content actions (F2).
        assertFalse("No post row, Detail row or posted notice: no content actions", graph.contentActionsHandle.isInitialized())
        assertEquals(null, graph.contentActionsHandle.built.value)
        scenario.read { activity ->
            assertTrue(ViewModelProvider(activity)[ShellViewModel::class.java].state.value.layers.isEmpty())
        }
    }

    @Test
    fun `Search, Settings, the interest options, Detail and the Viewer are created on first use`() {
        launchToFirstFrame().use { scenario ->
            dispatch(scenario, ShellAction.OpenSearch)
            waitWithMainLooper { graph.catalogSearchHandle.isInitialized() }
            scenario.read { activity ->
                assertTrue(productStore(activity).holds(SearchViewModel::class.java, SEARCH_MODEL_KEY))
            }
            assertFalse(graph.settingsSourcesHandle.isInitialized())
            assertFalse(graph.detailSourcesHandle.isInitialized())
            dispatch(scenario, ShellAction.Back)

            dispatch(scenario, ShellAction.OpenSettings)
            waitWithMainLooper { graph.settingsSourcesHandle.isInitialized() }
            val settings = ShellLayer.Settings().identity
            waitWithMainLooper { scenario.read { layerStore(it, settings)?.holds(SettingsViewModel::class.java) == true } }
            // Opening Settings reads no interest options; expanding 兴趣方向 does.
            rule.waitForIdle()
            val optionReads = operations().count { it == PublicApiOperation.GET_DISCOVER_INTEREST_OPTIONS }
            scenario.read { activity ->
                val store = checkNotNull(layerStore(activity, settings))
                ViewModelProvider.create(store, Absent)[SettingsViewModel::class.java].toggleInterestEditor()
            }
            waitWithMainLooper { operations().count { it == PublicApiOperation.GET_DISCOVER_INTEREST_OPTIONS } == optionReads + 1 }
            dispatch(scenario, ShellAction.Back)

            assertFalse(graph.detailSourcesHandle.isInitialized())
            dispatch(scenario, ShellAction.OpenDetail(StartupTestApplication.CATALOG_ID))
            waitWithMainLooper { graph.detailSourcesHandle.isInitialized() }
            waitWithMainLooper { PublicApiOperation.GET_CATALOG in operations() }
            // The Detail's image is the first image shown: the pipeline exists from then on.
            waitWithMainLooper {
                rule.layOutAll()
                graph.imagePipelineHandle.isInitialized()
            }

            val viewer = ShellLayer.Viewer(ViewerOwner.Detail(StartupTestApplication.CATALOG_ID), StartupTestApplication.MEDIA_ID)
            scenario.read { assertFalse(layerStore(it, viewer.identity)?.holds(ViewerSession::class.java) == true) }
            dispatch(scenario, ShellAction.OpenDetailViewer(StartupTestApplication.CATALOG_ID, StartupTestApplication.MEDIA_ID))
            waitWithMainLooper { scenario.read { layerStore(it, viewer.identity)?.holds(ViewerSession::class.java) == true } }

            // Search is never asked for anything it was not given; 碑刻 and 书帖 were never opened.
            assertFalse(PublicApiOperation.SEARCH_CATALOG in operations())
            assertFalse(graph.listSourcesHandle.isInitialized())
        }
    }

    @Test
    fun `a refused read asks for the access state once, and a changed answer reloads the product`() {
        launchToFirstFrame().use { scenario ->
            val firstProduct = scenario.read { productStore(it) }
            assertTrue(firstProduct.holds(DiscoverViewModel::class.java))
            app.access = StartupTestApplication.CLOSED_BETA_ACCESS
            app.network.refusing["/v1/catalog/${StartupTestApplication.CATALOG_ID}"] = 401
            dispatch(scenario, ShellAction.OpenDetail(StartupTestApplication.CATALOG_ID))

            // One question, then 网站施工中 in place of the product, with its 登录 action (A2b B17).
            waitWithMainLooper { rule.showsAccessNotice() }
            rule.onNodeWithText("网站施工中").assertIsDisplayed()
            rule.onNodeWithText("内测请联系博主本人，小红书、B站、抖音、微信都可以。").assertIsDisplayed()
            rule.onNodeWithText("登录").assertIsDisplayed()
            rule.onAllNodesWithText("重试").assertCountEquals(0)
            assertFalse("The product is not composed under the notice", rule.showsDiscoverList())
            assertEquals(1, operations().count { it == PublicApiOperation.GET_PRODUCT_ACCESS })
            // The product's ViewModels were dropped with it.
            assertFalse(firstProduct.holds(DiscoverViewModel::class.java))

            // Leaving and returning asks again; back in public mode the product is rebuilt, with
            // the open Detail (the shell's own state) read again.
            app.access = StartupTestApplication.PUBLIC_ACCESS
            app.network.refusing.clear()
            val catalogReads = operations().count { it == PublicApiOperation.GET_CATALOG }
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            waitWithMainLooper { !rule.showsAccessNotice() }
            waitWithMainLooper { operations().count { it == PublicApiOperation.GET_CATALOG } == catalogReads + 1 }
            assertEquals(2, operations().count { it == PublicApiOperation.GET_PRODUCT_ACCESS })
            scenario.read { activity ->
                assertTrue(ViewModelProvider(activity)[ShellViewModel::class.java].state.value.topLayer is ShellLayer.Detail)
                assertTrue("A new product store", productStore(activity) !== firstProduct)
            }
        }
    }

    @Test
    fun `a refusal in public mode asks once and shows nothing`() {
        launchToFirstFrame().use { scenario ->
            app.network.refusing["/v1/catalog/${StartupTestApplication.CATALOG_ID}"] = 403
            dispatch(scenario, ShellAction.OpenDetail(StartupTestApplication.CATALOG_ID))
            waitWithMainLooper { PublicApiOperation.GET_PRODUCT_ACCESS in operations() }
            rule.waitForIdle()
            assertFalse(rule.showsAccessNotice())
            assertEquals(0, graph.productAccessGate.value?.view?.value?.reloads)
            assertEquals(1, operations().count { it == PublicApiOperation.GET_PRODUCT_ACCESS })
        }
    }

    /** The shared main-Looper wait (TestWaits.kt) with this class's bound. */
    private fun waitWithMainLooper(condition: () -> Boolean) = rule.waitWithMainLooper(WAIT_MS, condition)

    private fun dispatch(scenario: ActivityScenario<MainActivity>, action: ShellAction) {
        scenario.onActivity { ViewModelProvider(it)[ShellViewModel::class.java].dispatch(action) }
        rule.waitForIdle()
    }

    /** The ViewModel store of the product as shown now (N16: one per reload). */
    private fun productStore(activity: MainActivity): ViewModelStore =
        checkNotNull(ViewModelProvider(activity)[ProductViewModelStores::class.java].current) { "No product composed" }.viewModelStore

    private fun layerStores(activity: MainActivity): LayerViewModelStores =
        ViewModelProvider.create(productStore(activity))[LayerViewModelStores::class.java]

    /** The ViewModel store of the open layer [identity], or null when it has none. */
    private fun layerStore(activity: MainActivity, identity: String): ViewModelStore? {
        val stores = layerStores(activity)
        return if (identity in stores.storeIdentities) stores.ownerFor(identity).viewModelStore else null
    }

    private companion object {
        const val WAIT_MS = 30_000L // generous under machine load; only bounds a hang
        const val SYNTHETIC_STARTUP_VALUE = "synthetic_credentialUuuuuuuuuuuuuuuuuuuuuuu"
        const val SETTLE_MS = 300L

        /** At least six: enough cards to fill a phone screen and reach the interest card's position. */
        const val STORED_CARDS = 8L
    }
}

/** Whether the product access notice is composed in place of the product (N16). */
internal fun ComposeTestRule.showsAccessNotice(): Boolean =
    runCatching { onAllNodesWithTag(PRODUCT_ACCESS_NOTICE_TAG).fetchSemanticsNodes().size }.getOrDefault(0) == 1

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
