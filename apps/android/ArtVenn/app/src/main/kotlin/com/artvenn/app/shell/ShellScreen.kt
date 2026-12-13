package com.artvenn.app.shell

import androidx.activity.compose.BackHandler
import androidx.activity.compose.ReportDrawn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.discussion.LocalColophonEditorPresence
import com.artvenn.app.R
import com.artvenn.app.media.LocalDiscoveryReady
import com.artvenn.app.article.ArticleEditorEntry
import com.artvenn.app.article.LocalArticleEditorAccess
import com.artvenn.app.actions.ContentNoticeHost
import com.artvenn.app.actions.QuickActionHost
import com.artvenn.app.publishing.LocalPublishingSources
import com.artvenn.app.data.LocalSessionIdentity
import com.artvenn.designsystem.ArtVennBottomBar
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennDestination
import com.artvenn.designsystem.ArtVennDestinationIcons
import com.artvenn.designsystem.glassBackdropSource
import com.artvenn.designsystem.isArtVennTabletWindow
import com.artvenn.designsystem.rememberGlassBackdrop
import com.artvenn.reading.HomeFeed
import kotlinx.coroutines.flow.MutableSharedFlow

/** The shell bound to its [ShellViewModel]. */
@Composable
fun ShellRoute(viewModel: ShellViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ShellScreen(state = state, onAction = viewModel::dispatch, modifier = modifier)
}

/**
 * The phone shell (M02 to M06): the three destinations with their state kept across
 * switches, the bottom bar on the navigation glass, and the layers above. Stateless: every
 * change goes through [onAction]. System and predictive back are handled only while there
 * is something to close or a destination other than 首页 to leave; on bare 首页 the system
 * takes Back and leaves the app.
 */
@Composable
fun ShellScreen(state: ShellState, onAction: (ShellAction) -> Unit, modifier: Modifier = Modifier) {
    val backdrop = rememberGlassBackdrop()
    val minimizer = rememberNavigationMinimizer()
    val homeTaps = remember { MutableSharedFlow<Unit>(extraBufferCapacity = 1) }
    val refreshRate = LocalReadingRefreshRate.current
    val destinations = rememberDestinations()
    val tablet = isArtVennTabletWindow()
    val destinationWidth = if (tablet) Modifier.widthIn(max = ArtVennDesign.containers.getValue("content"))
        .padding(horizontal = ArtVennDesign.spacing.getValue(5)) else Modifier
    val searchFocus = remember { FocusRequester() }
    val settingsFocus = remember { FocusRequester() }
    val messagesFocus = remember { FocusRequester() }
    val covered = state.layers.isNotEmpty()
    val identity = LocalSessionIdentity.current?.collectAsStateWithLifecycle()?.value
    val discoveryReady = rememberDiscussionWarmup(state, identity?.accountId)
    val canAuthorArticles = LocalArticleEditorAccess.current != null
    val showCreate = !covered && LocalPublishingSources.current != null
    val unread = rememberInboxBadge(identity, !covered && state.destination != Destination.USER)

    BackHandler(enabled = state.handlesBack) { onAction(ShellAction.Back) }
    // 首页 reports fully drawn from its 发现 panel (M01); a shell restored onto another
    // destination is fully drawn with its first frame.
    if (state.destination != Destination.HOME) ReportDrawn()

    SideEffect {
        minimizer.enabled = !covered && !tablet
        minimizer.attach(scrollOwner(state))
    }
    // A destination change expands the bar (product-shell.tsx commitDestination).
    LaunchedEffect(state.destination, tablet) { minimizer.expand() }
    RestoreOpenerFocus(state.layers, searchFocus, settingsFocus, messagesFocus)

    val context = DestinationContext(
        visible = !covered,
        searchFocus = searchFocus,
        settingsFocus = settingsFocus,
        messagesFocus = messagesFocus,
        unread = unread,
        onAction = onAction,
    )
    val holder = rememberSaveableStateHolder()
    val colophonEditors = remember { mutableIntStateOf(0) }
    val onColophonEditor: (Boolean) -> Unit = remember {
        { shown -> colophonEditors.intValue += if (shown) 1 else -1 }
    }
    SideEffect {
        refreshRate?.expectsDockSettle = { !covered && minimizer.minimized && colophonEditors.intValue == 0 }
    }
    val refreshScroll = if (refreshRate != null) Modifier.nestedScroll(refreshRate) else Modifier
    // The quick-action fan (A2b B22) is drawn above everything here, the toast included.
    QuickActionHost(modifier.fillMaxSize().then(refreshScroll).semantics { testTagsAsResourceId = true }) {
        // Keep the destination's state and scroll while the modal owns input and accessibility.
        val timelineBackdrop = state.layers.singleOrNull() is ShellLayer.TimelineEntry
        val frozenBackdrop = rememberTimelineBackdrop(state)
        val shellExposure = if (covered) {
            Modifier.clearAndSetSemantics { }.then(
                if (frozenBackdrop?.source == TimelineBackdropSource.HOME_TIMELINE) {
                    Modifier.clipToBounds().timelineBackdropSource(frozenBackdrop)
                } else {
                    Modifier.graphicsLayer { alpha = 0f }
                },
            )
        } else {
            Modifier
        }
        Box(Modifier.fillMaxSize().then(shellExposure)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .glassBackdropSource(backdrop)
                    .background(ArtVennDesign.colors.getValue("background-page"))
                    .nestedScroll(minimizer.connection),
                contentAlignment = Alignment.TopCenter,
            ) {
                // Only the selected destination is composed; the others keep their saveable
                // state (tabs, pager positions, scroll anchors) under their own key.
                holder.SaveableStateProvider(state.destination.name) {
                    Box(destinationWidth.fillMaxSize()) {
                        when (state.destination) {
                            Destination.HOME -> CompositionLocalProvider(
                                LocalColophonEditorPresence provides onColophonEditor,
                                LocalHomeTaps provides homeTaps,
                                LocalDiscoveryReady provides discoveryReady,
                            ) {
                                HomeDestination(state, context)
                            }
                            Destination.DISCUSSION -> DiscussionDestination(state, context)
                            Destination.USER -> UserDestination(context)
                        }
                    }
                }
            }
            if (!timelineBackdrop && colophonEditors.intValue == 0) ArtVennBottomBar(
                destinations = destinations,
                selectedIndex = state.destination.ordinal,
                onSelect = { onAction(ShellAction.SelectDestination(Destination.entries[it])) },
                minimized = !tablet && minimizer.minimized,
                onExpand = minimizer::expand,
                onReselect = {
                    if (!covered && state.destination == Destination.HOME) homeTaps.tryEmit(Unit)
                },
                navigationLabel = stringResource(R.string.primary_navigation_label),
                backdrop = backdrop,
                tablet = tablet,
                modifier = Modifier.align(Alignment.BottomCenter),
                action = if (showCreate) ({
                    CreateDockAction(
                        discussion = state.destination == Destination.DISCUSSION,
                        signedIn = identity?.confirmedAccountId != null,
                        enabled = identity != null && !identity.checking &&
                            (identity.accountId == null || identity.confirmedAccountId != null),
                        onOpenWork = { onAction(ShellAction.OpenPublishing()) },
                        onOpenTopic = { onAction(ShellAction.OpenThreadProposal) },
                        onOpenArticle = if (canAuthorArticles) ({ onAction(ShellAction.OpenArticleAuthoring(ArticleEditorEntry.NEW)) }) else null,
                        onSignIn = { onAction(ShellAction.OpenSignIn()) },
                    )
                }) else null,
            )
        }
        LayerHost(state.layers, onAction, frozenBackdrop, state.destination == Destination.HOME && state.homeFeed == HomeFeed.TIMELINE)
        // The content actions' toast and 撤销取消收藏, over the shell and every layer.
        ContentNoticeHost(Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun rememberDestinations(): List<ArtVennDestination> {
    val home = stringResource(R.string.destination_home)
    val discussion = stringResource(R.string.destination_discussion)
    val user = stringResource(R.string.destination_user)
    return remember(home, discussion, user) {
        listOf(
            ArtVennDestination("home", home, ArtVennDestinationIcons.Home),
            ArtVennDestination("discussion", discussion, ArtVennDestinationIcons.Discussion),
            ArtVennDestination("user", user, ArtVennDestinationIcons.User),
        )
    }
}

/** The scroll owner of the bottom bar: the active feed of Home and 讨论, else the destination. */
private fun scrollOwner(state: ShellState): String = when (state.destination) {
    Destination.HOME -> "home:${state.homeFeed.wireValue}"
    Destination.DISCUSSION -> "discussion:${state.discussionTab.name}"
    Destination.USER -> "user"
}

/**
 * Returning from Search or Settings moves focus back to the header action that opened it
 * (product-shell.tsx and utility-modal-isolation.ts restore the opener's focus), so TalkBack
 * resumes where the reader was.
 */
@Composable
private fun RestoreOpenerFocus(
    layers: List<ShellLayer>,
    searchFocus: FocusRequester,
    settingsFocus: FocusRequester,
    messagesFocus: FocusRequester,
) {
    val previous = remember { PreviousLayer() }
    val top = layers.lastOrNull()
    LaunchedEffect(top) {
        val closed = previous.layer
        previous.layer = top
        if (top != null || closed == null) return@LaunchedEffect
        val opener = when (closed) {
            ShellLayer.Search -> searchFocus
            is ShellLayer.Settings -> settingsFocus
            is ShellLayer.Messages -> messagesFocus
            else -> return@LaunchedEffect
        }
        // The opener may be absent (a link can close a layer opened from elsewhere).
        runCatching { opener.requestFocus() }
    }
}

private class PreviousLayer {
    var layer: ShellLayer? = null
}
