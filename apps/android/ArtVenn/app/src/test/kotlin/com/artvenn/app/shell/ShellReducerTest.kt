package com.artvenn.app.shell

import com.artvenn.app.article.ArticleEditorEntry
import com.artvenn.model.CommunityReportTarget
import com.artvenn.model.CommunityReportTargetType
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.HomeFeed
import com.artvenn.reading.LinkDestination
import com.artvenn.reading.LinkLayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The shell reducer against the shell-relevant cases of
 * apps/web/features/product-shell/product-shell.test.tsx and the open, close and Back rules
 * of product-shell.tsx (history-router spec section 5), reduced to the A1 layers.
 */
class ShellReducerTest {
    private val catalog = "catalog-one"
    private val work = ContentTarget(ContentTargetType.WORK, "work-" + "a".repeat(32))

    private fun ShellState.then(vararg actions: ShellAction): ShellState =
        actions.fold(this) { state, action -> ShellReducer.reduce(state, action) }

    private fun assertRefused(state: ShellState, action: ShellAction) =
        assertSame(state, ShellReducer.reduce(state, action))

    private val bare = ShellState()

    @Test
    fun aSharedThreadLinkOpensTheDiscussThreadsTab() {
        val id = "thread-" + "c".repeat(32)
        val linked = bare.then(ShellAction.ApplyLink(LinkDestination(layer = LinkLayer.Thread(id))))
        assertEquals(Destination.DISCUSSION, linked.destination)
        assertEquals(DiscussionTab.THREADS, linked.discussionTab)
        assertEquals(ShellLayer.ThreadDetail(id), linked.topLayer)
    }

    @Test
    fun anOpenEditorKeepsItsDraftOnIncomingLinksAndDoesNotReplayCreationAfterRestore() {
        val discussion = bare.then(ShellAction.SelectDestination(Destination.DISCUSSION))
        val editor = discussion.then(ShellAction.OpenArticleAuthoring(ArticleEditorEntry.NEW))
        assertEquals(ShellLayer.ArticleAuthoring(ArticleEditorEntry.NEW), editor.topLayer)
        assertRefused(editor, ShellAction.ApplyLink(LinkDestination(layer = LinkLayer.Detail(catalog))))
        val restored = ShellStateCodec.decode(ShellStateCodec.encode(editor))
        assertEquals(ShellLayer.ArticleAuthoring(ArticleEditorEntry.DRAFTS), restored.topLayer)
        assertEquals(discussion, editor.then(ShellAction.CloseLayer("article-authoring")))
    }

    @Test
    fun publicArticleBackRestoresDraftsAndNeverReplaysCreation() {
        val id = "article-" + "e".repeat(32)
        val discussion = bare.then(ShellAction.SelectDestination(Destination.DISCUSSION))
        val create = discussion.then(ShellAction.OpenArticleAuthoring(ArticleEditorEntry.NEW))
        val opened = create.then(ShellAction.OpenEditorialDetail(id))
        assertEquals(ShellLayer.EditorialDetail(id, false), opened.topLayer)
        val restored = ShellStateCodec.decode(ShellStateCodec.encode(opened))
        assertEquals(ShellLayer.ArticleAuthoring(ArticleEditorEntry.DRAFTS), restored.layers.first())
        assertEquals(opened.topLayer, restored.topLayer)
        assertEquals(create, opened.then(ShellAction.CloseLayer(requireNotNull(opened.topLayer).identity)))
    }

    @Test
    fun anArticleViewerOpensOnlyAboveThatArticleAndReturnsToIt() {
        val id = "article-" + "a".repeat(32)
        val article = bare.then(ShellAction.OpenEditorialDetail(id))
        val open = ShellAction.OpenArticleViewer(id, "reference-1", "image-1")
        val viewer = article.then(open)
        assertEquals(ShellLayer.Viewer(ViewerOwner.EditorialArticle(id, "reference-1"), "image-1"), viewer.topLayer)
        assertEquals(article, viewer.then(ShellAction.Back))
        assertEquals(viewer, ShellStateCodec.decode(ShellStateCodec.encode(viewer)))
        assertRefused(bare, open)
        assertRefused(article, open.copy(articleId = "article-" + "b".repeat(32)))
        assertRefused(article, open.copy(referenceId = "bad / reference"))
        assertRefused(bare.then(ShellAction.OpenEditorialDetail("collection-" + "a".repeat(32), collection = true)), open)
    }

    @Test
    fun theLiveWorkShortcutPreservesDetailReportGuardsAndReturnsToDiscover() {
        val target = CommunityReportTarget(CommunityReportTargetType.WORK, work.id)
        val report = ShellAction.OpenLiveWorkReport(work.id)
        val opened = bare.then(report)
        assertEquals(ShellLayer.Support(SupportDestination.REPORT, target), opened.topLayer)
        assertEquals(bare, opened.then(ShellAction.Back))
        assertRefused(opened, report)
        assertRefused(bare, ShellAction.OpenReport(target))
        assertRefused(bare, report.copy(workId = "invalid"))
        assertRefused(bare.then(ShellAction.SelectHomeFeed(HomeFeed.TIMELINE)), report)
        assertRefused(bare.then(ShellAction.OpenWorkDetail(work.id)), report)
    }

    @Test
    fun commentsOnATextOnlyFeedItemOpenDetailAtItsDiscussion() {
        val work = ContentTarget(ContentTargetType.WORK, "work-" + "3".repeat(32))
        val action = ShellAction.OpenContentComments(work)
        val detail = bare.then(action)
        assertEquals(ShellLayer.WorkDetail(work.id, openComments = true), detail.topLayer)
        assertEquals(bare, detail.then(ShellAction.Back))
        val otherFeed = bare.then(ShellAction.SelectHomeFeed(HomeFeed.CALLIGRAPHY))
        assertEquals(otherFeed, otherFeed.then(action))
    }

    @Test
    fun openingAnAuthorsAvatarFromTheirConversationKeepsThatConversationForBack() {
        val author = "user-" + "1".repeat(32)
        val conversation = bare.then(ShellAction.OpenProfile(author), ShellAction.OpenMessageWith(author, "作者"))
        val reopened = conversation.then(ShellAction.OpenProfile(author))
        assertEquals(ShellLayer.Profile(author, fromMessages = true), reopened.topLayer)
        assertEquals(conversation, reopened.then(ShellAction.Back))
    }

    @Test
    fun openingATopicUsesASeparateLayerAndMaintainsItsPublishingContext() {
        val expected = "thread-" + "a".repeat(32)
        val unrelated = "thread-" + "b".repeat(32)
        val list = bare.then(
            ShellAction.SelectDestination(Destination.DISCUSSION),
            ShellAction.SelectDiscussionTab(DiscussionTab.THREADS),
        )
        val detail = list.then(ShellAction.OpenThread(expected))
        assertEquals(ShellLayer.ThreadDetail(expected), detail.topLayer)
        assertEquals(detail, detail.then(ShellAction.OpenPublishing(threadId = unrelated)))
        assertEquals(ShellLayer.Publishing(threadId = expected), detail.then(ShellAction.OpenPublishing(threadId = expected)).topLayer)
        assertEquals(list, detail.then(ShellAction.Back))
    }

    @Test
    fun timelineComposerAcceptsOnlyItsOpenEntryAndKeepsThatEntryAfterTheReceipt() {
        val timeline = bare.then(ShellAction.OpenTimelineEntry("east-han"))
        assertRefused(timeline, ShellAction.OpenPublishing(timelineEntryId = "west-han"))
        val publisher = timeline.then(ShellAction.OpenPublishing(timelineEntryId = "east-han"))
        assertEquals(ShellLayer.Publishing("east-han"), publisher.topLayer)
        val submitted = publisher.then(ShellAction.OpenPublishedWork(work.id))
        assertEquals(listOf(ShellLayer.TimelineEntry("east-han"), ShellLayer.WorkDetail(work.id)), submitted.layers)
    }

    @Test
    fun adjacentTimelineEntryReplacesTheCurrentDeckAndBackReturnsToItsOriginalSurface() {
        val first = bare.then(ShellAction.OpenTimelineEntry("first"))
        val next = first.then(ShellAction.OpenTimelineEntry("second"))
        assertEquals(listOf(ShellLayer.TimelineEntry("second")), next.layers)
        assertEquals(bare, next.then(ShellAction.Back))
    }

    @Test
    fun opensOnHomeWithDiscoverAndNews() {
        assertEquals(Destination.HOME, bare.destination)
        assertEquals(HomeFeed.DISCOVER, bare.homeFeed)
        assertEquals(DiscussionTab.NEWS, bare.discussionTab)
        assertEquals(emptyList<ShellLayer>(), bare.layers)
        assertEquals(setOf(HomeFeed.DISCOVER), bare.openedHomeFeeds)
        assertFalse(bare.handlesBack)
    }

    // product-shell.test.tsx: "tap commits via one history replacement".
    @Test
    fun aDestinationTapSwitchesWithoutAddingBackEntries() {
        val user = bare.then(ShellAction.SelectDestination(Destination.DISCUSSION), ShellAction.SelectDestination(Destination.USER))
        assertEquals(Destination.USER, user.destination)
        assertEquals(emptyList<ShellLayer>(), user.layers)
        // Back never walks between destinations: it returns to 首页 at once.
        assertEquals(Destination.HOME, user.then(ShellAction.Back).destination)
    }

    // product-shell.tsx commitDestination: tapping the active destination does nothing.
    @Test
    fun tappingTheActiveDestinationDoesNothing() {
        assertRefused(bare, ShellAction.SelectDestination(Destination.HOME))
        assertRefused(bare, ShellAction.SelectHomeFeed(HomeFeed.DISCOVER))
        assertRefused(bare, ShellAction.SelectDiscussionTab(DiscussionTab.NEWS))
    }

    @Test
    fun destinationsKeepTheirOwnTabs() {
        val state = bare.then(
            ShellAction.SelectHomeFeed(HomeFeed.INSCRIPTIONS),
            ShellAction.SelectDestination(Destination.DISCUSSION),
            ShellAction.SelectDiscussionTab(DiscussionTab.TOPICS),
            ShellAction.SelectDestination(Destination.HOME),
        )
        assertEquals(HomeFeed.INSCRIPTIONS, state.homeFeed)
        assertEquals(DiscussionTab.TOPICS, state.discussionTab)
    }

    @Test
    fun aFeedCountsAsOpenedFromItsFirstSelection() {
        val state = bare.then(ShellAction.SelectHomeFeed(HomeFeed.CALLIGRAPHY), ShellAction.SelectHomeFeed(HomeFeed.DISCOVER))
        assertEquals(setOf(HomeFeed.DISCOVER, HomeFeed.CALLIGRAPHY), state.openedHomeFeeds)
        assertFalse(HomeFeed.TIMELINE in state.openedHomeFeeds)
    }

    // product-shell.tsx navigatePrimary: refused while any layer is open.
    @Test
    fun destinationAndTabSwitchesAreRefusedUnderALayer() {
        for (layered in listOf(
            bare.then(ShellAction.OpenSearch),
            bare.then(ShellAction.OpenSettings),
            bare.then(ShellAction.OpenDetail(catalog)),
            bare.then(ShellAction.OpenFeedViewer(work, "media-1")),
        )) {
            assertTrue(layered.layers.isNotEmpty())
            assertRefused(layered, ShellAction.SelectDestination(Destination.USER))
            assertRefused(layered, ShellAction.SelectHomeFeed(HomeFeed.TIMELINE))
            assertRefused(layered, ShellAction.SelectDiscussionTab(DiscussionTab.TOPICS))
        }
    }

    // product-shell.test.tsx: "settings from each destination".
    @Test
    fun settingsOpensFromEveryBareDestination() {
        for (destination in Destination.entries) {
            val state = bare.then(ShellAction.SelectDestination(destination), ShellAction.OpenSettings)
            assertEquals(listOf<ShellLayer>(ShellLayer.Settings()), state.layers)
            assertEquals(destination, state.destination)
        }
    }

    @Test
    fun searchSettingsAndDetailNeverOverlapExceptSearchThenDetail() {
        val search = bare.then(ShellAction.OpenSearch)
        assertRefused(search, ShellAction.OpenSettings)
        assertRefused(search, ShellAction.OpenSearch)
        val settings = bare.then(ShellAction.OpenSettings)
        assertRefused(settings, ShellAction.OpenSearch)
        assertRefused(settings, ShellAction.OpenDetail(catalog))
        val detail = bare.then(ShellAction.OpenDetail(catalog))
        assertRefused(detail, ShellAction.OpenSearch)
        assertRefused(detail, ShellAction.OpenSettings)
        // The same record already open is a no-op; another Detail does not stack in A1.
        assertRefused(detail, ShellAction.OpenDetail(catalog))
        assertRefused(detail, ShellAction.OpenDetail("catalog-two"))

        val fromSearch = search.then(ShellAction.OpenDetail(catalog))
        assertEquals(listOf(ShellLayer.Search, ShellLayer.Detail(catalog)), fromSearch.layers)
        // Back returns to Search with its own state, then to the destination.
        assertEquals(listOf<ShellLayer>(ShellLayer.Search), fromSearch.then(ShellAction.Back).layers)
        assertEquals(bare, fromSearch.then(ShellAction.Back, ShellAction.Back))
    }

    // product-shell.tsx openContent and the open/change Viewer calls: identifier rules.
    @Test
    fun refusesInvalidIdentifiers() {
        for (id in listOf("", "invalid id", "c".repeat(129), "a\u3000b", "a\u00A0b")) {
            assertRefused(bare, ShellAction.OpenDetail(id))
        }
        val detail = bare.then(ShellAction.OpenDetail("c".repeat(128)))
        assertEquals(listOf<ShellLayer>(ShellLayer.Detail("c".repeat(128))), detail.layers)
        for (media in listOf("", "media 2", "m".repeat(129))) {
            assertRefused(detail, ShellAction.OpenDetailViewer("c".repeat(128), media))
            assertRefused(bare, ShellAction.OpenFeedViewer(work, media))
        }
        assertRefused(bare, ShellAction.OpenFeedViewer(ContentTarget(ContentTargetType.UNKNOWN, "x"), "media-1"))
        assertRefused(bare, ShellAction.OpenFeedViewer(ContentTarget(ContentTargetType.CATALOG, ""), "media-1"))
    }

    @Test
    fun theViewerOpensOnlyOverItsDetailOrAFeedPost() {
        assertRefused(bare, ShellAction.OpenDetailViewer(catalog, "media-1"))
        val detail = bare.then(ShellAction.OpenDetail(catalog))
        assertRefused(detail, ShellAction.OpenDetailViewer("catalog-two", "media-1"))
        assertRefused(detail, ShellAction.OpenFeedViewer(work, "media-1"))
        val viewer = detail.then(ShellAction.OpenDetailViewer(catalog, "media-1"))
        assertEquals(ShellLayer.Viewer(ViewerOwner.Detail(catalog), "media-1"), viewer.topLayer)
        assertRefused(viewer, ShellAction.OpenDetailViewer(catalog, "media-2"))

        // The feed Viewer opens only from bare 首页.
        assertRefused(bare.then(ShellAction.SelectDestination(Destination.USER)), ShellAction.OpenFeedViewer(work, "media-1"))
        assertRefused(bare.then(ShellAction.OpenSearch), ShellAction.OpenFeedViewer(work, "media-1"))
        val feedViewer = bare.then(ShellAction.OpenFeedViewer(work, "media-1"))
        assertEquals(listOf<ShellLayer>(ShellLayer.Viewer(ViewerOwner.FeedPost(work), "media-1")), feedViewer.layers)
        assertRefused(feedViewer, ShellAction.OpenDetail(catalog))
        assertEquals(bare, feedViewer.then(ShellAction.Back))
    }

    // product-history.test.ts: "keeps media navigation on one URL layer".
    @Test
    fun pagingTheViewerKeepsOneLayerAndItsIdentity() {
        val viewer = bare.then(ShellAction.OpenDetail(catalog), ShellAction.OpenDetailViewer(catalog, "media-1"))
        val paged = viewer.then(ShellAction.ChangeViewerMedia("media-2"))
        assertEquals(2, paged.layers.size)
        assertEquals("media-2", (paged.topLayer as ShellLayer.Viewer).mediaId)
        assertEquals(viewer.topLayer?.identity, paged.topLayer?.identity)
        assertRefused(paged, ShellAction.ChangeViewerMedia("media-2"))
        assertRefused(paged, ShellAction.ChangeViewerMedia("bad id"))
        assertRefused(bare.then(ShellAction.OpenDetail(catalog)), ShellAction.ChangeViewerMedia("media-2"))
    }

    @Test
    fun backClosesTheTopLayerThenReturnsHomeThenLeaves() {
        val stack = bare.then(
            ShellAction.SelectHomeFeed(HomeFeed.INSCRIPTIONS),
            ShellAction.OpenSearch,
            ShellAction.OpenDetail(catalog),
            ShellAction.OpenDetailViewer(catalog, "media-1"),
        )
        val afterViewer = stack.then(ShellAction.Back)
        assertEquals(ShellLayer.Detail(catalog), afterViewer.topLayer)
        val afterDetail = afterViewer.then(ShellAction.Back)
        assertEquals(ShellLayer.Search, afterDetail.topLayer)
        val bareHome = afterDetail.then(ShellAction.Back)
        assertEquals(emptyList<ShellLayer>(), bareHome.layers)
        assertEquals(HomeFeed.INSCRIPTIONS, bareHome.homeFeed)
        assertFalse(bareHome.handlesBack)
        assertRefused(bareHome, ShellAction.Back)

        // From another destination: the layer first, then 首页.
        val discussion = bare.then(ShellAction.SelectDestination(Destination.DISCUSSION), ShellAction.OpenSettings)
        assertTrue(discussion.handlesBack)
        val closed = discussion.then(ShellAction.Back)
        assertEquals(Destination.DISCUSSION, closed.destination)
        assertTrue(closed.handlesBack)
        assertEquals(bare, closed.then(ShellAction.Back))
    }

    @Test
    fun aFactorFlowOpensOnlyUnderAccountSecurityAndBackReturnsToIt() {
        val settings = bare.then(ShellAction.OpenSettings)
        assertRefused(settings, ShellAction.OpenSettingsChild(SettingsChild.FACTOR))
        val security = settings.then(ShellAction.OpenSettingsChild(SettingsChild.SECURITY))
        assertRefused(security, ShellAction.OpenSettingsChild(SettingsChild.PRIVACY))
        val factor = security.then(ShellAction.OpenSettingsChild(SettingsChild.FACTOR))
        assertEquals(ShellLayer.Settings(SettingsChild.FACTOR), factor.topLayer)
        assertEquals(ShellLayer.Settings(SettingsChild.SECURITY), factor.then(ShellAction.Back).topLayer)
        assertEquals(ShellLayer.Settings(), factor.then(ShellAction.Back, ShellAction.Back).topLayer)
        assertEquals(ShellLayer.Settings(), factor.then(ShellAction.ShowSettingsRoot).topLayer)
        assertRefused(settings, ShellAction.ShowSettingsRoot)
        assertRefused(bare, ShellAction.ShowSettingsRoot)
    }

    @Test
    fun backLeavesASettingsChildBeforeSettings() {
        val child = bare.then(ShellAction.OpenSettings, ShellAction.OpenSettingsChild(SettingsChild.DISPLAY))
        assertEquals(ShellLayer.Settings(SettingsChild.DISPLAY), child.topLayer)
        assertRefused(child, ShellAction.OpenSettingsChild(SettingsChild.DISPLAY))
        val root = child.then(ShellAction.Back)
        assertEquals(ShellLayer.Settings(), root.topLayer)
        assertEquals(child.topLayer?.identity, root.topLayer?.identity)
        assertEquals(bare, root.then(ShellAction.Back))
        assertRefused(bare, ShellAction.OpenSettingsChild(SettingsChild.DISPLAY))
    }

    @Test
    fun aLayerCloseControlClosesOnlyTheTopLayer() {
        val stack = bare.then(ShellAction.OpenSearch, ShellAction.OpenDetail(catalog))
        assertRefused(stack, ShellAction.CloseLayer(ShellLayer.Search.identity))
        assertEquals(listOf<ShellLayer>(ShellLayer.Search), stack.then(ShellAction.CloseLayer(ShellLayer.Detail(catalog).identity)).layers)
    }

    // Cold-start link order (product-shell.tsx): Primary(home) -> Detail -> Viewer.
    @Test
    fun aLinkOpensOnHomeWithItsFeedAndLayers() {
        val viewer = bare.then(ShellAction.ApplyLink(LinkDestination(HomeFeed.TIMELINE, LinkLayer.Viewer(catalog, "media-1"))))
        assertEquals(Destination.HOME, viewer.destination)
        assertEquals(HomeFeed.TIMELINE, viewer.homeFeed)
        assertTrue(HomeFeed.TIMELINE in viewer.openedHomeFeeds)
        assertEquals(
            listOf(ShellLayer.Detail(catalog), ShellLayer.Viewer(ViewerOwner.Detail(catalog), "media-1")),
            viewer.layers,
        )
        // Back from the Viewer returns to the Detail, then to 首页.
        assertEquals(listOf<ShellLayer>(ShellLayer.Detail(catalog)), viewer.then(ShellAction.Back).layers)
        assertEquals(emptyList<ShellLayer>(), viewer.then(ShellAction.Back, ShellAction.Back).layers)

        val settings = bare.then(ShellAction.ApplyLink(LinkDestination(layer = LinkLayer.Settings)))
        assertEquals(listOf<ShellLayer>(ShellLayer.Settings()), settings.layers)
    }

    @Test
    fun aLinkReplacesOpenLayersAndLandsOnHome() {
        val busy = bare.then(
            ShellAction.SelectDiscussionTab(DiscussionTab.THREADS),
            ShellAction.SelectDestination(Destination.USER),
            ShellAction.OpenSettings,
            ShellAction.OpenSettingsChild(SettingsChild.DISPLAY),
        )
        val detail = busy.then(ShellAction.ApplyLink(LinkDestination(layer = LinkLayer.Detail(catalog))))
        assertEquals(Destination.HOME, detail.destination)
        assertEquals(HomeFeed.DISCOVER, detail.homeFeed)
        assertEquals(listOf<ShellLayer>(ShellLayer.Detail(catalog)), detail.layers)
        assertEquals(DiscussionTab.THREADS, detail.discussionTab)
        // A later-increment shape opens bare 首页.
        val home = busy.then(ShellAction.ApplyLink(LinkDestination.HOME))
        assertEquals(Destination.HOME, home.destination)
        assertEquals(emptyList<ShellLayer>(), home.layers)
    }

    // A2a (N02, N05, N08, N15): product-shell.tsx openProfile and openContent for a work.
    private val author = "user-" + "b".repeat(32)
    private val otherAuthor = "user-" + "c".repeat(32)
    private val workId = work.id

    @Test
    fun aProfileOpensFromABareDestinationAndWorkDetailOverIt() {
        val profile = bare.then(ShellAction.OpenProfile(author))
        assertEquals(listOf<ShellLayer>(ShellLayer.Profile(author)), profile.layers)
        // The same profile on top: no change.
        assertRefused(profile, ShellAction.OpenProfile(author))
        // Detail opens over the profile; Back returns to it.
        val detail = profile.then(ShellAction.OpenWorkDetail(workId))
        assertEquals(listOf(ShellLayer.Profile(author), ShellLayer.WorkDetail(workId)), detail.layers)
        assertRefused(detail, ShellAction.OpenWorkDetail(workId))
        assertEquals(profile, detail.then(ShellAction.Back))
        assertEquals(
            listOf(ShellLayer.Profile(author), ShellLayer.Detail(catalog)),
            profile.then(ShellAction.OpenDetail(catalog)).layers,
        )
        // From another destination too; Back closes the layer, then returns to 首页.
        val user = bare.then(ShellAction.SelectDestination(Destination.USER), ShellAction.OpenProfile(author))
        assertEquals(Destination.USER, user.destination)
        assertEquals(Destination.HOME, user.then(ShellAction.Back, ShellAction.Back).destination)
    }

    @Test
    fun aWorkDetailOpensFromAFeedPostAndItsAuthorRowOpensTheProfile() {
        val detail = bare.then(ShellAction.OpenWorkDetail(workId))
        assertEquals(listOf<ShellLayer>(ShellLayer.WorkDetail(workId)), detail.layers)
        val profile = detail.then(ShellAction.OpenProfile(author))
        assertEquals(listOf(ShellLayer.WorkDetail(workId), ShellLayer.Profile(author)), profile.layers)
        // Another author's profile from a people list stacks; the same one already open is returned to.
        val other = profile.then(ShellAction.OpenProfile(otherAuthor))
        assertEquals(3, other.layers.size)
        assertEquals(profile.layers, other.then(ShellAction.OpenProfile(author)).layers)
        // Opening the work again from the profile returns to its open Detail: one layer per identity.
        assertEquals(detail.layers, profile.then(ShellAction.OpenWorkDetail(workId)).layers)
        // Search -> work Detail, as Search -> Detail.
        assertEquals(
            listOf(ShellLayer.Search, ShellLayer.WorkDetail(workId)),
            bare.then(ShellAction.OpenSearch, ShellAction.OpenWorkDetail(workId)).layers,
        )
    }

    @Test
    fun profileAndWorkDetailKeepTheM06Exclusions() {
        val search = bare.then(ShellAction.OpenSearch)
        assertRefused(search, ShellAction.OpenProfile(author))
        val settings = bare.then(ShellAction.OpenSettings)
        assertRefused(settings, ShellAction.OpenProfile(author))
        assertRefused(settings, ShellAction.OpenWorkDetail(workId))
        val viewer = bare.then(ShellAction.OpenFeedViewer(work, "media-1"))
        assertRefused(viewer, ShellAction.OpenProfile(author))
        assertRefused(viewer, ShellAction.OpenWorkDetail(workId))
        // A Catalog Detail over a work Detail or another Catalog Detail stays refused (as in A1).
        assertRefused(bare.then(ShellAction.OpenWorkDetail(workId)), ShellAction.OpenDetail(catalog))
        // Search, Settings and destination switches stay refused under the new layers.
        val profile = bare.then(ShellAction.OpenProfile(author))
        assertRefused(profile, ShellAction.OpenSearch)
        assertRefused(profile, ShellAction.OpenSettings)
        assertRefused(profile, ShellAction.SelectDestination(Destination.USER))
        assertRefused(profile, ShellAction.OpenFeedViewer(work, "media-1"))
    }

    @Test
    fun theViewerOpensOverAWorkDetailOfTheSameWorkOnly() {
        val detail = bare.then(ShellAction.OpenWorkDetail(workId))
        val viewer = detail.then(ShellAction.OpenWorkDetailViewer(workId, "item-1"))
        assertEquals(
            listOf(ShellLayer.WorkDetail(workId), ShellLayer.Viewer(ViewerOwner.WorkDetail(workId), "item-1")),
            viewer.layers,
        )
        // Paging keeps one Viewer layer; Back returns to the work Detail.
        assertEquals(ShellLayer.Viewer(ViewerOwner.WorkDetail(workId), "item-2"), viewer.then(ShellAction.ChangeViewerMedia("item-2")).topLayer)
        assertEquals(detail.layers, viewer.then(ShellAction.Back).layers)
        // Another work, an invalid media id, no work Detail on top, or a Viewer already open: refused.
        assertRefused(detail, ShellAction.OpenWorkDetailViewer("work-" + "b".repeat(32), "item-1"))
        assertRefused(detail, ShellAction.OpenWorkDetailViewer(workId, "item 1"))
        assertRefused(bare, ShellAction.OpenWorkDetailViewer(workId, "item-1"))
        assertRefused(detail.then(ShellAction.OpenProfile(author)), ShellAction.OpenWorkDetailViewer(workId, "item-1"))
        assertRefused(viewer, ShellAction.OpenWorkDetailViewer(workId, "item-2"))
        // A Catalog Detail's Viewer action does not open over a work Detail.
        assertRefused(detail, ShellAction.OpenDetailViewer(workId, "item-1"))
        // No profile over the Viewer.
        assertRefused(viewer, ShellAction.OpenProfile(author))
        assertEquals("viewer:detail:work:$workId", ShellLayer.Viewer(ViewerOwner.WorkDetail(workId), "m").identity)
    }

    @Test
    fun identifiersFollowTheWebPatterns() {
        for (id in listOf("", "user-1", "user-" + "B".repeat(32), "user-" + "b".repeat(31), " user-" + "b".repeat(32), "work-" + "b".repeat(32))) {
            assertRefused(bare, ShellAction.OpenProfile(id))
        }
        for (id in listOf("", "work-1", "work-" + "A".repeat(32), "work-" + "a".repeat(33), author, "catalog-one")) {
            assertRefused(bare, ShellAction.OpenWorkDetail(id))
        }
    }

    @Test
    fun profileAndWorkLinksOpenTheirLayersOverHome() {
        val busy = bare.then(ShellAction.SelectDestination(Destination.USER), ShellAction.OpenSettings)
        val profile = busy.then(ShellAction.ApplyLink(LinkDestination(layer = LinkLayer.Profile(author))))
        assertEquals(Destination.HOME, profile.destination)
        assertEquals(listOf<ShellLayer>(ShellLayer.Profile(author)), profile.layers)
        val detail = busy.then(ShellAction.ApplyLink(LinkDestination(HomeFeed.CALLIGRAPHY, LinkLayer.WorkDetail(workId))))
        assertEquals(HomeFeed.CALLIGRAPHY, detail.homeFeed)
        assertEquals(listOf<ShellLayer>(ShellLayer.WorkDetail(workId)), detail.layers)
    }

    // N04: people-list.tsx and author-dialog.tsx (the list consumes its own history entry).
    @Test
    fun aPeopleListOpensOnTheProfileOnTopAndBackClosesItFirst() {
        val profile = bare.then(ShellAction.OpenProfile(author))
        val list = profile.then(ShellAction.OpenProfilePeople(author, ProfilePeople.FOLLOWERS))
        assertEquals(listOf<ShellLayer>(ShellLayer.Profile(author, ProfilePeople.FOLLOWERS)), list.layers)
        // The identity is the profile's: its saved state and ViewModels stay.
        assertEquals(ShellLayer.Profile(author).identity, list.topLayer?.identity)
        assertTrue(list.handlesBack)
        assertEquals(profile, list.then(ShellAction.Back))
        assertEquals(profile, list.then(ShellAction.CloseProfilePeople(author)))
        // Another author's list, a second list, or no profile on top: refused.
        assertRefused(profile, ShellAction.OpenProfilePeople(otherAuthor, ProfilePeople.FOLLOWING))
        assertRefused(list, ShellAction.OpenProfilePeople(author, ProfilePeople.FOLLOWING))
        assertRefused(bare, ShellAction.OpenProfilePeople(author, ProfilePeople.FOLLOWING))
        assertRefused(profile, ShellAction.CloseProfilePeople(author))
        assertRefused(profile.then(ShellAction.OpenWorkDetail(workId)), ShellAction.OpenProfilePeople(author, ProfilePeople.FOLLOWING))
    }

    @Test
    fun theUserDestinationOpensPeopleWithoutStackingADuplicateProfile() {
        val own = bare.copy(destination = Destination.USER)
        val list = own.then(ShellAction.OpenProfilePeople(author, ProfilePeople.FOLLOWERS))
        assertEquals(ShellLayer.Profile(author, ProfilePeople.FOLLOWERS, peopleOnly = true), list.topLayer)
        assertEquals(own, list.then(ShellAction.Back))
        assertEquals(own, list.then(ShellAction.CloseProfilePeople(author)))
        assertEquals(listOf<ShellLayer>(ShellLayer.Profile(otherAuthor)), list.then(ShellAction.OpenProfile(otherAuthor)).layers)
        assertRefused(own, ShellAction.OpenProfilePeople("invalid", ProfilePeople.FOLLOWING))
    }

    @Test
    fun aPeopleRowClosesTheListBeforeOpeningThatProfile() {
        val list = bare.then(ShellAction.OpenProfile(author), ShellAction.OpenProfilePeople(author, ProfilePeople.FOLLOWING))
        val other = list.then(ShellAction.OpenProfile(otherAuthor))
        assertEquals(listOf(ShellLayer.Profile(author), ShellLayer.Profile(otherAuthor)), other.layers)
        assertEquals(listOf<ShellLayer>(ShellLayer.Profile(author)), other.then(ShellAction.Back).layers)
        // A Detail opened from there closes the list too.
        assertEquals(
            listOf(ShellLayer.Profile(author), ShellLayer.WorkDetail(workId)),
            list.then(ShellAction.OpenWorkDetail(workId)).layers,
        )
    }

    @Test
    fun layerIdentitiesAreStable() {
        assertEquals("search", ShellLayer.Search.identity)
        assertEquals("settings", ShellLayer.Settings(SettingsChild.DISPLAY).identity)
        assertEquals("detail:catalog:catalog-one", ShellLayer.Detail(catalog).identity)
        assertEquals("viewer:detail:catalog:catalog-one", ShellLayer.Viewer(ViewerOwner.Detail(catalog), "m").identity)
        assertEquals("viewer:feed-post:work:${work.id}", ShellLayer.Viewer(ViewerOwner.FeedPost(work), "m").identity)
        assertEquals("profile:$author", ShellLayer.Profile(author).identity)
        assertEquals("detail:work:${work.id}", ShellLayer.WorkDetail(work.id).identity)
    }

    // A2b ruling 4: a session reset closes every layer and lands on 首页 › 发现.
    @Test
    fun aSessionResetClosesEveryLayerAndLandsOnDiscover() {
        val deep = bare.then(
            ShellAction.SelectHomeFeed(HomeFeed.INSCRIPTIONS),
            ShellAction.SelectDestination(Destination.USER),
            ShellAction.OpenDetail(catalog),
            ShellAction.OpenProfile("user-" + "b".repeat(32)),
        )
        val reset = deep.then(ShellAction.ResetSession(addAccount = false))
        assertEquals(Destination.HOME, reset.destination)
        assertEquals(HomeFeed.DISCOVER, reset.homeFeed)
        assertEquals(emptyList<ShellLayer>(), reset.layers)
        assertTrue(HomeFeed.INSCRIPTIONS in reset.openedHomeFeeds)
        // 添加账号 and 重新登录 land on 设置 › 切换账号; Back returns to its root, then to 发现.
        val added = deep.then(ShellAction.ResetSession(addAccount = true))
        assertEquals(listOf<ShellLayer>(ShellLayer.Settings(SettingsChild.ACCOUNTS)), added.layers)
        assertEquals(listOf<ShellLayer>(ShellLayer.Settings()), added.then(ShellAction.Back).layers)
        assertEquals(emptyList<ShellLayer>(), added.then(ShellAction.Back, ShellAction.Back).layers)
    }

    // A2b B01: the Detail like and double tap hook (slice 7 calls it) opens sign-in over the Detail,
    // and success or 返回原页面 returns to that Detail with its state.
    @Test
    fun theDetailSignInHookOpensOverTheDetailAndReturnsToIt() {
        for (detail in listOf(ShellAction.OpenDetail(catalog), ShellAction.OpenWorkDetail(work.id))) {
            val opened = bare.then(detail)
            val signIn = opened.then(ShellAction.OpenSignIn())
            assertEquals(ShellLayer.SignIn(), signIn.topLayer)
            assertEquals(opened, signIn.then(ShellAction.CloseLayer(ShellLayer.SignIn().identity)))
            assertEquals(opened, signIn.then(ShellAction.Back))
        }
    }

    // A2b B17: the closed-beta notice's 登录 opens the sign-in layer over whatever the shell holds.
    @Test
    fun theNoticeSignInOpensOverAnyLayerOnce() {
        val search = bare.then(ShellAction.OpenSearch)
        assertRefused(search, ShellAction.OpenSignIn())
        val over = search.then(ShellAction.OpenSignInFromNotice)
        assertEquals(ShellLayer.SignIn(), over.topLayer)
        assertRefused(over, ShellAction.OpenSignInFromNotice)
        assertEquals(search, over.then(ShellAction.CloseLayer(ShellLayer.SignIn().identity)))
    }
    @Test
    fun anEditWaitingForAFailedQueueOpensThatQueueInItsPlace() {
        val detail = bare.then(ShellAction.OpenWorkDetail(work.id))
        val waiting = detail.then(ShellAction.OpenPublishing(editDraftId = "work-draft-" + "e".repeat(32)))
        val queue = waiting.then(ShellAction.OpenPublishing())
        assertEquals(detail.layers + ShellLayer.Publishing(), queue.layers)
        // Only a bare open from an edit: a new work layer is not opened again over itself.
        assertRefused(queue, ShellAction.OpenPublishing())
        assertRefused(waiting, ShellAction.OpenPublishing(timelineEntryId = "east-han"))
    }
}
