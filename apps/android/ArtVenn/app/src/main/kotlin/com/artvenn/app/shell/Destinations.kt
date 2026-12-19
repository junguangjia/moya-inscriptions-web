package com.artvenn.app.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import com.artvenn.app.discussion.LocalThreadSources
import com.artvenn.app.messages.LocalSupportSources
import com.artvenn.app.discussion.ThreadTopicPane
import com.artvenn.app.editorial.EditorialIndex
import com.artvenn.app.editorial.TimelinePanel
import com.artvenn.app.R
import com.artvenn.app.article.ArticleEditorEntry
import com.artvenn.app.article.LocalArticleEditorAccess
import com.artvenn.app.catalog.CalligraphyPanel
import com.artvenn.app.catalog.InscriptionsPanel
import com.artvenn.app.discover.DiscoverPanel
import com.artvenn.app.discover.ViewingImage
import com.artvenn.app.messages.LocalMessageSources
import com.artvenn.app.profile.ProfileMediaIcons
import com.artvenn.app.profile.UserPage
import com.artvenn.app.profile.UserPageHeader
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennMotion
import com.artvenn.designsystem.MotionDuration
import com.artvenn.designsystem.MotionEasing
import com.artvenn.designsystem.ArtVennHeaderIconButton
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.designsystem.ArtVennInterimState
import com.artvenn.designsystem.ArtVennTabIcons
import com.artvenn.designsystem.artVennBottomBarClearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.designsystem.ArtVennTopTab
import com.artvenn.designsystem.ArtVennTopTabs
import com.artvenn.designsystem.HeaderIconButtonStyle
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.CommunityReportTarget
import com.artvenn.model.CommunityReportTargetType
import com.artvenn.model.isPublicUserId
import com.artvenn.reading.HomeFeed
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull

// apps/web/features/home/home-screen.module.css (phone, 1 px = 1 dp): header min-height
// 52 + safe top, 8 px side padding, 44 px side columns and a 1 px border.
private val HeaderMinHeight = 52.dp
private val HeaderPaddingInline = 8.dp
private val HeaderSlot = 44.dp
private val HeaderRule = 1.dp

// home-screen.module.css .panel: padding 12px 8px calc(96px + safe-bottom).
private val PanelPaddingTop = 12.dp
private val PanelPaddingInline = 8.dp
private val PanelPaddingBottom = 96.dp

// apps/web/features/user/user-presentation.module.css .header: grid 44px minmax(48px, 1fr)
// auto, gap 8 (--yoyi-space-3), padding-inline max(12 (--yoyi-space-4), safe area).
private val UserHeaderGap = 8.dp
private val UserHeaderInline = 12.dp

/** Whether a destination's content drives work (selected, visible, no layer above). */
internal data class DestinationContext(
    val visible: Boolean,
    val searchFocus: FocusRequester,
    val settingsFocus: FocusRequester,
    val messagesFocus: FocusRequester,
    val unread: InboxBadgeCount,
    val onAction: (ShellAction) -> Unit,
)

@Composable
private fun panelPadding(): PaddingValues {
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    return PaddingValues(
        start = PanelPaddingInline,
        top = PanelPaddingTop,
        end = PanelPaddingInline,
        bottom = PanelPaddingBottom + bottom,
    )
}

/** 首页: the search action, the 发现/时间轴/碑刻/书帖 tabs and their pager (M03). */
@Composable
internal fun HomeDestination(state: ShellState, context: DestinationContext, modifier: Modifier = Modifier) {
    val feeds = HomeFeed.entries
    val labels = listOf(
        stringResource(R.string.home_tab_discover),
        stringResource(R.string.home_tab_timeline),
        stringResource(R.string.home_tab_inscriptions),
        stringResource(R.string.home_tab_calligraphy),
    )
    // 发现 has no icon on the phone (home-screen.tsx).
    val tabs = remember(labels) {
        listOf(
            ArtVennTopTab(HomeFeed.DISCOVER.wireValue, labels[0]),
            ArtVennTopTab(HomeFeed.TIMELINE.wireValue, labels[1], ArtVennTabIcons.Timeline),
            ArtVennTopTab(HomeFeed.INSCRIPTIONS.wireValue, labels[2], ArtVennTabIcons.Inscriptions),
            ArtVennTopTab(HomeFeed.CALLIGRAPHY.wireValue, labels[3], ArtVennTabIcons.Calligraphy),
        )
    }
    val pager = rememberPagerState(initialPage = state.homeFeed.ordinal) { feeds.size }
    val feedStates = rememberSaveableStateHolder()
    FollowSelection(pager, state.homeFeed.ordinal) { context.onAction(ShellAction.SelectHomeFeed(feeds[it])) }
    val padding = panelPadding()
    val onAction by rememberUpdatedState(context.onAction)
    val openDetail: (String) -> Unit = remember { { catalogId -> onAction(ShellAction.OpenDetail(catalogId)) } }
    val openWorkDetail: (String) -> Unit = remember { { workId -> onAction(ShellAction.OpenWorkDetail(workId)) } }
    val openProfile: (String) -> Unit = remember { { authorId -> onAction(ShellAction.OpenProfile(authorId)) } }
    val openComments: (ContentTarget) -> Unit = remember { { target -> onAction(ShellAction.OpenContentComments(target)) } }
    val signInForColophon: () -> Unit = remember { { onAction(ShellAction.OpenSignIn()) } }
    val reportLiveWork: (String) -> Unit = remember { { id -> onAction(ShellAction.OpenLiveWorkReport(id)) } }
    val reportColophon: (String) -> Unit = remember {
        { id -> if (isPublicUserId(id)) onAction(ShellAction.OpenReport(CommunityReportTarget(CommunityReportTargetType.COMMENT, id))) }
    }
    val openFeedViewer: (ContentTarget, String) -> Unit = remember {
        { target, mediaId -> onAction(ShellAction.OpenFeedViewer(target, mediaId)) }
    }
    // The feed Viewer's image, which its post's stage follows (M26).
    val viewing = (state.topLayer as? ShellLayer.Viewer)?.let { viewer ->
        (viewer.owner as? ViewerOwner.FeedPost)?.let { ViewingImage(it.target, viewer.mediaId) }
    }
    Column(modifier.fillMaxSize()) {
        DestinationHeader(
            start = { SearchAction(context) },
            end = { MessageAction(context) },
            center = {
                ArtVennTopTabs(
                    tabs = tabs,
                    selectedIndex = state.homeFeed.ordinal,
                    progress = { pager.currentPage + pager.currentPageOffsetFraction },
                    onSelect = { context.onAction(ShellAction.SelectHomeFeed(feeds[it])) },
                    tabListLabel = stringResource(R.string.home_tabs_label),
                )
            },
        )
        HorizontalPager(
            state = pager,
            modifier = Modifier.weight(1f).fillMaxWidth().testTag(HOME_PAGER_TAG),
            beyondViewportPageCount = 1,
            key = { feeds[it].wireValue },
        ) { page ->
            val feed = feeds[page]
            val active = context.visible && state.homeFeed == feed
            // A feed other than 发现 is composed, and so loads, only once it has been opened.
            if (feed in state.openedHomeFeeds) {
                feedStates.SaveableStateProvider(feed.wireValue) {
                    when (feed) {
                        HomeFeed.DISCOVER -> DiscoverPanel(
                            active, padding, openDetail, openWorkDetail, openProfile, openFeedViewer, viewing = viewing,
                            onOpenComments = openComments, onSignInForColophon = signInForColophon, onReportColophon = reportColophon,
                            onReportLiveWork = if (LocalSupportSources.current != null) reportLiveWork else null,
                        )
                        HomeFeed.TIMELINE -> TimelinePanel(active, padding, state.timelineYear) {
                            context.onAction(ShellAction.OpenTimelineEntry(it))
                        }
                        HomeFeed.INSCRIPTIONS -> InscriptionsPanel(active, padding, openDetail)
                        HomeFeed.CALLIGRAPHY -> CalligraphyPanel(active, padding, openDetail)
                    }
                }
            } else {
                Box(Modifier.fillMaxSize())
            }
        }
    }
}

/** 讨论: the search action, the 近闻/话题/专题 tabs and their pager, each panel interim (M04). */
@Composable
internal fun DiscussionDestination(state: ShellState, context: DestinationContext, modifier: Modifier = Modifier) {
    val feeds = DiscussionTab.entries
    val labels = listOf(
        stringResource(R.string.discussion_tab_news),
        stringResource(R.string.discussion_tab_threads),
        stringResource(R.string.discussion_tab_topics),
    )
    // Every 讨论 tab has its icon, the first included (discussion-screen.tsx).
    val tabs = remember(labels) {
        listOf(
            ArtVennTopTab("news", labels[0], ArtVennTabIcons.News),
            ArtVennTopTab("threads", labels[1], ArtVennTabIcons.Threads),
            ArtVennTopTab("topics", labels[2], ArtVennTabIcons.Topics),
        )
    }
    val pager = rememberPagerState(initialPage = state.discussionTab.ordinal) { feeds.size }
    FollowSelection(pager, state.discussionTab.ordinal) { context.onAction(ShellAction.SelectDiscussionTab(feeds[it])) }
    val threadSources = LocalThreadSources.current
    val padding = panelPadding()
    Column(modifier.fillMaxSize()) {
        DestinationHeader(
            start = { SearchAction(context) },
            end = { MessageAction(context) },
            center = {
                ArtVennTopTabs(
                    tabs = tabs,
                    selectedIndex = state.discussionTab.ordinal,
                    progress = { pager.currentPage + pager.currentPageOffsetFraction },
                    onSelect = { context.onAction(ShellAction.SelectDiscussionTab(feeds[it])) },
                    tabListLabel = stringResource(R.string.discussion_tabs_label),
                )
            },
        )
        HorizontalPager(
            state = pager,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            beyondViewportPageCount = 1,
            key = { feeds[it].name },
        ) { page ->
            if (feeds[page] == DiscussionTab.THREADS && threadSources != null) {
                ThreadTopicPane(
                    sources = threadSources,
                    active = context.visible && state.discussionTab == DiscussionTab.THREADS,
                    padding = padding,
                    onOpenThread = { context.onAction(ShellAction.OpenThread(it)) },
                )
            } else if (feeds[page] != DiscussionTab.THREADS) {
                EditorialIndex(
                    academic = feeds[page] == DiscussionTab.TOPICS,
                    active = context.visible && state.discussionTab == feeds[page],
                    padding = padding,
                    onOpen = { id -> context.onAction(ShellAction.OpenEditorialDetail(id)) },
                )
            } else {
                InterimPanel(padding)
            }
        }
    }
}

/**
 * 用户: the search action and the 设置 entry (M05) over the guest page (N11): the guest identity
 * and the tabs 作品 / 收藏 / 喜欢 / 历史 with the device favorites and the device history. A card
 * opens its Catalog or work Detail.
 */
@Composable
internal fun UserDestination(context: DestinationContext, modifier: Modifier = Modifier) {
    val onAction by rememberUpdatedState(context.onAction)
    val openContent: (ContentTarget) -> Unit = remember {
        { target ->
            when (target.type) {
                ContentTargetType.CATALOG -> onAction(ShellAction.OpenDetail(target.id))
                ContentTargetType.WORK -> onAction(ShellAction.OpenWorkDetail(target.id))
                ContentTargetType.UNKNOWN -> Unit
            }
        }
    }
    val direction = LocalLayoutDirection.current
    val sides = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    val navigationBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val regionLabel = stringResource(R.string.user_region_label)
    val actionsLabel = stringResource(R.string.user_actions_label)
    // The 用户 header lies over the page (the Web's `.header.coverHeader`): opaque on the page,
    // transparent over the own cover's photo until the cover has passed under it.
    val header = UserPageHeader(HeaderMinHeight) { overPhoto, passed, paper, drafts ->
        val tinted = overPhoto && !passed
        val row: @Composable () -> Unit = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (tinted) Modifier else Modifier.drawBehind { drawRect(paper()) })
                    .heightIn(min = HeaderMinHeight)
                    .padding(
                        start = max(UserHeaderInline, sides.calculateLeftPadding(direction)),
                        end = max(UserHeaderInline, sides.calculateRightPadding(direction)),
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(UserHeaderGap),
            ) {
                // The 用户 header's direct buttons take the page tint (user-presentation.module.css
                // `.header.coverHeader > button`), the search trigger included.
                SearchAction(context, if (tinted) HeaderIconButtonStyle.TINTED else HeaderIconButtonStyle.PLAIN)
                Spacer(Modifier.weight(1f))
                Row(
                    Modifier.semantics {
                        contentDescription = actionsLabel
                        isTraversalGroup = true
                    },
                    horizontalArrangement = Arrangement.spacedBy(UserHeaderGap),
                ) {
                    val buttonStyle = if (tinted) HeaderIconButtonStyle.TINTED else HeaderIconButtonStyle.PLAIN
                    if (drafts != null) {
                        ArtVennHeaderIconButton(
                            icon = ProfileMediaIcons.articleDrafts(),
                            contentDescription = stringResource(R.string.article_editor_drafts),
                            onClick = drafts,
                            style = buttonStyle,
                            modifier = Modifier.testTag("article-drafts-entry"),
                        )
                    }
                    ArtVennHeaderIconButton(
                        icon = ArtVennIcons.Settings,
                        contentDescription = stringResource(R.string.settings_open),
                        onClick = { context.onAction(ShellAction.OpenSettings) },
                        style = buttonStyle,
                        modifier = Modifier.focusRequester(context.settingsFocus),
                    )
                }
            }
        }
        // Over the photo the header wears the cover's dark theme, as the profile layer's bar does.
        if (tinted) ArtVennTheme(appearance = ArtVennAppearance.DARK, content = row) else row()
    }
    Column(
        modifier
            .fillMaxSize()
            .semantics {
                contentDescription = regionLabel
                isTraversalGroup = true
            },
    ) {
        Spacer(
            Modifier
                .fillMaxWidth()
                .background(ArtVennDesign.colors.getValue("background-page"))
                .windowInsetsTopHeight(WindowInsets.statusBars),
        )
        UserPage(
            onOpenOwnWork = { onAction(ShellAction.OpenWorkDetail(it, preferOwner = true)) },
            active = context.visible,
            contentPadding = userPagePadding(),
            onOpenContent = openContent,
            modifier = Modifier.weight(1f),
            onSignIn = { onAction(ShellAction.OpenSignIn()) },
            // The selected User page already is the return destination.
            onOpenPeople = { accountId, people -> onAction(ShellAction.OpenProfilePeople(accountId, people)) },
            // The own media editors (A2b B31, B32) open over the 用户 page.
            onOpenAvatarEditor = { photo -> onAction(ShellAction.OpenAvatarEditor(photo)) },
            onEditBackground = { onAction(ShellAction.OpenBackgroundEditor) },
            onOpenArticleDrafts = LocalArticleEditorAccess.current?.let {
                { onAction(ShellAction.OpenArticleAuthoring(ArticleEditorEntry.DRAFTS)) }
            },
            topBar = header,
            coverBottomInset = artVennBottomBarClearance(navigationBottomInset),
        )
    }
}

/**
 * The 用户 collections' padding: the profile panel's (`.panelContent`, --yoyi-space-4 above and at
 * the sides) with the shell panel's bottom clearance for the navigation bar.
 */
@Composable
private fun userPagePadding(): PaddingValues {
    val spacing = ArtVennDesign.spacing
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    return PaddingValues(
        start = spacing.getValue(4),
        top = spacing.getValue(4),
        end = spacing.getValue(4),
        bottom = PanelPaddingBottom + bottom,
    )
}

@Composable
private fun SearchAction(context: DestinationContext, style: HeaderIconButtonStyle = HeaderIconButtonStyle.PLAIN) {
    ArtVennHeaderIconButton(
        icon = ArtVennIcons.Search,
        contentDescription = stringResource(R.string.search_open),
        onClick = { context.onAction(ShellAction.OpenSearch) },
        style = style,
        modifier = Modifier.focusRequester(context.searchFocus),
    )
}

@Composable
private fun MessageAction(context: DestinationContext) {
    if (LocalMessageSources.current != null) {
        val unread = context.unread
        ArtVennHeaderIconButton(
            icon = ArtVennIcons.Message,
            contentDescription = if (unread.total == 0L) stringResource(R.string.messages_open)
            else stringResource(R.string.messages_open_unread, unread.activity, unread.conversations),
            onClick = { context.onAction(ShellAction.OpenMessages) },
            style = HeaderIconButtonStyle.PLAIN,
            modifier = Modifier.testTag("open-messages").focusRequester(context.messagesFocus),
            badge = if (unread.total > 0L) ({ InboxBadge(unread.total) }) else null,
        )
    }
}

@Composable
private fun DestinationHeader(
    start: @Composable () -> Unit,
    center: @Composable () -> Unit,
    end: @Composable () -> Unit,
) {
    val direction = LocalLayoutDirection.current
    val sides = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    val rule = ArtVennDesign.colors.getValue("border-subtle")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(ArtVennDesign.colors.getValue("background-page"))
            .drawBehind {
                val stroke = HeaderRule.toPx()
                drawLine(rule, Offset(0f, size.height - stroke / 2f), Offset(size.width, size.height - stroke / 2f), stroke)
            }
            .windowInsetsPadding(WindowInsets.statusBars)
            .heightIn(min = HeaderMinHeight)
            .padding(
                start = max(HeaderPaddingInline, sides.calculateLeftPadding(direction)),
                end = max(HeaderPaddingInline, sides.calculateRightPadding(direction)),
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(HeaderSlot), contentAlignment = Alignment.Center) { start() }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { center() }
        Box(Modifier.size(HeaderSlot), contentAlignment = Alignment.Center) { end() }
    }
}

/** The interim state of a later-increment panel (A1 ruling 1). */
@Composable
private fun InterimPanel(contentPadding: PaddingValues) {
    Box(Modifier.fillMaxSize().padding(contentPadding)) {
        ArtVennInterimState(
            title = stringResource(R.string.interim_title),
            text = stringResource(R.string.interim_text),
        )
    }
}

/**
 * Keeps a pager and its committed selection in step: a selection made elsewhere (a tab tap,
 * a link) animates the pager there; a swipe commits on release, when the pager starts
 * settling on its target (the Web commits on release, before the visual settle).
 */
@Composable
private fun FollowSelection(pager: PagerState, selected: Int, onCommit: (Int) -> Unit) {
    val reducedMotion = ArtVennDesign.reducedMotion
    val commit by rememberUpdatedState(onCommit)
    val dragged by pager.interactionSource.collectIsDraggedAsState()
    val current by rememberUpdatedState(selected)
    LaunchedEffect(pager, selected, reducedMotion) {
        if (pager.targetPage == selected) return@LaunchedEffect
        if (reducedMotion) pager.scrollToPage(selected) else pager.animateScrollToPage(
            selected, animationSpec = ArtVennMotion.spec(MotionDuration.FAST, MotionEasing.STANDARD, reducedMotion),
        )
    }
    LaunchedEffect(pager) {
        snapshotFlow { if (dragged) null else pager.targetPage }
            .filterNotNull()
            .distinctUntilChanged()
            .collect { page -> if (page != current) commit(page) }
    }
}

internal const val HOME_PAGER_TAG = "home-pager"
